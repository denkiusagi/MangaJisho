package com.du.mangajisho.anki

/**
 * Phase 1 Anki models. Mirrors Yomitan's options-schema/anki settings shape
 * (`ext/js/pages/settings/anki-controller.js`, `options-schema.json`) and the
 * note model from `anki-note-builder.js`, trimmed to term cards (kanji cards
 * arrive in Phase 3).
 */

enum class CardFormatType { TERM, KANJI }

enum class AddNoteIcon { BIG_CIRCLE, SMALL_CIRCLE, BIG_SQUARE, BIG_DIAMOND }

enum class OverwriteMode { COALESCE, COALESCE_NEW, OVERWRITE, APPEND, PREPEND, SKIP }

enum class DuplicateScope { COLLECTION, DECK, DECK_ROOT }

enum class DuplicateBehavior { PREVENT, OVERWRITE, NEW }

enum class DisplayTagsAndFlags { NEVER, ALWAYS, NON_STANDARD, CUSTOM }

enum class NoteGuiMode { BROWSE, EDIT }

enum class AnkiBackendKind { AUTO, ANKIDROID, ANKICONNECT }

data class AnkiField(
    val value: String = "",
    val overwriteMode: OverwriteMode = OverwriteMode.OVERWRITE
)

data class AnkiCardFormat(
    val type: CardFormatType = CardFormatType.TERM,
    val name: String = "MangaJisho",
    val deck: String = "",
    val model: String = "",
    val fields: Map<String, AnkiField> = emptyMap(),
    val icon: AddNoteIcon = AddNoteIcon.BIG_CIRCLE
) {
    /** Enabled = has somewhere to send the note (deck + model set). */
    fun isConfigured(): Boolean = deck.isNotBlank() && model.isNotBlank()
}

data class NoteOptions(
    val duplicateScope: DuplicateScope = DuplicateScope.COLLECTION,
    val checkChildren: Boolean = false,
    val checkAllModels: Boolean = false
)

data class AnkiNote(
    val fields: Map<String, String> = emptyMap(),
    val tags: List<String> = emptyList(),
    val deckName: String = "",
    val modelName: String = ""
)

/** Per-button state for the inline add buttons (mirrors display-anki.js). */
enum class ButtonMode { ADD, ADD_DUPLICATE, OVERWRITE, DISABLED, UNKNOWN }

data class AnkiButtonState(
    val formatIndex: Int,
    val mode: ButtonMode = ButtonMode.UNKNOWN,
    val disabled: Boolean = false
)

data class AnkiConnectionStatus(
    val connected: Boolean = false,
    val backend: AnkiBackendKind = AnkiBackendKind.ANKICONNECT,
    val version: Int? = null,
    val message: String? = null,
    val checking: Boolean = false
)

sealed interface AnkiAddResult {
    data class Added(val noteId: Long) : AnkiAddResult
    data class AddedDuplicate(val noteId: Long) : AnkiAddResult
    data class Overwritten(val noteId: Long) : AnkiAddResult
    data object DuplicatePrevented : AnkiAddResult
    data class Error(val message: String) : AnkiAddResult
}

/** Context the host supplies when building a note (maps browser concepts). */
data class AnkiNoteContext(
    /** Full OCR string the lookup came from (maps to `fullQuery`). */
    val fullQuery: String = "",
    /** Surrounding sentence for cloze markers; defaults to [fullQuery]. */
    val sentence: String = "",
    val documentTitle: String = "MangaJisho",
    val url: String = ""
)
