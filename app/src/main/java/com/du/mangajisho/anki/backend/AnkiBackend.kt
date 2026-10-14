package com.du.mangajisho.anki.backend

import com.du.mangajisho.anki.AnkiNote
import com.du.mangajisho.anki.DuplicateScope
import org.json.JSONObject

/** Typed error for all Anki backend failures (maps Yomitan's 4 error modes). */
class AnkiException(
    message: String,
    val kind: Kind = Kind.GENERIC,
    cause: Throwable? = null
) : Exception(message, cause) {
    enum class Kind {
        /** Backend not reachable / not enabled. */
        UNREACHABLE,
        /** Action not supported by this backend (capability-gated). */
        UNSUPPORTED,
        /** Anki reported an error (e.g. duplicate, model mismatch). */
        ANKI_ERROR,
        GENERIC
    }

    companion object {
        fun unreachable(msg: String, cause: Throwable? = null) =
            AnkiException(msg, Kind.UNREACHABLE, cause)
        fun unsupported(msg: String) = AnkiException(msg, Kind.UNSUPPORTED)
        fun ankiError(msg: String) = AnkiException(msg, Kind.ANKI_ERROR)
    }
}

/** What a backend can do; the UI degrades gracefully when false. */
data class AnkiCapabilities(
    val canCheckDuplicates: Boolean = true,
    val canAddNotes: Boolean = true,
    val canUpdateNotes: Boolean = true,
    val canSuspend: Boolean = true,
    val canBrowse: Boolean = true,
    val canSync: Boolean = true,
    val canStoreMedia: Boolean = true,
    val canListDecksModels: Boolean = true,
    val canDeleteNotes: Boolean = true,
    /** Backend can return a media file's bytes (AnkiConnect `retrieveMediaFile`). */
    val canRetrieveMedia: Boolean = false
)

/**
 * Single interface over both transports (AnkiDroid native + AnkiConnect HTTP).
 * Method set mirrors the actions used by Yomitan's `anki-connect.js`.
 */
interface AnkiBackend {
    val capabilities: AnkiCapabilities

    suspend fun version(): Int
    suspend fun deckNames(): List<String>
    suspend fun modelNames(): List<String>
    suspend fun modelFieldNames(modelName: String): List<String>

    /** Returns null when the backend cannot answer (caller falls back). */
    suspend fun canAddNotesWithDetail(notes: List<AnkiNote>): List<Boolean>?

    suspend fun canAddNotes(notes: List<AnkiNote>): List<Boolean>
    suspend fun addNote(note: AnkiNote): Long
    suspend fun findNotes(query: String): List<Long>

    /**
     * Batched [findNotes]: one result list per query, in input order. The
     * default runs them sequentially; AnkiConnect overrides it with the
     * `multi` action so several deck+model queries cost one round-trip.
     */
    suspend fun findNotesMulti(queries: List<String>): List<List<Long>> =
        queries.map { findNotes(it) }

    /**
     * First-field duplicate search for [note] in [scope]. Each backend builds
     * the query in its own syntax (Yomitan note-query vs Anki browser syntax),
     * so callers never format backend-specific queries themselves.
     */
    suspend fun findDuplicates(note: AnkiNote, scope: DuplicateScope): List<Long>
    suspend fun notesInfo(noteIds: List<Long>): List<JSONObject>

    /**
     * Deck name of [noteId]'s first card, or null when the backend can't say.
     * `notesInfo` never reports a note's deck, so this is a separate lookup
     * used by the duplicate-card preview. Default null; capable backends
     * override it.
     */
    suspend fun noteDeckName(noteId: Long): String? = null
    /**
     * Stores a media file (audio/images for field HTML) and returns the
     * effective filename to reference (backends may rename on collision).
     */
    suspend fun storeMediaFile(fileName: String, dataBase64: String): String

    /**
     * Reads a media file's bytes by collection filename, or null when the file
     * is absent or the backend can't read it. Used to display images referenced
     * by cards that weren't created on this device. Default null; backends that
     * support it override it and set [AnkiCapabilities.canRetrieveMedia].
     */
    suspend fun retrieveMediaFile(fileName: String): ByteArray? = null
    suspend fun updateNoteFields(noteId: Long, fields: Map<String, String>)
    /** Permanently deletes notes (used by the Anki tab's delete actions). */
    suspend fun deleteNotes(noteIds: List<Long>)
    suspend fun suspend(noteIds: List<Long>)
    suspend fun guiBrowse(noteIds: List<Long>)
    suspend fun sync()
}
