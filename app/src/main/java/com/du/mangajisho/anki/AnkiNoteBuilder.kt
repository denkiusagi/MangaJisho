package com.du.mangajisho.anki

import com.du.mangajisho.anki.backend.getRootDeckName
import com.du.mangajisho.anki.template.AnkiTemplateEngine
import com.du.mangajisho.anki.template.DictionaryMediaRequirement
import com.du.mangajisho.anki.template.SentenceFuriganaResolver
import com.du.mangajisho.anki.template.buildTemplateData
import com.du.mangajisho.dictionary.DictionaryTagInfo
import de.manhhao.hoshi.LookupResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Builds an [AnkiNote] from a lookup entry + card format — port of Yomitan's
 * `anki-note-builder.js` `createNote`: each card-format field value is
 * rendered through the Handlebars engine ([AnkiTemplateEngine]) against
 * Yomitan-shaped data ([buildTemplateData]).
 *
 * Dictionary media is pre-resolved (screenshot/audio filenames are passed in
 * by the add flow, which uploads them first — Yomitan's injectAnkiNoteMedia
 * path) so rendering itself is synchronous and pure.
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
        tagResolver: (dictName: String, tagName: String) -> DictionaryTagInfo? = { _, _ -> null },
        mediaLoader: suspend (dictName: String, path: String) -> ByteArray? = { _, _ -> null },
        templateSource: String,
        engine: AnkiTemplateEngine = AnkiTemplateEngine(),
        // Passed through to [buildTemplateData] for the `{audio}` marker.
        audioFileName: String? = null,
        // Passed through to [buildTemplateData] for the `{screenshot}` marker.
        screenshotFileName: String? = null,
        // Passed through to [buildTemplateData] for `{sentence-furigana}`.
        furiganaResolver: SentenceFuriganaResolver? = null
    ): BuildResult {
        val build = buildTemplateData(entry, context, dictionaryCss, tagResolver, mediaLoader, audioFileName, screenshotFileName, furiganaResolver)
        val errors = mutableListOf<String>()
        val fields = LinkedHashMap<String, String>()
        withContext(Dispatchers.Default) {
            format.fields.forEach { (fieldName, field) ->
                // Trim the rendered value: Handlebars whitespace control can
                // leave leading/trailing newlines from the template's inline
                // partials, which showed up as a large blank block before the
                // text in the fields on-device.
                fields[fieldName] =
                    engine.renderField(field.value, templateSource, build, errors).trim()
            }
        }
        val note = AnkiNote(
            fields = fields,
            tags = extraTags.filter { it.isNotBlank() },
            deckName = format.deck,
            modelName = format.model
        )
        return BuildResult(note, errors, NoteRequirements(build.requirements))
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
