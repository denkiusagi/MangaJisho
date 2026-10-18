package app.mangajisho.anki.template

/**
 * The catalogue of `{marker}`s a card field can be set to — derived from the
 * Handlebars template instead of a hand-maintained list.
 *
 * A marker is nothing more than the name of an inline partial: the engine's
 * dispatch renders `{name}` by looking up the partial called `name`, and any
 * partial the template defines is reachable that way. So the template itself
 * *is* the list, and the only correct way to populate a picker is to read it
 * out of the source. A baked-in catalogue could only ever be right for one
 * template: it cannot know that a user removed a partial, or that they added
 * `{{#*inline "jlpt-level"}}` of their own.
 *
 * Two sources are merged by [available]:
 * - every inline partial the template defines (document order, which keeps
 *   `{glossary}`, `{glossary-brief}`, `{glossary-first}` … together), and
 * - the handful of markers the *app* provides on top of any template — see
 *   [APP_MARKERS].
 *
 * Nothing is filtered out of the template half. Some Yomitan partials
 * (`glossary-single`, `character`, `kunyomi`, `pitch-accent-list`, …) exist to
 * be included by other partials rather than to be picked directly, but they
 * are all perfectly valid markers, and hiding them would be a guess about
 * intent that the template itself contradicts.
 *
 * `single-glossary-<dictionary>` / `single-frequency-<dictionary>` are built at
 * render time from the enabled dictionaries rather than defined as partials,
 * so they cannot be enumerated here; they remain typeable through the custom
 * box.
 */
object AnkiFieldMarkers {

    /**
     * Inline-partial names the template defines. Tildes are optional in the
     * source (`{{#*inline "x"}}` / `{{~#*inline "x"}}`), and escaped quotes
     * inside a name are unescaped so the catalogue matches the name the engine
     * will actually look up.
     */
    private val INLINE_REGEX = Regex("\\{\\{~?#\\*inline\\s+\"((?:[^\"\\\\]|\\\\.)*)\"")

    /**
     * Markers the app owns. The first eight are [AnkiTemplateEngine]'s own
     * partials, which resolve against *any* template — including one pasted
     * before they existed — so they must be offered even when the template
     * says nothing about them. `sentenceWithFurigana` is a bare root variable
     * the Yomitan template has no equivalent of; it renders the OCR'd reading
     * that a `{sentence}` marker loses. `ocr-text` is the whole OCR'd block
     * (balloon) the lookup came from, of which `{sentence}` is one sentence.
     */
    val APP_MARKERS: List<String> = listOf(
        "source",
        "manga-title",
        "chapter-number",
        "chapter-name",
        "page",
        "page-count",
        "reader-app",
        "ocr-text",
        "sentenceWithFurigana"
    )

    /**
     * Inline partial names defined by [source], in document order, without
     * duplicates (a later `{{#*inline}}` of the same name is the one that
     * wins, but it is still one field).
     */
    fun inlinePartials(source: String): List<String> {
        val out = LinkedHashSet<String>()
        INLINE_REGEX.findAll(source).forEach { match ->
            out.add(
                match.groupValues[1]
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\")
            )
        }
        return out.toList()
    }

    /** Every marker offered for a card field with [templateSource] in force. */
    fun available(templateSource: String): List<String> {
        val out = LinkedHashSet<String>()
        out.addAll(inlinePartials(templateSource))
        out.addAll(APP_MARKERS)
        return out.toList()
    }

    /**
     * Case-insensitive substring filter for the picker's search box. An empty
     * query keeps everything, so the full list is what the user sees first.
     */
    fun filter(markers: List<String>, query: String): List<String> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return markers
        return markers.filter { it.lowercase().contains(needle) }
    }
}