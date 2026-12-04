package com.pereiranord.ilhadinamica.lyrics

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import com.pereiranord.ilhadinamica.BuildConfig
import com.pereiranord.ilhadinamica.data.Settings
import com.pereiranord.ilhadinamica.util.Diag
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.abs

/** One line of synced lyrics: shown from [timeMs] on. An empty [text] is an instrumental gap. */
data class LyricLine(val timeMs: Long, val text: String)

/** Synced lyrics of one song. */
data class LyricsDoc(val lines: List<LyricLine>) {
    /** Index of the line playing at [positionMs], or -1 before the first one. */
    fun indexAt(positionMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }
}

/**
 * Synced lyrics from LRCLIB (lrclib.net, a free and open lyrics database with no account).
 * Only used when the user turned it on: the request carries the song title, artist, album and length,
 * nothing about the phone or the person. Found lyrics are kept on the phone and never asked for again.
 */
object Lyrics {
    private const val API = "https://lrclib.net/api"
    private const val RETRY_MISSING_MS = 3L * 24 * 3600 * 1000
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val memory = LruCache<String, LyricsDoc>(40)
    private val missing = HashSet<String>()
    private val inFlight = HashSet<String>()

    fun key(title: String, artist: String) = cleanArtist(artist).lowercase() + "|" + cleanTitle(title).lowercase()

    /** Lyrics already on the phone (memory, then disk), without any network. */
    fun cached(ctx: Context, title: String, artist: String): LyricsDoc? {
        val k = key(title, artist)
        memory.get(k)?.let { return it }
        if (k in missing) return null
        val f = file(ctx, k, "lrc")
        if (!f.exists()) return null
        val doc = runCatching { parse(f.readText()) }.getOrNull()?.takeIf { it.lines.isNotEmpty() } ?: return null
        memory.put(k, doc)
        return doc
    }

    /**
     * Looks the song up on LRCLIB when the user allows it and it is not on the phone yet;
     * [onFound] runs on the main thread when lyrics arrive.
     */
    fun request(ctx: Context, title: String, artist: String, album: String, durationMs: Long, onFound: () -> Unit) {
        if (!Settings.lyricsOnline.get() || title.isBlank()) return
        val app = ctx.applicationContext
        val k = key(title, artist)
        if (memory.get(k) != null || k in missing || !inFlight.add(k)) return
        io.execute {
            try {
                val none = file(app, k, "none")
                if (none.exists() && System.currentTimeMillis() - none.lastModified() < RETRY_MISSING_MS) {
                    main.post { missing.add(k) }
                    return@execute
                }
                if (!online(app)) return@execute
                val lrc = fetch(title, artist, album, durationMs)
                val doc = lrc?.let { runCatching { parse(it) }.getOrNull() }?.takeIf { it.lines.isNotEmpty() }
                if (doc == null) {
                    runCatching { none.parentFile?.mkdirs(); none.writeText("") }
                    main.post { missing.add(k) }
                    Diag.log("letra não encontrada: $artist - $title")
                } else {
                    runCatching { file(app, k, "lrc").apply { parentFile?.mkdirs() }.writeText(lrc) }
                    none.delete()
                    main.post { memory.put(k, doc); onFound() }
                    Diag.log("letra encontrada: $artist - $title (${doc.lines.size} linhas)")
                }
            } catch (t: Throwable) {
                Diag.error("letras", t)
            } finally {
                main.post { inFlight.remove(k) }
            }
        }
    }

    /** Deletes every saved lyric (Settings > Player). */
    fun clear(ctx: Context) {
        memory.evictAll()
        missing.clear()
        File(ctx.filesDir, "lyrics").deleteRecursively()
    }

    // ------------------------------------------------------------------ network

    private fun fetch(title: String, artist: String, album: String, durationMs: Long): String? {
        val t = cleanTitle(title)
        val a = cleanArtist(artist)
        val secs = (durationMs / 1000).toInt()
        // exact match first (title, artist, album and length), then a search that tolerates small differences
        val q = buildString {
            append("track_name=").append(enc(t)).append("&artist_name=").append(enc(a))
            if (album.isNotBlank()) append("&album_name=").append(enc(album))
            if (secs > 0) append("&duration=").append(secs)
        }
        get("$API/get?$q")?.let { body ->
            val o = JSONObject(body)
            o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }?.let { return it }
            if (o.optBoolean("instrumental")) return null
        }
        val results = get("$API/search?track_name=${enc(t)}&artist_name=${enc(a)}")?.let { JSONArray(it) } ?: return null
        var best: String? = null
        var bestDiff = Int.MAX_VALUE
        for (i in 0 until results.length()) {
            val o = results.getJSONObject(i)
            val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val diff = if (secs > 0) abs(o.optDouble("duration", 0.0).toInt() - secs) else 0
            if (secs > 0 && diff > 4) continue
            if (diff < bestDiff) { best = synced; bestDiff = diff }
        }
        return best
    }

    private fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 8000
            c.readTimeout = 10000
            c.setRequestProperty("User-Agent", "IlhaExpandida/${BuildConfig.VERSION_NAME} (https://github.com/pereiranord/Ilha-Expandida)")
            c.setRequestProperty("Accept", "application/json")
            if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            c.disconnect()
        }
    }

    private fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ------------------------------------------------------------------ text

    private val noise = Regex(
        """\s*[(\[](?:feat\.?|ft\.?|with|com|official|oficial|lyrics?|letra|video|vídeo|clipe|audio|áudio|visualizer|remaster(?:ed)?|\d{4} remaster(?:ed)?|explicit)[^)\]]*[)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val tail = Regex("""\s+-\s+(?:\d{4}\s+)?(?:remaster(?:ed)?|remasterizad[ao]|live|ao vivo|single version|radio edit).*$""", RegexOption.IGNORE_CASE)

    fun cleanTitle(t: String) = t.replace(noise, "").replace(tail, "").trim().ifEmpty { t.trim() }

    fun cleanArtist(a: String) = a.removeSuffix(" - Topic")
        .split(", ", " & ", " feat. ", " ft. ", " x ", "; ").first().trim().ifEmpty { a.trim() }

    private val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    /** Reads LRC text: "[mm:ss.xx] words", possibly several time stamps per line. */
    fun parse(lrc: String): LyricsDoc {
        val out = ArrayList<LyricLine>()
        for (raw in lrc.lineSequence()) {
            var rest = raw.trim()
            val times = ArrayList<Long>()
            while (true) {
                val m = stamp.matchAt(rest, 0) ?: break
                val (mm, ss, frac) = m.destructured
                val f = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
                times += mm.toLong() * 60_000 + ss.toLong() * 1000 + f
                rest = rest.substring(m.range.last + 1)
            }
            if (times.isEmpty()) continue
            val text = rest.trim()
            times.forEach { out += LyricLine(it, text) }
        }
        out.sortBy { it.timeMs }
        return LyricsDoc(out)
    }

    private fun file(ctx: Context, key: String, ext: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(File(ctx.filesDir, "lyrics"), "$h.$ext")
    }
}
