package app.mangajisho.dictionary

import de.manhhao.hoshi.LookupResult

/**
 * Assembles the full HTML page for search results, mirroring Yomitan's
 * `DisplayGenerator` DOM 1:1 (`ext/templates-display.html`):
 *
 * - entry with `data-definition/frequency/pronunciation-count` (Yomitan's CSS
 *   hides empty sections via these attributes);
 * - headword with furigana ruby (`distributeFurigana`), kanji links, reading
 *   container, headword tags, search tags and inflection rule chains;
 * - frequencies as nested `frequency-group-item` > `term-frequency-item` tags
 *   with ruby disambiguation and `, `-separated value lists;
 * - pronunciations as `pronunciation-group` > `ul.pronunciation-list` >
 *   `li.pronunciation` with tag list, disambiguation list and
 *   text → downstep-notation → graph representation (that order, like Yomitan);
 * - one `definition-item` per glossary entry with definition tags, dictionary
 *   tag, and one `gloss-item` (separator + content) per glossary element.
 *
 * Styling works like Yomitan's `Display._getCustomCss`: the base stylesheet
 * below (ported from Yomitan's `display.css` / `display-pronunciation.css` /
 * `structured-content.css`) always applies, and each dictionary's own
 * `styles.css` is appended afterwards, **scoped under
 * `[data-dictionary="<title>"]`** via CSS nesting — so a dictionary's CSS
 * styles exactly its own entries and falls back to the base defaults when the
 * dictionary ships no CSS.
 */
object ResultPageBuilder {

    suspend fun build(
        results: List<LookupResult>,
        dictionaryCss: Map<String, String>,
        tagResolver: (dictName: String, tagName: String) -> DictionaryTagInfo?,
        dictionaryMeta: (dictName: String) -> List<String>,
        darkMode: Boolean,
        backgroundColor: String,
        mediaLoader: suspend (dictName: String, path: String) -> ByteArray?,
        // Null (default) = no Anki HTML emitted; the page is byte-identical to
        // before. Hosts pass a context to render per-entry add buttons.
        anki: app.mangajisho.anki.AnkiRenderContext? = null,
        // When true every entry gets a play-audio button to the right of the
        // Anki buttons (same `.actions` row, Yomitan's play-audio position).
        audioEnabled: Boolean = false,
        // Debug button left of the Anki buttons: opens the per-source audio
        // debug view (all endpoints, playable).
        audioDebug: Boolean = false,
        // Per-entry audio playback states (spinner while loading, crossed
        // speaker on failure). Empty = all idle.
        audioStates: Map<Int, app.mangajisho.audio.AudioButtonRenderer.AudioPlayState> = emptyMap(),
        // Per-dictionary script trust (verbatim glossary hrefs for opted-in
        // dictionaries; everything else is sanitized). Default strips all.
        scriptsAllowed: (dictName: String) -> Boolean = { false }
    ): String {
        val scopedCss = StringBuilder()
        dictionaryCss.forEach { (dictName, css) ->
            if (css.isBlank()) return@forEach
            scopedCss.append("[data-dictionary=\"").append(escapeCssString(dictName)).append("\"] {\n")
            scopedCss.append(GlossaryHtmlRenderer.sanitizeDictionaryCss(css))
            scopedCss.append("\n}\n")
        }

        val body = StringBuilder()
        val metaCache = HashMap<String, List<String>>()
        val cachedMeta: (String) -> List<String> = { dictName ->
            metaCache.getOrPut(dictName) { dictionaryMeta(dictName) }
        }
        results.forEachIndexed { index, result ->
            body.append(buildResult(result, index, tagResolver, cachedMeta, mediaLoader, anki, audioEnabled, audioDebug, audioStates, scriptsAllowed))
        }

        val vars = if (darkMode) darkVars(safeColor(backgroundColor)) else lightVars(safeColor(backgroundColor))

        return """
        <!DOCTYPE html>
        <html lang="ja" data-language="ja" data-frequency-display-mode="split-tags-grouped" data-term-display-mode="ruby" data-glossary-layout-mode="default" data-compact-tags="false" data-average-frequency="false" data-enable-search-tags="false" data-show-pronunciation-text="true" data-show-pronunciation-downstep-position="true" data-show-pronunciation-graph="false">
        <head>
        <meta charset="utf-8"/>
        <meta name="viewport" content="width=device-width, initial-scale=1"/>
        <style>
        :root {
            ${vars}
            --font-size-no-units: 14;
            --compact-list-separator: ' | ';
            --disambiguation-separator: ', ';
            --disambiguation-reading-separator: ':';
            --headword-separator: '、';
            --inflection-separator: '«';
            --headword-font-size-no-units: 2;
            --headword-font-size: calc(1em * var(--headword-font-size-no-units));
            --headword-reading-font-size-no-units: 0.75;
            --headword-reading-font-size: calc(var(--headword-reading-font-size-no-units) * var(--headword-font-size));
            --headword-reading-space: 0.5em;
            --headword-list-end-space: 0.5em;
            --headword-thin-border-size: calc(1em / (var(--headword-font-size-no-units) * var(--font-size-no-units)));
            --line-height-no-units: 20;
            --line-height: calc(var(--line-height-no-units) / var(--font-size-no-units));
            --thin-border-size: calc(1em / var(--font-size-no-units));
            --list-margin: 0.72em;
            --entry-horizontal-padding: 0.72em;
            --entry-vertical-padding: 0.72em;
            --list-padding1: 1.4em;
            --list-padding2: 1.4em;
            --tag-height-no-units: 20;
            --tag-height: calc(1em * var(--tag-height-no-units) / var(--font-size-no-units));
            --tag-font-size-no-units: 11;
            --tag-font-size: calc(1em * var(--tag-font-size-no-units) / var(--font-size-no-units));
            --tag-border-size-no-units: 1;
            --tag-border-size: calc(1em * (var(--tag-border-size-no-units) / var(--font-size-no-units)));
            --tag-border-style: solid;
            --tag-font-weight: bold;
            --tag-border-radius: 0.25em;
            --disambiguation-space: 0.25em;
        }
        * {
            box-sizing: border-box;
        }
        html, body {
            margin: 0;
            padding: 0;
            background: var(--background-color);
        }
        body {
            font-family: -apple-system, 'Segoe UI', Roboto, 'Noto Sans JP', sans-serif;
            font-size: 14px;
            line-height: var(--line-height);
            color: var(--text-color);
        }
        ol, ul {
            margin-top: 0;
            margin-bottom: var(--list-padding);
        }
        h2 {
            font-size: calc(1em * 1.25);
            font-weight: normal;
            margin: 0.25em 0 0;
        }
        h3 {
            font-size: 1em;
            font-weight: bold;
            margin: 0.25em 0 0.375em;
            padding: 0;
        }
        a {
            color: var(--link-color);
        }

        /* ---- Entries (display.css) ---- */
        .entry {
            padding: var(--entry-vertical-padding) var(--entry-horizontal-padding);
            position: relative;
        }
        .entry + .entry {
            border-top: var(--thin-border-size) solid var(--light-border-color);
        }
        .entry-body {
            clear: both;
        }
        .entry[data-definition-count='0'] .entry-body-section[data-section-type=definitions],
        .entry[data-frequency-count='0'] .entry-body-section[data-section-type=frequencies],
        .entry[data-pronunciation-count='0'] .entry-body-section[data-section-type=pronunciations] {
            display: none;
        }

        /* ---- Inflections (display.css) ---- */
        .inflection-rule-chains {
            padding-inline-start: 0;
            list-style-type: none;
            margin: 0;
        }
        .inflection-rule-chain {
            color: var(--reason-text-color);
        }
        .inflection-rule-chain:empty {
            display: none;
        }
        .inflection-rule-chain>.inflection+.inflection-separator+.inflection::before {
            content: var(--inflection-separator);
            padding: 0 0.25em;
        }
        .inflection-source-icon {
            display: inline-block;
            white-space: nowrap;
            text-align: center;
            width: 1.4em;
            margin-right: 0.2em;
        }
        .inflection-source-icon[data-inflection-source='dictionary']::after {
            content: '📖';
        }
        .inflection-source-icon[data-inflection-source='algorithm']::after {
            content: '🧩';
        }
        .inflection-source-icon[data-inflection-source='both']::after {
            content: '🧩📖';
        }

        /* ---- Headwords (display.css) ---- */
        .headword-list {
            display: inline;
            margin-right: var(--headword-list-end-space);
        }
        .headword {
            --headword-current-text-color: var(--headword-text-color);
            --headword-current-reading-text-color: var(--headword-reading-text-color);
            --headword-current-furigana-text-color: var(--headword-furigana-text-color);
            --headword-current-kanji-text-color: var(--headword-kanji-text-color);
            --headword-current-kanji-border-color: var(--headword-kanji-border-color);
            display: inline-block;
        }
        .headword-details {
            display: inline;
        }
        .headword-list-details {
            display: inline;
        }
        .headword-list-tag-list {
            display: inline;
        }
        .headword-text-container {
            display: inline-block;
            margin-left: calc(-1 * var(--headword-reading-space));
        }
        .headword-term-outer {
            display: inline-block;
            position: relative;
            margin-left: var(--headword-reading-space);
        }
        .headword-reading-outer {
            display: none;
            position: relative;
            margin-left: var(--headword-reading-space);
        }
        .headword-term {
            color: var(--headword-current-text-color);
            font-size: var(--headword-font-size);
        }
        .headword-reading {
            color: var(--headword-current-reading-text-color);
            font-size: var(--headword-reading-font-size);
        }
        .headword-term>ruby>rt {
            color: var(--headword-current-furigana-text-color);
        }
        .headword-kanji-link {
            text-decoration: underline dashed var(--headword-current-kanji-border-color) var(--headword-thin-border-size);
            text-underline-offset: calc(var(--headword-font-size) / 15);
            color: var(--headword-current-kanji-text-color);
        }

        /* ---- Tags (display.css) ---- */
        .tag {
            --tag-color: var(--tag-default-background-color);
            display: inline-flex;
            flex-flow: row nowrap;
            align-items: stretch;
            border: none;
            border-right: none;
            font-size: 1em;
            min-height: var(--tag-height);
            margin: calc(1em / var(--font-size-no-units)) 0.375em calc(1em / var(--font-size-no-units)) 0;
        }
        .tag-label {
            display: flex;
            flex-flow: row nowrap;
            align-items: center;
            background-color: var(--tag-color);
            border-radius: var(--tag-border-radius);
            padding: calc(2.5em / var(--font-size-no-units)) 0.375em calc(2.5em / var(--font-size-no-units)) 0.375em;
            color: var(--tag-text-color);
        }
        .tag-label-content {
            display: block;
            font-size: var(--tag-font-size);
            font-weight: var(--tag-font-weight);
        }
        .tag-body {
            display: flex;
            flex-flow: row nowrap;
            align-items: center;
            position: relative;
            padding: 0 0.375em 0 0.375em;
            border-radius: var(--tag-border-radius);
            border-top-left-radius: 0;
            border-bottom-left-radius: 0;
        }
        .tag-body::before {
            content: '';
            display: block;
            position: absolute;
            left: 0;
            top: 0;
            bottom: 0;
            right: 0;
            border-radius: var(--tag-border-radius);
            border-top-left-radius: 0;
            border-bottom-left-radius: 0;
            border: var(--tag-border-size) var(--tag-border-style) var(--tag-color);
            border-left: none;
            pointer-events: none;
        }
        .tag-body-content {
            display: block;
            position: relative;
        }
        .tag:not(.tag-has-body)>.tag-body {
            display: none;
        }
        .tag.tag-has-body>.tag-label {
            border-top-right-radius: 0;
            border-bottom-right-radius: 0;
        }
        .tag[data-category=name] {
            --tag-color: var(--tag-name-background-color);
        }
        .tag[data-category=expression] {
            --tag-color: var(--tag-expression-background-color);
        }
        .tag[data-category=popular] {
            --tag-color: var(--tag-popular-background-color);
        }
        .tag[data-category=frequent] {
            --tag-color: var(--tag-frequent-background-color);
        }
        .tag[data-category=archaism] {
            --tag-color: var(--tag-archaism-background-color);
        }
        .tag[data-category=dictionary] {
            --tag-color: var(--tag-dictionary-background-color);
        }
        .tag[data-category=frequency] {
            --tag-color: var(--tag-frequency-background-color);
        }
        .tag[data-category=partOfSpeech] {
            --tag-color: var(--tag-part-of-speech-background-color);
        }
        .tag[data-category=search] {
            --tag-color: var(--tag-search-background-color);
        }
        .tag[data-category=pronunciation-dictionary] {
            --tag-color: var(--tag-pronunciation-dictionary-background-color);
        }

        /* ---- Definitions (display.css) ---- */
        .definition-list {
            margin: 0;
            padding: 0 0 0 var(--list-padding1);
            list-style-type: decimal;
        }
        .definition-list[data-count='0'],
        .definition-list[data-count='1'] {
            padding-left: 0;
            list-style-type: none;
        }
        .gloss-list {
            margin: 0;
            padding: 0 0 0 var(--list-padding2);
            list-style-type: circle;
        }
        .gloss-list[data-count='0'],
        .gloss-list[data-count='1'] {
            padding-left: 0;
            list-style-type: none;
        }
        .definition-item::marker,
        .gloss-item::marker {
            color: var(--text-color-light3);
        }
        .gloss-content {
            display: block;
            white-space: pre-line;
        }
        .definition-disambiguation-list {
            color: var(--text-color-light3);
            padding-right: var(--disambiguation-space);
        }
        .definition-disambiguation-list[data-count='0'] {
            display: none;
        }
        .definition-disambiguation+.definition-disambiguation::before {
            content: var(--disambiguation-separator);
        }
        .gloss-separator,
        .inflection-separator {
            display: inline;
            font-size: 0;
            opacity: 0;
            white-space: pre-wrap;
        }
        .gloss-separator {
            display: none;
        }
        .definition-item {
            display: list-item;
            position: relative;
        }
        .definition-item-inner {
            display: flex;
            flex-flow: row nowrap;
        }
        .definition-item-content {
            width: 100%;
            flex: 1 1 auto;
        }

        /* ---- Frequencies (display.css) ---- */
        .frequency-group-item {
            display: inline;
        }
        .frequency-item {
            display: inline;
        }
        .frequency-disambiguation {
            color: var(--text-color-light3);
            padding-right: var(--disambiguation-space);
        }
        .frequency-disambiguation-separator::before {
            content: var(--disambiguation-reading-separator);
        }
        .frequency-disambiguation-reading {
            display: inline;
            font-size: 1em;
        }
        .frequency-body::after {
            white-space: pre-wrap;
            display: inline;
            color: var(--text-color-light3);
        }
        .entry[data-unique-term-count='1'] .frequency-item[data-has-reading=false] .frequency-disambiguation,
        .entry[data-unique-reading-count='1'][data-unique-term-count='1'] .frequency-disambiguation,
        .frequency-item[data-reading-is-same=true] .frequency-disambiguation-separator,
        .frequency-item[data-reading-is-same=true] .frequency-disambiguation-reading,
        .frequency-item[data-has-reading=false] .frequency-disambiguation-separator,
        .frequency-item[data-has-reading=false] .frequency-disambiguation-reading,
        .entry[data-unique-term-count='1'] .frequency-disambiguation-separator,
        .entry[data-unique-term-count='1'] .frequency-disambiguation-term,
        .entry[data-unique-reading-count='1'] .frequency-disambiguation-separator,
        .entry[data-unique-reading-count='1'] .frequency-disambiguation-reading {
            display: none;
        }
        :root[data-frequency-display-mode=tags] .frequency-group-tag,
        :root[data-frequency-display-mode=split-tags] .frequency-group-tag {
            margin: 0;
            display: inline;
            min-height: auto;
        }
        :root[data-frequency-display-mode=tags] .frequency-group-tag>.tag-label,
        :root[data-frequency-display-mode=split-tags] .frequency-group-tag>.tag-label {
            display: none;
        }
        :root[data-frequency-display-mode=tags] .frequency-group-tag>.tag-body,
        :root[data-frequency-display-mode=split-tags] .frequency-group-tag>.tag-body {
            display: inline;
            padding: 0;
        }
        :root[data-frequency-display-mode=tags] .frequency-group-tag>.tag-body::before,
        :root[data-frequency-display-mode=split-tags] .frequency-group-tag>.tag-body::before {
            display: none;
        }
        :root[data-frequency-display-mode=tags] .frequency-list,
        :root[data-frequency-display-mode=split-tags] .frequency-list {
            display: inline;
        }
        :root[data-frequency-display-mode=list] .frequency-tag,
        :root[data-frequency-display-mode=inline-list] .frequency-tag,
        :root[data-frequency-display-mode=tags-grouped] .frequency-tag,
        :root[data-frequency-display-mode=split-tags-grouped] .frequency-tag {
            margin: 0;
            display: inline;
            min-height: auto;
        }
        :root[data-frequency-display-mode=list] .frequency-tag>.tag-label,
        :root[data-frequency-display-mode=inline-list] .frequency-tag>.tag-label,
        :root[data-frequency-display-mode=tags-grouped] .frequency-tag>.tag-label,
        :root[data-frequency-display-mode=split-tags-grouped] .frequency-tag>.tag-label {
            display: none;
        }
        :root[data-frequency-display-mode=list] .frequency-tag>.tag-body,
        :root[data-frequency-display-mode=inline-list] .frequency-tag>.tag-body,
        :root[data-frequency-display-mode=tags-grouped] .frequency-tag>.tag-body,
        :root[data-frequency-display-mode=split-tags-grouped] .frequency-tag>.tag-body {
            display: inline;
            padding: 0;
        }
        :root[data-frequency-display-mode=list] .frequency-tag>.tag-body::before,
        :root[data-frequency-display-mode=inline-list] .frequency-tag>.tag-body::before,
        :root[data-frequency-display-mode=tags-grouped] .frequency-tag>.tag-body::before,
        :root[data-frequency-display-mode=split-tags-grouped] .frequency-tag>.tag-body::before {
            display: none;
        }
        :root[data-frequency-display-mode=list] .frequency-body,
        :root[data-frequency-display-mode=inline-list] .frequency-body,
        :root[data-frequency-display-mode=tags-grouped] .frequency-body,
        :root[data-frequency-display-mode=split-tags-grouped] .frequency-body {
            display: inline-block;
        }
        :root[data-frequency-display-mode=inline-list] .frequency-item:not(:last-child)>.frequency-tag>.tag-body>.frequency-body::after,
        :root[data-frequency-display-mode=tags-grouped] .frequency-item:not(:last-child)>.frequency-tag>.tag-body>.frequency-body::after,
        :root[data-frequency-display-mode=split-tags-grouped] .frequency-item:not(:last-child)>.frequency-tag>.tag-body>.frequency-body::after {
            content: var(--compact-list-separator);
        }
        :root[data-frequency-display-mode=list] .frequency-group-tag>.tag-body::before,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-tag>.tag-body::before,
        :root[data-frequency-display-mode=inline-list] .frequency-group-tag>.tag-body::before {
            display: none;
        }
        :root[data-frequency-display-mode=list] .frequency-group-tag.tag.tag-has-body>.tag-label,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-tag.tag.tag-has-body>.tag-label,
        :root[data-frequency-display-mode=inline-list] .frequency-group-tag.tag.tag-has-body>.tag-label {
            border-radius: var(--tag-border-radius);
        }
        :root[data-frequency-display-mode=tags] .frequency-tag>.tag-body::before {
            display: none;
        }
        :root[data-frequency-display-mode=tags] .frequency-tag>.tag-body {
            background-color: var(--tag-color);
            padding-left: 0;
        }
        :root[data-frequency-display-mode=tags] .frequency-body {
            font-size: var(--tag-font-size);
            font-weight: var(--tag-font-weight);
            color: var(--tag-text-color);
        }
        :root[data-frequency-display-mode=tags] .frequency-tag>.tag-label>.tag-label-content::after {
            content: ':';
        }
        :root[data-frequency-display-mode=tags-grouped] .frequency-group-tag>.tag-body::before {
            display: none;
        }
        :root[data-frequency-display-mode=tags-grouped] .frequency-group-tag>.tag-body {
            background-color: var(--tag-color);
            padding-left: 0;
        }
        :root[data-frequency-display-mode=tags-grouped] .frequency-list {
            font-size: var(--tag-font-size);
            font-weight: var(--tag-font-weight);
            color: var(--tag-text-color);
        }
        :root[data-frequency-display-mode=tags-grouped] .frequency-group-tag>.tag-label>.tag-label-content::after {
            content: ':';
        }
        :root[data-frequency-display-mode=tags] .frequency-disambiguation,
        :root[data-frequency-display-mode=tags-grouped] .frequency-disambiguation,
        :root[data-frequency-display-mode=tags] .frequency-body::after,
        :root[data-frequency-display-mode=tags-grouped] .frequency-body::after {
            color: inherit;
            font-weight: normal;
            opacity: 0.75;
        }
        :root[data-frequency-display-mode=list-bordered] .tag-body {
            display: inline;
            padding: 0;
        }
        :root[data-frequency-display-mode=list] .frequency-group-list,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-list {
            list-style-type: decimal;
            padding: 0 0 0 var(--list-padding1);
        }
        :root[data-frequency-display-mode=list] .frequency-group-item,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-item {
            display: list-item;
        }
        :root[data-frequency-display-mode=list] .frequency-group-item::marker,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-item::marker {
            color: var(--text-color-light3);
        }
        :root[data-frequency-display-mode=list] .frequency-group-tag,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-tag {
            display: block;
            min-height: auto;
        }
        :root[data-frequency-display-mode=list] .frequency-group-tag>.tag-label {
            display: inline-flex;
        }
        :root[data-frequency-display-mode=list-bordered] .frequency-group-tag>.tag-label {
            display: none;
        }
        :root[data-frequency-display-mode=list-bordered] .frequency-body {
            padding: 0 0.375em;
        }
        :root[data-frequency-display-mode=list] .frequency-list,
        :root[data-frequency-display-mode=list-bordered] .frequency-list {
            list-style-type: circle;
            padding: 0 0 0 var(--list-padding2);
        }
        :root[data-frequency-display-mode=list] .frequency-item,
        :root[data-frequency-display-mode=list-bordered] .frequency-item {
            display: list-item;
        }
        :root[data-frequency-display-mode=list] .frequency-item::marker,
        :root[data-frequency-display-mode=list-bordered] .frequency-item::marker {
            color: var(--text-color-light3);
        }
        :root[data-frequency-display-mode=list] .frequency-group-list[data-count='1'],
        :root[data-frequency-display-mode=list-bordered] .frequency-group-list[data-count='1'] {
            list-style-type: none;
            padding-left: 0;
        }
        :root[data-frequency-display-mode=list] .frequency-group-list[data-count='1']>.frequency-group-item,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-list[data-count='1']>.frequency-group-item {
            display: inline;
        }
        :root[data-frequency-display-mode=list] .frequency-group-item[data-count='1']>.frequency-group-tag>.tag-body,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-item[data-count='1']>.frequency-group-tag>.tag-body {
            display: inline-flex;
        }
        :root[data-frequency-display-mode=list] .frequency-group-item[data-count='1']>.frequency-group-tag>.tag-body>.frequency-body,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-item[data-count='1']>.frequency-group-tag>.tag-body>.frequency-body {
            display: inline;
        }
        :root[data-frequency-display-mode=list] .frequency-group-item[data-count='1'] .frequency-list,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-item[data-count='1'] .frequency-list {
            list-style-type: none;
            padding-left: 0;
        }
        :root[data-frequency-display-mode=list] .frequency-group-item[data-count='1'] .frequency-item,
        :root[data-frequency-display-mode=list-bordered] .frequency-group-item[data-count='1'] .frequency-item {
            display: inline;
        }

        /* ---- Pitch accent (display.css + display-pronunciation.css) ---- */
        .pronunciation-group-list {
            margin: 0;
            padding: 0 0 0 var(--list-padding1);
            list-style-type: decimal;
        }
        .pronunciation-group-list[data-count='0'],
        .pronunciation-group-list[data-count='1'] {
            padding-left: 0;
            list-style-type: none;
        }
        .pronunciation-list {
            margin: 0;
            padding: 0 0 0 var(--list-padding2);
            list-style-type: circle;
            display: block;
        }
        .pronunciation-list[data-count='0'],
        .pronunciation-list[data-count='1'] {
            padding-left: 0;
            list-style-type: none;
            display: inline;
        }
        .pronunciation-group::marker,
        .pronunciation::marker {
            color: var(--text-color-light3);
        }
        .pronunciation {
            display: list-item;
            line-height: 1.5;
        }
        .pronunciation-list[data-count='0'] .pronunciation,
        .pronunciation-list[data-count='1'] .pronunciation {
            display: inline;
        }
        .pronunciation-group-tag-list {
            margin-right: 0.375em;
        }
        .pronunciation-disambiguation-list {
            color: var(--text-color-light3);
            padding-right: var(--disambiguation-space);
        }
        .pronunciation-disambiguation+.pronunciation-disambiguation::before {
            content: var(--disambiguation-separator);
        }
        .pronunciation-downstep-notation {
            display: inline;
        }
        .pronunciation-text {
            display: inline;
        }
        .pronunciation-mora {
            display: inline-block;
            position: relative;
        }
        .pronunciation-mora-line {
            border-color: var(--pronunciation-annotation-color);
        }
        .pronunciation-mora[data-pitch=high]>.pronunciation-mora-line {
            display: block;
            user-select: none;
            pointer-events: none;
            position: absolute;
            top: 0.1em;
            left: 0;
            right: 0;
            height: 0;
            border-top-width: 0.1em;
            border-top-style: solid;
        }
        .pronunciation-mora[data-pitch=high][data-pitch-next=low]>.pronunciation-mora-line {
            right: -0.1em;
            height: 0.4em;
            border-right-width: 0.1em;
            border-right-style: solid;
        }
        .pronunciation-mora[data-pitch=high][data-pitch-next=low] {
            padding-right: 0.1em;
            margin-right: 0.1em;
        }
        .pronunciation-character {
            display: inline;
        }
        .pronunciation-graph {
            display: inline-block;
            vertical-align: middle;
            height: 1.5em;
        }
        .pronunciation-graph-line,
        .pronunciation-graph-line-tail {
            fill: none;
            stroke: var(--pronunciation-annotation-color);
            stroke-width: 5;
        }
        .pronunciation-graph-line-tail {
            stroke-dasharray: 5 5;
        }
        .pronunciation-graph-dot {
            fill: var(--pronunciation-annotation-color);
            stroke: var(--pronunciation-annotation-color);
            stroke-width: 5;
        }
        .pronunciation-graph-dot-downstep1 {
            fill: none;
            stroke: var(--pronunciation-annotation-color);
            stroke-width: 5;
        }
        .pronunciation-graph-dot-downstep2 {
            fill: var(--pronunciation-annotation-color);
        }
        .pronunciation-graph-triangle {
            fill: none;
            stroke: var(--pronunciation-annotation-color);
            stroke-width: 5;
        }

        /* ---- Conditional styles (display.css) ---- */
        :root:not([data-enable-search-tags=true]) .tag[data-category=search] {
            display: none;
        }
        :root[data-compact-tags=true] .tag[data-redundant=true] {
            display: none;
        }
        :root[data-average-frequency=true] .frequency-group-item:not([data-details='Average']) {
            display: none;
        }
        :root[data-average-frequency=false] .frequency-group-item[data-details='Average'] {
            display: none;
        }
        :root[data-show-pronunciation-text=false] .pronunciation[data-pronunciation-type=pitch-accent]>.pronunciation-representation-list>.pronunciation-text-container {
            display: none;
        }
        :root[data-show-pronunciation-downstep-position=false] .pronunciation-downstep-notation-container {
            display: none;
        }
        :root[data-show-pronunciation-graph=false] .pronunciation-graph-container {
            display: none;
        }

        /* ---- Structured content (structured-content.css) ---- */
        .gloss-image-container {
            display: inline-block;
            white-space: nowrap;
            max-width: 100%;
            max-height: 100vh;
            position: relative;
            vertical-align: top;
            line-height: 0;
            font-size: calc(1em / var(--font-size-no-units));
            overflow: hidden;
        }
        .gloss-image-link[data-background=true]>.gloss-image-container {
            background-color: var(--gloss-image-background-color);
        }
        .gloss-image-link {
            cursor: inherit;
            color: var(--accent-color);
            display: inline-block;
            position: relative;
            line-height: 1;
            max-width: 100%;
        }
        .gloss-image-container-overlay {
            position: absolute;
            left: 0;
            top: 0;
            width: 100%;
            height: 100%;
            font-size: calc(1em * var(--font-size-no-units));
            line-height: var(--line-height);
            display: table;
            table-layout: fixed;
            white-space: normal;
            color: var(--text-color-light3);
        }
        .gloss-image-link[data-image-load-state=load-error] .gloss-image-container-overlay::after {
            content: 'Image failed to load';
            display: table-cell;
            width: 100%;
            height: 100%;
            vertical-align: middle;
            text-align: center;
            padding: 0.25em;
        }
        .gloss-image-background {
            position: absolute;
            left: 0;
            top: 0;
            width: 100%;
            height: 100%;
            display: none;
        }
        .gloss-image {
            display: inline-block;
            vertical-align: top;
            object-fit: contain;
            border: none;
            outline: none;
        }
        .gloss-image-link[data-has-aspect-ratio=true] .gloss-image {
            position: absolute;
            left: 0;
            top: 0;
            width: 100%;
            height: 100%;
        }
        .gloss-image-link[data-image-rendering=pixelated] .gloss-image {
            image-rendering: pixelated;
        }
        .gloss-image-link[data-has-aspect-ratio=true] .gloss-image-sizer {
            display: inline-block;
            width: 0;
            vertical-align: top;
            font-size: 0;
        }
        .gloss-image-link-text {
            display: none;
            line-height: var(--line-height);
        }
        .gloss-image-link-text::before {
            content: '[';
        }
        .gloss-image-link-text::after {
            content: ']';
        }
        .gloss-image-description {
            display: block;
            white-space: pre-line;
        }
        .gloss-link-text {
            vertical-align: baseline;
        }
        .gloss-link-external-icon {
            display: inline-block;
            vertical-align: middle;
            width: calc(16em / var(--font-size-no-units));
            height: calc(16em / var(--font-size-no-units));
            margin-left: 0.25em;
            background-color: var(--link-color);
            position: relative;
        }
        /* Icon mask system (mirrors Yomitan's material.css): the element's
           background color shows through the glyph mask. The external-link
           glyph below is drawn for this app (Yomitan loads /images/*.svg,
           which a WebView cannot resolve). */
        .icon {
            --icon-image: none;
            --icon-size: contain;
            -webkit-mask-repeat: no-repeat;
            -webkit-mask-position: center center;
            -webkit-mask-mode: alpha;
            -webkit-mask-size: var(--icon-size);
            -webkit-mask-image: var(--icon-image);
            mask-repeat: no-repeat;
            mask-position: center center;
            mask-mode: alpha;
            mask-size: var(--icon-size);
            mask-image: var(--icon-image);
        }
        .icon[data-icon=external-link] {
            --icon-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 16 16'%3E%3Cpath d='M7 2H2v12h12V9M9 2h5v5M14 2L7 9' stroke='black' stroke-width='2' fill='none' stroke-linecap='round' stroke-linejoin='round'/%3E%3C/svg%3E");
        }
        .gloss-sc-table-container {
            display: block;
        }
        .gloss-sc-table {
            table-layout: auto;
            border-collapse: collapse;
        }
        .gloss-sc-thead,
        .gloss-sc-tfoot,
        .gloss-sc-th {
            font-weight: bold;
            background-color: var(--background-color-dark1);
        }
        .gloss-sc-th,
        .gloss-sc-td {
            border-width: calc(1em / var(--font-size-no-units));
            border-style: solid;
            border-color: var(--text-color-light2);
            padding: 0.25em;
            vertical-align: top;
        }
        .gloss-sc-ol,
        .gloss-sc-ul {
            padding-left: var(--list-padding2);
        }
        .gloss-sc-details {
            padding-left: var(--list-padding1);
        }
        .gloss-sc-summary {
            list-style-position: outside;
        }

        /* Generic base table styling for non-structured dictionary tables.
           Many dictionaries' styles.css only set border-width and rely on a
           base stylesheet for border-style/color/collapse. */
        table {
            border-collapse: collapse;
            margin-top: 0.25em;
        }
        th,
        td {
            border: 1px solid var(--text-color);
            padding: 0.15em 0.5em;
            vertical-align: middle;
        }
        th {
            font-weight: 600;
        }

        /* ---- Anki add buttons (additive; only matches emitted containers) ----
           Yomitan position: `.actions` floats top-right of the entry header
           (see `ext/templates-display.html` + `display.css`). The buttons
           themselves are one small Material-3 "+" family: a shared plus
           glyph whose container varies per `data-icon` — each shape (circle,
           DIAMOND rotated square, ROUNDED square, SQUARE sharp square) in the
           three M3 variants (filled / tonal / outlined), plus MINIMAL (bare
           plus). NONE never reaches CSS: those formats emit no button.
           `data-mode` picks the Yomitan duplicate-state color. The row is
           dropped so the 22px buttons center vertically on the headword
           expression (Yomitan pins its smaller buttons to the header top). */
        .entry-header .actions {
            display: flex;
            flex-flow: row nowrap;
            float: right;
            margin: -0.25em;
            margin-top: calc((var(--headword-font-size) * var(--line-height) - 22px) / 2);
            position: relative;
            z-index: 1;
        }
        .entry-header .actions::after {
            clear: both;
            content: '';
            display: block;
        }
        .note-actions-container {
            display: flex;
            flex-flow: row nowrap;
            align-items: start;
            gap: 8px;
        }
        .action-button-container {
            display: flex;
            position: relative;
        }
        .mj-anki-button {
            display: inline-flex;
            align-items: center;
            justify-content: center;
            width: 22px;
            height: 22px;
            text-decoration: none;
            cursor: pointer;
            --mj-anki-color: #5cb85c;
            --mj-anki-container: rgba(92, 184, 92, 0.16);
        }
        .mj-anki-button[data-mode=add-duplicate] {
            --mj-anki-color: #aa66cc;
            --mj-anki-container: rgba(170, 102, 204, 0.16);
        }
        .mj-anki-button[data-mode=overwrite] {
            --mj-anki-color: #f0ad4e;
            --mj-anki-container: rgba(240, 173, 78, 0.18);
        }
        .mj-anki-button[data-mode=disabled] {
            --mj-anki-color: #8a8a91;
            --mj-anki-container: rgba(138, 138, 145, 0.16);
            cursor: default;
        }
        .mj-anki-button[data-mode=added] {
            --mj-anki-color: #5cb85c;
            --mj-anki-container: rgba(92, 184, 92, 0.16);
            cursor: pointer;
        }
        .mj-anki-glyph {
            width: 12px;
            height: 12px;
            display: block;
        }
        .mj-anki-button[data-icon=FILLED] {
            background-color: var(--mj-anki-color);
            border-radius: 50%;
            color: #ffffff;
        }
        .mj-anki-button[data-icon=TONAL] {
            background-color: var(--mj-anki-container);
            border-radius: 50%;
            color: var(--mj-anki-color);
        }
        .mj-anki-button[data-icon=OUTLINED] {
            border: 1.5px solid var(--mj-anki-color);
            border-radius: 50%;
            color: var(--mj-anki-color);
        }
        /* Diamond family: container is 16px + margins so the visual size
           matches the 22px circle buttons once rotated 45°. */
        .mj-anki-button[data-icon^=DIAMOND] {
            width: 16px;
            height: 16px;
            margin: 3px 4px;
            color: var(--mj-anki-color);
            border-radius: 3px;
            transform: rotate(45deg);
        }
        .mj-anki-button[data-icon^=DIAMOND] .mj-anki-glyph {
            width: 10px;
            height: 10px;
            transform: rotate(-45deg);
        }
        .mj-anki-button[data-icon=DIAMOND] {
            background-color: var(--mj-anki-container);
        }
        .mj-anki-button[data-icon=DIAMOND_FILLED] {
            background-color: var(--mj-anki-color);
            color: #ffffff;
        }
        .mj-anki-button[data-icon=DIAMOND_OUTLINED] {
            border: 1.5px solid var(--mj-anki-color);
        }
        .mj-anki-button[data-icon^=ROUNDED] {
            border-radius: 6px;
            color: var(--mj-anki-color);
        }
        .mj-anki-button[data-icon=ROUNDED] {
            background-color: var(--mj-anki-container);
        }
        .mj-anki-button[data-icon=ROUNDED_FILLED] {
            background-color: var(--mj-anki-color);
            color: #ffffff;
        }
        .mj-anki-button[data-icon=ROUNDED_OUTLINED] {
            border: 1.5px solid var(--mj-anki-color);
        }
        .mj-anki-button[data-icon^=SQUARE] {
            border-radius: 0;
            color: var(--mj-anki-color);
        }
        .mj-anki-button[data-icon=SQUARE] {
            background-color: var(--mj-anki-container);
        }
        .mj-anki-button[data-icon=SQUARE_FILLED] {
            background-color: var(--mj-anki-color);
            color: #ffffff;
        }
        .mj-anki-button[data-icon=SQUARE_OUTLINED] {
            border: 1.5px solid var(--mj-anki-color);
        }
        .mj-anki-button[data-icon=MINIMAL] {
            color: var(--mj-anki-color);
        }
        .mj-anki-button[data-icon=MINIMAL] .mj-anki-glyph {
            width: 14px;
            height: 14px;
        }
        span.mj-anki-button[data-mode=disabled] {
            opacity: 0.45;
        }
        /* ADDED stack: note-card icon, dotted connector, small add-anyway
           button (a Yomitan-style vertical mini-column). */
        .mj-anki-stack {
            display: inline-flex;
            flex-direction: column;
            align-items: center;
        }
        .mj-anki-dots {
            width: 0;
            height: 8px;
            border-left: 2px dotted var(--text-color-light3);
            margin: 1px 0;
        }
        .mj-anki-button.mj-anki-add-anyway {
            width: 18px;
            height: 18px;
        }
        .mj-anki-button.mj-anki-add-anyway .mj-anki-glyph {
            width: 10px;
            height: 10px;
        }
        /* Play-audio button: same 22px tonal circle, right of the Anki
           buttons in the same `.actions` row (Yomitan's play-audio spot). */
        .entry-header .actions {
            gap: 8px;
        }
        .audio-button-container {
            display: flex;
            position: relative;
        }
        .mj-audio-button {
            display: inline-flex;
            align-items: center;
            justify-content: center;
            width: 22px;
            height: 22px;
            text-decoration: none;
            cursor: pointer;
            background-color: rgba(128, 128, 128, 0.18);
            border-radius: 50%;
            color: var(--text-color);
            position: relative;
        }
        .mj-audio-button[data-mode=loading] {
            cursor: default;
        }
        .mj-audio-button[data-mode=error]::after {
            content: '✕';
            position: absolute;
            inset: 0;
            display: flex;
            align-items: center;
            justify-content: center;
            color: #d9534f;
            font-size: 15px;
            font-weight: bold;
            line-height: 1;
            pointer-events: none;
        }
        /* Indeterminate throbber (pure CSS, no JS): spinning ring. */
        @keyframes mj-spin {
            to { transform: rotate(360deg); }
        }
        .mj-spinner {
            width: 12px;
            height: 12px;
            display: block;
            border-radius: 50%;
            border: 2px solid rgba(128, 128, 128, 0.35);
            border-top-color: currentColor;
            animation: mj-spin 0.7s linear infinite;
        }
        .mj-anki-button[data-mode=loading] {
            cursor: default;
        }
        .mj-audio-glyph {
            width: 13px;
            height: 13px;
            display: block;
        }
        .mj-audio-debug-button {
            display: inline-flex;
            align-items: center;
            justify-content: center;
            width: 22px;
            height: 22px;
            text-decoration: none;
            cursor: pointer;
            background-color: rgba(128, 128, 128, 0.18);
            border-radius: 50%;
            color: var(--text-color);
        }
        .mj-audio-debug-glyph {
            width: 13px;
            height: 13px;
            display: block;
        }

        ${scopedCss}
        </style>
        </head>
        <body>
        ${body}
        $MJ_UI_SCRIPT
        </body>
        </html>
        """.trimIndent()
    }

    private fun lightVars(backgroundColor: String): String = """
            --background-color: ${backgroundColor};
            --gloss-image-background-color: #eeeeee;
            --link-color: #1a73e8;
            --accent-color: #1a73e8;
            --text-color: #1f1f1f;
            --reason-text-color: #777777;
            --headword-text-color: #1f1f1f;
            --headword-reading-text-color: #1f1f1f;
            --headword-furigana-text-color: #1f1f1f;
            --headword-kanji-text-color: #1f1f1f;
            --headword-kanji-border-color: #777777;
            --light-border-color: #dddddd;
            --medium-border-color: #dddddd;
            --dark-border-color: #777777;
            --background-color-dark1: #e8e8e8;
            --text-color-light2: #666666;
            --text-color-light3: #777777;
            --pronunciation-annotation-color: #000000;
            --tag-text-color: #ffffff;
            --tag-border-color: transparent;
            --tag-default-background-color: #8a8a91;
            --tag-name-background-color: #b6327a;
            --tag-expression-background-color: #f0ad4e;
            --tag-popular-background-color: #0275d8;
            --tag-frequent-background-color: #5bc0de;
            --tag-archaism-background-color: #d9534f;
            --tag-dictionary-background-color: #aa66cc;
            --tag-frequency-background-color: #5cb85c;
            --tag-part-of-speech-background-color: #565656;
            --tag-search-background-color: #8a8a91;
            --tag-pronunciation-dictionary-background-color: #6640be;
    """.trimIndent()

    private fun darkVars(backgroundColor: String): String = """
            --background-color: ${backgroundColor};
            --gloss-image-background-color: #2f2f2f;
            --link-color: #4a91ed;
            --accent-color: #4a91ed;
            --text-color: #d4d4d4;
            --reason-text-color: #9a9a9a;
            --headword-text-color: #d4d4d4;
            --headword-reading-text-color: #d4d4d4;
            --headword-furigana-text-color: #d4d4d4;
            --headword-kanji-text-color: #d4d4d4;
            --headword-kanji-border-color: #888888;
            --light-border-color: #2f2f2f;
            --medium-border-color: #3f3f3f;
            --dark-border-color: #888888;
            --background-color-dark1: #2f2f2f;
            --text-color-light2: #aaaaaa;
            --text-color-light3: #9a9a9a;
            --pronunciation-annotation-color: #ffffff;
            --tag-text-color: #f1f1f1;
            --tag-border-color: transparent;
            --tag-default-background-color: #69696e;
            --tag-name-background-color: #992a67;
            --tag-expression-background-color: #b07f39;
            --tag-popular-background-color: #025caa;
            --tag-frequent-background-color: #4490a7;
            --tag-archaism-background-color: #b04340;
            --tag-dictionary-background-color: #9057ad;
            --tag-frequency-background-color: #489148;
            --tag-part-of-speech-background-color: #565656;
            --tag-search-background-color: #69696e;
            --tag-pronunciation-dictionary-background-color: #6640be;
    """.trimIndent()

    // ---- Entry ----

    /**
     * Our own UI scripts — the only JavaScript that runs on result pages by
     * default (dictionary scripts are stripped unless the user trusts the
     * dictionary). Hosts call these through `evaluateJavascript` with
     * server-rendered button markup (same renderers as first paint, so the
     * patched DOM is identical to a rebuilt page): button state changes apply
     * in place with no reload and no scroll jump. `entry`/`format` are host
     * integers; `html` must be passed as a quoted JS string.
     */
    private const val MJ_UI_SCRIPT = """
        <script>
        window.mjPatchAnki = function(entry, format, html) {
            try {
                var scope = document.querySelector('.note-actions-container[data-entry="' + entry + '"]');
                if (!scope) return false;
                var box = scope.querySelector('.action-button-container[data-card-format-index="' + format + '"]');
                if (!box) return false;
                box.innerHTML = html;
                return true;
            } catch (e) { return false; }
        };
        window.mjPatchAudio = function(entry, html) {
            try {
                var boxes = document.querySelectorAll('.audio-button-container[data-entry="' + entry + '"]');
                for (var i = 0; i < boxes.length; i++) boxes[i].innerHTML = html;
                return boxes.length > 0;
            } catch (e) { return false; }
        };
        window.mjPatchAudioDebug = function(entry, html) {
            try {
                var boxes = document.querySelectorAll('.audio-debug-button-container[data-entry="' + entry + '"]');
                for (var i = 0; i < boxes.length; i++) boxes[i].innerHTML = html;
                return boxes.length > 0;
            } catch (e) { return false; }
        };
        </script>
    """

    private suspend fun buildResult(
        result: LookupResult,
        index: Int,
        tagResolver: (String, String) -> DictionaryTagInfo?,
        dictionaryMeta: (String) -> List<String>,
        mediaLoader: suspend (String, String) -> ByteArray?,
        anki: app.mangajisho.anki.AnkiRenderContext? = null,
        audioEnabled: Boolean = false,
        audioDebug: Boolean = false,
        audioStates: Map<Int, app.mangajisho.audio.AudioButtonRenderer.AudioPlayState> = emptyMap(),
        scriptsAllowed: (String) -> Boolean = { false }
    ): String {
        val term = result.term
        val glossaryCount = term.glossaries.size
        val frequencyCount = term.frequencies.size
        val pronunciationCount = term.pitches.sumOf { it.pitchPositions.size }

        val sb = StringBuilder()
        sb.append("<div class=\"entry\" data-type=\"term\" id=\"entry-").append(index).append("\"")
        sb.append(" data-headword-count=\"1\"")
        sb.append(" data-definition-count=\"").append(glossaryCount).append("\"")
        sb.append(" data-frequency-count=\"").append(frequencyCount).append("\"")
        sb.append(" data-pronunciation-count=\"").append(pronunciationCount).append("\"")
        sb.append(" data-unique-term-count=\"1\"")
        sb.append(" data-unique-reading-count=\"1\"")
        sb.append(">")

        sb.append("<div class=\"entry-header\">")
        // Additive-only: Anki buttons float top-right of the entry header,
        // like Yomitan's `.actions` (first child, before the headword),
        // with the audio debug button to their left and the play-audio
        // button to their right. Skipped entirely when none is enabled
        // (default).
        val ankiButtons = if (anki?.enabled == true) {
            runCatching { anki.buttonsForEntry(index) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        if (ankiButtons.isNotEmpty() || audioEnabled || audioDebug) {
            sb.append("<div class=\"actions\">")
            if (audioDebug) {
                sb.append("<div class=\"audio-debug-button-container\" data-entry=\"")
                    .append(index).append("\">")
                sb.append(app.mangajisho.audio.AudioButtonRenderer.renderDebugButton(index))
                sb.append("</div>")
            }
            if (ankiButtons.isNotEmpty()) {
                sb.append(app.mangajisho.anki.AnkiButtonRenderer.renderInner(index, ankiButtons))
            }
            if (audioEnabled) {
                sb.append("<div class=\"audio-button-container\" data-entry=\"")
                    .append(index).append("\">")
                sb.append(
                    app.mangajisho.audio.AudioButtonRenderer.renderButton(
                        index,
                        audioStates[index]
                            ?: app.mangajisho.audio.AudioButtonRenderer.AudioPlayState.IDLE
                    )
                )
                sb.append("</div>")
            }
            sb.append("</div>")
        }
        sb.append(buildHeadword(result, tagResolver))
        sb.append("</div>")

        sb.append("<div class=\"entry-body\">")

        sb.append("<div class=\"entry-body-section\" data-section-type=\"frequencies\">")
        sb.append("<div class=\"entry-body-section-content frequency-group-list\" data-count=\"")
            .append(frequencyCount).append("\">")
        term.frequencies.forEachIndexed { i, freqEntry ->
            sb.append(buildFrequencyGroup(freqEntry, term.expression, term.reading, i))
        }
        sb.append("</div></div>")

        val pitchGroups = term.pitches.groupBy { it.dictName }
        sb.append("<div class=\"entry-body-section\" data-section-type=\"pronunciations\">")
        sb.append("<ol class=\"entry-body-section-content pronunciation-group-list\" data-count=\"")
            .append(pitchGroups.size).append("\">")
        pitchGroups.forEach { (dictName, entries) ->
            sb.append(buildPronunciationGroup(dictName, entries))
        }
        sb.append("</ol></div>")

        sb.append("<div class=\"entry-body-section\" data-section-type=\"definitions\">")
        sb.append("<ol class=\"entry-body-section-content definition-list\" data-count=\"")
            .append(glossaryCount).append("\">")
        term.glossaries.forEachIndexed { i, entry ->
            sb.append(buildDefinitionItem(entry, i, tagResolver, dictionaryMeta, mediaLoader, scriptsAllowed))
        }
        sb.append("</ol></div>")

        sb.append("</div>") // entry-body
        sb.append("</div>") // entry
        return sb.toString()
    }

    // ---- Headword (mirrors _createTermHeadword) ----

    private fun buildHeadword(
        result: LookupResult,
        tagResolver: (String, String) -> DictionaryTagInfo?
    ): String {
        val expression = result.term.expression.ifEmpty { result.matched }
        val reading = result.term.reading
        val readingIsSame = reading == expression || reading.isEmpty()

        // Union of term tags across this entry's glossaries, like Yomitan's
        // grouped headword tags (single headword => all indices are 0).
        // splitTags once per glossary — it feeds both the union and the
        // dict-name lookup below.
        val glossaryTags = result.term.glossaries.map { it.dictName to splitTags(it.termTags) }
        val termTagNames = glossaryTags.flatMap { it.second }.distinct()
        val resolvedTermTags = termTagNames
            .map { name -> name to tagResolver(glossaryTags.firstOrNull { it.second.contains(name) }?.first.orEmpty(), name) }
            .sortedWith(compareBy({ it.second?.order ?: Int.MAX_VALUE }, { it.first }))

        // Yomitan's getTermFrequency: popular/rare/normal from tag scores.
        val totalScore = resolvedTermTags.sumOf { it.second?.score ?: 0 }
        val frequency = when {
            totalScore > 0 -> "popular"
            totalScore < 0 -> "rare"
            else -> "normal"
        }

        val sb = StringBuilder()
        sb.append("<div class=\"headword-list\" data-count=\"1\">")
        sb.append("<div class=\"headword\" data-index=\"0\" data-is-primary=\"true\"")
        sb.append(" data-reading-is-same=\"").append(readingIsSame).append("\"")
        sb.append(" data-frequency=\"").append(frequency).append("\"")
        sb.append(">")
        sb.append("<div class=\"headword-text-container\" lang=\"ja\">")

        // Term with furigana ruby (distributeFurigana + kanji links).
        sb.append("<span class=\"headword-term-outer source-text\">")
        sb.append("<span class=\"headword-term\">")
        for (segment in JapaneseText.distributeFurigana(expression, reading)) {
            if (segment.reading.isNotEmpty()) {
                sb.append("<ruby>")
                appendKanjiLinks(sb, segment.text)
                sb.append("<rt>").append(escape(segment.reading)).append("</rt>")
                sb.append("</ruby>")
            } else {
                appendKanjiLinks(sb, segment.text)
            }
        }
        sb.append("</span></span>")

        // Reading container (hidden by default CSS in ruby display mode).
        if (reading.isNotEmpty()) {
            sb.append("<span class=\"headword-reading-outer\">")
            sb.append("<span class=\"headword-reading\">").append(escape(reading)).append("</span>")
            sb.append("</span>")
        }
        sb.append("</div>") // headword-text-container
        sb.append("</div>") // headword
        sb.append("</div>") // headword-list

        sb.append("<div class=\"headword-list-details\">")
        sb.append("<div class=\"headword-list-tag-list tag-list\" data-count=\"")
            .append(resolvedTermTags.size + 1 + (if (!readingIsSame) 1 else 0)).append("\">")
        for ((name, info) in resolvedTermTags) {
            sb.append(buildTermTag(name, info))
        }
        sb.append(buildSearchTag(expression))
        if (!readingIsSame) sb.append(buildSearchTag(reading))
        sb.append("</div>")

        // Inflection rule chain from the deconjugation trace.
        val process = result.process.toList()
        sb.append("<ul class=\"inflection-rule-chains\" data-count=\"")
            .append(if (process.isEmpty()) 0 else 1).append("\">")
        if (process.isNotEmpty()) {
            sb.append("<li class=\"inflection-rule-chain\" data-index=\"0\">")
            sb.append("<span class=\"inflection-source-icon\" data-inflection-source=\"algorithm\"></span>")
            for (rule in process) {
                sb.append("<span class=\"inflection\" data-reason=\"").append(escape(rule)).append("\">")
                    .append(escape(rule)).append("</span>")
                sb.append("<span class=\"inflection-separator\"> </span>")
            }
            sb.append("</li>")
        }
        sb.append("</ul>")

        sb.append("</div>") // headword-list-details
        return sb.toString()
    }

    /** Mirrors `_appendKanjiLinks`: kanji become headword-kanji-link anchors. */
    private fun appendKanjiLinks(sb: StringBuilder, text: String) {
        var i = 0
        var part = StringBuilder()
        fun flush() {
            if (part.isNotEmpty()) {
                sb.append(escape(part.toString()))
                part = StringBuilder()
            }
        }
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charLen = Character.charCount(cp)
            if (JapaneseText.isCodePointKanji(cp)) {
                flush()
                sb.append("<a class=\"headword-kanji-link\">")
                    .append(escape(text.substring(i, i + charLen))).append("</a>")
            } else {
                part.append(text.substring(i, i + charLen))
            }
            i += charLen
        }
        flush()
    }

    // ---- Tags (mirrors _createTag / _createTermTag) ----

    private fun buildTag(name: String, category: String?, details: String, title: String): String {
        val sb = StringBuilder()
        sb.append("<span class=\"tag\"")
        if (!category.isNullOrEmpty()) sb.append(" data-category=\"").append(escape(category)).append("\"")
        sb.append(" data-details=\"").append(escape(details)).append("\"")
        if (title.isNotEmpty()) sb.append(" title=\"").append(escape(title)).append("\"")
        sb.append(">")
        sb.append("<span class=\"tag-label\"><span class=\"tag-label-content\">")
            .append(escape(name)).append("</span></span>")
        sb.append("</span>")
        return sb.toString()
    }

    private fun buildTermTag(name: String, info: DictionaryTagInfo?): String {
        val details = if (info != null && info.notes.isNotEmpty()) info.notes else name
        val sb = StringBuilder()
        sb.append("<span class=\"tag\"")
        if (info != null && info.category.isNotEmpty()) {
            sb.append(" data-category=\"").append(escape(info.category)).append("\"")
        }
        sb.append(" data-details=\"").append(escape(details)).append("\"")
        sb.append(" title=\"").append(escape(details)).append("\"")
        sb.append(" data-headwords=\"0\"")
        sb.append(" data-total-headword-count=\"1\"")
        sb.append(" data-matched-headword-count=\"1\"")
        sb.append(" data-unmatched-headword-count=\"0\"")
        sb.append(">")
        sb.append("<span class=\"tag-label\"><span class=\"tag-label-content\">")
            .append(escape(name)).append("</span></span>")
        sb.append("</span>")
        return sb.toString()
    }

    private fun buildSearchTag(text: String): String =
        buildTag(text, "search", text, "")

    private fun buildDictionaryTag(dictName: String, dictionaryMeta: (String) -> List<String>): String {
        val content = dictionaryMeta(dictName)
        val details = content.joinToString("\n")
        return buildTag(dictName, "dictionary", details.ifEmpty { dictName }, details)
    }

    // ---- Frequencies (mirrors _createFrequencyGroup / _createTermFrequency) ----

    private fun buildFrequencyGroup(
        freqEntry: de.manhhao.hoshi.FrequencyEntry,
        term: String,
        reading: String,
        index: Int
    ): String {
        val sb = StringBuilder()
        sb.append("<span class=\"frequency-group-item\" data-index=\"").append(index).append("\"")
        sb.append(" data-count=\"1\"")
        sb.append(" data-details=\"").append(escape(freqEntry.dictName)).append("\"")
        sb.append(" data-dictionary=\"").append(escape(freqEntry.dictName)).append("\"")
        sb.append(">")
        sb.append("<span class=\"tag tag-has-body frequency-group-tag\" data-category=\"frequency\"")
        sb.append(" data-details=\"").append(escape(freqEntry.dictName)).append("\">")
        sb.append("<span class=\"tag-label\"><span class=\"tag-label-content\">")
            .append(escape(freqEntry.dictName)).append("</span></span>")
        sb.append("<span class=\"tag-body\"><span class=\"tag-body-content frequency-list\" data-count=\"1\">")
        sb.append(buildTermFrequency(freqEntry, term, reading))
        sb.append("</span></span></span></span>")
        return sb.toString()
    }

    private fun buildTermFrequency(
        freqEntry: de.manhhao.hoshi.FrequencyEntry,
        term: String,
        reading: String
    ): String {
        val hasReading = reading.isNotEmpty()
        val readingIsSame = hasReading && reading == term
        val sb = StringBuilder()
        sb.append("<span class=\"frequency-item\" data-index=\"0\"")
        sb.append(" data-term=\"").append(escape(term)).append("\"")
        if (hasReading) sb.append(" data-reading=\"").append(escape(reading)).append("\"")
        sb.append(" data-has-reading=\"").append(hasReading).append("\"")
        sb.append(" data-reading-is-same=\"").append(readingIsSame).append("\"")
        sb.append(" data-dictionary=\"").append(escape(freqEntry.dictName)).append("\"")
        sb.append(" data-details=\"").append(escape(freqEntry.dictName)).append("\"")
        sb.append(">")
        sb.append("<span class=\"tag tag-has-body frequency-tag\" data-category=\"frequency\" data-frequency-type=\"term\"")
        sb.append(" data-details=\"").append(escape(freqEntry.dictName)).append("\">")
        sb.append("<span class=\"tag-label\"><span class=\"tag-label-content\">")
            .append(escape(freqEntry.dictName)).append("</span></span>")
        sb.append("<span class=\"tag-body\"><span class=\"tag-body-content frequency-body\">")
        sb.append("<span class=\"frequency-disambiguation\"><ruby>")
        sb.append("<span class=\"frequency-disambiguation-term\">").append(escape(term)).append("</span>")
        sb.append("<span class=\"frequency-disambiguation-separator\"></span>")
        sb.append("<rt class=\"frequency-disambiguation-reading\">").append(escape(reading)).append("</rt>")
        sb.append("</ruby></span>")
        sb.append("<span class=\"frequency-separator\"></span>")
        sb.append("<span class=\"frequency-value-list\" data-frequency=\"")
            .append(escape(freqEntry.frequencies.joinToString(", ") { it.displayValue.ifEmpty { it.value.toString() } }))
            .append("\">")
        freqEntry.frequencies.forEachIndexed { i, f ->
            val text = f.displayValue.ifEmpty { f.value.toString() }
            if (i > 0) {
                sb.append("<span class=\"frequency-value\" data-frequency=\"").append(f.value).append("\">, </span>")
            }
            sb.append("<span class=\"frequency-value\" data-frequency=\"").append(f.value).append("\"")
            if (f.displayValue.isNotEmpty()) {
                sb.append(" data-display-value=\"").append(escape(f.displayValue)).append("\"")
                if (f.displayValue != f.value.toString()) {
                    sb.append(" title=\"").append(f.value).append("\"")
                }
            }
            sb.append(">").append(escape(text)).append("</span>")
        }
        sb.append("</span>") // frequency-value-list
        sb.append("</span></span></span></span>")
        return sb.toString()
    }

    // ---- Pronunciations (mirrors _createGroupedPronunciation) ----

    private fun buildPronunciationGroup(
        dictName: String,
        entries: List<de.manhhao.hoshi.PitchEntry>
    ): String {
        val pronunciations = entries.flatMap { entry ->
            entry.pitchPositions.toList().map { position -> entry.reading to position }
        }
        val sb = StringBuilder()
        sb.append("<li class=\"pronunciation-group\" data-dictionary=\"").append(escape(dictName)).append("\"")
        sb.append(" data-pronunciations-multi=\"true\"")
        sb.append(" data-pronunciations-count=\"").append(pronunciations.size).append("\">")
        sb.append("<span class=\"pronunciation-group-tag-list tag-list\" data-count=\"1\">")
        sb.append(buildTag(dictName, "pronunciation-dictionary", dictName, ""))
        sb.append("</span>")
        sb.append("<ul class=\"pronunciation-list\" data-count=\"").append(pronunciations.size).append("\"")
        sb.append(" data-has-tags=\"false\">")
        pronunciations.forEachIndexed { i, (reading, position) ->
            sb.append(buildPronunciation(reading, position, i))
        }
        sb.append("</ul></li>")
        return sb.toString()
    }

    private fun buildPronunciation(reading: String, position: Int, index: Int): String {
        val morae = JapaneseText.getKanaMorae(reading)
        val sb = StringBuilder()
        sb.append("<li class=\"pronunciation\" data-index=\"").append(index).append("\"")
        sb.append(" data-pitch-accent-downstep-position=\"").append(position).append("\"")
        sb.append(" data-pronunciation-type=\"pitch-accent\"")
        sb.append(" data-tag-count=\"0\">")
        sb.append("<span class=\"pronunciation-tag-list tag-list\" data-count=\"0\"></span>")
        sb.append("<span class=\"pronunciation-disambiguation-list\" data-count=\"0\" data-term-count=\"0\" data-reading-count=\"0\"></span>")
        sb.append("<span class=\"pronunciation-representation-list\">")
        if (morae.isNotEmpty()) {
            sb.append("<span class=\"pronunciation-text-container\" lang=\"ja\">")
            sb.append(buildPronunciationText(morae, position))
            sb.append("</span>")
        }
        sb.append("<span class=\"pronunciation-downstep-notation-container\">")
        sb.append(buildDownstepNotation(position))
        sb.append("</span>")
        if (morae.isNotEmpty()) {
            sb.append("<span class=\"pronunciation-graph-container\">")
            sb.append(buildPronunciationGraph(morae, position))
            sb.append("</span>")
        }
        sb.append("</span></li>")
        return sb.toString()
    }

    private fun buildDownstepNotation(position: Int): String {
        return "<span class=\"pronunciation-downstep-notation\" data-downstep-position=\"$position\">" +
            "<span class=\"pronunciation-downstep-notation-prefix\">[</span>" +
            "<span class=\"pronunciation-downstep-notation-number\">$position</span>" +
            "<span class=\"pronunciation-downstep-notation-suffix\">]</span>" +
            "</span>"
    }

    private fun buildPronunciationText(morae: List<String>, position: Int): String {
        val sb = StringBuilder()
        sb.append("<span class=\"pronunciation-text\">")
        for (i in morae.indices) {
            val high = JapaneseText.isMoraPitchHigh(i, position)
            val highNext = JapaneseText.isMoraPitchHigh(i + 1, position)
            sb.append("<span class=\"pronunciation-mora\" data-position=\"").append(i)
                .append("\" data-pitch=\"").append(if (high) "high" else "low")
                .append("\" data-pitch-next=\"").append(if (highNext) "high" else "low").append("\">")
            for (c in morae[i]) {
                sb.append("<span class=\"pronunciation-character\">").append(escape(c.toString())).append("</span>")
            }
            sb.append("<span class=\"pronunciation-mora-line\"></span>")
            sb.append("</span>")
        }
        sb.append("</span>")
        return sb.toString()
    }

    /**
     * SVG pitch graph, mirroring Yomitan's `createPronunciationGraph`: dots per
     * mora, a double dot marking the downstep, one connecting line, and a
     * dashed tail ending in a triangle.
     */
    private fun buildPronunciationGraph(morae: List<String>, position: Int): String {
        val count = morae.size
        val sb = StringBuilder()
        sb.append("<svg class=\"pronunciation-graph\" xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ${50 * (count + 1)} 100\" focusable=\"false\">")
        if (count <= 0) {
            sb.append("</svg>")
            return sb.toString()
        }

        val dots = StringBuilder()
        val pathPoints = mutableListOf<String>()
        for (i in 0 until count) {
            val high = JapaneseText.isMoraPitchHigh(i, position)
            val highNext = JapaneseText.isMoraPitchHigh(i + 1, position)
            val x = i * 50 + 25
            val y = if (high) 25 else 75
            if (high && !highNext) {
                dots.append("<circle class=\"pronunciation-graph-dot-downstep1\" cx=\"$x\" cy=\"$y\" r=\"15\"></circle>")
                dots.append("<circle class=\"pronunciation-graph-dot-downstep2\" cx=\"$x\" cy=\"$y\" r=\"5\"></circle>")
            } else {
                dots.append("<circle class=\"pronunciation-graph-dot\" cx=\"$x\" cy=\"$y\" r=\"15\"></circle>")
            }
            pathPoints.add("$x $y")
        }
        // Yomitan appends dots first, then path1, triangle, path2.
        sb.append(dots)
        sb.append("<path class=\"pronunciation-graph-line\" d=\"M").append(pathPoints.joinToString(" L")).append("\"></path>")

        val highEnd = JapaneseText.isMoraPitchHigh(count, position)
        val xTail = count * 50 + 25
        val yTail = if (highEnd) 25 else 75
        sb.append("<path class=\"pronunciation-graph-triangle\" d=\"M0 13 L15 -13 L-15 -13 Z\" transform=\"translate($xTail,$yTail)\"></path>")
        sb.append("<path class=\"pronunciation-graph-line-tail\" d=\"M${pathPoints.last()} L$xTail $yTail\"></path>")
        sb.append("</svg>")
        return sb.toString()
    }

    // ---- Definitions (mirrors _createTermDefinition) ----

    private suspend fun buildDefinitionItem(
        entry: de.manhhao.hoshi.GlossaryEntry,
        index: Int,
        tagResolver: (String, String) -> DictionaryTagInfo?,
        dictionaryMeta: (String) -> List<String>,
        mediaLoader: suspend (String, String) -> ByteArray?,
        scriptsAllowed: (String) -> Boolean = { false }
    ): String {
        val sb = StringBuilder()
        sb.append("<li class=\"definition-item\" data-index=\"").append(index).append("\"")
        sb.append(" data-dictionary=\"").append(escape(entry.dictName)).append("\">")
        sb.append("<div class=\"definition-item-inner\">")
        sb.append("<div class=\"definition-item-content\">")

        // Definition tags (resolved against the tag bank, ordered) + dict tag.
        val defTags = splitTags(entry.definitionTags)
            .map { name -> name to tagResolver(entry.dictName, name) }
            .sortedWith(compareBy({ it.second?.order ?: Int.MAX_VALUE }, { it.first }))
        sb.append("<div class=\"definition-tag-list tag-list\" data-count=\"").append(defTags.size + 1).append("\">")
        for ((name, info) in defTags) {
            val details = if (info != null && info.notes.isNotEmpty()) info.notes else name
            sb.append(buildTag(name, info?.category?.ifEmpty { null }, details, details))
        }
        sb.append(buildDictionaryTag(entry.dictName, dictionaryMeta))
        sb.append("</div>")

        sb.append("<div class=\"definition-disambiguation-list\" data-count=\"0\"></div>")

        // One gloss-item per glossary array element, like Yomitan's entries.
        val items = GlossaryHtmlRenderer.parseItems(entry.glossary)
        val rendered = mutableListOf<Pair<Any?, String>>()
        for (item in items) {
            val html = GlossaryHtmlRenderer.renderGlossContent(
                entry.dictName, item, mediaLoader = mediaLoader,
                allowScripts = scriptsAllowed(entry.dictName)
            )
            if (html != null) rendered.add(item to html)
        }
        sb.append("<ul class=\"gloss-list\" data-count=\"").append(rendered.size).append("\">")
        rendered.forEachIndexed { i, (item, html) ->
            sb.append("<li class=\"gloss-item click-scannable\" data-index=\"").append(i).append("\">")
            sb.append("<span class=\"gloss-separator\"> </span>")
            sb.append("<span class=\"gloss-content\"")
            GlossaryHtmlRenderer.detectGlossLanguage(item)?.let { sb.append(" lang=\"").append(it).append("\"") }
            sb.append(">").append(html).append("</span>")
            sb.append("</li>")
        }
        sb.append("</ul>")

        sb.append("</div></div></li>")
        return sb.toString()
    }

    // ---- Helpers ----

    /**
     * Mirrors Yomitan's `DictionaryDatabase._splitField`: tag fields are split
     * on ASCII spaces only, so multi-word tag names containing non-breaking
     * spaces (e.g. Jitendex's `priority form`) stay intact and resolve against
     * the tag bank as one tag.
     */
    private fun splitTags(tags: String): List<String> =
        tags.split(' ').filter { it.isNotEmpty() }

    private fun escape(s: String): String = GlossaryHtmlRenderer.escape(s)

    /**
     * Escapes a dictionary title for the `[data-dictionary="…"]` selector.
     *
     * `\` and `"` are the CSS string escapes; `<` becomes the CSS escape
     * `\3c `. Yomitan escapes only the first two, which is safe there because
     * it never HTML-parses its stylesheet. The title comes from the same
     * untrusted `index.json` as the CSS itself, and this app does parse the
     * block, so the literal `<` has to go too — otherwise a title of
     * `x"></style><script>…` breaks out of the `<style>` element.
     */
    private fun escapeCssString(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\3c ")

    /**
     * Interpolated raw into a `--background-color:` declaration, so anything
     * other than a plain hex color falls back to the theme default — the value
     * comes from user-set appearance prefs, and a stray `}` would close the
     * whole rule block.
     */
    private val CSS_HEX_COLOR = Regex("#[0-9a-fA-F]{1,8}")

    private fun safeColor(color: String): String =
        if (CSS_HEX_COLOR.matches(color)) color else "#ffffff"
}
