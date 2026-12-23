package com.mhd.sports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** BXH và Highlight Vebo được GitHub Actions đồng bộ; TV chỉ tải JSON đã chuẩn hóa. */
object SportsData {
    private const val BASE = "https://raw.githubusercontent.com/xiaomi308hd/MHD-Sports/main/data/"

    data class TeamRow(
        val position: Int, val team: String, val crest: String?, val played: Int,
        val won: Int, val drawn: Int, val lost: Int, val goalsFor: Int,
        val goalsAgainst: Int, val goalDifference: Int, val points: Int
    )
    data class Competition(val code: String, val name: String, val season: String, val rows: List<TeamRow>)
    data class Highlight(val title: String, val league: String, val url: String, val thumbnail: String, val publishedAt: String)
    data class StandingsResult(val updatedAt: String, val competitions: List<Competition>)

    private suspend fun getJson(file: String): JSONObject = withContext(Dispatchers.IO) {
        val url = BASE + file + "?t=" + System.currentTimeMillis()
        val request = Request.Builder().url(url).header("User-Agent", Net.UA)
            .header("Accept", "application/json").header("Cache-Control", "no-cache").build()
        Net.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            JSONObject(response.body?.string() ?: error("Dữ liệu rỗng"))
        }
    }

    suspend fun loadStandings(): StandingsResult {
        val json = getJson("standings.json")
        val comps = mutableListOf<Competition>()
        val array = json.optJSONArray("competitions") ?: JSONArray()
        for (i in 0 until array.length()) {
            val c = array.optJSONObject(i) ?: continue
            val rows = mutableListOf<TeamRow>()
            val table = c.optJSONArray("standings") ?: JSONArray()
            for (j in 0 until table.length()) {
                val t = table.optJSONObject(j) ?: continue
                rows += TeamRow(
                    t.optInt("position", j + 1), t.optString("team"), t.optString("crest").takeIf { it.startsWith("http") },
                    t.optInt("playedGames"), t.optInt("won"), t.optInt("draw"), t.optInt("lost"),
                    t.optInt("goalsFor"), t.optInt("goalsAgainst"), t.optInt("goalDifference"), t.optInt("points")
                )
            }
            if (rows.isNotEmpty()) comps += Competition(c.optString("code"), c.optString("name"), c.optString("season"), rows)
        }
        return StandingsResult(json.optString("updatedAt"), comps)
    }

    suspend fun loadHighlights(): List<Highlight> {
        val json = getJson("highlights.json")
        val array = json.optJSONArray("videos") ?: JSONArray()
        return buildList {
            for (i in 0 until array.length()) {
                val v = array.optJSONObject(i) ?: continue
                val url = v.optString("url")
                val isHls = (url.startsWith("https://") || url.startsWith("http://")) &&
                    url.contains(".m3u8", ignoreCase = true)
                if (!isHls) continue
                add(Highlight(v.optString("title"), v.optString("league"), url,
                    v.optString("thumbnail"), v.optString("publishedAt")))
            }
        }
    }
}
