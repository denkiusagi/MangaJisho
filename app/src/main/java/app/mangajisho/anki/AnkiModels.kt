package app.mangajisho.anki

import app.mangajisho.source.mangaSourceLabel

/**
 * Phase 1 Anki models. Mirrors Yomitan's options-schema/anki settings shape
 * (`ext/js/pages/settings/anki-controller.js`, `options-schema.json`) and the
 * note model from `anki-note-builder.js`, trimmed to term cards (kanji cards
 * arrive in Phase 3).
 */

enum class CardFormatType { TERM, KANJI }

/**
 * The visual style of the per-entry "add to Anki" button. All styles are the
 * same small Material-3 "+" (one glyph, one size); only the container
 * differs, so every option looks like it belongs to the same UI. Each shape
 * (circle, diamond, rounded square, square) comes in the three Material-3
 * variants — filled, tonal, outlined — plus [MINIMAL] (a bare plus with no
 * container) and [NONE] (no button rendered for the format at all).
 *
 * Declaration order is the display order in the card-setup style picker:
 * shapes grouped, variants in M3 order within each shape.
 */
enum class AddNoteIcon {
    MINIMAL,
    NONE,
    FILLED, TONAL, OUTLINED,
    DIAMOND_FILLED, DIAMOND, DIAMOND_OUTLINED,
    ROUNDED_FILLED, ROUNDED, ROUNDED_OUTLINED,
    SQUARE_FILLED, SQUARE, SQUARE_OUTLINED;

    companion object {
        /**
         * Maps a persisted name to a style: exact names round-trip through
         * settings JSON; the pre-M3 legacy names (BIG_CIRCLE/SMALL_CIRCLE/
         * BIG_SQUARE/BIG_DIAMOND, which were text glyphs) and the short-lived
         * ELEVATED style map onto their surviving shapes. Unknown names fall
         * back to [FILLED].
         */
        fun fromPersistedName(name: String?): AddNoteIcon {
            val exact = entries.firstOrNull { it.name == name }
            if (exact != null) return exact
            return when (name) {
                "BIG_CIRCLE" -> FILLED
                "SMALL_CIRCLE" -> MINIMAL
                "BIG_SQUARE", "BIG_DIAMOND" -> ROUNDED
                "ELEVATED" -> DIAMOND
                else -> FILLED
            }
        }
    }
}

/**
 * What happens to a field's value when the note already exists in Anki.
 *
 * [description] is the plain-language form shown in the field picker: the
 * enum name alone ("coalesce_new") reads as gibberish to anyone who has not
 * memorised Yomitan's option names, and the two coalesce modes in particular
 * are opposites rather than variants.
 */
enum class OverwriteMode {
    COALESCE,
    COALESCE_NEW,
    OVERWRITE,
    APPEND,
    PREPEND,
    SKIP;

    val label: String
        get() = when (this) {
            COALESCE -> "Coalesce"
            COALESCE_NEW -> "Coalesce new"
            OVERWRITE -> "Overwrite"
            APPEND -> "Append"
            PREPEND -> "Prepend"
            SKIP -> "Skip"
        }

    val description: String
        get() = when (this) {
            COALESCE -> "Keep the existing value unless it is empty"
            COALESCE_NEW -> "Use the new value unless it is empty"
            OVERWRITE -> "Replace the existing value"
            APPEND -> "Add the new value below the existing one"
            PREPEND -> "Add the new value above the existing one"
            SKIP -> "Leave the existing value alone"
        }
}

enum class DuplicateScope { COLLECTION, DECK, DECK_ROOT }

enum class DuplicateBehavior { PREVENT, OVERWRITE, NEW }

/**
 * Action triggered by swiping an Anki tab list row in a given direction
 * (Komikku-style configurable swipe actions). [NONE] disables that direction.
 */
enum class AnkiSwipeAction { NONE, DELETE }

enum class DisplayTagsAndFlags { NEVER, ALWAYS, NON_STANDARD, CUSTOM }

enum class NoteGuiMode { BROWSE, EDIT }

enum class AnkiBackendKind { ANKIDROID, ANKICONNECT }

data class AnkiField(
    val value: String = "",
    val overwriteMode: OverwriteMode = OverwriteMode.OVERWRITE
)

/**
 * One line in the duplicate-card preview (Settings → Anki → Preview fields).
 *
 * The preview is a list of labelled lines, and each line is fed by the note
 * type's field names rather than a guess: [label] is what the line is called,
 * and [fieldNames] are the candidate Anki fields for it. The first candidate
 * the card actually has is displayed, so one line called "Word" can be
 * correlated to `Expression`, `Word` or `Vocab` and whichever the note type
 * happens to use is shown there. A line whose candidates are all absent is
 * skipped, which is what lets one configuration serve several note types.
 */
data class AnkiPreviewField(
    val label: String = "",
    val fieldNames: List<String> = emptyList()
) {
    /** A row is only useful once it names at least one field. */
    val isConfigured: Boolean get() = fieldNames.isNotEmpty()
}

data class AnkiCardFormat(
    val type: CardFormatType = CardFormatType.TERM,
    val name: String = "MangaJisho",
    val deck: String = "",
    val model: String = "",
    val fields: Map<String, AnkiField> = emptyMap(),
    val icon: AddNoteIcon = AddNoteIcon.FILLED,
    /**
     * Whether the Anki tab's browser loads the notes this format's deck +
     * note-type pair resolves to. Purely a browser lens question: sending a
     * card (dictionary buttons) is gated by [isConfigured], not by this.
     */
    val enabledInBrowser: Boolean = true
) {
    /** Enabled = has somewhere to send the note (deck + model set). */
    fun isConfigured(): Boolean = deck.isNotBlank() && model.isNotBlank()
}

/**
 * True when [format] renders an `{audio}` marker, i.e. the only case where
 * downloading pronunciation audio is worth starting.
 *
 * Both halves of the audio path must agree on this: the *prefetch* that
 * overlaps the screenshot region picker (`AnkiManager.fetchAnkiAudio`) and the
 * *add* that decides whether to upload the bytes (`AnkiManager.addEntry`). They
 * disagreed for a while — the add correctly skipped a format with no `{audio}`,
 * but the prefetch had already hit the network and written `cacheDir/audio`,
 * so every card add cost up to five HTTP round-trips (one per enabled source
 * in priority order) for audio that was then discarded.
 */
fun AnkiCardFormat.usesAudioField(): Boolean =
    app.mangajisho.audio.AudioManager.usesAudioMarker(
        fields.values.map { it.value }
    )

data class AnkiNote(
    val fields: Map<String, String> = emptyMap(),
    val tags: List<String> = emptyList(),
    val deckName: String = "",
    val modelName: String = ""
)

/** Per-button state for the inline add buttons (mirrors display-anki.js). */
enum class ButtonMode { ADD, ADD_DUPLICATE, OVERWRITE, DISABLED, UNKNOWN, ADDED, LOADING }

data class AnkiButtonState(
    val formatIndex: Int,
    val mode: ButtonMode = ButtonMode.UNKNOWN,
    val disabled: Boolean = false,
    /**
     * Add-anyway affordance under an ADDED icon: the duplicate behavior in
     * force for another tap (ADD_DUPLICATE = purple, OVERWRITE = orange).
     * Null = no sub-button (e.g. duplicates are prevented).
     */
    val addAnyway: ButtonMode? = null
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
    /**
     * The same span as [sentence] with the OCR'd furigana attached
     * (`全校(ぜんこう)朝礼`), exposed to templates as `sentenceWithFurigana`.
     *
     * Kept apart from [sentence] on purpose: `{sentence}` is what almost every
     * card wants and must never be polluted with readings, while a template
     * that *does* want them opts in by naming the other variable. Falls back to
     * [sentence] when the lookup carried no readings.
     */
    val sentenceWithFurigana: String = "",
    val documentTitle: String = "MangaJisho",
    val url: String = "",
    /**
     * Free-text source entered by the user in the add prompt (book, chapter,
     * episode, …). Empty when the prompt was skipped or accepted blank.
     *
     * A card's `{source}` field renders [resolvedSource], not this — use
     * [resolvedSource] when you mean "what the card will say".
     */
    val source: String = "",
    /**
     * Series title read out of the app the lookup came from ("Kagura Bachi"),
     * by [app.mangajisho.source.SourceManager] through the
     * accessibility node tree — no OCR. Exposed to templates as
     * `{{mangaTitle}}` / `{manga-title}`.
     */
    val mangaTitle: String = "",
    /**
     * Chapter number exactly as the reader shows it, without a "Ch." prefix
     * ("134"). Exposed as `{{chapterNumber}}` / `{chapter-number}`.
     */
    val chapterNumber: String = "",
    /**
     * Chapter title, for readers that show one ("Back to the port town").
     * Exposed as `{{chapterName}}` / `{chapter-name}`.
     */
    val chapterName: String = "",
    /**
     * Page currently shown, 0 when the reader did not say. Exposed as
     * `{{page}}` / `{page}`. A template can build its own one-line source with
     * `{{mangaTitle}} Ch.{{chapterNumber}} p.{{page}}`.
     */
    val page: Int = 0,
    /**
     * Total pages in the chapter, 0 when unknown. Exposed as `{{pageCount}}`.
     */
    val pageCount: Int = 0,
    /** Reader app the source came from ("Komikku"), for templates that want it. */
    val readerApp: String = "",
    /**
     * The whole OCR'd text block (speech balloon) the lookup came from, of
     * which [sentence] is one sentence when the popup works in sentence
     * units. Exposed to templates as `{ocr-text}` / `{{ocrText}}`; falls back
     * to [fullQuery] on hosts with no block structure.
     */
    val ocrText: String = ""
) {
    /**
     * What a card's `{source}` field actually holds: the user's own answer when
     * they gave one, else what the reader app's own UI told us.
     *
     * Resolved here, in the data, rather than inside a handlebars partial —
     * because Yomitan's default template already *defines* a `source` partial
     * (`{{#if source}}{{{source}}}{{/if}}`), and a template the user pasted
     * therefore keeps that definition and beats the app's. Doing it there meant
     * the detection filled in, the prompt was correctly skipped, and the field
     * still came out empty for anyone with a customised template — verified on
     * device, and the users most likely to customise a template are exactly the
     * ones using `{source}`. A value in the data cannot be overridden that way.
     *
     * A user who *wants* a different layout still overrides it: their own
     * `{{#*inline "source"}}` wins and can read [mangaTitle] / [chapterNumber]
     * directly.
     */
    val resolvedSource: String
        get() = source.ifBlank { mangaSourceLabel(mangaTitle, chapterNumber) }
}
