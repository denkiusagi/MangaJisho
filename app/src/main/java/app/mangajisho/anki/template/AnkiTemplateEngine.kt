package app.mangajisho.anki.template

import com.github.jknack.handlebars.Handlebars
import com.github.jknack.handlebars.Helper
import com.github.jknack.handlebars.Options
import com.github.jknack.handlebars.Template
import app.mangajisho.dictionary.JapaneseText

/**
 * Yomitan-compatible Anki field template engine, built on the robust
 * [handlebars.java](https://github.com/jknack/handlebars.java) library
 * (NOT hand-rolled): all 29 custom helpers from Yomitan's
 * `anki-template-renderer.js` are ported below, and the stock
 * `if`/`unless`/`each`/`with`/`lookup` helpers come from the library.
 *
 * Rendering mirrors `_formatField` + the marker dispatch line
 * (`{{> (lookup . "marker") }}`): each `{marker}` in a card-format field
 * value renders the same-named inline partial of the template (default asset
 * or the user's custom source) against the Yomitan-shaped data from
 * [buildTemplateData]. Unknown markers and render failures become
 * `{<name>-render-error}`, exactly like Yomitan.
 *
 * `single-glossary-*` / `single-frequency-*` markers resolve per dictionary
 * by rendering the corresponding base partial against a dictionary-restricted
 * data copy (a user-defined partial with the same name always wins).
 */
class AnkiTemplateException(message: String, cause: Throwable? = null) : Exception(message, cause)

private data class RenderState(
    val root: Map<String, Any?>,
    val mediaBytes: Map<MediaKey, ByteArray>,
    val stack: ArrayDeque<MutableMap<String, Any?>> = ArrayDeque(listOf(mutableMapOf()))
)

/** ArrayList with a `length` getter (JS `array.length` parity in templates). */
internal class TemplateList(items: List<Any?>) : ArrayList<Any?>(items) {
    val length: Int get() = size
}

/** Recursively wraps every [List] so `{{list.length}}` resolves. */
internal fun withLengthLists(value: Any?): Any? = when (value) {
    is TemplateList -> value
    is List<*> -> TemplateList(value.map { withLengthLists(it) })
    is Map<*, *> -> {
        val out = LinkedHashMap<Any?, Any?>()
        value.entries.forEach { (k, v) -> out[k] = withLengthLists(v) }
        out
    }
    else -> value
}

class AnkiTemplateEngine {
    private val handlebars = Handlebars()
    private val cache = LinkedHashMap<String, Template>()
    private val state = ThreadLocal<RenderState>()

    init {
        registerHelpers()
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /** Compiles [source]; throws [AnkiTemplateException] on syntax errors. */
    @Synchronized
    fun compile(source: String): Template {
        cache[source]?.let { return it }
        val template = try {
            handlebars.compileInline(source)
        } catch (e: Exception) {
            throw AnkiTemplateException("Template error: ${e.message}", e)
        }
        if (cache.size >= MAX_CACHE_SIZE) {
            val oldest = cache.keys.firstOrNull()
            if (oldest != null) cache.remove(oldest)
        }
        cache[source] = template
        return template
    }

    /** Returns null when [source] compiles, otherwise the error message. */
    fun validate(source: String): String? {
        return try {
            compile(source)
            null
        } catch (e: AnkiTemplateException) {
            e.message
        }
    }

    /**
     * Inline partial names defined by [source] (`{{#*inline "name"}}`, tildes
     * optional). Shared with [AnkiFieldMarkers], which is what the settings UI
     * lists for the user to pick from — one scan, so the catalogue the picker
     * shows can never drift from the one dispatch resolves against.
     */
    fun definedPartials(source: String): Set<String> =
        AnkiFieldMarkers.inlinePartials(source).toSet()

    /**
     * Renders one card-format field value: each `{marker}` is replaced by its
     * partial render; failures append to [errors] as `{<name>-render-error}`.
     */
    fun renderField(
        fieldValue: String,
        source: String,
        build: TemplateBuild,
        errors: MutableList<String>
    ): String {
        val effectiveSource = effectiveSource(source)
        val defined = definedPartials(effectiveSource)
        val rendered = MARKER_REGEX.replace(fieldValue) { match ->
            val marker = match.groupValues[1]
            try {
                renderMarker(effectiveSource, defined, marker, build)
            } catch (e: Exception) {
                errors.add(marker)
                "{$marker-render-error}"
            }
        }
        return cleanAnkiFieldValue(rendered)
    }

    /**
     * The user's template with the app's own partials in front of it and the
     * marker dispatch appended.
     *
     * App-owned markers ({source}, {manga-title}, …) have to resolve against
     * *any* template, including one the user pasted before they existed —
     * otherwise a card format that documents a marker renders
     * `{manga-title-render-error}` on every card, and the only way out is for
     * them to go and re-copy the default template. They are prepended, not
     * appended, because a later `{{#*inline}}` of the same name wins in
     * handlebars: a user who genuinely wants to override `{source}` still can.
     */
    private fun effectiveSource(source: String): String =
        APP_PARTIALS + ensureDispatch(source)

    // ------------------------------------------------------------------
    // Marker dispatch
    // ------------------------------------------------------------------

    private fun renderMarker(
        source: String,
        defined: Set<String>,
        marker: String,
        build: TemplateBuild
    ): String {
        if (defined.contains(marker)) {
            return renderTemplate(source, build.root, marker, build.mediaBytes)
        }
        // Backward compatibility for the old misspelled partial name. Existing
        // saved field mappings (and custom templates copied before the v0.1.1
        // fix) can use either spelling; exact matches above always win, and
        // the alias only applies when the counterpart exists.
        val aliased = MARKER_ALIASES[marker]
        if (aliased != null && defined.contains(aliased)) {
            return renderTemplate(source, build.root, aliased, build.mediaBytes)
        }
        // Dynamic markers (mirroring Yomitan's generated partials, which exist
        // per enabled dictionary): render the base partial against a
        // dictionary-restricted data copy. Glossary markers need a raw
        // section; frequency markers need frequency rows. Multiple parses are
        // tried longest-suffix-first so dict names ending in `-plain` etc.
        // still resolve.
        for ((base, extra, kebab) in singleParses(marker)) {
            if (base == "frequencies" || base == "single-frequency-number") {
                if (build.freqDicts.none { getKebabCase(it) == kebab }) continue
                return renderTemplate(
                    source,
                    restrictFrequencies(build.root, kebab),
                    base,
                    build.mediaBytes
                )
            }
            val section = build.dictSections.entries.firstOrNull { getKebabCase(it.key) == kebab }
                ?: continue
            val restricted = restrictToDict(build.root, section.value, extra)
            return renderTemplate(source, restricted, base, build.mediaBytes)
        }
        // Not a marker, but a plain top-level variable. The marker regex also
        // matches the inner braces of `{{mangaTitle}}`, so without this a
        // `{marker}` field could not reference any variable that has no partial
        // of its own. Only variables that actually exist resolve this way, so a
        // genuine typo still raises instead of silently rendering nothing.
        if (build.root.containsKey(marker)) {
            return renderVariable(build.root, marker)
        }
        throw AnkiTemplateException("Unknown marker: $marker")
    }

    /**
     * Renders a bare top-level variable, e.g. `{mangaTitle}`.
     *
     * Read straight from [TemplateBuild.root] rather than the render state's
     * scope stack — dispatch happens outside any partial render, so there is no
     * scope on the stack to consult.
     *
     * Note this is the *single*-brace form. The marker regex also matches the
     * inner pair of a `{{double}}`, so `{{mangaTitle}}` renders as
     * `{Kagura Bachi}`. That is the engine's existing convention throughout
     * (`{expression}`, `{glossary}`, `{source}`), not something new here.
     */
    private fun renderVariable(root: Map<String, Any?>, name: String): String {
        val value = root[name] ?: return ""
        return value.toString()
    }

    private fun renderTemplate(
        source: String,
        root: Map<String, Any?>,
        marker: String,
        mediaBytes: Map<MediaKey, ByteArray>
    ): String {
        val data = LinkedHashMap<Any?, Any?>()
        @Suppress("UNCHECKED_CAST")
        (withLengthLists(root) as? Map<*, *>)?.forEach { (k, v) -> data[k] = v }
        data["marker"] = marker
        state.set(RenderState(root, mediaBytes))
        try {
            val template = compile(source)
            @Suppress("UNCHECKED_CAST")
            return (template.apply(data) as? String ?: "").trim { it == '\n' }
        } catch (e: AnkiTemplateException) {
            throw e
        } catch (e: Exception) {
            throw AnkiTemplateException("Render error for {$marker}: ${e.message}", e)
        } finally {
            state.remove()
        }
    }

    companion object {
        private const val MAX_CACHE_SIZE = 5
        private val MARKER_ALIASES = mapOf(
            "glossary-striped" to "glossary-stripped",
            "glossary-stripped" to "glossary-striped"
        )
        val MARKER_REGEX = Regex("\\{([\\p{L}\\p{N}_-]+)\\}")
        private val DISPATCH_REGEX =
            Regex("\\{\\{~?>\\s*\\(\\s*lookup\\s*\\.\\s*\"marker\"\\s*\\)\\s*~?\\}\\}")

        /**
         * Markers the *app* owns, defined here rather than only in the bundled
         * default template, so they resolve against a template the user pasted
         * before they existed.
         *
         * Deliberately no handlebars expressions inside the comment below: a
         * `{{! }}` comment ends at the first `}}`, so anything with braces in it
         * is parsed as template text and leaks into every rendered field.
         *
         * These mirror the app-added partials in
         * `assets/anki/default-field-templates.handlebars`; a user definition
         * of the same name still wins, because this block is prepended.
         */
        private val APP_PARTIALS = """
            {{#*inline "source"}}
                {{~#if source}}{{{source}}}{{/if~}}
            {{/inline}}
            {{#*inline "manga-title"}}
                {{~#if mangaTitle}}{{{mangaTitle}}}{{/if~}}
            {{/inline}}
            {{#*inline "chapter-number"}}
                {{~#if chapterNumber}}{{{chapterNumber}}}{{/if~}}
            {{/inline}}
            {{#*inline "chapter-name"}}
                {{~#if chapterName}}{{{chapterName}}}{{/if~}}
            {{/inline}}
            {{#*inline "page"}}
                {{~#if page}}{{{page}}}{{/if~}}
            {{/inline}}
            {{#*inline "page-count"}}
                {{~#if pageCount}}{{{pageCount}}}{{/if~}}
            {{/inline}}
            {{#*inline "reader-app"}}
                {{~#if readerApp}}{{{readerApp}}}{{/if~}}
            {{/inline}}
            {{#*inline "ocr-text"}}
                {{~#if ocrText}}{{{ocrText}}}{{/if~}}
            {{/inline}}
        """.trimIndent() + "\n"

        /** Appends the marker-dispatch line when a custom template omits it. */
        fun ensureDispatch(source: String): String {
            if (DISPATCH_REGEX.containsMatchIn(source)) return source
            return source.trimEnd() + "\n{{~> (lookup . \"marker\") ~}}\n"
        }

        /**
         * Parses `single-*` markers to all candidate (base partial, extra root
         * flags, dict kebab) triples, longest variant suffix first. The dict
         * kebab sits between the middle and the variant suffix.
         */
        fun singleParses(marker: String): List<Triple<String, Map<String, Any?>, String>> {
            val out = mutableListOf<Triple<String, Map<String, Any?>, String>>()
            if (!marker.startsWith("single-")) return out
            val rest = marker.removePrefix("single-")
            // Longest middle first so "frequency-number" wins over "frequency".
            val middles = listOf("frequency-number", "frequency", "glossary")
            for (middle in middles) {
                if (!rest.startsWith(middle)) continue
                var remainder = rest.removePrefix(middle)
                if (remainder.isNotEmpty() && !remainder.startsWith("-")) continue
                remainder = remainder.removePrefix("-")
                // Longest variant suffix first.
                val suffixes = listOf("-plain-no-dictionary", "-no-dictionary", "-brief", "-plain", "")
                for (suffix in suffixes) {
                    if (middle != "glossary" && suffix.isNotEmpty()) continue
                    if (suffix.isNotEmpty() && !remainder.endsWith(suffix)) continue
                    val kebab = if (suffix.isEmpty()) remainder else remainder.removeSuffix(suffix)
                    if (kebab.isEmpty()) continue
                    val (base, extra) = when {
                        middle == "glossary" && suffix.isEmpty() ->
                            "glossary" to emptyMap<String, Any?>()
                        middle == "glossary" && suffix == "-no-dictionary" ->
                            "glossary" to mapOf("noDictionaryTag" to true)
                        middle == "glossary" && suffix == "-brief" ->
                            "glossary" to mapOf("brief" to true)
                        middle == "glossary" && suffix == "-plain" ->
                            "glossary-plain" to emptyMap<String, Any?>()
                        middle == "glossary" && suffix == "-plain-no-dictionary" ->
                            "glossary-plain-no-dictionary" to emptyMap<String, Any?>()
                        middle == "frequency-number" ->
                            "single-frequency-number" to emptyMap<String, Any?>()
                        middle == "frequency" ->
                            "frequencies" to emptyMap<String, Any?>()
                        else -> continue
                    }
                    out.add(Triple(base, extra, kebab))
                }
            }
            return out
        }

        /** Restricts frequency rows/numbers to one kebab-cased dictionary. */
        fun restrictFrequencies(
            root: Map<String, Any?>,
            kebab: String
        ): Map<String, Any?> {
            fun matches(item: Any?): Boolean {
                val dict = (item as? Map<*, *>)?.get("dictionary") as? String ?: return false
                return getKebabCase(dict) == kebab
            }
            val out = LinkedHashMap<String, Any?>(root)
            @Suppress("UNCHECKED_CAST")
            val definition = LinkedHashMap<String, Any?>(
                root["definition"] as? Map<String, Any?> ?: emptyMap()
            )
            val frequencies = (definition["frequencies"] as? List<*>)?.filter(::matches)
                ?: emptyList<Any?>()
            definition["frequencies"] = frequencies
            val numbers = (definition["frequencyNumbers"] as? List<*>)?.filter(::matches)
                ?: emptyList<Any?>()
            definition["frequencyNumbers"] = numbers
            val harmonic = recomputeHarmonic(numbers)
            val average = recomputeAverage(numbers)
            definition["frequencyHarmonicRank"] = harmonic
            definition["frequencyHarmonicOccurrence"] = harmonic
            definition["frequencyAverageRank"] = average
            definition["frequencyAverageOccurrence"] = average
            out["definition"] = definition
            return out
        }

        /** Restricts a root copy to one dictionary's sections + flags. */
        @Suppress("UNCHECKED_CAST")
        fun restrictToDict(
            root: Map<String, Any?>,
            section: TemplateDictSection,
            extra: Map<String, Any?>
        ): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>(root)
            val definition = LinkedHashMap<String, Any?>(
                root["definition"] as? Map<String, Any?> ?: emptyMap()
            )
            val dictName = section.dictName
            definition["dictionary"] = dictName
            definition["dictionaryAlias"] = dictName
            definition["glossary"] = section.glossary
            definition["definitionTags"] = section.definitionTags
            definition["termTags"] = section.termTags
            val frequencies = (definition["frequencies"] as? List<*>)?.filter { item ->
                (item as? Map<*, *>)?.get("dictionary") == dictName
            } ?: emptyList<Any?>()
            definition["frequencies"] = frequencies
            val numbers = (definition["frequencyNumbers"] as? List<*>)?.filter { item ->
                (item as? Map<*, *>)?.get("dictionary") == dictName
            } ?: emptyList<Any?>()
            definition["frequencyNumbers"] = numbers
            val harmonic = recomputeHarmonic(numbers)
            val average = recomputeAverage(numbers)
            definition["frequencyHarmonicRank"] = harmonic
            definition["frequencyHarmonicOccurrence"] = harmonic
            definition["frequencyAverageRank"] = average
            definition["frequencyAverageOccurrence"] = average
            val pitches = (root["pitches"] as? List<*>)?.filter { group ->
                (group as? Map<*, *>)?.get("dictionary") == dictName
            } ?: emptyList<Any?>()
            out["pitches"] = pitches
            out["pitchCount"] = pitches.sumOf { group ->
                ((group as? Map<*, *>)?.get("pitches") as? List<*>)?.size ?: 0
            }
            out["definition"] = definition
            extra.forEach { (k, v) -> out[k] = v }
            return out
        }

        private fun recomputeHarmonic(numbers: List<*>): Long {
            val values = numbers.mapNotNull { ((it as? Map<*, *>)?.get("frequency") as? Number)?.toInt() }
            if (values.isEmpty()) return -1L
            var total = 0.0
            values.forEach { total += 1.0 / it }
            return kotlin.math.floor(values.size / total).toLong()
        }

        private fun recomputeAverage(numbers: List<*>): Long {
            val values = numbers.mapNotNull { ((it as? Map<*, *>)?.get("frequency") as? Number)?.toInt() }
            if (values.isEmpty()) return -1L
            return kotlin.math.floor(values.sum().toDouble() / values.size).toLong()
        }
    }

    // ------------------------------------------------------------------
    // Helpers (ports of anki-template-renderer.js registrations)
    // ------------------------------------------------------------------

    private fun state(): RenderState =
        state.get() ?: throw AnkiTemplateException("No render state")

    private fun helper(
        fn: (args: List<Any?>, options: Options) -> Any?
    ): Helper<Any?> = Helper { context, options ->
        val params: List<Any?> = try {
            @Suppress("UNCHECKED_CAST")
            (options.params as? Array<Any?>)?.toList() ?: readParams(options)
        } catch (_: Exception) {
            readParams(options)
        }
        fn(listOf(context) + params, options)
    }

    private fun readParams(options: Options): List<Any?> {
        val out = mutableListOf<Any?>()
        var i = 0
        while (i < 32) {
            try {
                out.add(options.param<Any?>(i))
            } catch (_: Exception) {
                break
            }
            i++
        }
        return out
    }

    private fun blockString(options: Options, context: Any?): String {
        return try {
            options.fn(context)?.toString() ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun safe(html: String): Any = Handlebars.SafeString(html)

    private fun registerHelpers() {
        val h = handlebars
        h.registerHelper("dumpObject", helper { args, _ -> dumpValue(args.getOrNull(0)) })
        h.registerHelper("furigana", helper { args, _ -> furigana(args) })
        h.registerHelper("furiganaPlain", helper { args, _ -> furiganaPlain(args) })
        h.registerHelper("multiLine", helper { args, options ->
            safeMultiline(blockString(options, args.getOrNull(0)))
        })
        h.registerHelper("regexReplace", helper { args, options -> regexReplace(args, options) })
        h.registerHelper("regexMatch", helper { args, options -> regexMatch(args, options) })
        h.registerHelper("mergeTags", helper { args, _ -> mergeTags(args) })
        h.registerHelper("eachUpTo", helper { args, options -> eachUpTo(args, options) })
        h.registerHelper("spread", helper { args, _ -> spread(args) })
        h.registerHelper("op", helper { args, _ -> op(args) })
        h.registerHelper("get", helper { args, _ -> stateGet(args) })
        h.registerHelper("set", helper { args, options -> stateSet(args, options) })
        h.registerHelper("scope", helper { args, options -> scope(args, options) })
        h.registerHelper("property", helper { args, _ -> property(args) })
        h.registerHelper("noop", helper { args, options -> blockString(options, args.getOrNull(0)) })
        h.registerHelper("isMoraPitchHigh", helper { args, _ ->
            val i = (args.getOrNull(0) as? Number)?.toInt() ?: 0
            val p = (args.getOrNull(1) as? Number)?.toInt() ?: 0
            JapaneseText.isMoraPitchHigh(i, p)
        })
        h.registerHelper("getKanaMorae", helper { args, _ ->
            JapaneseText.getKanaMorae(args.getOrNull(0)?.toString() ?: "")
        })
        h.registerHelper("typeof", helper { args, options ->
            val v = if (args.isNotEmpty()) args[0] else blockString(options, null)
            jsTypeof(v)
        })
        h.registerHelper("join", helper { args, _ -> joinHelper(args) })
        h.registerHelper("concat", helper { args, _ -> args.joinToString("") { jsStringify(it) } })
        h.registerHelper("pitchCategories", helper { args, _ -> pitchCategories(args) })
        h.registerHelper("formatGlossary", helper { args, _ -> formatGlossary(args) })
        h.registerHelper("formatGlossaryPlain", helper { args, _ -> formatGlossaryPlain(args) })
        h.registerHelper("hasMedia", helper { args, options -> hasMedia(args, options) })
        h.registerHelper("getMedia", helper { args, options -> getMedia(args, options) })
        h.registerHelper("pronunciation", helper { args, options -> pronunciation(args, options) })
        h.registerHelper("hiragana", helper { args, options -> hiragana(args, options) })
        h.registerHelper("katakana", helper { args, options -> katakana(args, options) })
    }

    // ---- individual helpers ----

    private fun dumpValue(value: Any?): String = when (value) {
        null -> "null"
        is String -> "\"$value\""
        is Number, is Boolean -> value.toString()
        is Map<*, *> -> value.entries.joinToString(",\n", "{\n", "\n}") { (k, v) ->
            "    \"$k\": ${dumpValue(v).prependIndent("    ").trimStart()}"
        }
        is List<*> -> value.joinToString(",\n", "[\n", "\n]") { "    ${dumpValue(it)}" }
        else -> "\"${value}\""
    }

    private fun furiganaArgs(args: List<Any?>): Pair<String, String> {
        return if (args.size >= 2) {
            (args[0] as? String ?: "") to (args[1] as? String ?: "")
        } else {
            val obj = args.getOrNull(0) as? Map<*, *>
            (obj?.get("expression") as? String ?: "") to (obj?.get("reading") as? String ?: "")
        }
    }

    private fun furigana(args: List<Any?>): Any {
        val (expression, reading) = furiganaArgs(args)
        val sb = StringBuilder()
        JapaneseText.distributeFurigana(expression, reading).forEach { seg ->
            if (seg.reading.isNotEmpty()) {
                sb.append("<ruby>").append(seg.text)
                    .append("<rt>").append(seg.reading).append("</rt></ruby>")
            } else {
                sb.append(seg.text)
            }
        }
        return safe(sb.toString())
    }

    private fun furiganaPlain(args: List<Any?>): Any {
        val (expression, reading) = furiganaArgs(args)
        return formatFuriganaPlain(JapaneseText.distributeFurigana(expression, reading))
    }

    /**
     * Block output stays raw (verified: the library does not escape block
     * results, matching Yomitan); newlines become `<br>`.
     */
    private fun safeMultiline(s: String): Any =
        safe(s.split('\n').joinToString("<br>"))

    private fun regexFlags(flags: String?, defaultGlobal: Boolean): Triple<Int, Boolean, String?> {
        // Returns (javaFlags, global, error).
        if (flags == null) return Triple(0, defaultGlobal, null)
        var javaFlags = 0
        var global = defaultGlobal
        for (c in flags) {
            when (c) {
                'i' -> javaFlags = javaFlags or RegexOption.IGNORE_CASE.value
                'm' -> javaFlags = javaFlags or RegexOption.MULTILINE.value
                's' -> javaFlags = javaFlags or RegexOption.DOT_MATCHES_ALL.value
                'g' -> global = true
                'y', 'u' -> Unit
                else -> return Triple(0, false, "Invalid flags: $flags")
            }
        }
        return Triple(javaFlags, global, null)
    }

    private fun regexReplace(args: List<Any?>, options: Options): Any {
        var value = jsStringify(blockString(options, args.getOrNull(0)))
        if (args.size > 3) {
            value = args.subList(3, args.size).joinToString("") { jsStringify(it) } + value
        }
        if (args.size > 1) {
            try {
                val pattern = args[0] as? String ?: throw IllegalArgumentException("Invalid pattern")
                val replacement = args[1] as? String ?: throw IllegalArgumentException("Invalid replacement")
                val flags = args.getOrNull(2) as? String
                val (javaFlags, global, flagError) = regexFlags(flags, true)
                if (flagError != null) return flagError
                val regex = Regex(pattern, setOfNotNull(
                    RegexOption.IGNORE_CASE.takeIf { javaFlags and RegexOption.IGNORE_CASE.value != 0 },
                    RegexOption.MULTILINE.takeIf { javaFlags and RegexOption.MULTILINE.value != 0 },
                    RegexOption.DOT_MATCHES_ALL.takeIf { javaFlags and RegexOption.DOT_MATCHES_ALL.value != 0 }
                ))
                // Java replacement syntax differs for JS $-patterns; quote the
                // replacement except simple $n group refs shared by both.
                value = if (global) regex.replace(value, translateReplacement(replacement))
                else regex.replaceFirst(value, translateReplacement(replacement))
            } catch (e: Exception) {
                return e.toString()
            }
        }
        return value
    }

    /**
     * Translates JS replacement patterns to Java: `$&` (whole match) has no
     * Java direct form for replace(String) — expand manually is complex, so
     * handle `$&` by quoting; `$n` works in both; literal `$` must be `\$`.
     */
    private fun translateReplacement(replacement: String): String {
        // Java's replace(String) treats \ and $ specially; JS $`, $', $&, $n
        // mostly overlap on $n only. Escape everything, then unescape $n.
        val sb = StringBuilder()
        var i = 0
        while (i < replacement.length) {
            val c = replacement[i]
            if (c == '$' && i + 1 < replacement.length) {
                val next = replacement[i + 1]
                when {
                    next.isDigit() -> {
                        var j = i + 1
                        while (j < replacement.length && replacement[j].isDigit()) j++
                        sb.append(replacement.substring(i, j))
                        i = j
                        continue
                    }
                    next == '$' -> {
                        sb.append("\\$")
                        i += 2
                        continue
                    }
                    else -> {
                        // $&, $`, $', $<name> have no Java equivalent here;
                        // drop the $ (documented deviation).
                        i += 1
                        continue
                    }
                }
            } else if (c == '\\') {
                sb.append("\\\\")
            } else {
                sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    private fun regexMatch(args: List<Any?>, options: Options): Any {
        var value = jsStringify(blockString(options, args.getOrNull(0)))
        if (args.size > 2) {
            value = args.subList(2, args.size).joinToString("") { jsStringify(it) } + value
        }
        if (args.isNotEmpty()) {
            try {
                val pattern = args[0] as? String ?: throw IllegalArgumentException("Invalid pattern")
                val flags = args.getOrNull(1) as? String
                val (javaFlags, global, flagError) = regexFlags(flags, false)
                if (flagError != null) return flagError
                val regex = Regex(pattern, setOfNotNull(
                    RegexOption.IGNORE_CASE.takeIf { javaFlags and RegexOption.IGNORE_CASE.value != 0 },
                    RegexOption.MULTILINE.takeIf { javaFlags and RegexOption.MULTILINE.value != 0 },
                    RegexOption.DOT_MATCHES_ALL.takeIf { javaFlags and RegexOption.DOT_MATCHES_ALL.value != 0 }
                ))
                val matches = regex.findAll(value)
                value = (if (global) matches else matches.take(1)).joinToString("") { it.value }
            } catch (e: Exception) {
                return e.toString()
            }
        }
        return value
    }

    @Suppress("UNCHECKED_CAST")
    private fun mergeTags(args: List<Any?>): Any {
        val obj = args.getOrNull(0) as? Map<*, *> ?: return ""
        val isGroupMode = args.getOrNull(1) as? Boolean ?: false
        val isMergeMode = args.getOrNull(2) as? Boolean ?: false
        val tagSources = mutableListOf<List<*>>()
        (obj["termTags"] as? List<*>)?.let { tagSources.add(it) }
        if (isGroupMode || isMergeMode) {
            (obj["definitions"] as? List<*>)?.forEach { definition ->
                ((definition as? Map<*, *>)?.get("definitionTags") as? List<*>)?.let { tagSources.add(it) }
            }
        } else {
            (obj["definitionTags"] as? List<*>)?.let { tagSources.add(it) }
        }
        val tags = LinkedHashSet<String>()
        tagSources.forEach { source ->
            source.forEach { tag ->
                ((tag as? Map<*, *>)?.get("name") as? String)?.let { tags.add(it) }
            }
        }
        return tags.joinToString(", ")
    }

    private fun eachUpTo(args: List<Any?>, options: Options): Any {
        val iterable = args.getOrNull(0) ?: return inverseString(options, null)
        val maxCount = (args.getOrNull(1) as? Number)?.toInt() ?: 0
        if (iterable !is Iterable<*>) throw AnkiTemplateException("eachUpTo needs an iterable")
        val sb = StringBuilder()
        var n = 0
        var any = false
        for (entry in iterable) {
            any = true
            if (n >= maxCount) break
            sb.append(blockString(options, entry))
            n++
        }
        return if (any) safe(sb.toString()) else inverseString(options, null)
    }

    private fun inverseString(options: Options, context: Any?): String {
        return try {
            options.inverse(context)?.toString() ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun spread(args: List<Any?>): Any {
        val result = mutableListOf<Any?>()
        args.forEach { array ->
            if (array is Iterable<*>) result.addAll(array)
        }
        return result
    }

    // ---- JS value semantics ----

    internal fun jsTruthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Number -> {
            val d = v.toDouble()
            d != 0.0 && !d.isNaN()
        }
        is String -> v.isNotEmpty()
        else -> true
    }

    internal fun toNumber(v: Any?): Double = when (v) {
        is Number -> v.toDouble()
        is Boolean -> if (v) 1.0 else 0.0
        is String -> {
            val t = v.trim()
            if (t.isEmpty()) 0.0 else t.toDoubleOrNull() ?: Double.NaN
        }
        null -> 0.0
        else -> Double.NaN
    }

    internal fun jsStringify(v: Any?): String = when (v) {
        null -> "null"
        is String -> v
        is Boolean -> if (v) "true" else "false"
        is Number -> {
            val d = v.toDouble()
            if (!d.isNaN() && !d.isInfinite() && d == kotlin.math.floor(d) &&
                d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble()
            ) {
                d.toLong().toString()
            } else {
                d.toString()
            }
        }
        else -> v.toString()
    }

    private fun numResult(d: Double): Any =
        if (!d.isNaN() && !d.isInfinite() && d == kotlin.math.floor(d) &&
            d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble()
        ) {
            d.toLong()
        } else {
            d
        }

    private fun toInt32(v: Any?): Int {
        val d = toNumber(v)
        if (d.isNaN() || d.isInfinite()) return 0
        return d.toLong().toInt()
    }

    internal fun op(args: List<Any?>): Any? {
        if (args.isEmpty()) return null
        val operator = args[0] as? String ?: return null
        return when (args.size) {
            2 -> unaryOp(operator, args[1])
            3 -> binaryOp(operator, args[1], args[2])
            4 -> if (operator == "?:") {
                if (jsTruthy(args[1])) args[2] else args[3]
            } else {
                null
            }
            else -> null
        }
    }

    private fun unaryOp(operator: String, a: Any?): Any? = when (operator) {
        "+" -> numResult(toNumber(a))
        "-" -> numResult(-toNumber(a))
        "~" -> toInt32(a).inv().toLong()
        "!" -> !jsTruthy(a)
        else -> null
    }

    private fun binaryOp(operator: String, a: Any?, b: Any?): Any? = when (operator) {
        "+" -> if (a is String || b is String) {
            jsStringify(a) + jsStringify(b)
        } else {
            numResult(toNumber(a) + toNumber(b))
        }
        "-" -> numResult(toNumber(a) - toNumber(b))
        "/" -> numResult(toNumber(a) / toNumber(b))
        "*" -> numResult(toNumber(a) * toNumber(b))
        "%" -> numResult(toNumber(a) % toNumber(b))
        "**" -> numResult(Math.pow(toNumber(a), toNumber(b)))
        "==" -> looseEquals(a, b)
        "!=" -> !looseEquals(a, b)
        "===" -> strictEquals(a, b)
        "!==" -> !strictEquals(a, b)
        "<" -> compareOp(a, b) < 0
        "<=" -> compareOp(a, b) <= 0
        ">" -> compareOp(a, b) > 0
        ">=" -> compareOp(a, b) >= 0
        "<<" -> (toInt32(a) shl toInt32(b)).toLong()
        ">>" -> (toInt32(a) shr toInt32(b)).toLong()
        ">>>" -> (toInt32(a).toLong() and 0xFFFFFFFFL ushr toInt32(b)).let {
            if (it <= Long.MAX_VALUE) it else it.toDouble()
        }
        "&" -> (toInt32(a) and toInt32(b)).toLong()
        "|" -> (toInt32(a) or toInt32(b)).toLong()
        "^" -> (toInt32(a) xor toInt32(b)).toLong()
        "&&" -> if (jsTruthy(a)) b else a
        "||" -> if (jsTruthy(a)) a else b
        else -> null
    }

    private fun looseEquals(a: Any?, b: Any?): Boolean {
        if (a == null || b == null) return a == b
        if (a is Boolean || b is Boolean) return toNumber(a) == toNumber(b)
        if (a is Number && b is Number) return toNumber(a) == toNumber(b)
        if (a is Number && b is String || a is String && b is Number) {
            val n = toNumber(if (a is Number) b else a)
            return !n.isNaN() && n == toNumber(if (a is Number) a else b)
        }
        return a == b
    }

    private fun strictEquals(a: Any?, b: Any?): Boolean {
        if (a == null || b == null) return a == b
        if (a is Number && b is Number) return toNumber(a) == toNumber(b)
        if (a::class != b::class) return false
        return a == b
    }

    private fun compareOp(a: Any?, b: Any?): Int {
        if (a is String && b is String) return a.compareTo(b)
        val x = toNumber(a)
        val y = toNumber(b)
        if (x.isNaN() || y.isNaN()) return -2
        return x.compareTo(y)
    }

    // ---- scope state ----

    private fun stateGet(args: List<Any?>): Any? {
        val key = args.getOrNull(0) as? String ?: return null
        val stack = state().stack
        for (i in stack.size - 1 downTo 0) {
            if (stack[i].containsKey(key)) return stack[i][key]
        }
        return null
    }

    private fun stateSet(args: List<Any?>, options: Options): Any {
        val stack = state().stack
        when (args.size) {
            1 -> {
                val key = args[0] as? String ?: return ""
                stack.last()[key] = blockString(options, null)
            }
            2 -> {
                val key = args[0] as? String ?: return ""
                stack.last()[key] = args[1]
            }
        }
        return ""
    }

    private fun scope(args: List<Any?>, options: Options): Any? {
        val stack = state().stack
        stack.addLast(mutableMapOf())
        try {
            return options.fn(args.getOrNull(0))
        } finally {
            if (stack.size > 1) stack.removeLast()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun property(args: List<Any?>): Any? {
        if (args.isEmpty()) return null
        return try {
            var value = args[0]
            for (i in 1 until args.size) {
                val key = args[i]
                value = when {
                    value is Map<*, *> && key is String -> (value as Map<String, Any?>)[key]
                    value is List<*> && key == "length" -> value.size
                    value is List<*> && key is Number -> value.getOrNull(key.toInt())
                    value is String && key == "length" -> value.length
                    value == null -> throw IllegalArgumentException("null")
                    else -> return null
                }
            }
            value
        } catch (_: Exception) {
            null
        }
    }

    private fun jsTypeof(v: Any?): String = when (v) {
        null -> "object"
        is String -> "string"
        is Number -> "number"
        is Boolean -> "boolean"
        else -> "object"
    }

    private fun joinHelper(args: List<Any?>): Any {
        if (args.isEmpty()) return ""
        val separator = args[0]?.toString() ?: ""
        val parts = mutableListOf<String>()
        args.drop(1).forEach { item ->
            if (item is Iterable<*>) {
                item.forEach { parts.add(if (it == null) "" else jsStringify(it)) }
            } else if (item != null) {
                parts.add(jsStringify(item))
            }
        }
        return parts.joinToString(separator)
    }

    private fun pitchCategories(args: List<Any?>): Any {
        val data = args.getOrNull(0) as? Map<*, *> ?: return emptyList<String>()
        val definition = data["definition"] as? Map<*, *> ?: return emptyList<String>()
        if (definition["type"] != "term") return emptyList<String>()
        val expressions = (definition["expressions"] as? List<*>)?.mapNotNull { it as? Map<*, *> }
            ?: emptyList()
        val groups = (data["pitches"] as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()
        val categories = LinkedHashSet<String>()
        expressions.forEach { expression ->
            val wordClasses = ((expression["wordClasses"] as? List<*>)?.mapNotNull { it as? String })
                ?: emptyList()
            val isVerbOrAdjective = JapaneseText.isNonNounVerbOrAdjective(wordClasses)
            val reading = expression["reading"] as? String ?: ""
            groups.forEach { group ->
                ((group["pitches"] as? List<*>)?.mapNotNull { it as? Map<*, *> })?.forEach { pitch ->
                    val positions = pitch["positions"]
                    val list = when (positions) {
                        is Number -> listOf(positions.toInt())
                        is List<*> -> positions.mapNotNull { (it as? Number)?.toInt() }
                        else -> emptyList()
                    }
                    list.forEach { pos ->
                        JapaneseText.getPitchCategory(reading, pos, isVerbOrAdjective)?.let {
                            categories.add(it)
                        }
                    }
                }
            }
        }
        return categories.toList()
    }

    // ---- glossary formatting ----

    private fun glossaryDictionary(args: List<Any?>): String =
        args.getOrNull(0) as? String ?: ""

    private fun formatGlossary(args: List<Any?>): Any {
        val dictionary = glossaryDictionary(args)
        val content = args.getOrNull(1) ?: return ""
        if (content is String) return safe(AnkiTemplateHtml.multiline(content))
        if (content !is Map<*, *>) return ""
        return when (content["type"] as? String) {
            "image", null -> {
                // Bare image-shaped maps fall through to the node renderer;
                // typed images render with pre-resolved media.
                if (content["type"] == "image" || content.containsKey("tag")) {
                    safe(
                        AnkiTemplateHtml.renderGlossItem(dictionary, content) { d, p ->
                            state().mediaBytes[MediaKey(d, p)]
                        } ?: ""
                    )
                } else {
                    ""
                }
            }
            "structured-content", "text" -> safe(
                AnkiTemplateHtml.renderGlossItem(dictionary, content) { _, _ -> null } ?: ""
            )
            else -> ""
        }
    }

    private fun formatGlossaryPlain(args: List<Any?>): Any {
        val dictionary = glossaryDictionary(args)
        val content = args.getOrNull(1) ?: return ""
        if (content is String) return safe(AnkiTemplateHtml.escapeText(content))
        if (content !is Map<*, *>) return ""
        return when (content["type"] as? String) {
            "image" -> ""
            "structured-content" -> {
                val strings = AnkiTemplateHtml.extractGlossaryStrings(content["content"])
                if (strings.isNotEmpty()) {
                    safe(strings.joinToString("<br>\n"))
                } else {
                    val html = AnkiTemplateHtml.renderGlossItem(dictionary, content) { _, _ -> null } ?: ""
                    safe(AnkiTemplateHtml.textify(html))
                }
            }
            "text" -> safe(AnkiTemplateHtml.escapeText(content["text"] as? String ?: ""))
            else -> ""
        }
    }

    // ---- media (Phase 1: dictionaryMedia pre-resolved; the rest empty) ----

    @Suppress("UNCHECKED_CAST")
    private fun rootMedia(): Map<String, Any?> {
        val root = state().root
        return root["media"] as? Map<String, Any?> ?: emptyMap()
    }

    private fun hasMedia(args: List<Any?>, options: Options): Any {
        val media = rootMedia()
        val type = args.getOrNull(0) as? String ?: return false
        return when (type) {
            "audio", "screenshot", "clipboardImage", "clipboardText", "popupSelectionText" ->
                media[type] != null
            "textFurigana", "textFuriganaPlain" -> {
                val text = args.getOrNull(1) as? String ?: return false
                val readingMode = normalizeReadingMode(options.hash["readingMode"])
                (((media["textFurigana"] as? List<*>)?.mapNotNull { it as? Map<*, *> }
                    ?: emptyList()).any { entry ->
                    entry["text"] == text && entry["readingMode"] == readingMode
                })
            }
            "dictionaryMedia" -> {
                val path = args.getOrNull(1) as? String ?: return false
                val dictionary = options.hash["dictionary"] as? String ?: return false
                (((media["dictionaryMedia"] as? Map<*, *>)?.get(dictionary) as? Map<*, *>)
                    ?.containsKey(path) == true)
            }
            else -> false
        }
    }

    private fun getMedia(args: List<Any?>, options: Options): Any {
        val media = rootMedia()
        val type = args.getOrNull(0) as? String ?: return ""
        val value: String? = when (type) {
            "audio", "screenshot", "clipboardImage", "clipboardText", "popupSelectionText" ->
                (media[type] as? Map<*, *>)?.get("value") as? String
            "textFurigana", "textFuriganaPlain" -> {
                val text = args.getOrNull(1) as? String ?: return defaultMedia(options)
                val readingMode = normalizeReadingMode(options.hash["readingMode"])
                val format = if (type == "textFurigana") "furiganaHtml" else "furiganaPlain"
                (((media["textFurigana"] as? List<*>)?.mapNotNull { it as? Map<*, *> }
                    ?: emptyList()).firstOrNull { entry ->
                    entry["text"] == text && entry["readingMode"] == readingMode
                })?.get(format) as? String
            }
            "dictionaryMedia" -> {
                val path = args.getOrNull(1) as? String ?: return defaultMedia(options)
                val dictionary = options.hash["dictionary"] as? String ?: return defaultMedia(options)
                (((media["dictionaryMedia"] as? Map<*, *>)?.get(dictionary) as? Map<*, *>)
                    ?.get(path) as? Map<*, *>)?.get("value") as? String
            }
            else -> null
        }
        if (value != null) {
            val escape = options.hash["escape"] as? Boolean ?: true
            val out = if (escape) yomitanEscape(value) else value
            return out.replace("\n", "<br>\n")
        }
        return defaultMedia(options)
    }

    private fun defaultMedia(options: Options): String {
        val default = options.hash["default"]
        return if (default is String) default else ""
    }

    private fun normalizeReadingMode(value: Any?): String? = when (value) {
        "hiragana", "katakana" -> value as String
        else -> null
    }

    private fun yomitanEscape(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#x27;")
                '`' -> append("&#x60;")
                '=' -> append("&#x3D;")
                else -> append(c)
            }
        }
    }

    // ---- pronunciation ----

    private fun pronunciation(args: List<Any?>, options: Options): Any {
        val hash = options.hash
        val reading = hash["reading"] as? String ?: return ""
        if (reading.isEmpty()) return ""
        val rawPositions = hash["pitchPositions"] ?: return ""
        val positions = (rawPositions as? Number)?.toInt() ?: return ""
        val morae = JapaneseText.getKanaMorae(reading)
        return when (hash["format"] as? String) {
            "text" -> safe(AnkiTemplateHtml.pronunciationText(morae, positions))
            "graph" -> safe(AnkiTemplateHtml.pronunciationGraph(morae, positions))
            "graph-jj" -> safe(AnkiTemplateHtml.pronunciationGraphJJ(morae, positions))
            "position" -> safe(AnkiTemplateHtml.downstepNotation(positions))
            else -> ""
        }
    }

    private fun hiragana(args: List<Any?>, options: Options): Any {
        val keepMarks = options.hash["keepProlongedSoundMarks"] as? Boolean ?: false
        val value = if (args.isNotEmpty()) args[0] else blockString(options, null)
        return if (value is String) JapaneseText.convertKatakanaToHiragana(value, keepMarks) else ""
    }

    private fun katakana(args: List<Any?>, options: Options): Any {
        val value = if (args.isNotEmpty()) args[0] else blockString(options, null)
        return if (value is String) JapaneseText.convertHiraganaToKatakana(value) else ""
    }
}
