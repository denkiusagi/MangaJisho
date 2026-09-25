package com.du.mangajisho.anki

import com.du.mangajisho.anki.backend.getRootDeckName
import de.manhhao.hoshi.LookupResult

/**
 * Builds an [AnkiNote] from a lookup entry + card format — port of Yomitan's
 * `anki-note-builder.js` `createNote` (two-pass shape, Phase 1 collects
 * `dictionaryMedia` only; screenshot/clipboard/audio land in Phase 2/3).
 */
object AnkiNoteBuilder {

    data class BuildResult(
        val note: AnkiNote,
        val errors: List<String>,
        val requirements: NoteRequirements
    )

    data class NoteRequirements(
        val dictionaryMedia: List<DictionaryMediaRequirement> = emptyList()
    )

    suspend fun createNote(
        entry: LookupResult,
        format: AnkiCardFormat,
        context: AnkiNoteContext,
        extraTags: List<String>,
        dictionaryCss: Map<String, String> = emptyMap(),
        mediaLoader: suspend (dictName: String, path: String) -> ByteArray? = { _, _ -> null }
    ): BuildResult {
        val data = buildTermNoteData(entry, context, dictionaryCss, mediaLoader)
        val errors = mutableListOf<String>()
        val fields = LinkedHashMap<String, String>()
        format.fields.forEach { (fieldName, field) ->
            fields[fieldName] = AnkiFieldRenderer.render(field.value, data, errors)
        }
        val note = AnkiNote(
            fields = fields,
            tags = extraTags.filter { it.isNotBlank() },
            deckName = format.deck,
            modelName = format.model
        )
        return BuildResult(note, errors, NoteRequirements(collectDictionaryMedia(entry)))
    }

    /**
     * Merges an existing field value with a new one per overwrite mode —
     * port of `anki-note-builder.js` `getOverwrittenField`.
     */
    fun getOverwrittenField(
        existingValue: String,
        newValue: String,
        overwriteMode: OverwriteMode
    ): String = when (overwriteMode) {
        OverwriteMode.OVERWRITE -> newValue
        OverwriteMode.APPEND ->
            if (existingValue.isEmpty()) newValue else "$existingValue\n$newValue"
        OverwriteMode.PREPEND ->
            if (existingValue.isEmpty()) newValue else "$newValue\n$existingValue"
        OverwriteMode.COALESCE ->
            if (existingValue.isEmpty()) newValue else existingValue
        OverwriteMode.COALESCE_NEW ->
            if (newValue.isEmpty()) existingValue else newValue
        OverwriteMode.SKIP -> existingValue
    }

    /** Mirrors `anki-util.js` `isNoteDataValid`. */
    fun isNoteValid(note: AnkiNote): Boolean =
        note.deckName.isNotEmpty() && note.modelName.isNotEmpty() && note.fields.isNotEmpty()

    /**
     * Deck-root conversion: `duplicateScope=DECK_ROOT` behaves as DECK scoped
     * to the root deck name (mirrors `anki-connect.js`).
     */
    fun resolveDuplicateScope(
        scope: DuplicateScope,
        deckName: String
    ): Pair<DuplicateScope, String> =
        if (scope == DuplicateScope.DECK_ROOT) {
            DuplicateScope.DECK to getRootDeckName(deckName)
        } else {
            scope to deckName
        }
}
