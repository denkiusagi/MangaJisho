package app.mangajisho.anki

import java.io.File
import java.io.FileOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** Where a card shown in the Anki tab came from. */
enum class AnkiCardSource { APP, IMPORTED }

/**
 * One Anki note held in the browser's current page. Field values come from Anki
 * and are intentionally not persisted in the local metadata cache.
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
    /** Absolute path to a locally cached image matching the card's current fields. */
    val screenshotPath: String? = null,
    /** Epoch millis the entry was added to this history. */
    val dateAdded: Long = 0L,
    val source: AnkiCardSource = AnkiCardSource.APP
)

/** Card a dictionary entry matched as a duplicate, ready to render. */
data class DuplicateCard(
    val record: AnkiCardRecord,
    val media: Map<String, String> = emptyMap()
)

/**
 * Small, per-note metadata and image cache for the Anki browser.
 *
 * Anki is the source of truth for note fields, so persisting every rendered
 * field duplicated potentially large HTML and caused every edit to rewrite and
 * fsync an ever-growing JSON history. Only small metadata needed to decorate
 * browser results (deck, model, format, source and local date) is retained,
 * one atomic file per note. Reads are O(1), writes touch one bounded file, and
 * the cache is capped at [MAX_METADATA_RECORDS]. Legacy `created_cards.json`
 * files are migrated once (within a size cap); their field HTML is discarded.
 *
 * Image bytes remain in [mediaDir] with an LRU-style size cap. A missing local
 * image is a cache miss: the Anki browser fetches the card's current media when
 * possible. Metadata is disposable, so a corrupt primary recovers from that
 * note's `.bak` file and a lost cache never changes the Anki collection.
 */
class AnkiCardStore(
    private val cardsFile: File,
    private val mediaDir: File,
    private val maxMediaBytes: Long = MAX_MEDIA_BYTES,
    private val maxMetadataRecords: Int = MAX_METADATA_RECORDS
) {
    private val metadataDir = File(cardsFile.parentFile ?: File("."), METADATA_DIRECTORY)
    private val legacyBackupFile = File(cardsFile.parentFile, cardsFile.name + ".bak")
    private var metadataCount = 0

    /** Absolute path of the local media dir (used as a WebView base URL). */
    val mediaDirPath: String get() = mediaDir.absolutePath

    init {
        metadataDir.mkdirs()
        migrateLegacyHistory()
        metadataCount = metadataFiles().size
        evictMetadataPastCap()
    }

    /**
     * Stores the small metadata row and optional image bytes. The full record
     * is returned to the current browser page but is never serialized.
     */
    @Synchronized
    fun upsert(record: AnkiCardRecord, screenshot: ScreenshotUpload? = null): AnkiCardRecord {
        if (record.noteId <= 0) return record.copy(fields = emptyMap())
        val existing = get(record.noteId)
        val hadPrimary = metadataFile(record.noteId).exists()
        val dateAdded = existing?.dateAdded?.takeIf { it > 0 } ?: record.dateAdded
        var screenshotPath = matchingCachedImage(record.fields.values)
            ?: record.screenshotPath?.takeIf { File(it).isFile }
        if (screenshot != null) {
            val previousPath = record.screenshotPath
            screenshotPath = saveMedia(screenshot.fileName, screenshot.bytes)
            if (screenshotPath != null && previousPath != null &&
                previousPath != screenshotPath && isLocalMediaFile(previousPath)
            ) {
                File(previousPath).delete()
            }
            evictMediaPastCap()
        }
        val metadata = metadataOnly(record.copy(dateAdded = dateAdded))
        if (writeMetadata(metadata)) {
            if (!hadPrimary) metadataCount++
            evictMetadataPastCap()
        }
        return record.copy(dateAdded = dateAdded, screenshotPath = screenshotPath)
    }

    /** Returns the small local metadata row for [noteId], or null when unknown. */
    @Synchronized
    fun get(noteId: Long): AnkiCardRecord? {
        if (noteId <= 0) return null
        val primary = metadataFile(noteId)
        readMetadata(primary)?.let { return it }
        val hadPrimary = primary.exists()
        val backup = metadataBackup(noteId)
        val recovered = readMetadata(backup) ?: return null
        AnkiLog.w(TAG, "metadata for note $noteId restored from its backup")
        if (writeMetadataFile(primary, metadataJson(recovered), promotePrevious = false) && !hadPrimary) {
            metadataCount++
            evictMetadataPastCap()
        }
        return recovered
    }

    /** Removes only the local metadata; Anki remains the source of truth. */
    @Synchronized
    fun remove(noteId: Long) {
        if (noteId <= 0) return
        val hadPrimary = metadataFile(noteId).exists()
        metadataFile(noteId).delete()
        metadataBackup(noteId).delete()
        File(metadataDir, "$noteId.json.tmp").delete()
        if (hadPrimary) metadataCount = (metadataCount - 1).coerceAtLeast(0)
    }

    /** Caches arbitrary media bytes (e.g. fetched from Anki) under [fileName]. */
    @Synchronized
    fun cacheMedia(fileName: String, bytes: ByteArray): String? =
        saveMedia(fileName, bytes)?.also { evictMediaPastCap() }

    /**
     * Discards the bounded metadata and media cache, leaving Anki untouched.
     * Used by the browser's explicit hard-refresh action.
     */
    @Synchronized
    fun clearCache() {
        metadataDir.listFiles()?.forEach { it.delete() }
        metadataCount = 0
        mediaDir.listFiles()?.forEach { it.delete() }
        cardsFile.delete()
        legacyBackupFile.delete()
    }

    private fun metadataOnly(record: AnkiCardRecord): AnkiCardRecord = record.copy(
        expression = "",
        reading = "",
        sentence = "",
        fields = emptyMap(),
        screenshotPath = null,
        deck = record.deck.bounded(MAX_METADATA_TEXT_CHARS),
        model = record.model.bounded(MAX_METADATA_TEXT_CHARS),
        formatName = record.formatName.bounded(MAX_FORMAT_NAME_CHARS)
    )

    private fun writeMetadata(record: AnkiCardRecord): Boolean {
        if (record.noteId <= 0) return false
        return writeMetadataFile(metadataFile(record.noteId), metadataJson(record), promotePrevious = true)
    }

    private fun writeMetadataFile(file: File, json: String, promotePrevious: Boolean): Boolean = try {
        metadataDir.mkdirs()
        if (json.toByteArray(Charsets.UTF_8).size > MAX_METADATA_FILE_BYTES) {
            throw IllegalArgumentException("Anki metadata row exceeded its size limit")
        }
        val backup = File(file.parentFile, file.name + ".bak")
        if (promotePrevious && readMetadata(file) != null) {
            val previous = file.readText()
            writeAtomic(backup, previous)
        }
        writeAtomic(file, json)
        true
    } catch (e: Exception) {
        AnkiLog.w(TAG, "metadata write failed for ${file.name}", e)
        false
    }

    /** Atomic durable write of a single bounded metadata record. */
    private fun writeAtomic(file: File, text: String) {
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
    }

    private fun readMetadata(file: File): AnkiCardRecord? {
        if (!file.isFile || file.length() > MAX_METADATA_FILE_BYTES) return null
        return runCatching {
            val json = JSONObject(file.readText())
            val id = json.optLong("noteId").takeIf { it > 0 } ?: return null
            AnkiCardRecord(
                noteId = id,
                expression = "",
                deck = json.optString("deck").bounded(MAX_METADATA_TEXT_CHARS),
                model = json.optString("model").bounded(MAX_METADATA_TEXT_CHARS),
                formatName = json.optString("formatName").bounded(MAX_FORMAT_NAME_CHARS),
                dateAdded = json.optLong("dateAdded"),
                source = runCatching {
                    AnkiCardSource.valueOf(json.optString("source", AnkiCardSource.APP.name))
                }.getOrDefault(AnkiCardSource.APP)
            )
        }.getOrNull()
    }

    private fun metadataJson(record: AnkiCardRecord): String = JSONObject()
        .put("noteId", record.noteId)
        .put("deck", record.deck)
        .put("model", record.model)
        .put("formatName", record.formatName)
        .put("dateAdded", record.dateAdded)
        .put("source", record.source.name)
        .toString()

    /** One-time migration from the former whole-history JSON cache. */
    private fun migrateLegacyHistory() {
        val candidates = listOf(cardsFile, legacyBackupFile)
        var source: List<AnkiCardRecord>? = null
        for (candidate in candidates) {
            if (!candidate.isFile) continue
            if (candidate.length() > MAX_LEGACY_FILE_BYTES) {
                AnkiLog.w(TAG, "legacy card cache exceeded the migration cap; discarding cache")
                continue
            }
            source = readLegacyRecords(candidate)
            if (source != null) break
        }
        val records = source ?: run {
            if (cardsFile.isFile || legacyBackupFile.isFile) {
                AnkiLog.w(TAG, "legacy card cache was unreadable; Anki will repopulate it")
                cardsFile.delete()
                legacyBackupFile.delete()
            }
            return
        }

        var migrated = true
        records.takeLast(maxMetadataRecords.coerceAtLeast(0)).forEach { record ->
            val oldMetadata = get(record.noteId)
            val bounded = metadataOnly(
                record.copy(dateAdded = oldMetadata?.dateAdded?.takeIf { it > 0 } ?: record.dateAdded)
            )
            if (!writeMetadata(bounded)) migrated = false
        }
        if (migrated) {
            cardsFile.delete()
            legacyBackupFile.delete()
            AnkiLog.d(
                TAG,
                "migrated ${minOf(records.size, maxMetadataRecords.coerceAtLeast(0))} bounded Anki metadata rows"
            )
        }
    }

    private fun readLegacyRecords(file: File): List<AnkiCardRecord>? = runCatching {
        val array = JSONArray(file.readText())
        buildList {
            for (index in 0 until array.length()) {
                parseLegacyRecord(array.optJSONObject(index))?.let(::add)
            }
        }
    }.getOrNull()

    private fun parseLegacyRecord(json: JSONObject?): AnkiCardRecord? {
        if (json == null) return null
        val noteId = json.optLong("noteId").takeIf { it > 0 } ?: return null
        val fields = LinkedHashMap<String, String>()
        json.optJSONArray("fields")?.let { array ->
            for (index in 0 until array.length()) {
                val field = array.optJSONObject(index) ?: continue
                fields[field.optString("name")] = field.optString("value")
            }
        }
        return AnkiCardRecord(
            noteId = noteId,
            expression = json.optString("expression"),
            deck = json.optString("deck"),
            model = json.optString("model"),
            formatName = json.optString("formatName"),
            fields = fields,
            dateAdded = if (json.has("dateAdded")) json.optLong("dateAdded") else json.optLong("createdAt"),
            source = runCatching {
                AnkiCardSource.valueOf(json.optString("source", AnkiCardSource.APP.name))
            }.getOrDefault(AnkiCardSource.APP)
        )
    }

    private fun metadataFile(noteId: Long) = File(metadataDir, "$noteId.json")
    private fun metadataBackup(noteId: Long) = File(metadataDir, "$noteId.json.bak")

    private fun metadataFiles(): List<File> =
        metadataDir.listFiles()?.filter { it.isFile && METADATA_FILE_REGEX.matches(it.name) }.orEmpty()

    private fun evictMetadataPastCap() {
        val cap = maxMetadataRecords.coerceAtLeast(0)
        if (metadataCount <= cap) return
        val files = metadataFiles()
        val excess = metadataCount - cap
        var removed = 0
        files.sortedWith(compareBy<File>({ it.lastModified() }, { it.name.toLongOrNull() ?: Long.MIN_VALUE }))
            .take(excess)
            .forEach { file ->
                if (file.delete()) removed++
                File(file.parentFile, file.name + ".bak").delete()
            }
        metadataCount = (metadataCount - removed).coerceAtLeast(0)
    }

    private fun matchingCachedImage(values: Collection<String>): String? {
        for (name in imageFileNames(values)) {
            val file = File(mediaDir, name)
            if (file.isFile) return file.absolutePath
        }
        return null
    }

    private fun isLocalMediaFile(path: String): Boolean = runCatching {
        File(path).canonicalFile.parentFile == mediaDir.canonicalFile
    }.getOrDefault(false)

    /** Evicts oldest media files until the image cache fits the configured cap. */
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

    private fun saveMedia(fileName: String, bytes: ByteArray): String? = runCatching {
        val safe = File(fileName).name
        require(safe.isNotBlank() && safe != "." && safe != ".." && !safe.contains("..")) {
            "Unsafe Anki media filename"
        }
        require(safe.length <= MAX_MEDIA_NAME_CHARS) { "Anki media filename is too long" }
        mediaDir.mkdirs()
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

    private fun String.bounded(maxChars: Int): String {
        if (length <= maxChars) return this
        var end = maxChars
        if (end > 0 && this[end - 1].isHighSurrogate()) end--
        return substring(0, end)
    }

    companion object {
        private const val TAG = "AnkiStore"
        private const val METADATA_DIRECTORY = "card_metadata"
        private const val MAX_METADATA_TEXT_CHARS = 512
        private const val MAX_FORMAT_NAME_CHARS = 256
        private const val MAX_MEDIA_NAME_CHARS = 255
        private const val MAX_METADATA_FILE_BYTES = 8 * 1024L
        private const val MAX_LEGACY_FILE_BYTES = 8 * 1024 * 1024L
        const val MAX_METADATA_RECORDS = 1_000

        /** Cap for the local media cache (the add screenshots + fetched media). */
        const val MAX_MEDIA_BYTES = 50L * 1024 * 1024

        private val METADATA_FILE_REGEX = Regex("[1-9][0-9]*\\.json")
        private val RP_TAG = Regex("<rp>[^<]*</rp>", RegexOption.IGNORE_CASE)
        private val RT_TAG = Regex("<rt>[^<]*</rt>", RegexOption.IGNORE_CASE)
        private val ANY_TAG = Regex("<[^>]+>")

        /** Flattens a rendered field value (furigana/HTML) to plain text. */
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
