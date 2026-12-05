package app.mangajisho.anki.backend

import app.mangajisho.anki.AnkiDuplicateChecker
import app.mangajisho.anki.AnkiNote
import app.mangajisho.anki.DuplicateScope
import app.mangajisho.net.BoundedStreams
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownServiceException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * AnkiConnect HTTP backend. Envelope `{action, params, version: 6, key?}`,
 * response `{result, error}` — mirrors `anki-connect.js`.
 *
 * Unlike Yomitan (which has no timeouts), connect/read timeouts are enforced.
 * [transport] is injectable so request/response shaping is unit-testable with
 * a fake (signature: serverUrl + requestBody -> responseBody).
 */
class AnkiConnectBackend(
    private val server: () -> String,
    private val apiKey: () -> String? = { null },
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 15_000,
    private val transport: (suspend (url: String, body: String) -> String)? = null,
    private val allowInsecureHttp: () -> Boolean = { false }
) : AnkiBackend {

    override val capabilities = AnkiCapabilities(canRetrieveMedia = true)

    private suspend fun invoke(action: String, params: JSONObject? = null): Any? =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
            body.put("action", action)
            body.put("version", REMOTE_VERSION)
            body.put("params", params ?: JSONObject())
            val key = apiKey()?.takeIf { it.isNotBlank() }
            if (key != null) body.put("key", key)
            val url = validatedServerUrl()
            val maxResponseBytes = if (action == "retrieveMediaFile") {
                MAX_MEDIA_RESPONSE_BYTES
            } else {
                MAX_RESPONSE_BYTES
            }
            val raw = transport?.invoke(url, body.toString())
                ?: post(url, body.toString(), maxResponseBytes)
            val response = parseResponse(raw)
            if (!response.isNull("error")) {
                throw AnkiException.ankiError(response.optString("error", "unknown error"))
            }
            if (response.isNull("result")) return@withContext null
            response.get("result")
        }

    private fun validatedServerUrl(): String {
        val endpoint = server().trimEnd('/')
        val parsed = try {
            URL(endpoint)
        } catch (e: Exception) {
            throw AnkiException.unreachable("Invalid AnkiConnect server URL", e)
        }
        when (parsed.protocol.lowercase(Locale.ROOT)) {
            "https" -> Unit
            "http" -> if (!allowInsecureHttp()) {
                throw AnkiException.unreachable(
                    "Plain HTTP is disabled. Enable ‘Allow unencrypted HTTP’ for this AnkiConnect server."
                )
            }
            else -> throw AnkiException.unreachable(
                "Unsupported AnkiConnect URL scheme: ${parsed.protocol}"
            )
        }
        return endpoint
    }

    /**
     * AnkiConnect normally replies `{result, error}`, but it omits the envelope
     * when the client declares protocol version <= 4 (`web.py`
     * `format_success_reply`), and some forks always return the bare result. Both
     * shapes are accepted here. A bare result is always JSON (array, string,
     * number, boolean or null); a page that is none of those — a captive portal
     * or the wrong port — is reported with a snippet of the body instead of
     * being coerced into a bogus result.
     */
    private fun parseResponse(raw: String): JSONObject {
        val body = raw.trim()
        if (body.isEmpty()) throw AnkiException.unreachable("Empty AnkiConnect response")
        val parsed = try {
            JSONTokener(body).nextValue()
        } catch (e: Exception) {
            throw AnkiException.unreachable("Invalid AnkiConnect response: ${body.take(120)}", e)
        }
        if (parsed is JSONObject) return parsed
        if (parsed == null) throw AnkiException.unreachable("Empty AnkiConnect response")
        val first = body.first()
        val bareJsonValue = body.startsWith("[") || body.startsWith("\"") ||
            body.startsWith("true") || body.startsWith("false") || body.startsWith("null") ||
            first == '-' || first.isDigit()
        if (!bareJsonValue) {
            throw AnkiException.unreachable("Invalid AnkiConnect response: ${body.take(120)}")
        }
        return JSONObject().put("result", parsed).put("error", JSONObject.NULL)
    }

    private fun post(url: String, body: String, maxResponseBytes: Long): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
        }
        try {
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                ?: throw AnkiException.unreachable("AnkiConnect HTTP $code")
            return stream.use {
                BoundedStreams.readText(it, maxResponseBytes, connection.contentLengthLong)
            }
        } catch (e: BoundedStreams.SizeLimitExceededException) {
            throw AnkiException.unreachable(
                "AnkiConnect response exceeded the ${BoundedStreams.formatBytes(maxResponseBytes)} limit",
                e
            )
        } catch (e: AnkiException) {
            throw e
        } catch (e: Exception) {
            throw classifyTransportError(url, e)
        } finally {
            connection.disconnect()
        }
    }

    private fun noteToJson(note: AnkiNote, allowDuplicate: Boolean = false): JSONObject {
        val o = JSONObject()
        o.put("deckName", note.deckName)
        o.put("modelName", note.modelName)
        val fields = JSONObject()
        note.fields.forEach { (k, v) -> fields.put(k, v) }
        o.put("fields", fields)
        o.put("options", JSONObject().put("allowDuplicate", allowDuplicate))
        o.put("tags", JSONArray(note.tags))
        return o
    }

    override suspend fun version(): Int {
        val result = invoke("version") ?: throw AnkiException.unreachable("No version from AnkiConnect")
        return when (result) {
            is Number -> result.toInt()
            else -> result.toString().toIntOrNull()
                ?: throw AnkiException.unreachable("Bad version: $result")
        }
    }

    override suspend fun deckNames(): List<String> =
        (invoke("deckNames") as? JSONArray)?.let { arr ->
            (0 until arr.length()).map { arr.optString(it) }
        } ?: emptyList()

    override suspend fun modelNames(): List<String> =
        (invoke("modelNames") as? JSONArray)?.let { arr ->
            (0 until arr.length()).map { arr.optString(it) }
        } ?: emptyList()

    override suspend fun modelFieldNames(modelName: String): List<String> {
        val params = JSONObject().put("modelName", modelName)
        return (invoke("modelFieldNames", params) as? JSONArray)?.let { arr ->
            (0 until arr.length()).map { arr.optString(it) }
        } ?: emptyList()
    }

    override suspend fun canAddNotesWithDetail(notes: List<AnkiNote>): List<Boolean>? {
        val params = JSONObject().put(
            "notes",
            JSONArray().apply { notes.forEach { put(noteToJson(it)) } }
        )
        return try {
            val result = invoke("canAddNotesWithErrorDetail", params) as? JSONArray
                ?: return null
            (0 until result.length()).map { i ->
                val entry = result.optJSONObject(i)
                entry == null || entry.isNull("error")
            }
        } catch (e: AnkiException) {
            // Older AnkiConnect without the action -> caller falls back to canAddNotes.
            if (e.kind == AnkiException.Kind.ANKI_ERROR &&
                e.message?.contains("unsupported action", ignoreCase = true) == true
            ) {
                null
            } else {
                throw e
            }
        }
    }

    override suspend fun canAddNotes(notes: List<AnkiNote>): List<Boolean> {
        val params = JSONObject().put(
            "notes",
            JSONArray().apply { notes.forEach { put(noteToJson(it)) } }
        )
        val result = invoke("canAddNotes", params) as? JSONArray ?: return notes.map { true }
        return (0 until result.length()).map { result.optBoolean(it, true) }
    }

    override suspend fun addNote(note: AnkiNote): Long {
        val params = JSONObject().put("note", noteToJson(note))
        val result = invoke("addNote", params)
            ?: throw AnkiException.ankiError("addNote returned null (likely duplicate)")
        return when (result) {
            is Number -> result.toLong()
            else -> result.toString().toLongOrNull()
                ?: throw AnkiException.ankiError("Bad note id: $result")
        }
    }

    override suspend fun findNotes(query: String): List<Long> {
        val params = JSONObject().put("query", query)
        val result = invoke("findNotes", params) as? JSONArray ?: return emptyList()
        return (0 until result.length()).mapNotNull { result.optLong(it).takeIf { id -> id > 0 } }
    }

    override suspend fun findDuplicates(
        note: AnkiNote,
        scope: DuplicateScope
    ): List<Long> {
        val query = AnkiDuplicateChecker.duplicateQueryFor(note, scope)
            ?: return emptyList()
        // Loud, like AnkiDroidBackend: a failed query must not read as
        // "no duplicate" (PREVENT would let the add through).
        return findNotes(query)
    }

    /**
     * Batched findNotes via the `multi` action, with sequential fallback.
     *
     * `multi` wraps each action in its own `{result, error}` envelope (older
     * AnkiConnect returns the bare results), so an *action-level* error would
     * parse as null there and read as "no duplicates" — a PREVENT bypass on a
     * bad query. A failed action therefore falls back to its own sequential
     * `findNotes`, which fails loudly instead of quietly returning zero hits.
     */
    override suspend fun findNotesMulti(queries: List<String>): List<List<Long>> {
        if (queries.isEmpty()) return emptyList()
        val actions = JSONArray()
        queries.forEach { q ->
            actions.put(
                JSONObject()
                    .put("action", "findNotes")
                    .put("params", JSONObject().put("query", q))
            )
        }
        val result = invoke("multi", JSONObject().put("actions", actions)) as? JSONArray
            ?: return queries.map { findNotes(it) }
        return (0 until result.length()).map { i -> parseActionResult(result.opt(i), queries[i]) }
    }

    private suspend fun parseActionResult(action: Any?, query: String): List<Long> =
        when (action) {
            // Legacy shape: bare array of note ids.
            is JSONArray -> idsFrom(action) ?: emptyList()
            // Current shape: {result, error} per action.
            is JSONObject ->
                if (!action.isNull("error")) {
                    findNotes(query)
                } else {
                    idsFrom(action.opt("result")) ?: emptyList()
                }
            else -> findNotes(query)
        }

    private fun idsFrom(json: Any?): List<Long>? =
        (json as? JSONArray)?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optLong(it).takeIf { id -> id > 0 } }
        }

    override suspend fun notesInfo(noteIds: List<Long>): List<JSONObject> {
        if (noteIds.isEmpty()) return emptyList()
        val params = JSONObject().put("notes", JSONArray().apply { noteIds.forEach { put(it) } })
        val result = invoke("notesInfo", params) as? JSONArray ?: return emptyList()
        return (0 until result.length()).mapNotNull { result.optJSONObject(it) }
    }

    /**
     * `notesInfo` reports a note's card ids but not the deck; `cardsInfo`
     * resolves the first card's `deckName`.
     */
    override suspend fun noteDeckName(noteId: Long): String? {
        val cards = notesInfo(listOf(noteId)).firstOrNull()?.optJSONArray("cards")
            ?: return null
        if (cards.length() == 0) return null
        val info = invoke("cardsInfo", JSONObject().put("cards", cards)) as? JSONArray
            ?: return null
        return info.optJSONObject(0)?.optString("deckName")?.takeIf { it.isNotBlank() }
    }

    override suspend fun storeMediaFile(fileName: String, dataBase64: String): String {
        val params = JSONObject()
            .put("filename", fileName)
            .put("data", dataBase64)
        invoke("storeMediaFile", params)
        return fileName
    }

    /**
     * AnkiConnect `retrieveMediaFile` returns the file as a base64 string, or
     * `false` when it isn't in the collection.
     */
    override suspend fun retrieveMediaFile(fileName: String): ByteArray? {
        val result = invoke("retrieveMediaFile", JSONObject().put("filename", fileName))
        val base64 = result as? String ?: return null
        if (base64.isEmpty()) return null
        // MIME decoder tolerates the line breaks some AnkiConnect versions add.
        return runCatching { java.util.Base64.getMimeDecoder().decode(base64) }.getOrNull()
    }

    override suspend fun updateNoteFields(noteId: Long, fields: Map<String, String>) {
        // AnkiConnect ignores fields the note type doesn't have, which silently
        // drops writes (e.g. a screenshot field that isn't on the note). Check
        // first so the caller sees a real error instead.
        val modelName = notesInfo(listOf(noteId)).firstOrNull()?.optString("modelName")
        if (!modelName.isNullOrBlank()) {
            val known = modelFieldNames(modelName).toSet()
            fields.keys.firstOrNull { it !in known }?.let { unknown ->
                throw AnkiException.ankiError(
                    "Note type \"$modelName\" has no field \"$unknown\" (has: ${known.joinToString()})"
                )
            }
        }
        val note = JSONObject().put("id", noteId)
        val f = JSONObject()
        fields.forEach { (k, v) -> f.put(k, v) }
        note.put("fields", f)
        invoke("updateNoteFields", JSONObject().put("note", note))
    }

    override suspend fun deleteNotes(noteIds: List<Long>) {
        if (noteIds.isEmpty()) return
        invoke(
            "deleteNotes",
            JSONObject().put("notes", JSONArray().apply { noteIds.forEach { put(it) } })
        )
    }

    override suspend fun suspend(noteIds: List<Long>) {
        if (noteIds.isEmpty()) return
        invoke("suspend", JSONObject().put("cards", JSONArray().apply { noteIds.forEach { put(it) } }))
    }

    override suspend fun sync() {
        invoke("sync")
    }

    companion object {
        /**
         * Protocol version sent in every request. AnkiConnect chooses its reply
         * shape from *this* value (`web.py` `format_success_reply`): <= 4 returns
         * the bare result, 5+ wraps it in `{result, error}`. `invoke()` parses
         * the envelope, so this must be 6 (the add-on's `util.py` `apiVersion`)
         * or every call fails to parse. It also gates which actions exist
         * (`__init__.py`: `apiVersion <= version`), so a low value hides v6
         * actions such as `canAddNotesWithErrorDetail` and `multi`.
         */
        const val REMOTE_VERSION = 6
        private const val MAX_RESPONSE_BYTES = 16L * 1024 * 1024
        private const val MAX_MEDIA_RESPONSE_BYTES = 48L * 1024 * 1024

        /**
         * Maps a transport failure to a typed error. A cleartext block is the
         * platform refusing the request before it leaves the device (targetSdk
         * >= 28 blocks plain HTTP unless a network security config permits it),
         * so it must not be reported as a network reachability failure.
         */
        internal fun classifyTransportError(url: String, e: Exception): AnkiException {
            val cleartext = e is UnknownServiceException ||
                e.message?.contains("cleartext", ignoreCase = true) == true
            return if (cleartext) {
                AnkiException.unreachable(
                    "Android blocked plain HTTP to $url. AnkiConnect only serves " +
                        "http://, so cleartext must be permitted for local addresses.",
                    e
                )
            } else {
                AnkiException.unreachable("Cannot reach AnkiConnect at $url: ${e.message}", e)
            }
        }
    }
}
