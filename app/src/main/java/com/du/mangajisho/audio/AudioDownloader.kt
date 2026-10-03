package com.du.mangajisho.audio

import com.du.mangajisho.dictionary.JapaneseText
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Resolves and downloads pronunciation audio, porting Yomitan's
 * `ext/js/media/audio-downloader.js` handlers for the four supported sources.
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
        val srcMatch = Regex("""<source[^>]*src="([^"]+)"""").find(window) ?: return null
        val src = srcMatch.groupValues[1]
        if (src.isBlank()) return null
        return runCatching { URL(URL(baseUrl), src).toString() }.getOrDefault(src)
    }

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

    // ---- Wikimedia Commons (Lingua Libre + Wiktionary) ----

    fun linguaLibreSearchUrl(term: String): String {
        val query = "intitle:/-${urlEncode(term)}.wav/i+incategory:\"Lingua_Libre_pronunciation-jpn\""
        return "https://commons.wikimedia.org/w/api.php?action=query&format=json" +
            "&list=search&srsearch=$query&srnamespace=6&srlimit=20&origin=*"
    }

    fun wiktionarySearchUrl(term: String): String {
        val query = "intitle:/ja(-[a-zA-Z]{2})?-${urlEncode(term)}[0123456789]*.ogg/i"
        return "https://commons.wikimedia.org/w/api.php?action=query&format=json" +
            "&list=search&srsearch=$query&srnamespace=6&srlimit=20&origin=*"
    }

    fun commonsFileInfoUrl(title: String): String =
        commonsFileInfoUrl(listOf(title))

    /** One batched `imageinfo` lookup for up to 50 titles (fewer round-trips). */
    fun commonsFileInfoUrl(titles: List<String>): String =
        "https://commons.wikimedia.org/w/api.php?action=query&format=json" +
            "&titles=${titles.joinToString("%7C") { urlEncode(it) }}&prop=imageinfo&iiprop=user|url&origin=*"

    /** Titles from a Commons `list=search` response. */
    fun parseCommonsSearch(json: String): List<String> {
        return try {
            val search = JSONObject(json).optJSONObject("query")?.optJSONArray("search")
                ?: return emptyList()
            (0 until search.length()).mapNotNull {
                search.optJSONObject(it)?.optString("title")?.takeIf { t -> t.isNotBlank() }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * `(fileUrl, uploader)` from a Commons `prop=imageinfo` response, or null.
     * Mirrors Yomitan's `page.imageinfo[0].url/user` access.
     */
    fun parseCommonsFileInfo(json: String): Pair<String, String>? =
        parseCommonsFileInfos(json).values.firstOrNull()

    /**
     * All `(fileUrl, uploader)` pairs of a (possibly batched) Commons
     * `prop=imageinfo` response, keyed by page title. Pages without
     * `imageinfo` (missing/invalid titles) are skipped.
     */
    fun parseCommonsFileInfos(json: String): Map<String, Pair<String, String>> {
        return try {
            val pages = JSONObject(json).optJSONObject("query")?.optJSONObject("pages")
                ?: return emptyMap()
            val out = LinkedHashMap<String, Pair<String, String>>()
            val keys = pages.keys()
            while (keys.hasNext()) {
                val page = pages.optJSONObject(keys.next()) ?: continue
                val title = page.optString("title")
                val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                val url = info.optString("url")
                val user = info.optString("user")
                if (title.isNotBlank() && url.isNotBlank() && user.isNotBlank()) {
                    out[title] = url to user
                }
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /**
     * Mirrors Yomitan's Lingua Libre `validateFilename`:
     * `File:LL-Q<id> (jpn)-<user>-<term>.wav` (case-insensitive).
     */
    fun isValidLinguaLibreFile(title: String, user: String, term: String): Boolean {
        if (user.isBlank()) return false
        val pattern = Regex(
            "^File:LL-Q\\d+\\s+\\(jpn\\)-${Regex.escape(user)}-${Regex.escape(term)}\\.wav\$",
            RegexOption.IGNORE_CASE
        )
        return pattern.matches(title)
    }

    /** Mirrors Yomitan's Wiktionary `validateFilename`: `File:ja(-XX)?-<term>N*.ogg`. */
    fun isValidWiktionaryFile(title: String, term: String): Boolean {
        val pattern = Regex(
            "^File:ja(-\\w\\w)?-${Regex.escape(term)}\\d*\\.ogg\$",
            RegexOption.IGNORE_CASE
        )
        return pattern.matches(title)
    }

    /**
     * Mirrors Yomitan's Wiktionary `displayName`: `(Region) user` when the
     * filename carries a region code, otherwise just the uploader. Null when
     * the file is invalid.
     */
    fun wiktionaryDisplayName(title: String, term: String, user: String): String? {
        if (!isValidWiktionaryFile(title, term)) return null
        val match = Regex("^File:ja(-\\w\\w)-${Regex.escape(term)}", RegexOption.IGNORE_CASE)
            .find(title) ?: return user.ifBlank { null }
        val region = match.groupValues[1].drop(1).uppercase()
        val regionName = runCatching { java.util.Locale("", region).displayCountry }
            .getOrNull()?.takeIf { it.isNotBlank() && it != region }
        return if (regionName != null) "($regionName) $user" else user
    }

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
        AudioSourceType.LINGUA_LIBRE -> resolveCommons(
            linguaLibreSearchUrl(term),
            fetch
        ) { title, user ->
            if (isValidLinguaLibreFile(title, user, term)) user else null
        }
        AudioSourceType.WIKTIONARY -> resolveCommons(
            wiktionarySearchUrl(term),
            fetch
        ) { title, user ->
            wiktionaryDisplayName(title, term, user)
        }
    }

    private suspend fun resolveCommons(
        searchUrl: String,
        fetch: suspend (String) -> String,
        accept: (title: String, user: String) -> String?
    ): List<AudioInfo> {
        val titles = parseCommonsSearch(fetch(searchUrl)).take(20)
        if (titles.isEmpty()) return emptyList()
        // One batched file-info lookup instead of one call per title.
        val infosByTitle = parseCommonsFileInfos(fetch(commonsFileInfoUrl(titles)))
        val out = mutableListOf<AudioInfo>()
        for (title in titles) {
            val (fileUrl, user) = infosByTitle[title] ?: continue
            val name = accept(title, user) ?: continue
            out.add(AudioInfo(fileUrl, name))
        }
        return out
    }

    // ---- Network ----

    suspend fun fetchText(url: String, timeoutMs: Int = READ_TIMEOUT_MS): String = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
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
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun downloadBytes(url: String, timeoutMs: Int = READ_TIMEOUT_MS): ByteArray = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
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
                // Commons sometimes serves `binary/octet-stream`; anything
                // clearly textual (html/json) is not audio.
                if (contentType.startsWith("text/") || contentType.contains("html") ||
                    contentType.contains("json")
                ) {
                    throw IOException("Not audio (Content-Type: $contentType)")
                }
            }
            connection.inputStream.use { it.readBytes() }.also {
                if (it.isEmpty()) throw IOException("Empty audio response")
            }
        } finally {
            connection.disconnect()
        }
    }

    /** POSTs a JSON [body] and returns the response text (Jotoba search). */
    suspend fun postJson(url: String, body: String, timeoutMs: Int = READ_TIMEOUT_MS): String =
        withContext(Dispatchers.IO) {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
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
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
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
