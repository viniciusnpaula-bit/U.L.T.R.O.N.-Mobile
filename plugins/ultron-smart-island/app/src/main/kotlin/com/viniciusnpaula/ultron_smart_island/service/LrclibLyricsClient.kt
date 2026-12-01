package com.viniciusnpaula.ultron_smart_island.service

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

data class LrcLine(
    val timeMs: Long,
    val text: String,
)

data class ParsedLyrics(
    val trackKey: String,
    val syncedLines: List<LrcLine>,
    val plainLyrics: String?,
)

/**
 * Cliente keyless e fail-closed para letras sincronizadas via LRCLIB (https://lrclib.net/api/get).
 */
object LrclibLyricsClient {
    private const val ALLOWED_HOST = "lrclib.net"
    private const val MAX_CACHE_ENTRIES = 32
    private const val TIMEOUT_MS = 4000

    private val lrcTagRegex = Regex("\\[(\\d{1,3}):(\\d{2})(?:\\.(\\d{1,3}))?\\]")
    private val executor = Executors.newSingleThreadExecutor()

    private val cache = object : LinkedHashMap<String, ParsedLyrics>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ParsedLyrics>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    fun isTrustedLyricsUrl(rawUrl: String): Boolean {
        return try {
            val uri = URI(rawUrl.trim())
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals(ALLOWED_HOST, ignoreCase = true)
        } catch (_: Throwable) {
            false
        }
    }

    fun buildTrustedRequestUrl(
        trackName: String,
        artistName: String,
        durationSec: Int? = null,
    ): String? {
        val cleanTrack = trackName.trim()
        if (cleanTrack.isEmpty()) return null
        val encTrack = URLEncoder.encode(cleanTrack, StandardCharsets.UTF_8.name())
        val encArtist = URLEncoder.encode(artistName.trim(), StandardCharsets.UTF_8.name())
        val base = "https://$ALLOWED_HOST/api/get?track_name=$encTrack&artist_name=$encArtist"
        return if (durationSec != null && durationSec > 0) {
            "$base&duration=$durationSec"
        } else {
            base
        }
    }

    fun parseLrc(rawLrc: String?): List<LrcLine> {
        if (rawLrc.isNullOrBlank()) return emptyList()
        val parsed = ArrayList<LrcLine>()
        for (rawLine in rawLrc.lineSequence()) {
            val matches = lrcTagRegex.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val lyricText = lrcTagRegex.replace(rawLine, "").trim()
            if (lyricText.isEmpty()) continue
            for (match in matches) {
                val mins = match.groupValues[1].toLongOrNull() ?: continue
                val secs = match.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = match.groupValues[3]
                val millis = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val totalMs = mins * 60_000L + secs * 1000L + millis
                parsed.add(LrcLine(timeMs = totalMs, text = lyricText))
            }
        }
        parsed.sortBy { it.timeMs }
        return parsed
    }

    fun activeLineAt(lines: List<LrcLine>, positionMs: Long): String? {
        if (lines.isEmpty() || positionMs < 0L) return null
        var best: String? = null
        for (line in lines) {
            if (line.timeMs <= positionMs) {
                best = line.text
            } else {
                break
            }
        }
        return best
    }

    @Synchronized
    fun getCached(trackKey: String): ParsedLyrics? = cache[trackKey]

    @Synchronized
    private fun putCached(trackKey: String, value: ParsedLyrics) {
        cache[trackKey] = value
    }

    fun fetchAsync(
        trackName: String,
        artistName: String,
        durationMs: Long,
        onResult: (ParsedLyrics?) -> Unit,
    ) {
        val key = "${trackName.trim().lowercase()}|${artistName.trim().lowercase()}"
        if (trackName.isBlank()) {
            onResult(null)
            return
        }
        getCached(key)?.let { cached ->
            onResult(cached)
            return
        }
        val durationSec = if (durationMs > 0L) (durationMs / 1000L).toInt() else null
        val urlStr = buildTrustedRequestUrl(trackName, artistName, durationSec)
        if (urlStr == null || !isTrustedLyricsUrl(urlStr)) {
            onResult(null)
            return
        }

        executor.execute {
            val fetched = fetchBlocking(key, urlStr)
            if (fetched != null) {
                putCached(key, fetched)
            }
            onResult(fetched)
        }
    }

    private fun fetchBlocking(key: String, urlStr: String): ParsedLyrics? {
        if (!isTrustedLyricsUrl(urlStr)) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", "ULTRON-SmartIsland/2.2.0")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use {
                it.readText()
            }
            val json = JSONObject(body)
            val syncedRaw = json.optString("syncedLyrics", "").ifBlank { null }
            val plainRaw = json.optString("plainLyrics", "").ifBlank { null }
            val synced = parseLrc(syncedRaw)
            if (synced.isEmpty() && plainRaw == null) return null
            ParsedLyrics(
                trackKey = key,
                syncedLines = synced,
                plainLyrics = plainRaw,
            )
        } catch (_: Throwable) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }
}
