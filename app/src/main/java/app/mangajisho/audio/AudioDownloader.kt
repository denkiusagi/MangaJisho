package app.mangajisho.audio

import app.mangajisho.dictionary.JapaneseText
import app.mangajisho.net.BoundedStreams
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Resolves and downloads pronunciation audio, porting Yomitan's
 * `ext/js/media/audio-downloader.js` handlers for the three supported sources.
 *
 * URL builders and response parsers are pure functions (unit-tested); only
 * [fetchText] / [downloadBytes] touch the network (plain HttpURLConnection,
 * no extra dependency).
 */
object AudioDownloader {

    /** One playable audio file. */
    data class AudioInfo(val url: String, val name: String? = null)

    const val CONNECT_TIMEOUT_MS = 10_000
    const val READ_TIMEOUT_MS = 15_000
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android) MangaJisho/1.0"
    private const val MAX_TEXT_RESPONSE_BYTES = 2L * 1024 * 1024
    private const val MAX_JSON_RESPONSE_BYTES = 4L * 1024 * 1024
    private const val MAX_AUDIO_RESPONSE_BYTES = 16L * 1024 * 1024

    /**
     * SHA-256 of the "audio not found" MP3 JapanesePod101 returns for missing
     * entries (`_isAudioBinaryValid` in Yomitan). Downloads matching it are
     * treated as misses.
     */
    internal const val JPOD101_INVALID_DIGEST =
        "ae6398b5a27bc8c0a771df6c907ade794be15518174773c58c7c7ddd17098906"

    // ---- JapanesePod101 (direct URL, no search) ----

    /**
     * Mirrors `_getInfoJpod101`: when the term is pure kana the reading moves
     * into `kanji`-less position (`isStringEntirelyKana` parity via
     * [JapaneseText.isCodePointKana]).
     */
    fun jpod101Url(term: String, reading: String): String {
        var kanji = term
        var kana = reading
        if (kana == kanji && isEntirelyKana(kanji)) {
            kana = kanji
            kanji = ""
        }
        val params = StringBuilder()
        if (kanji.isNotEmpty()) {
            params.append("kanji=").append(urlEncode(kanji))
        }
        if (kana.isNotEmpty()) {
            if (params.isNotEmpty()) params.append('&')
            params.append("kana=").append(urlEncode(kana))
        }
        return "https://assets.languagepod101.com/dictionary/japanese/audiomp3.php?$params"
    }

    fun isEntirelyKana(text: String): Boolean {
        if (text.isEmpty()) return false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!JapaneseText.isCodePointKana(cp)) return false
            i += Character.charCount(cp)
        }
        return true
    }

    fun isJpod101Placeholder(bytes: ByteArray): Boolean {
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            digest.joinToString("") { "%02x".format(it) } == JPOD101_INVALID_DIGEST
        }.getOrDefault(false)
    }

    // ---- Jisho.org (HTML scrape) ----

    fun jishoSearchUrl(term: String): String =
        "https://jisho.org/search/${urlEncode(term)}"

    /**
     * Mirrors `_getInfoJisho`: finds `<audio id="audio_<term>:<reading>">` and
     * returns its first `<source src>`, resolved against [baseUrl].
     */
    fun parseJishoAudio(html: String, term: String, reading: String, baseUrl: String): String? {
        val marker = "audio_$term:$reading"
        val at = html.indexOf(marker)
        if (at < 0) return null
        val window = html.substring(at, (at + 4000).coerceAtMost(html.length))
        val srcMatch = JISHO_SOURCE_REGEX.find(window) ?: return null
        val src = srcMatch.groupValues[1]
        if (src.isBlank()) return null
        return runCatching { URL(URL(baseUrl), src).toString() }.getOrDefault(src)
    }

    /** Jisho's `<source src="...">` inside the audio-tag window. */
    private val JISHO_SOURCE_REGEX = Regex("""<source[^>]*src="([^"]+)"""")

    // ---- Jotoba (JSON API, keyless) ----

    const val JOTOBA_BASE_URL = "https://jotoba.de"

    /** Jotoba word-search endpoint (POST with a JSON body, no auth). */
    fun jotobaSearchUrl(): String = "$JOTOBA_BASE_URL/api/search/words"

    /** `RequestPayload` for `api/search/words` (only `query` is required). */
    fun jotobaRequestBody(term: String): String =
        JSONObject()
            .put("query", term)
            .put("language", "English")
            .put("no_english", false)
            .toString()

    /**
     * Parses a Jotoba `WordResponse`: every word whose expression matches
     * [term] (kanji or kana form) and whose kana matches [reading] (when
     * [reading] is non-blank) contributes its `audio` path, resolved against
     * [baseUrl]. Words without an `audio` path are skipped — the API only
     * includes it when a recording exists.
     */
    fun parseJotobaAudio(
        json: String,
        term: String,
        reading: String,
        baseUrl: String = JOTOBA_BASE_URL
    ): List<AudioInfo> {
        return try {
            val words = JSONObject(json).optJSONArray("words") ?: return emptyList()
            val out = mutableListOf<AudioInfo>()
            for (i in 0 until words.length()) {
                val word = words.optJSONObject(i) ?: continue
                val r = word.optJSONObject("reading") ?: continue
                val kana = r.optString("kana")
                val kanji = r.optString("kanji")
                if (kana.isBlank()) continue
                if (term != kanji && term != kana) continue
                if (reading.isNotBlank() && reading != kana && reading != kanji && reading != term) {
                    continue
                }
                val path = word.optString("audio")
                if (path.isBlank()) continue
                val url = runCatching { URL(URL(baseUrl), path).toString() }.getOrDefault(path)
                out.add(AudioInfo(url))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Jotoba resolution with an injectable poster (production passes the real
     * network POST; tests substitute a canned response). One search call
     * covers the whole source — no per-item follow-ups.
     */
    suspend fun resolveJotoba(
        term: String,
        reading: String,
        post: suspend (String, String) -> String
    ): List<AudioInfo> =
        parseJotobaAudio(post(jotobaSearchUrl(), jotobaRequestBody(term)), term, reading)

    /**
     * Per-source audio-URL resolution with injectable fetchers (production
     * passes the real network fetch; tests substitute canned responses per
     * source). Mirrors `DisplayAudio` walking each source in priority order.
     */
    suspend fun resolveSourceInfos(
        term: String,
        reading: String,
        type: AudioSourceType,
        fetch: suspend (String) -> String,
        post: suspend (String, String) -> String = { url, body -> postJson(url, body) }
    ): List<AudioInfo> = when (type) {
        AudioSourceType.JPOD101 -> {
            listOf(AudioInfo(jpod101Url(term, reading)))
        }
        AudioSourceType.JISHO -> {
            val url = jishoSearchUrl(term)
            val audioUrl = parseJishoAudio(fetch(url), term, reading, url)
                ?: return emptyList()
            listOf(AudioInfo(audioUrl))
        }
        AudioSourceType.JOTOBA -> resolveJotoba(term, reading, post)
    }

    // ---- Network ----

    /**
     * All audio URLs come from our own https builders (jpod101 constant,
     * jisho/Jotoba resolved against https bases). A cache entry or scrape that
     * slipped through with another scheme is rejected here rather than
     * casting blindly — `URL().openConnection() as HttpURLConnection` throws an
     * unlabelled ClassCastException for `file:`/`data:` and a manual http
     * connection would silently downgrade the download.
     */
    private fun httpsUrlOrThrow(url: String): URL {
        val parsed = URL(url)
        if (parsed.protocol != "https") throw IOException("Unsupported audio URL scheme: ${parsed.protocol}")
        return parsed
    }

    suspend fun fetchText(url: String, timeoutMs: Int = READ_TIMEOUT_MS): String = withContext(Dispatchers.IO) {
        val connection = (httpsUrlOrThrow(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "*/*")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code for $url")
            connection.inputStream.use {
                BoundedStreams.readText(it, MAX_TEXT_RESPONSE_BYTES, connection.contentLengthLong)
            }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun downloadBytes(url: String, timeoutMs: Int = READ_TIMEOUT_MS): ByteArray = withContext(Dispatchers.IO) {
        val connection = (httpsUrlOrThrow(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code for $url")
            val contentType = connection.contentType?.lowercase().orEmpty()
            if (contentType.isNotBlank() &&
                !contentType.startsWith("audio/") &&
                !contentType.startsWith("application/octet-stream") &&
                !contentType.startsWith("video/ogg")
            ) {
                // Some hosts serve `binary/octet-stream`; anything clearly
                // textual (html/json) is not audio.
                if (contentType.startsWith("text/") || contentType.contains("html") ||
                    contentType.contains("json")
                ) {
                    throw IOException("Not audio (Content-Type: $contentType)")
                }
            }
            connection.inputStream.use {
                BoundedStreams.readBytes(it, MAX_AUDIO_RESPONSE_BYTES, connection.contentLengthLong)
            }.also {
                if (it.isEmpty()) throw IOException("Empty audio response")
            }
        } finally {
            connection.disconnect()
        }
    }

    /** POSTs a JSON [body] and returns the response text (Jotoba search). */
    suspend fun postJson(url: String, body: String, timeoutMs: Int = READ_TIMEOUT_MS): String =
        withContext(Dispatchers.IO) {
            val connection = (httpsUrlOrThrow(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                instanceFollowRedirects = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                doOutput = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
            }
            try {
                connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }
                val code = connection.responseCode
                if (code !in 200..299) throw IOException("HTTP $code for $url")
                connection.inputStream.use {
                    BoundedStreams.readText(it, MAX_JSON_RESPONSE_BYTES, connection.contentLengthLong)
                }
            } finally {
                connection.disconnect()
            }
        }

    /** Extension guess for an Anki media filename from URL + content type. */
    fun extensionFor(url: String, contentType: String?): String {
        contentType?.lowercase()?.let { ct ->
            when {
                "mpeg" in ct || "mp3" in ct -> return "mp3"
                "wav" in ct || "wave" in ct || "x-wav" in ct -> return "wav"
                "ogg" in ct -> return "ogg"
            }
        }
        val path = url.substringBefore('?').substringAfterLast('/')
        val ext = path.substringAfterLast('.', "").lowercase()
        return if (ext in setOf("mp3", "wav", "ogg")) ext else "mp3"
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    class IOException(message: String) : Exception(message)
}
