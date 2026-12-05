package app.mangajisho.anki.backend

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import app.mangajisho.anki.AnkiLog
import app.mangajisho.anki.AnkiNote
import app.mangajisho.anki.AnkiNoteBuilder
import app.mangajisho.anki.DuplicateScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * AnkiDroid native backend over the flashcard ContentProvider — a direct port
 * of the provider interactions in AnkiDroid's `AddContentApi`
 * (`api/src/main/java/com/ichi2/anki/api/AddContentApi.kt`, MIT-style file
 * header permitting reuse) and `FlashCardsContract`, without the JitPack
 * `AddContentApi` library dependency.
 *
 * Contract facts (verified against AnkiDroid `main`):
 * - authority `com.ichi2.anki.flashcards`, permission
 *   `com.ichi2.anki.permission.READ_WRITE_DATABASE` (runtime-granted on M+,
 *   plus the user must enable Settings → Advanced → AnkiDroid API);
 * - decks at `decks` (`deck_id`/`deck_name`; insert `deck_name` to create);
 * - models at `models` (`_id`/`name`/`field_names` 0x1f-separated);
 * - notes at `notes` (`mid`/`flds` 0x1f-joined/`tags` space-joined; insert
 *   then move each `notes/<id>/cards/<ord>` to the deck via `deck_id`);
 * - `notes` accepts Anki browser-syntax searches as the `selection` arg.
 *
 * Media upload goes through the provider's `media` path (a port of
 * `AddContentApi.addMediaFromUri`, minus the JitPack dependency): the bytes
 * are staged in our cache, shared via FileProvider with a read grant to
 * AnkiDroid, and the provider copies them into `collection.media`, so
 * `[sound:<file>]` references resolve.
 *
 * Not supported by the provider (capability-gated off): suspend, browse.
 */
class AnkiDroidBackend(
    private val provider: DroidProvider,
    /**
     * Permission-free fallback media reader (a persisted SAF `collection.media`
     * grant). Tried after direct file access, which needs "All files access".
     */
    private val mediaReader: ((String) -> ByteArray?)? = null
) : AnkiBackend {

    override val capabilities = AnkiCapabilities(
        canCheckDuplicates = true,
        canAddNotes = true,
        canUpdateNotes = true,
        canSuspend = false,
        canSync = true,
        canStoreMedia = true,
        canListDecksModels = true,
        canDeleteNotes = true,
        canRetrieveMedia = true
    )

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: SecurityException) {
            throw AnkiException.unreachable(
                "AnkiDroid denied access — grant it in Settings → Anki, " +
                    "and enable Settings → Advanced → AnkiDroid API inside AnkiDroid",
                e
            )
        } catch (e: AnkiException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw AnkiException.unreachable("AnkiDroid error: ${e.message ?: e}", e)
        }
    }

    private fun requireUsable(): Int {
        val spec = provider.specVersion()
        if (spec < 0) throw AnkiException.unreachable("AnkiDroid is not installed")
        if (!provider.hasPermission()) {
            throw AnkiException.unreachable(
                "AnkiDroid is installed but MangaJisho lacks access — " +
                    "grant it in Settings → Anki"
            )
        }
        return spec
    }

    override suspend fun version(): Int = io { requireUsable() }

    override suspend fun deckNames(): List<String> = io {
        requireUsable()
        provider.deckNames().map { it.second }.sorted()
    }

    override suspend fun modelNames(): List<String> = io {
        requireUsable()
        provider.modelNames().map { it.second }.sorted()
    }

    override suspend fun modelFieldNames(modelName: String): List<String> = io {
        requireUsable()
        provider.modelFieldNames(findModelId(modelName))
    }

    override suspend fun canAddNotesWithDetail(notes: List<AnkiNote>): List<Boolean>? = null

    override suspend fun canAddNotes(notes: List<AnkiNote>): List<Boolean> =
        notes.map { true }

    override suspend fun addNote(note: AnkiNote): Long = io {
        requireUsable()
        val model = findModel(note.modelName)
        val deckId = findDeckId(note.deckName)
        val ordered = mapFieldsToModelOrder(note.fields, model.fieldNames)
        val noteId = provider.insertNote(model.id, joinFields(ordered), note.tags.joinToString(" "))
        val moved = try {
            provider.moveNoteCardsToDeck(noteId, deckId)
        } catch (e: Exception) {
            rollbackFailedInsert(noteId, e)
        }
        if (!moved) {
            rollbackFailedInsert(
                noteId,
                AnkiException.ankiError("AnkiDroid created no cards to move into \"${note.deckName}\"")
            )
        }
        noteId
    }

    override suspend fun findNotes(query: String): List<Long> = io {
        requireUsable()
        // Raw Anki browser-syntax passthrough (documented; callers needing
        // first-field semantics use findDuplicates).
        provider.findNoteIdsByBrowserQuery(query)
    }

    override suspend fun findDuplicates(note: AnkiNote, scope: DuplicateScope): List<Long> = io {
        requireUsable()
        val first = note.fields.entries.firstOrNull() ?: return@io emptyList()
        if (first.value.isBlank()) return@io emptyList()
        // Scope resolution is shared with the AnkiConnect path: DECK keeps the
        // full `Parent::Child` name (Anki's `deck:` search already covers
        // subdecks), DECK_ROOT collapses to the root deck, COLLECTION drops the
        // deck term. Deriving the root for *every* non-collection scope made
        // DECK behave as DECK_ROOT, so a `test::test2` format matched notes in
        // `test` and overwrote the wrong deck's note.
        val (effectiveScope, queryDeck) =
            AnkiNoteBuilder.resolveDuplicateScope(scope, note.deckName)
        val deck = if (effectiveScope == DuplicateScope.COLLECTION) {
            null
        } else {
            queryDeck.takeIf { it.isNotBlank() }
        }
        val query = buildDroidDuplicateQuery(first.key, first.value, note.modelName, deck)
        try {
            provider.findNoteIdsByBrowserQuery(query).also {
                AnkiLog.d(TAG, "findDuplicates scope=$scope query=[$query] -> ${it.size} hits")
            }
        } catch (e: Exception) {
            AnkiLog.w(TAG, "findDuplicates scope=$scope query=[$query] failed", e)
            throw e
        }
    }

    override suspend fun notesInfo(noteIds: List<Long>): List<JSONObject> = io {
        requireUsable()
        noteIds.mapNotNull { id -> noteInfo(id) }
    }

    override suspend fun noteDeckName(noteId: Long): String? = io {
        requireUsable()
        provider.noteDeckName(noteId)
    }

    private fun noteInfo(noteId: Long): JSONObject? {
        val record = provider.getNote(noteId) ?: return null
        val fieldNames = runCatching { provider.modelFieldNames(record.modelId) }.getOrNull()
        val fields = JSONObject()
        record.fields.forEachIndexed { index, value ->
            val name = fieldNames?.getOrNull(index) ?: "Field ${index + 1}"
            fields.put(name, JSONObject().put("value", value).put("order", index))
        }
        return JSONObject()
            .put("noteId", record.id)
            .put("modelId", record.modelId)
            .put("fields", fields)
            .put("tags", record.tags.joinToString(" "))
    }

    override suspend fun storeMediaFile(fileName: String, dataBase64: String): String = io {
        requireUsable()
        val bytes = try {
            droidBase64Decode(dataBase64)
        } catch (_: Exception) {
            throw AnkiException.ankiError("Invalid media data for $fileName")
        }
        if (bytes.isEmpty()) throw AnkiException.ankiError("Empty media data for $fileName")
        // The provider builds `<preferred>_<random>.<ext-from-mime>` itself,
        // so the preferred name must NOT carry an extension (it would be
        // kept verbatim mid-filename: `name.mp3_<rand>.mp3`).
        val preferred = fileName.substringBeforeLast('.', fileName)
        val extension = fileName.substringAfterLast('.', "").ifBlank { "mp3" }
        provider.insertMedia(bytes, preferred, extension)
    }

    /**
     * Reads a media file from AnkiDroid's `collection.media`. AnkiDroid's
     * provider is insert-only for media, so images on cards that weren't created
     * on this device can only be read via direct file access — which needs
     * "All files access" (MANAGE_EXTERNAL_STORAGE) — or the persisted SAF folder
     * grant ([mediaReader]). Direct access is tried first (cheaper); the SAF
     * fallback works without any special permission. Returns null when neither
     * is available or the file is absent.
     */
    override suspend fun retrieveMediaFile(fileName: String): ByteArray? = io {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') ||
            fileName.contains("..")
        ) {
            return@io null
        }
        val direct = runCatching {
            for (dir in mediaDirCandidates()) {
                val file = File(dir, fileName)
                if (file.isFile) {
                    val bytes = runCatching { file.readBytes() }.getOrNull()
                    if (bytes != null) return@runCatching bytes
                }
            }
            null
        }.getOrNull()
        direct ?: mediaReader?.invoke(fileName)
    }

    /**
     * Every plausible AnkiDroid `collection.media` location: the default
     * top-level `AnkiDroid` folder, the app-specific external dir, and each
     * profile subfolder (AnkiDroid stores per-profile collections there).
     */
    private fun mediaDirCandidates(): List<File> {
        val roots = buildList {
            Environment.getExternalStorageDirectory()?.let { add(it) }
            // Belt-and-suspenders fallback when the API returns null.
            add(File("/sdcard"))
        }
        val bases = mutableListOf<File>()
        roots.forEach { root ->
            bases += File(root, "AnkiDroid")
            bases += File(root, "Android/data/com.ichi2.anki/files")
            bases += File(root, "Android/data/com.ichi2.anki/files/AnkiDroid")
        }
        val dirs = mutableListOf<File>()
        bases.forEach { base ->
            dirs += File(base, "collection.media")
            runCatching {
                base.listFiles()?.forEach { child ->
                    if (child.isDirectory) dirs += File(child, "collection.media")
                }
            }
        }
        return dirs.distinct()
    }

    override suspend fun updateNoteFields(noteId: Long, fields: Map<String, String>) = io {
        requireUsable()
        val record = provider.getNote(noteId)
            ?: throw AnkiException.ankiError("Note $noteId not found in AnkiDroid")
        val fieldNames = provider.modelFieldNames(record.modelId)
        val merged = record.fields.toMutableList()
        while (merged.size < fieldNames.size) merged.add("")
        fields.forEach { (name, value) ->
            val index = fieldNames.indexOf(name)
            // Never silently drop a write: a name the note type doesn't have is
            // a bug in the caller (e.g. a screenshot field that isn't on the note).
            if (index < 0) {
                throw AnkiException.ankiError(
                    "Note type \"${record.modelId}\" has no field \"$name\" (has: ${fieldNames.joinToString()})"
                )
            }
            merged[index] = value
        }
        if (!provider.updateNoteFlds(noteId, joinFields(merged.take(fieldNames.size)))) {
            throw AnkiException.ankiError("Note $noteId could not be updated")
        }
    }

    override suspend fun deleteNotes(noteIds: List<Long>) = io {
        requireUsable()
        noteIds.distinct().forEach { noteId ->
            if (!provider.deleteNote(noteId)) {
                throw AnkiException.ankiError("AnkiDroid did not confirm deletion of note $noteId")
            }
        }
    }

    override suspend fun suspend(noteIds: List<Long>) {
        throw AnkiException.unsupported("Suspend is not supported on the AnkiDroid backend")
    }

    override suspend fun sync() = io {
        requireUsable()
        val pkg = provider.providerPackage()
            ?: throw AnkiException.unreachable("AnkiDroid is not installed")
        provider.sendSync(pkg)
    }

    private fun findModel(modelName: String): DroidModel {
        if (modelName.isBlank()) throw AnkiException.ankiError("Card format has no model set")
        return provider.modelNames()
            .firstOrNull { it.second == modelName }
            ?.let { (id, _) -> DroidModel(id, modelName, provider.modelFieldNames(id)) }
            ?: throw AnkiException.ankiError(
                "Model \"$modelName\" not found in AnkiDroid — create it there first"
            )
    }

    private fun findModelId(modelName: String): Long = findModel(modelName).id

    private fun findDeckId(deckName: String): Long {
        if (deckName.isBlank()) throw AnkiException.ankiError("Card format has no deck set")
        return provider.deckNames().firstOrNull { it.second == deckName }?.first
            ?: throw AnkiException.ankiError(
                "Deck \"$deckName\" not found in AnkiDroid — create it there first"
            )
    }

    private fun rollbackFailedInsert(noteId: Long, cause: Exception): Nothing {
        val removed = runCatching { provider.deleteNote(noteId) }.getOrDefault(false)
        if (removed) throw cause
        throw AnkiException(
            "AnkiDroid created note $noteId but could not move its cards; " +
                "automatic cleanup also failed. Check the note in AnkiDroid.",
            AnkiException.Kind.ANKI_ERROR,
            cause
        )
    }

    companion object {
        const val ANKIDROID_PACKAGE = "com.ichi2.anki"
        const val READ_WRITE_PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
        private const val TAG = "AnkiDroid"

        fun isAnkiDroidInstalled(context: Context): Boolean = try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(ANKIDROID_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

        fun hasReadWritePermission(context: Context): Boolean =
            context.checkSelfPermission(READ_WRITE_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED

        /**
         * Runtime permission for direct shared-storage reads on API ≤ 32.
         * (API 33+ granular media permissions don't grant direct-path reads.)
         */
        const val READ_MEDIA_PERMISSION = "android.permission.READ_EXTERNAL_STORAGE"

        /**
         * Whether the app can read AnkiDroid's `collection.media` at all: via
         * direct file access ("All files access" on API 30+, otherwise the
         * legacy read permission) or the permission-free SAF folder grant.
         */
        fun canReadExternalMedia(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                Environment.isExternalStorageManager()
            ) {
                return true
            }
            if (context.checkSelfPermission(READ_MEDIA_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                return true
            }
            return AnkiDroidMediaAccess.isGranted(context)
        }

        /**
         * Opens the system "All files access" screen for this app (Android 11+),
         * where the user grants the permission [canReadExternalMedia] checks.
         */
        fun openMediaAccessSettings(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
            val appIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                .setData(Uri.fromParts("package", context.packageName, null))
            val opened = runCatching { context.startActivity(appIntent) }.isSuccess
            if (!opened) {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        }
    }
}

private data class DroidModel(val id: Long, val name: String, val fieldNames: List<String>)

/** One note as read from the provider. */
data class DroidNote(
    val id: Long,
    val modelId: Long,
    val fields: List<String>,
    val tags: List<String>
)

/**
 * Thin provider surface behind [AnkiDroidBackend]. The production
 * implementation talks to AnkiDroid's ContentProvider; tests substitute a
 * fake — so all mapping logic above stays JVM-testable with no Android APIs.
 */
interface DroidProvider {
    /** Package hosting the flashcard provider, or null when not installed. */
    fun providerPackage(): String?

    /** Provider spec version, or -1 when the provider is missing. */
    fun specVersion(): Int

    fun hasPermission(): Boolean

    /** All decks as (id, name). */
    fun deckNames(): List<Pair<Long, String>>

    /** All models as (id, name). */
    fun modelNames(): List<Pair<Long, String>>

    fun modelFieldNames(modelId: Long): List<String>

    /** Inserts a note; returns the new note id. Cards land in the default deck. */
    fun insertNote(modelId: Long, fldsJoined: String, tagsSpaceSeparated: String): Long

    /** Moves every generated card and returns false if the note has no cards. */
    fun moveNoteCardsToDeck(noteId: Long, deckId: Long): Boolean

    fun getNote(noteId: Long): DroidNote?

    /**
     * Deck name of [noteId]'s first card, or null when it can't be resolved.
     * Default null so simple test providers need not implement it.
     */
    fun noteDeckName(noteId: Long): String? = null

    fun updateNoteFlds(noteId: Long, fldsJoined: String): Boolean

    /**
     * Deletes a note. Returns true when the provider removed it. Backends that
     * cannot delete throw [AnkiException.unsupported] by default.
     */
    fun deleteNote(noteId: Long): Boolean = false

    /** Anki browser-syntax search over notes; returns matching note ids. */
    fun findNoteIdsByBrowserQuery(query: String): List<Long>

    /**
     * Copies [bytes] into AnkiDroid's `collection.media` under [preferredName];
     * returns the effective collection filename (the provider may rename).
     * [preferredName] carries no extension (the provider derives it from the
     * MIME type and appends its own suffix — passing one would double it);
     * [extension] names the staged file so MIME detection works.
     */
    fun insertMedia(bytes: ByteArray, preferredName: String, extension: String): String

    fun sendSync(ankiDroidPackage: String)
}

/** Production [DroidProvider] over AnkiDroid's flashcard ContentProvider. */
class ContentResolverDroidProvider(
    private val context: Context
) : DroidProvider {

    private val resolver get() = context.contentResolver

    override fun providerPackage(): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveContentProvider(
                    DroidContract.AUTHORITY,
                    PackageManager.ComponentInfoFlags.of(0L)
                )?.packageName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveContentProvider(DroidContract.AUTHORITY, 0)?.packageName
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun specVersion(): Int {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveContentProvider(
                    DroidContract.AUTHORITY,
                    PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveContentProvider(
                    DroidContract.AUTHORITY,
                    PackageManager.GET_META_DATA
                )
            } ?: return -1
            info.metaData?.getInt(DroidContract.SPEC_META_DATA_KEY, 1) ?: 1
        } catch (_: Exception) {
            -1
        }
    }

    override fun hasPermission(): Boolean =
        AnkiDroidBackend.hasReadWritePermission(context)

    override fun deckNames(): List<Pair<Long, String>> {
        val out = mutableListOf<Pair<Long, String>>()
        resolver.query(
            DroidContract.DECKS_URI,
            arrayOf(DroidContract.DeckColumns.ID, DroidContract.DeckColumns.NAME),
            null, null, null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DroidContract.DeckColumns.ID)
            val nameCol = cursor.getColumnIndexOrThrow(DroidContract.DeckColumns.NAME)
            while (cursor.moveToNext()) {
                out.add(cursor.getLong(idCol) to cursor.getString(nameCol))
            }
        }
        return out
    }

    override fun modelNames(): List<Pair<Long, String>> {
        val out = mutableListOf<Pair<Long, String>>()
        resolver.query(
            DroidContract.MODELS_URI,
            arrayOf(DroidContract.ModelColumns.ID, DroidContract.ModelColumns.NAME),
            null, null, null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DroidContract.ModelColumns.ID)
            val nameCol = cursor.getColumnIndexOrThrow(DroidContract.ModelColumns.NAME)
            while (cursor.moveToNext()) {
                out.add(cursor.getLong(idCol) to cursor.getString(nameCol))
            }
        }
        return out
    }

    override fun modelFieldNames(modelId: Long): List<String> {
        var names: List<String> = emptyList()
        resolver.query(
            Uri.withAppendedPath(DroidContract.MODELS_URI, modelId.toString()),
            arrayOf(DroidContract.ModelColumns.FIELD_NAMES),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToNext()) {
                names = splitFields(
                    cursor.getString(cursor.getColumnIndexOrThrow(DroidContract.ModelColumns.FIELD_NAMES)) ?: ""
                )
            }
        }
        return names
    }

    override fun insertNote(modelId: Long, fldsJoined: String, tagsSpaceSeparated: String): Long {
        val values = ContentValues().apply {
            put(DroidContract.NoteColumns.MID, modelId)
            put(DroidContract.NoteColumns.FLDS, fldsJoined)
            put(DroidContract.NoteColumns.TAGS, tagsSpaceSeparated)
        }
        val uri = resolver.insert(DroidContract.NOTES_URI, values)
            ?: throw IllegalStateException("AnkiDroid refused the note insert")
        return uri.lastPathSegment?.toLongOrNull()
            ?: throw IllegalStateException("AnkiDroid returned a bad note uri: $uri")
    }

    override fun moveNoteCardsToDeck(noteId: Long, deckId: Long): Boolean {
        val cardsUri = Uri.withAppendedPath(
            Uri.withAppendedPath(DroidContract.NOTES_URI, noteId.toString()),
            "cards"
        )
        val cursor = resolver.query(cardsUri, null, null, null, null)
            ?: throw IllegalStateException("AnkiDroid returned no cards for note $noteId")
        var cardCount = 0
        cursor.use {
            val ordCol = cursor.getColumnIndexOrThrow(DroidContract.CardColumns.ORD)
            while (cursor.moveToNext()) {
                val ord = cursor.getString(ordCol)
                val cardUri = Uri.withAppendedPath(cardsUri, ord)
                val values = ContentValues().apply {
                    put(DroidContract.CardColumns.DECK_ID, deckId)
                }
                val updated = resolver.update(cardUri, values, null, null)
                if (updated <= 0) {
                    throw IllegalStateException("AnkiDroid did not move card $ord into deck $deckId")
                }
                cardCount++
            }
        }
        return cardCount > 0
    }

    override fun getNote(noteId: Long): DroidNote? {
        val uri = Uri.withAppendedPath(DroidContract.NOTES_URI, noteId.toString())
        resolver.query(
            uri,
            arrayOf(
                DroidContract.NoteColumns.ID,
                DroidContract.NoteColumns.MID,
                DroidContract.NoteColumns.FLDS,
                DroidContract.NoteColumns.TAGS
            ),
            null, null, null
        )?.use { cursor ->
            if (!cursor.moveToNext()) return null
            return DroidNote(
                id = cursor.getLong(cursor.getColumnIndexOrThrow(DroidContract.NoteColumns.ID)),
                modelId = cursor.getLong(cursor.getColumnIndexOrThrow(DroidContract.NoteColumns.MID)),
                fields = splitFields(
                    cursor.getString(cursor.getColumnIndexOrThrow(DroidContract.NoteColumns.FLDS)) ?: ""
                ),
                tags = cursor.getString(cursor.getColumnIndexOrThrow(DroidContract.NoteColumns.TAGS))
                    ?.split(' ')?.filter { it.isNotEmpty() } ?: emptyList()
            )
        }
        return null
    }

    override fun noteDeckName(noteId: Long): String? {
        val cardsUri = Uri.withAppendedPath(
            Uri.withAppendedPath(DroidContract.NOTES_URI, noteId.toString()),
            "cards"
        )
        val deckId = resolver.query(
            cardsUri, arrayOf(DroidContract.CardColumns.DECK_ID), null, null, null
        )?.use { cursor ->
            if (cursor.moveToNext()) {
                cursor.getLong(cursor.getColumnIndexOrThrow(DroidContract.CardColumns.DECK_ID))
            } else {
                null
            }
        } ?: return null
        return deckNames().firstOrNull { it.first == deckId }?.second
    }

    override fun updateNoteFlds(noteId: Long, fldsJoined: String): Boolean {
        val uri = Uri.withAppendedPath(DroidContract.NOTES_URI, noteId.toString())
        val values = ContentValues().apply {
            put(DroidContract.NoteColumns.FLDS, fldsJoined)
        }
        return resolver.update(uri, values, null, null) > 0
    }

    override fun deleteNote(noteId: Long): Boolean {
        val uri = Uri.withAppendedPath(DroidContract.NOTES_URI, noteId.toString())
        return resolver.delete(uri, null, null) > 0
    }

    override fun findNoteIdsByBrowserQuery(query: String): List<Long> {
        val out = mutableListOf<Long>()
        resolver.query(
            DroidContract.NOTES_URI,
            arrayOf(DroidContract.NoteColumns.ID),
            query, null, null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DroidContract.NoteColumns.ID)
            while (cursor.moveToNext()) {
                out.add(cursor.getLong(idCol))
            }
        }
        return out
    }

    override fun sendSync(ankiDroidPackage: String) {
        context.startActivity(
            Intent(DroidContract.SYNC_ACTION)
                .setPackage(ankiDroidPackage)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /**
     * Stages [bytes] in our cache, shares them with AnkiDroid through our
     * FileProvider (one-shot read grant), and inserts them into
     * `collection.media` — a port of `AddContentApi.addMediaFromUri`. Returns
     * the effective collection filename (the provider may rename).
     */
    override fun insertMedia(bytes: ByteArray, preferredName: String, extension: String): String {
        val pkg = providerPackage()
            ?: throw AnkiException.unreachable("AnkiDroid is not installed")
        if (!hasPermission()) {
            throw AnkiException.unreachable(
                "AnkiDroid is installed but MangaJisho lacks access — " +
                    "grant it in Settings → Anki"
            )
        }
        val safe = preferredName.replace(" ", "_").take(120).ifBlank { "audio" }
        val ext = extension.trimStart('.').take(10).ifBlank { "mp3" }
        val dir = File(context.cacheDir, "ankidroid-media").apply { mkdirs() }
        val file = File(dir, "$safe.$ext")
        file.writeBytes(bytes)
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            val values = ContentValues().apply {
                put(DroidContract.MediaColumns.FILE_URI, uri.toString())
                put(DroidContract.MediaColumns.PREFERRED_NAME, safe)
            }
            val returned = resolver.insert(DroidContract.MEDIA_URI, values)
                ?: throw AnkiException.ankiError("AnkiDroid refused the media file")
            // The provider answers `Uri.fromFile(collection file)`.
            val effective = returned.lastPathSegment?.takeIf { it.isNotBlank() }
                ?: throw AnkiException.ankiError("AnkiDroid returned no media filename")
            AnkiLog.d("AnkiDroid", "insertMedia preferred=$safe returned=$returned effective=$effective")
            return effective
        } finally {
            runCatching {
                context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            // The staged copy exists only for AnkiDroid's one-shot read; the
            // provider copies the bytes during the insert, so deleting here
            // (success or failure) keeps `cacheDir/ankidroid-media` from
            // growing by one audio/screenshot file per card forever.
            runCatching { file.delete() }
        }
    }
}

/** URIs/columns of AnkiDroid's flashcard provider (mirrors FlashCardsContract). */
object DroidContract {
    const val AUTHORITY = "com.ichi2.anki.flashcards"
    const val SPEC_META_DATA_KEY = "com.ichi2.anki.provider.spec"
    const val SYNC_ACTION = "com.ichi2.anki.DO_SYNC"

    val BASE_URI: Uri = Uri.parse("content://$AUTHORITY")
    val NOTES_URI: Uri = Uri.withAppendedPath(BASE_URI, "notes")
    val MODELS_URI: Uri = Uri.withAppendedPath(BASE_URI, "models")
    val DECKS_URI: Uri = Uri.withAppendedPath(BASE_URI, "decks")
    val MEDIA_URI: Uri = Uri.withAppendedPath(BASE_URI, "media")

    /**
     * Media insert columns — port of AnkiDroid's `FlashCardsContract.AnkiMedia`
     * (GPL-3.0-or-later, like the rest of this backend). Inserting
     * `{FILE_URI, PREFERRED_NAME}` at [MEDIA_URI] copies the file into
     * `collection.media` and returns its collection `Uri`.
     */
    object MediaColumns {
        const val FILE_URI = "file_uri"
        const val PREFERRED_NAME = "preferred_name"
    }

    object NoteColumns {
        const val ID = "_id"
        const val MID = "mid"
        const val FLDS = "flds"
        const val TAGS = "tags"
    }

    object ModelColumns {
        const val ID = "_id"
        const val NAME = "name"
        const val FIELD_NAMES = "field_names"
    }

    object DeckColumns {
        const val ID = "deck_id"
        const val NAME = "deck_name"
    }

    object CardColumns {
        const val ORD = "ord"
        const val DECK_ID = "deck_id"
    }
}

/** Field separator used by the provider (0x1f, like AddContentApi's Utils). */
internal const val DROID_FIELD_SEPARATOR = "\u001f"

internal fun joinFields(fields: List<String>): String = fields.joinToString(DROID_FIELD_SEPARATOR)

/**
 * Base64 decoder, injectable so JVM unit tests can substitute
 * `java.util.Base64` (android.jar stubs throw at runtime).
 */
internal var droidBase64Decode: (String) -> ByteArray = { data ->
    android.util.Base64.decode(data, android.util.Base64.DEFAULT)
}

internal fun splitFields(joined: String): List<String> =
    if (joined.isEmpty()) emptyList() else joined.split(DROID_FIELD_SEPARATOR)

/**
 * Orders a note's fields into the model's field order (missing → ""). Pure;
 * mirrors how AddContentApi callers build the per-model field array.
 */
internal fun mapFieldsToModelOrder(
    noteFields: Map<String, String>,
    modelFields: List<String>
): List<String> = modelFields.map { noteFields[it] ?: "" }

/**
 * Anki browser-syntax duplicate query (mirrors AddContentApi CompatV1's
 * `<field>:"<key>" note:"<model>"` plus a `deck:"<deck>"` prefix for deck
 * scopes — note the quoting differs from AnkiConnect's Yomitan note-query,
 * where the whole `deck:...` is quoted literally).
 */
internal fun buildDroidDuplicateQuery(
    fieldName: String,
    fieldValue: String,
    modelName: String,
    deckName: String?
): String {
    // Yomitan's whole-term quoting (`"deck:X" "note:Y" "field:value"`): each
    // term is quoted so spaces/specials survive, and Anki still parses the
    // deck:/note:/field: prefixes inside the quotes (same shape Yomitan sends
    // AnkiConnect). Quoting ONLY the field name (`"field":value`) matches
    // nothing on-device — verified against real AnkiDroid data.
    val parts = mutableListOf<String>()
    if (!deckName.isNullOrBlank()) parts.add("\"deck:${escapeDroidQuery(deckName)}\"")
    if (modelName.isNotBlank()) parts.add("\"note:${escapeDroidQuery(modelName)}\"")
    parts.add("\"${escapeDroidQuery(fieldName)}:${escapeDroidQuery(fieldValue)}\"")
    return parts.joinToString(" ")
}

internal fun escapeDroidQuery(value: String): String = value.replace("\"", "")
