#!/usr/bin/env python3
"""Build public standings/highlight indexes for MHD Sports.
Standings require FOOTBALL_DATA_TOKEN. Highlights are synchronized from Vebo AJAX as HLS/M3U8.
"""
import json, os, urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / 'data'
DATA.mkdir(exist_ok=True)
NOW = datetime.now(timezone.utc)
STAMP = NOW.strftime('%Y-%m-%d %H:%M UTC')

COMPETITIONS = [
    ('PL', 'Ngoại hạng Anh'), ('CL', 'Champions League'), ('EL', 'Europa League'),
    ('PD', 'La Liga'), ('SA', 'Serie A'), ('BL1', 'Bundesliga'), ('FL1', 'Ligue 1'),
    ('VIE', 'V-League'),
]
def request_json(url, headers=None):
    req = urllib.request.Request(url, headers={'User-Agent': 'MHD-Sports-DataBot/1.0', **(headers or {})})
    with urllib.request.urlopen(req, timeout=25) as res:
        return json.loads(res.read().decode('utf-8'))


def update_standings():
    token = os.getenv('FOOTBALL_DATA_TOKEN', '').strip()
    path = DATA / 'standings.json'
    if not token:
        print('FOOTBALL_DATA_TOKEN missing; preserve current standings.json')
        return
    old = json.loads(path.read_text('utf-8')) if path.exists() else {'competitions': []}
    current = []
    for code, label in COMPETITIONS:
        try:
            payload = request_json(f'https://api.football-data.org/v4/competitions/{code}/standings', {'X-Auth-Token': token})
            table = next((x.get('table', []) for x in payload.get('standings', []) if x.get('type') == 'TOTAL'), [])
            if not table:
                table = payload.get('standings', [{}])[0].get('table', []) if payload.get('standings') else []
            if not table:
                continue
            season = payload.get('season') or {}
            season_label = str(season.get('startDate', ''))[:4]
            end_year = str(season.get('endDate', ''))[:4]
            season_label = f'{season_label}/{end_year[-2:]}' if season_label and end_year else season_label
            rows = []
            for item in table:
                team = item.get('team') or {}
                rows.append({
                    'position': item.get('position', len(rows) + 1), 'team': team.get('shortName') or team.get('name') or '—',
                    'crest': team.get('crest') or '', 'playedGames': item.get('playedGames', 0),
                    'won': item.get('won', 0), 'draw': item.get('draw', 0), 'lost': item.get('lost', 0),
                    'goalsFor': item.get('goalsFor', 0), 'goalsAgainst': item.get('goalsAgainst', 0),
                    'goalDifference': item.get('goalDifference', 0), 'points': item.get('points', 0),
                })
            current.append({'code': code, 'name': label, 'season': season_label, 'standings': rows})
            print(f'{code}: {len(rows)} teams')
        except Exception as exc:
            print(f'{code}: skipped ({exc})')
    # Không ghi đè dữ liệu tốt bằng file rỗng nếu API tạm lỗi hoặc mã giải không có trong gói.
    if current:
        path.write_text(json.dumps({'updatedAt': STAMP, 'competitions': current}, ensure_ascii=False, indent=2) + '\n', 'utf-8')
    elif not path.exists():
        path.write_text(json.dumps({'updatedAt': STAMP, 'competitions': []}, ensure_ascii=False, indent=2) + '\n', 'utf-8')


def extract_vebo_nonce(html):
    """Extract the current WordPress AJAX nonce embedded in Vebo's highlights page."""
    import re
    patterns = [
        r'''(?:\"|')(?:(?:ajax_)?nonce|dv2_nonce|security)(?:\"|')\s*:\s*(?:\"|')([A-Za-z0-9_-]{6,})''',
        r'''\b(?:nonce|ajax_nonce|dv2_nonce|security)\s*[:=]\s*[\"']([A-Za-z0-9_-]{6,})''',
        r'''data-(?:ajax-)?nonce\s*=\s*[\"']([A-Za-z0-9_-]{6,})''',
        r'''dv2_highlights_football.{0,800}?(?:nonce|security).{0,80}?[\"']([A-Za-z0-9_-]{6,})[\"']''',
    ]
    for pattern in patterns:
        match = re.search(pattern, html, re.IGNORECASE | re.DOTALL)
        if match:
            return match.group(1)
    raise RuntimeError('Không tìm thấy nonce AJAX mới trong trang Vebo')


def vebo_page_request(opener, page, size, nonce):
    from urllib.parse import urlencode
    body = urlencode({
        'action': 'dv2_highlights_football',
        'nonce': nonce,
        'page': str(page),
        'size': str(size),
    }).encode('utf-8')
    req = urllib.request.Request(
        'https://vebo9.cc/wp-admin/admin-ajax.php', data=body, method='POST',
        headers={
            'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
            'Accept': 'application/json, text/javascript, */*; q=0.01',
            'Accept-Language': 'vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7',
            'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8',
            'Origin': 'https://vebo9.cc',
            'Referer': 'https://vebo9.cc/highlights/',
            'X-Requested-With': 'XMLHttpRequest',
        })
    with opener.open(req, timeout=35) as response:
        payload = json.loads(response.read().decode('utf-8-sig'))
    if not isinstance(payload, dict):
        raise RuntimeError('Vebo trả về JSON không hợp lệ')
    code = payload.get('code')
    if code not in (1000, '1000', 0, '0', None):
        raise RuntimeError(f'Vebo AJAX error code: {code}')
    result = payload.get('result') or payload
    if not isinstance(result, dict) or not isinstance(result.get('data'), list):
        raise RuntimeError('Vebo không trả về danh sách data')
    return result


def get_vebo_nonce(opener):
    page_req = urllib.request.Request(
        'https://vebo9.cc/highlights/',
        headers={
            'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
            'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
            'Accept-Language': 'vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7',
        })
    with opener.open(page_req, timeout=35) as response:
        html = response.read().decode('utf-8', 'ignore')
    return extract_vebo_nonce(html)


def update_highlights():
    """Replace YouTube RSS completely: fetch Vebo's paginated HLS highlights index."""
    import http.cookiejar
    from urllib.request import HTTPCookieProcessor, build_opener

    out = DATA / 'highlights.json'
    size = 16
    cookie_jar = http.cookiejar.CookieJar()
    cookie_jar.set_cookie(http.cookiejar.Cookie(
        version=0, name='Odds_Type', value='5', port=None, port_specified=False,
        domain='vebo9.cc', domain_specified=True, domain_initial_dot=False,
        path='/', path_specified=True, secure=True, expires=None, discard=True,
        comment=None, comment_url=None, rest={}, rfc2109=False))
    opener = build_opener(HTTPCookieProcessor(cookie_jar))
    try:
        nonce = get_vebo_nonce(opener)
        first = vebo_page_request(opener, 1, size, nonce)
        total_pages = max(1, min(int(first.get('totalPages') or 1), 500))
        expected_total = int(first.get('totalElements') or 0)
        records = list(first['data'])
        print(f'Vebo: {expected_total} records / {total_pages} pages')

        for page in range(2, total_pages + 1):
            try:
                result = vebo_page_request(opener, page, size, nonce)
            except Exception as page_error:
                # A nonce can expire during a long pagination run. Refresh it once and retry.
                print(f'Vebo page {page}: refresh nonce ({page_error})')
                nonce = get_vebo_nonce(opener)
                result = vebo_page_request(opener, page, size, nonce)
            records.extend(result['data'])
            print(f'Vebo page {page}/{total_pages}: {len(records)} records')

        videos, seen = [], set()
        for item in records:
            if not isinstance(item, dict):
                continue
            url = str(item.get('urlM3u8') or item.get('url') or '').strip()
            if not url.startswith(('https://', 'http://')) or '.m3u8' not in url.lower():
                continue
            video_id = str(item.get('id') or url)
            if video_id in seen:
                continue
            seen.add(video_id)
            home = str(item.get('homeName') or '').strip()
            away = str(item.get('awayName') or '').strip()
            title = str(item.get('title') or '').strip() or (f'{home} vs {away}' if home and away else 'Highlight bóng đá')
            epoch = int(item.get('matchTimeEpoch') or 0)
            published = datetime.fromtimestamp(epoch, timezone.utc).isoformat() if epoch > 0 else ''
            videos.append({
                'id': video_id,
                'title': title,
                'league': str(item.get('competitionName') or 'Highlight bóng đá'),
                'url': url,
                'thumbnail': str(item.get('thumbnail') or ''),
                'publishedAt': published,
                'matchTimeEpoch': epoch,
                'competitionLogo': str(item.get('competitionLogo') or ''),
                'homeName': home,
                'homeLogo': str(item.get('homeLogo') or ''),
                'awayName': away,
                'awayLogo': str(item.get('awayLogo') or ''),
            })

        videos.sort(key=lambda item: item.get('matchTimeEpoch', 0), reverse=True)
        if not videos:
            raise RuntimeError('Không tìm thấy link M3U8 hợp lệ; giữ nguyên dữ liệu Highlight cũ')
        if expected_total and len(records) < expected_total:
            raise RuntimeError(f'Chưa lấy đủ trang: nhận {len(records)}/{expected_total} bản ghi; giữ nguyên dữ liệu cũ')

        payload = {
            'source': 'vebo9.cc',
            'updatedAt': STAMP,
            'totalRecords': len(videos),
            'videos': videos,
        }
        out.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n', 'utf-8')
        print(f'Vebo highlights published: {len(videos)} M3U8 videos')
    except Exception as exc:
        print(f'Vebo highlights update failed; preserve existing data: {exc}')
        if not out.exists():
            raise


if __name__ == '__main__':
    update_standings()
    update_highlights()
