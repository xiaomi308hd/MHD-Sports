# MHD Sports

## Phát hành APK production và cập nhật trong ứng dụng

Mỗi lần push lên `main` hoặc chạy thủ công workflow `Build APK`, GitHub Actions sẽ build APK Release, ký bằng keystore production gốc, xác minh chữ ký/package/version, phát hành GitHub Release rồi cập nhật `version.json`. Ứng dụng chỉ mời cập nhật khi `versionCode` từ GitHub lớn hơn phiên bản đang cài.

### GitHub Actions Secrets bắt buộc

Vào **Repository → Settings → Secrets and variables → Actions** và tạo 4 secrets:

- `KEYSTORE_BASE64`: nội dung file `sportsplayer.jks` đã mã hóa Base64.
- `KEYSTORE_PASSWORD`: mật khẩu keystore.
- `KEY_ALIAS`: nhập chính xác `sportsplayer`.
- `KEY_PASSWORD`: mật khẩu của alias `sportsplayer`.

Không commit file JKS hoặc mật khẩu vào repository. Workflow chỉ giải mã JKS tạm thời, kiểm tra alias, ký APK Release, rồi xóa JKS dù build thành công hay thất bại.

### Tạo KEYSTORE_BASE64 bằng Windows PowerShell

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\duong-dan\sportsplayer.jks")) | Set-Clipboard
```

Dán nội dung clipboard vào GitHub Secret `KEYSTORE_BASE64`.

### Đánh số phiên bản

Workflow đặt `versionCode = max(version.json versionCode, GitHub Actions run number, 141) + 1`. Vì vậy run number của repo mới thấp cũng không làm APK tụt về phiên bản cũ. File `version.json` được cập nhật sau khi APK đã được build, kiểm tra và phát hành thành công.

## Dữ liệu Bảng xếp hạng và Highlight tự động

- Workflow `Update football data` chạy mỗi 6 giờ (có thể chạy thủ công trong Actions).
- Bảng xếp hạng được lấy từ Football-Data.org API v4; cần tạo repository secret `FOOTBALL_DATA_TOKEN` tại **Settings → Secrets and variables → Actions**. Không đặt token trong mã nguồn hoặc APK.
- Workflow thử lấy các giải: Ngoại hạng Anh, Champions League, Europa League, La Liga, Serie A, Bundesliga, Ligue 1 và V-League. Các giải không nằm trong phạm vi gói API hoặc không được nhà cung cấp hỗ trợ sẽ tự bỏ qua; không tạo dữ liệu giả.
- Highlight sử dụng API AJAX của Vebo (`dv2_highlights_football`), tự lấy nonce mới, quét toàn bộ trang dữ liệu và chuẩn hóa link HLS/M3U8. GitHub Actions đồng bộ hằng ngày lúc 06:00 giờ Việt Nam; ứng dụng phát bằng ExoPlayer HLS có sẵn.
- Dữ liệu được xuất thành `data/standings.json` và `data/highlights.json`; ứng dụng đọc hai file này từ GitHub Raw. Thiết bị không cần giữ API key.
- Nếu API bảng xếp hạng gặp lỗi hoặc hết quota, script giữ lại dữ liệu BXH hợp lệ lần trước. Video highlight được lọc theo tiêu đề có từ khóa recap/highlights và giới hạn 10 ngày gần nhất.

Lưu ý: gói miễn phí và phạm vi giải đấu của Football-Data.org có thể thay đổi. V-League không được đảm bảo có dữ liệu từ nhà cung cấp này; workflow sẽ bỏ qua nếu API không hỗ trợ.
