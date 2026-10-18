package app.mangajisho.anki

import java.io.File
import java.io.FileOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Where a card shown in the Anki tab came from. Only [APP] exists today; the
 * enum and [AnkiCardRecord.source] leave room for importing cards that were
 * not created in this app (e.g. a future Anki browse/import feature) without
 * changing the stored shape.
 */
enum class AnkiCardSource { APP, IMPORTED }

/**
 * One Anki note the app created (or, later, imported). [fields] holds the exact
 * rendered field values sent to Anki (Anki field name -> value/HTML) in
 * insertion order.
 *
 * [dateAdded] is when the entry entered this history (epoch millis), kept
 * separate from any future Anki-provided timestamp so a "delete old cards"
 * action can use the local age reliably.
 */
data class AnkiCardRecord(
    val noteId: Long,
    val expression: String,
    val reading: String = "",
    val sentence: String = "",
    val deck: String = "",
    val model: String = "",
    val formatName: String = "",
    val fields: Map<String, String> = emptyMap(),
    /** Absolute path to a local copy of the screenshot, when there is one. */
    val screenshotPath: String? = null,
    /** Epoch millis the entry was added to this history. */
    val dateAdded: Long = 0L,
    val source: AnkiCardSource = AnkiCardSource.APP
)

/**
 * The card a dictionary entry matched as a duplicate, ready to render:
 * [record] is the note itself, [media] holds a `data:` URI for every image the
 * card's fields reference (keyed by the Anki media filename found in the
 * field's `<img src>`).
 *
 * The bytes are resolved here rather than by the page builder because getting
 * them can mean an Anki round-trip (AnkiConnect `retrieveMediaFile`) or reading
 * the local media cache (AnkiDroid), neither of which belongs in a pure HTML
 * renderer.
 */
data class DuplicateCard(
    val record: AnkiCardRecord,
    val media: Map<String, String> = emptyMap()
)

/**
 * Local, persisted screenshot/record cache for cards created through the app,
 * keyed by note id. The Anki tab lists from Anki itself ([AnkiCardBrowser]);
 * this store is what lets a card's local screenshot render without asking Anki
 * for media, and preserves each card's field HTML.
 *
 * Kept as a JSON file next to the Anki settings mirror (not a database — the
 * list is small and read wholesale); screenshot crops are copied into a
 * sibling media dir.
 *
 * Hardened the same way as [AnkiSettings]: a `.bak` copy of the previous good
 * primary is kept, every write is atomic (temp file + `fsync` + rename), and
 * [load] falls back to the backup (repairing the primary) when the primary is
 * missing or corrupt. It does not survive an uninstall — private app storage
 * is cleared then.
 */
class AnkiCardStore(
    private val cardsFile: File,
    private val mediaDir: File,
    /** Cap for the media cache; oldest-written files are evicted past it. */
    private val maxMediaBytes: Long = MAX_MEDIA_BYTES
) {
    private val backupFile = File(cardsFile.parentFile, cardsFile.name + ".bak")

    /** note id -> record. Guarded by the `@Synchronized` methods below. */
    private val records = LinkedHashMap<Long, AnkiCardRecord>()

    /** Absolute path of the local media dir (used as WebView base URL). */
    val mediaDirPath: String get() = mediaDir.absolutePath

    init {
        load().forEach { records[it.noteId] = it }
    }

    /**
     * Inserts [record] or replaces the existing one with the same note id
     * (an overwrite keeps its original [AnkiCardRecord.dateAdded] and any media
     * the new add did not replace). [screenshot], when present, is copied into
     * [mediaDir] under its effective Anki filename so field `<img>` references
     * resolve. Returns the stored record.
     */
    @Synchronized
    fun upsert(record: AnkiCardRecord, screenshot: ScreenshotUpload? = null): AnkiCardRecord {
        val existing = records[record.noteId]
        var next = if (existing != null) {
            record.copy(
                dateAdded = existing.dateAdded,
                screenshotPath = record.screenshotPath ?: existing.screenshotPath
            )
        } else {
            record
        }
        if (screenshot != null) {
            saveMedia(screenshot.fileName, screenshot.bytes)?.let { next = next.copy(screenshotPath = it) }
        }
        records[next.noteId] = next
        persist()
        return next
    }

    /** Returns the stored record for [noteId], or null when unknown. */
    @Synchronized
    fun get(noteId: Long): AnkiCardRecord? = records[noteId]

    /**
     * Updates an existing card's fields in place (the Anki tab edit flow).
     * The top-line expression follows the `Expression` field when the model has
     * one. When [screenshot] is given the local media is replaced (new copy
     * stored, previous file deleted) and [AnkiCardRecord.screenshotPath] points
     * at the new file. Returns the updated record, or null when unknown.
     */
    @Synchronized
    fun updateFields(
        noteId: Long,
        fields: Map<String, String>,
        screenshot: ScreenshotUpload? = null
    ): AnkiCardRecord? {
        val old = records[noteId] ?: return null
        val expression = fields.entries
            .firstOrNull { it.key.equals("expression", ignoreCase = true) }
            ?.value?.let { stripHtml(it) }
            ?.ifBlank { null }
            ?: old.expression
        var next = old.copy(fields = fields, expression = expression)
        if (screenshot != null) {
            val oldPath = old.screenshotPath
            saveMedia(screenshot.fileName, screenshot.bytes)?.let { path ->
                next = next.copy(screenshotPath = path)
                if (oldPath != null && oldPath != path) {
                    runCatching { File(oldPath).delete() }
                }
            }
        }
        records[noteId] = next
        persist()
        return next
    }

    @Synchronized
    fun remove(noteId: Long) {
        if (records.remove(noteId) == null) return
        persist()
    }

    /**
     * Reads the primary, falling back to the `.bak` copy when the primary is
     * missing or corrupt. A backup hit repairs the primary so the next launch
     * is clean. A blank file counts as corrupt (a valid empty store is `[]`),
     * never as "no cards".
     */
    private fun load(): List<AnkiCardRecord> {
        val primary = readValid(cardsFile)
        if (primary != null) return primary
        val backup = readValid(backupFile)
        if (backup != null) {
            AnkiLog.w(TAG, "card history primary unreadable; restored from backup")
            writeAtomic(cardsFile, serialize(backup))
            return backup
        }
        if (cardsFile.isFile) AnkiLog.w(TAG, "card history unreadable and no backup; starting empty")
        return emptyList()
    }

    private fun readValid(file: File): List<AnkiCardRecord>? {
        if (!file.isFile) return null
        return runCatching { parseText(file.readText()) }.getOrNull()
    }

    /** Null = corrupt/blank; an empty list is a valid empty history. */
    private fun parseText(text: String): List<AnkiCardRecord>? {
        if (text.isBlank()) return null
        val arr = JSONArray(text)
        return (0 until arr.length()).mapNotNull { parseRecord(arr.optJSONObject(it)) }
    }

    private fun serialize(list: List<AnkiCardRecord>): String {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        return arr.toString()
    }

    /**
     * Writes the primary atomically and promotes the previous good primary to
     * `.bak`. Write failures are logged (never silent) and leave the `.bak`
     * intact.
     */
    private fun persist() {
        val json = serialize(records.values.toList())
        val previous = if (cardsFile.isFile) {
            runCatching { cardsFile.readText() }.getOrNull()
        } else {
            null
        }
        if (!writeAtomic(cardsFile, json)) return
        if (previous != null && runCatching { parseText(previous) }.getOrNull() != null) {
            writeAtomic(backupFile, previous)
        }
    }

    /** Atomic durable write: temp file + `fsync` + rename. */
    private fun writeAtomic(file: File, text: String): Boolean = try {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
        true
    } catch (e: Exception) {
        AnkiLog.w(TAG, "write failed for ${file.name}", e)
        false
    }

    /** Caches arbitrary media bytes (e.g. fetched from Anki) under [fileName]. */
    fun cacheMedia(fileName: String, bytes: ByteArray): String? =
        saveMedia(fileName, bytes)?.also { evictMediaPastCap() }

    /**
     * Evicts the oldest files in [mediaDir] until the total is within
     * [maxMediaBytes]. The cache lived in app-private storage with no cap, so
     * a long history grew forever (each screenshot tens to hundreds of KB plus
     * audio copies) with nothing the system ever reclaimed. Deleting a file a
     * record still references is harmless the same way a lost cache is — the
     * affected row shows the add-image placeholder and is re-fetched on
     * demand — but it is a real degradation, so only evict when actually over.
     */
    private fun evictMediaPastCap() {
        if (maxMediaBytes <= 0) return
        runCatching {
            val files = mediaDir.listFiles()?.filter { it.isFile } ?: return
            var total = files.sumOf { it.length() }
            for (file in files.sortedBy { it.lastModified() }) {
                if (total <= maxMediaBytes) break
                total -= file.length()
                file.delete()
            }
        }
    }

    /**
     * Discards every locally-stored record and cached media file, leaving the
     * store empty. Used by the Anki tab's hard refresh so the next load reads
     * everything fresh from Anki instead of serving anything stale.
     */
    @Synchronized
    fun clearCache() {
        records.clear()
        runCatching {
            mediaDir.listFiles()?.forEach { it.delete() }
        }
        persist()
    }

    private fun saveMedia(fileName: String, bytes: ByteArray): String? = runCatching {
        mediaDir.mkdirs()
        val safe = File(fileName).name.ifBlank {
            "mangajisho_${System.currentTimeMillis()}.bin"
        }
        val target = File(mediaDir, safe)
        val tmp = File(mediaDir, "$safe.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        target.absolutePath
    }.getOrElse { e ->
        AnkiLog.w(TAG, "media write failed for $fileName", e)
        null
    }

    private fun toJson(r: AnkiCardRecord): JSONObject {
        val o = JSONObject()
        o.put("noteId", r.noteId)
        o.put("expression", r.expression)
        o.put("reading", r.reading)
        o.put("sentence", r.sentence)
        o.put("deck", r.deck)
        o.put("model", r.model)
        o.put("formatName", r.formatName)
        o.put("screenshotPath", r.screenshotPath ?: JSONObject.NULL)
        o.put("dateAdded", r.dateAdded)
        o.put("source", r.source.name)
        val fields = JSONArray()
        r.fields.forEach { (name, value) ->
            fields.put(JSONObject().put("name", name).put("value", value))
        }
        o.put("fields", fields)
        return o
    }

    private fun parseRecord(o: JSONObject?): AnkiCardRecord? {
        if (o == null) return null
        val fields = LinkedHashMap<String, String>()
        o.optJSONArray("fields")?.let { arr ->
            for (i in 0 until arr.length()) {
                val fo = arr.optJSONObject(i) ?: continue
                fields[fo.optString("name")] = fo.optString("value")
            }
        }
        return AnkiCardRecord(
            noteId = o.optLong("noteId"),
            expression = o.optString("expression"),
            reading = o.optString("reading"),
            sentence = o.optString("sentence"),
            deck = o.optString("deck"),
            model = o.optString("model"),
            formatName = o.optString("formatName"),
            fields = fields,
            screenshotPath = if (o.isNull("screenshotPath")) null else o.optString("screenshotPath").ifBlank { null },
            // Legacy payloads (pre-`dateAdded`) stored the same value as `createdAt`.
            dateAdded = if (o.has("dateAdded")) o.optLong("dateAdded") else o.optLong("createdAt"),
            source = runCatching {
                AnkiCardSource.valueOf(o.optString("source", AnkiCardSource.APP.name))
            }.getOrDefault(AnkiCardSource.APP)
        )
    }

    companion object {
        private const val TAG = "AnkiStore"

        /** Cap for the local media cache (the add screenshots + fetched media). */
        const val MAX_MEDIA_BYTES = 50L * 1024 * 1024

        private val RP_TAG = Regex("<rp>[^<]*</rp>", RegexOption.IGNORE_CASE)
        private val RT_TAG = Regex("<rt>[^<]*</rt>", RegexOption.IGNORE_CASE)
        private val ANY_TAG = Regex("<[^>]+>")

        /** Flattens a rendered field value (ruby/HTML) to plain text. */
        fun stripHtml(html: String): String = html
            .replace(RP_TAG, "")
            .replace(RT_TAG, "")
            .replace(ANY_TAG, "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()
    }
}
