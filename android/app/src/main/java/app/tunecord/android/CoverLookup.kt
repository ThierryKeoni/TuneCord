package app.tunecord.android

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Finds an https album cover for Discord, same rules as the desktop app
 * (src/core/artwork.js): search Deezer and iTunes, only accept a result whose
 * artist and title match (and album/length when known). No match = no cover.
 */
object CoverLookup {
    data class Result(val art: String, val durationMs: Long, val album: String?)
    private data class Cand(val source: String, val title: String, val artist: String, val album: String?, val durationSec: Double, val art: String?)

    private val cache = ConcurrentHashMap<String, Result?>()
    private const val MIN_SCORE = 6.0
    private val versionWords = Regex(
        "\\b(karaoke|tribute|instrumental|cover|made famous|in the style of|originally performed|8[- ]?bit|lullaby|piano version|acapella|a cappella|sped up|slowed|nightcore)\\b",
        RegexOption.IGNORE_CASE
    )

    fun norm(s: String?): String {
        var t = Normalizer.normalize(s ?: "", Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase()
        t = t.replace(Regex("\\s*[(\\[{][^)\\]}]*[)\\]}]"), " ")
        t = t.replace(Regex("\\s+-\\s+.*\\b(remaster(ed)?|version|edit|mix|live|mono|stereo|deluxe)\\b.*$"), " ")
        t = t.replace(Regex("\\b(feat|ft|featuring)\\.?\\s.*$"), " ")
        t = t.replace("&", " and ")
        return t.replace(Regex("[^a-z0-9]+"), " ").trim()
    }

    fun artistsOf(s: String?): List<String> =
        (s ?: "").split(Regex("\\s*(?:,|&|\\band\\b|\\bx\\b|\\bfeat\\.?|\\bft\\.?|\\bfeaturing|\\bwith\\b|;|/)\\s*", RegexOption.IGNORE_CASE))
            .map { norm(it) }.filter { it.isNotEmpty() }

    private fun textScore(a: String, b: String): Int = when {
        a.isEmpty() || b.isEmpty() -> 0
        a == b -> 3
        a.startsWith(b) || b.startsWith(a) -> 2
        a.contains(b) || b.contains(a) -> 1
        else -> 0
    }

    private fun score(t: Track, c: Cand): Double {
        val title = textScore(norm(c.title), norm(t.title))
        if (title == 0) return 0.0
        var artist = 0
        val want = artistsOf(t.artist)
        if (want.isNotEmpty()) {
            val have = artistsOf(c.artist)
            val full = norm(c.artist) == norm(t.artist)
            val overlap = want.count { w -> have.any { h -> h == w || h.contains(w) || w.contains(h) } }
            artist = if (full) 4 else if (overlap == want.size) 3 else if (overlap > 0) 2 else 0
            if (artist == 0) return 0.0
        }
        var s = (title + artist).toDouble()
        if (t.album.isNotBlank() && !c.album.isNullOrBlank()) {
            val a = textScore(norm(c.album), norm(t.album))
            s += if (a == 3) 3.0 else if (a > 0) 1.0 else -1.0
        }
        if (t.durationMs > 0 && c.durationSec > 0) {
            val d = abs(t.durationMs / 1000.0 - c.durationSec)
            s += if (d <= 3) 2.0 else if (d <= 10) 1.0 else if (d > 30) -3.0 else 0.0
        }
        val raw = "${c.title} ${c.album ?: ""} ${c.artist}"
        if (versionWords.containsMatchIn(raw) && !versionWords.containsMatchIn("${t.title} ${t.album}")) s -= 5
        val lr = Regex("\\b(live|remix)\\b", RegexOption.IGNORE_CASE)
        if (lr.containsMatchIn(c.title) && !lr.containsMatchIn(t.title)) s -= 2
        return s
    }

    private fun getJson(url: String): JSONObject? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.setRequestProperty("Accept", "application/json")
        conn.inputStream.bufferedReader().use { JSONObject(it.readText()) }
    } catch (_: Exception) {
        null
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun deezer(t: Track): List<Cand> {
        val first = t.artist.split(Regex("\\s*(?:,|&|feat\\.?|ft\\.?)\\s*", RegexOption.IGNORE_CASE)).first().replace("\"", "")
        val q = if (t.artist.isNotBlank()) "artist:\"$first\" track:\"${t.title.replace("\"", "")}\"" else t.title
        val arr = getJson("https://api.deezer.com/search?q=${enc(q)}&limit=15")?.optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val r = arr.getJSONObject(i)
            val album = r.optJSONObject("album")
            Cand(
                "deezer", r.optString("title"), r.optJSONObject("artist")?.optString("name") ?: "",
                album?.optString("title"), r.optDouble("duration", 0.0),
                album?.optString("cover_xl")?.takeIf { it.startsWith("https://") }
                    ?: album?.optString("cover_big")?.takeIf { it.startsWith("https://") }
            )
        }
    }

    private fun itunes(t: Track): List<Cand> {
        val term = enc(listOf(t.artist, t.title).filter { it.isNotBlank() }.joinToString(" "))
        val arr = getJson("https://itunes.apple.com/search?term=$term&entity=song&limit=20")?.optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val r = arr.getJSONObject(i)
            Cand(
                "itunes", r.optString("trackName"), r.optString("artistName"), r.optString("collectionName"),
                r.optLong("trackTimeMillis", 0) / 1000.0,
                r.optString("artworkUrl100").takeIf { it.startsWith("https://") }?.replace("100x100bb", "600x600bb")
            )
        }
    }

    /** Blocking — call from a background thread. */
    fun lookup(t: Track): Result? {
        if (t.title.isBlank()) return null
        val key = "${t.artist}|${t.title}|${t.album}".lowercase()
        if (cache.containsKey(key)) return cache[key]
        var best: Pair<Cand, Double>? = null
        for (search in listOf(::deezer, ::itunes)) {
            for (c in search(t)) {
                if (c.art == null) continue
                val s = score(t, c) + if (c.source == "deezer") 0.1 else 0.0
                if (s >= MIN_SCORE && (best == null || s > best.second)) best = c to s
            }
            if (best != null && best.second >= 10) break
        }
        val out = best?.let { (c, _) -> Result(c.art!!, (c.durationSec * 1000).toLong(), c.album) }
        if (cache.size > 400) cache.clear()
        if (out != null) cache[key] = out else cache.remove(key)
        return out
    }
}
