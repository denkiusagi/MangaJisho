package com.du.mangajisho.anki

import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * One Anki note the app created (or, later, imported), as shown in the Anki
 * tab. [fields] holds the exact rendered field values sent to Anki (Anki
 * field name -> value/HTML) in insertion order.
 *
 * [dateAdded] is when the entry entered this history (epoch millis) and is the
 * primary sort key ([AnkiCardStore.NEWEST_FIRST]); it is kept separate from
 * any future Anki-provided timestamp so a "delete old cards" action can use
 * the local age reliably.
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
    /** Epoch millis the entry was added to this history; primary sort key. */
    val dateAdded: Long = 0L,
    val source: AnkiCardSource = AnkiCardSource.APP
)

/**
 * Local, persisted history of cards created through the app. Kept as a JSON
 * file next to the Anki settings mirror (not a database — the list is small
 * and read wholesale); screenshot crops are copied into a sibling media dir so
 * the Anki tab can show thumbnails and the detail preview can resolve
 * `{screenshot}` `<img>` tags without asking Anki for media.
 *
 * Hardened the same way as [AnkiSettings]: a `.bak` copy of the previous good
 * primary is kept, every write is atomic (temp file + `fsync` + rename), and
 * [load] falls back to the backup (repairing the primary) when the primary is
 * missing or corrupt. It does not survive an uninstall — private app storage
 * is cleared then.
 */
class AnkiCardStore(
    private val cardsFile: File,
    private val mediaDir: File
) {
    private val backupFile = File(cardsFile.parentFile, cardsFile.name + ".bak")

    private val _cards = MutableStateFlow<List<AnkiCardRecord>>(emptyList())
    val cards: StateFlow<List<AnkiCardRecord>> = _cards.asStateFlow()

    /** Absolute path of the local media dir (used as WebView base URL). */
    val mediaDirPath: String get() = mediaDir.absolutePath

    init {
        _cards.value = sort(load())
    }

    /**
     * Inserts [record] or replaces the existing one with the same note id
     * (an overwrite keeps its original position and any media the new add did
     * not replace). [screenshot], when present, is copied into [mediaDir]
     * under its effective Anki filename so field `<img>` references resolve.
     * Returns the stored record.
     */
    @Synchronized
    fun upsert(record: AnkiCardRecord, screenshot: ScreenshotUpload? = null): AnkiCardRecord {
        val existing = _cards.value.firstOrNull { it.noteId == record.noteId }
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
        val list = _cards.value.toMutableList()
        val at = list.indexOfFirst { it.noteId == next.noteId }
        if (at >= 0) list[at] = next else list.add(next)
        persist(sort(list))
        return next
    }

    /** Returns the stored record for [noteId], or null when unknown. */
    @Synchronized
    fun get(noteId: Long): AnkiCardRecord? = _cards.value.firstOrNull { it.noteId == noteId }

    /**
     * Updates an existing card's fields in place (the Anki tab edit flow).
     * The list's top-line expression follows the `Expression` field when the
     * model has one. When [screenshot] is given the local media is replaced
     * (new copy stored, previous file deleted) and [AnkiCardRecord.screenshotPath]
     * points at the new file. Returns the updated record, or null when unknown.
     */
    @Synchronized
    fun updateFields(
        noteId: Long,
        fields: Map<String, String>,
        screenshot: ScreenshotUpload? = null
    ): AnkiCardRecord? {
        val list = _cards.value.toMutableList()
        val at = list.indexOfFirst { it.noteId == noteId }
        if (at < 0) return null
        val old = list[at]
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
        list[at] = next
        persist(sort(list))
        return next
    }

    @Synchronized
    fun remove(noteId: Long) {
        val list = _cards.value.filterNot { it.noteId == noteId }
        if (list.size == _cards.value.size) return
        persist(sort(list))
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
     * Replaces the in-memory list immediately, then writes the primary
     * atomically and promotes the previous good primary to `.bak`. Write
     * failures are logged (never silent) and leave the `.bak` intact.
     */
    private fun persist(list: List<AnkiCardRecord>) {
        _cards.value = list
        val json = serialize(list)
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

        /**
         * Newest first. The comparator only relies on [AnkiCardRecord.dateAdded]
         * (with note id as a stable tie-break), so records from a future import
         * (source = IMPORTED, dateAdded = Anki's modification time) sort into
         * the same list without special-casing.
         */
        val NEWEST_FIRST: Comparator<AnkiCardRecord> =
            compareByDescending<AnkiCardRecord> { it.dateAdded }
                .thenByDescending { it.noteId }

        fun sort(records: List<AnkiCardRecord>): List<AnkiCardRecord> =
            records.sortedWith(NEWEST_FIRST)

        /** Flattens a rendered field value (ruby/HTML) to plain text. */
        fun stripHtml(html: String): String = html
            .replace(Regex("<rp>[^<]*</rp>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<rt>[^<]*</rt>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()
    }
}
