package app.mangajisho

import app.mangajisho.anki.AnkiCardFormat
import app.mangajisho.anki.AnkiCardRecord
import app.mangajisho.anki.AnkiField
import app.mangajisho.anki.AnkiNoteBuilder
import app.mangajisho.anki.AnkiNoteContext
import app.mangajisho.anki.AnkiPreviewField
import app.mangajisho.anki.AnkiSettings
import app.mangajisho.anki.CardImageState
import app.mangajisho.anki.ScreenshotUpload
import app.mangajisho.anki.cardImageState
import app.mangajisho.anki.screenshotExtension
import app.mangajisho.anki.screenshotFieldFor
import app.mangajisho.anki.screenshotFileName
import app.mangajisho.anki.setScreenshotValue
import app.mangajisho.anki.imageFileNames
import app.mangajisho.anki.screenshotMimeType
import app.mangajisho.anki.template.AnkiTemplateEngine
import app.mangajisho.anki.template.buildTemplateData
import app.mangajisho.anki.usesScreenshotMarker
import app.mangajisho.source.MangaSourceInfo
import de.manhhao.hoshi.GlossaryEntry
import de.manhhao.hoshi.LookupResult
import de.manhhao.hoshi.TermResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screenshot-for-Anki tests: filename scheme, `{screenshot}` marker
 * detection, settings persistence of the two prompt toggles, and template
 * rendering with/without a stored screenshot filename.
 */
class AnkiScreenshotTest {

    private val engine = AnkiTemplateEngine()

    private fun entry(): LookupResult = LookupResult(
        matched = "猫",
        deinflected = "猫",
        process = arrayOf(),
        term = TermResult(
            "猫",
            "ねこ",
            "",
            0,
            arrayOf(GlossaryEntry("Jitendex", "[\"cat\"]", "n", "")),
            arrayOf(),
            arrayOf()
        ),
        preprocessorSteps = 0
    )

    private fun defaultSource(): String {
        val candidates = listOf(
            File("src/main/assets/anki/default-field-templates.handlebars"),
            File("app/src/main/assets/anki/default-field-templates.handlebars")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("default template asset not found from ${File(".").absolutePath}")
    }

    // ---- Filename scheme ----

    @Test
    fun screenshotFileNameScheme() {
        // Fixed instant: 2026-09-27 00:00:00.000 UTC.
        val nowMs = 1790467200000L
        assertEquals(
            "mangajisho_screenshot_20260927_000000_000.png",
            screenshotFileName("png", nowMs)
        )
        assertEquals(
            "mangajisho_screenshot_20260927_000000_000.jpg",
            screenshotFileName("jpeg", nowMs)
        )
        // Unknown formats fall back to png (Yomitan parity: never word-named,
        // always timestamped).
        assertEquals(
            "mangajisho_screenshot_20260927_000000_000.png",
            screenshotFileName("bmp", nowMs)
        )
    }

    @Test
    fun screenshotExtensionAndMime() {
        assertEquals("png", screenshotExtension("png"))
        assertEquals("jpg", screenshotExtension("jpeg"))
        assertEquals("jpg", screenshotExtension("JPG"))
        assertEquals("png", screenshotExtension(""))
        assertEquals("image/png", screenshotMimeType("png"))
        assertEquals("image/jpeg", screenshotMimeType("jpeg"))
    }

    // ---- Marker detection ----

    @Test
    fun screenshotMarkerDetection() {
        assertTrue(usesScreenshotMarker(listOf("{screenshot}")))
        assertTrue(usesScreenshotMarker(listOf("{expression}", "pic: {screenshot}")))
        assertFalse(usesScreenshotMarker(listOf("{expression}", "{audio}")))
        assertFalse(usesScreenshotMarker(emptyList()))
        // No false positives on near-misses.
        assertFalse(usesScreenshotMarker(listOf("{screenshots}")))
        assertFalse(usesScreenshotMarker(listOf("screenshot")))
    }

    // ---- Screenshot field resolution (Anki tab "add image") ----

    private fun format(model: String, vararg fields: Pair<String, String>) = AnkiCardFormat(
        name = "fmt",
        model = model,
        fields = fields.associate { it.first to AnkiField(it.second) }
    )

    @Test
    fun screenshotFieldPrefersFormatScreenshotTemplate() {
        val card = AnkiCardRecord(
            noteId = 1,
            expression = "x",
            model = "Jitendex",
            fields = linkedMapOf("Expression" to "x", "Image" to "")
        )
        val formats = listOf(
            format("Jitendex", "Expression" to "{expression}", "Image" to "{screenshot}")
        )
        assertEquals("Image", screenshotFieldFor(card, formats))
    }

    @Test
    fun screenshotFieldIgnoresFormatFieldNotOnTheNote() {
        // The format says "Picture", but this note's type doesn't have it; the
        // note's own image field must win so the write actually lands.
        val card = AnkiCardRecord(
            noteId = 1,
            expression = "x",
            model = "Other",
            fields = linkedMapOf("Front" to "<img src=\"old.png\" />", "Back" to "b")
        )
        val formats = listOf(format("Jitendex", "Picture" to "{screenshot}"))
        assertEquals("Front", screenshotFieldFor(card, formats))
    }

    @Test
    fun screenshotFieldFallsBackToExistingImgField() {
        val card = AnkiCardRecord(
            noteId = 1,
            expression = "x",
            fields = linkedMapOf("Front" to "<div>hi</div>", "Pic" to "<img src=\"old.png\" />")
        )
        assertEquals("Pic", screenshotFieldFor(card, emptyList()))
    }

    @Test
    fun screenshotFieldFallsBackToName() {
        val card = AnkiCardRecord(
            noteId = 1,
            expression = "x",
            fields = linkedMapOf("Front" to "hi", "Screenshot" to "")
        )
        assertEquals("Screenshot", screenshotFieldFor(card, emptyList()))
    }

    @Test
    fun screenshotFieldNullWhenNone() {
        val card = AnkiCardRecord(
            noteId = 1,
            expression = "x",
            fields = linkedMapOf("Front" to "hi", "Back" to "there")
        )
        assertNull(screenshotFieldFor(card, emptyList()))
    }

    @Test
    fun setScreenshotValueReplacesAppendsAndFills() {
        assertEquals(
            "<img src=\"new.png\" />",
            setScreenshotValue("<img src=\"old.png\" />", "new.png")
        )
        // Attributes on the old tag are dropped.
        assertEquals(
            "<img src=\"new.png\" />",
            setScreenshotValue("<img class=\"x\" src='old.png' width=10>", "new.png")
        )
        // A bare old-filename reference is swapped in place.
        assertEquals("before new.png after", setScreenshotValue("before old.png after", "new.png", "old.png"))
        // Empty field is filled.
        assertEquals("<img src=\"new.png\" />", setScreenshotValue("", "new.png"))
        // Non-empty, non-image content is preserved.
        assertEquals(
            "hello\n<img src=\"new.png\" />",
            setScreenshotValue("hello", "new.png")
        )
    }

    @Test
    fun imageFileNamesExtractsBareFilenamesOnly() {
        assertEquals(listOf("a.png"), imageFileNames(listOf("<img src=\"a.png\" />")))
        assertEquals(
            listOf("a.png", "b.jpg"),
            imageFileNames(listOf("<img src='a.png'/><img src=\"b.jpg\">"))
        )
        // Scheme/absolute paths can't live in the media cache.
        assertTrue(
            imageFileNames(listOf("<img src=\"https://x/y.png\">", "<img src=\"/abs.png\">"))
                .isEmpty()
        )
        assertTrue(imageFileNames(listOf("no img here")).isEmpty())
    }

    @Test
    fun cardImageStateDistinguishesMissingFromUnreadable() {
        // No image reference at all.
        assertEquals(
            CardImageState.NONE,
            cardImageState(AnkiCardRecord(noteId = 1, expression = "x", fields = mapOf("F" to "text")))
        )
        // References an image but no local copy resolved -> can't be shown.
        assertEquals(
            CardImageState.UNREADABLE,
            cardImageState(
                AnkiCardRecord(
                    noteId = 2,
                    expression = "x",
                    fields = mapOf("Picture" to "<img src=\"missing.png\" />")
                )
            )
        )
        // References an image and a local copy exists -> readable.
        assertEquals(
            CardImageState.OK,
            cardImageState(
                AnkiCardRecord(
                    noteId = 3,
                    expression = "x",
                    fields = mapOf("Picture" to "<img src=\"have.png\" />"),
                    screenshotPath = "/tmp/have.png"
                )
            )
        )
        // A resolved path with no field reference still counts as readable.
        assertEquals(
            CardImageState.OK,
            cardImageState(
                AnkiCardRecord(noteId = 4, expression = "x", screenshotPath = "/tmp/have.png")
            )
        )
    }

    // ---- Settings persistence ----

    @Test
    fun screenshotTogglesRoundTrip() {
        val settings = AnkiSettings(
            screenshotPromptInApp = true,
            screenshotPromptInPopup = true,
            screenshotFormat = "jpeg",
            screenshotQuality = 80
        )
        val restored = AnkiSettings.fromJson(settings.toJson().toString())
        assertTrue(restored.screenshotPromptInApp)
        assertTrue(restored.screenshotPromptInPopup)
        assertEquals("jpeg", restored.screenshotFormat)
        assertEquals(80, restored.screenshotQuality)
    }

    @Test
    fun screenshotTogglesDefaultOff() {
        val restored = AnkiSettings.fromJson(AnkiSettings().toJson().toString())
        assertFalse(restored.screenshotPromptInApp)
        assertFalse(restored.screenshotPromptInPopup)
        // Old payloads without the keys (pre-feature) parse as off.
        val legacy = AnkiSettings.fromJson("""{"enable":true}""")
        assertFalse(legacy.screenshotPromptInApp)
        assertFalse(legacy.screenshotPromptInPopup)
    }

    @Test
    fun previewFieldsRoundTripAndDefaultToAllFields() {
        val settings = AnkiSettings(
            previewFields = listOf(
                AnkiPreviewField("Word", listOf("Expression", "Word")),
                AnkiPreviewField("Glossary", listOf("Glossary"))
            )
        )
        val restored = AnkiSettings.fromJson(settings.toJson().toString())
        assertEquals(2, restored.previewFields.size)
        assertEquals("Word", restored.previewFields[0].label)
        assertEquals(listOf("Expression", "Word"), restored.previewFields[0].fieldNames)
        assertEquals("Glossary", restored.previewFields[1].label)
        assertEquals(listOf("Glossary"), restored.previewFields[1].fieldNames)

        // Default: no rows, which the preview reads as "show every field".
        val defaults = AnkiSettings.fromJson(AnkiSettings().toJson().toString())
        assertTrue(defaults.previewFields.isEmpty())

        // Legacy payloads without the key parse as empty.
        assertTrue(AnkiSettings.fromJson("""{"enable":true}""").previewFields.isEmpty())
    }

    @Test
    fun previewRowsWithoutFieldsSurviveLoadButFullyEmptyOnesDoNot() {
        // A line with no Anki field is a line the user is still setting up;
        // discarding it made a half-configured preview look like the setting
        // never saved. Only a completely empty row is dropped.
        val restored = AnkiSettings.fromJson(
            """{"previewFields":[
                {"label":"Word","fieldNames":["Expression"]},
                {"label":"Sentence","fieldNames":[]},
                {"label":"","fieldNames":[]}
            ]}"""
        )
        assertEquals(listOf("Word", "Sentence"), restored.previewFields.map { it.label })
        assertTrue(restored.previewFields[0].isConfigured)
        // ...and it is visibly inactive rather than silently dropped.
        assertFalse(restored.previewFields[1].isConfigured)
    }

    @Test
    fun sourceTogglesRoundTrip() {
        val settings = AnkiSettings(
            sourcePromptEnabled = true,
            sourcePromptInApp = true,
            sourcePromptInPopup = true,
            sourceRememberLast = true
        )
        val restored = AnkiSettings.fromJson(settings.toJson().toString())
        assertTrue(restored.sourcePromptEnabled)
        assertTrue(restored.sourcePromptInApp)
        assertTrue(restored.sourcePromptInPopup)
        assertTrue(restored.sourceRememberLast)
    }

    @Test
    fun sourceTogglesDefaultOffAndGateHosts() {
        val defaults = AnkiSettings.fromJson(AnkiSettings().toJson().toString())
        assertFalse(defaults.sourcePromptEnabled)
        assertFalse(defaults.shouldPromptSource(inApp = true))
        assertFalse(defaults.shouldPromptSource(inApp = false))
        // Legacy payloads without the keys parse as off.
        val legacy = AnkiSettings.fromJson("""{"enable":true}""")
        assertFalse(legacy.sourcePromptEnabled)
        // The master toggle gates both hosts.
        val masterOnly = AnkiSettings(sourcePromptEnabled = true)
        assertFalse(masterOnly.shouldPromptSource(inApp = true))
        assertFalse(masterOnly.shouldPromptSource(inApp = false))
        val inApp = AnkiSettings(sourcePromptEnabled = true, sourcePromptInApp = true)
        assertTrue(inApp.shouldPromptSource(inApp = true))
        assertFalse(inApp.shouldPromptSource(inApp = false))
    }

    @Test
    fun sourceMarkerRendersFromContext() = runBlocking {
        val build = buildTemplateData(
            entry(),
            AnkiNoteContext(fullQuery = "猫", source = "My Book Ch. 3")
        )
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", defaultSource(), build, errors)
        assertTrue(errors.isEmpty())
        assertEquals("My Book Ch. 3", out)
    }

    @Test
    fun sourceMarkerEmptyWithoutValue() = runBlocking {
        val build = buildTemplateData(entry(), AnkiNoteContext(fullQuery = "猫"))
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", defaultSource(), build, errors)
        assertTrue(errors.isEmpty())
        assertEquals("", out)
    }

    // ---- {source} fills itself in from the reader metadata ----

    /**
     * The whole feature: a format containing only `{source}` produces the
     * detected series and chapter, with no prompt and no other markers.
     */
    @Test
    fun sourceMarkerBuildsItselfFromTheDetectedMetadata() = runBlocking {
        val build = buildTemplateData(entry(), detectedContext())
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", defaultSource(), build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("Kagura Bachi Ch. 134", out)
    }

    @Test
    fun sourceMarkerUsesTheTitleAloneWhenTheChapterIsUnnumbered() = runBlocking {
        val build = buildTemplateData(
            entry(),
            detectedContext().copy(chapterNumber = "", chapterName = "Prologue")
        )
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", defaultSource(), build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("Kagura Bachi", out)
    }

    /**
     * Page and reader are deliberately not part of it: the source identifies
     * *where* a word came from, and both change on every page turn.
     */
    @Test
    fun sourceMarkerLeavesOutThePageAndTheReader() = runBlocking {
        val build = buildTemplateData(entry(), detectedContext())
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", defaultSource(), build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertFalse(out.contains("8"))
        assertFalse(out.contains("Komikku"))
    }

    /** A user who did type something keeps what they typed. */
    @Test
    fun aTypedSourceWinsOverTheDetection() = runBlocking {
        val build = buildTemplateData(
            entry(),
            detectedContext().copy(source = "My Book Ch. 3")
        )
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", defaultSource(), build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("My Book Ch. 3", out)
    }

    /** A chapter with no series identifies nothing, so it renders as empty. */
    @Test
    fun sourceMarkerIsEmptyWhenOnlyAPageWasRead() = runBlocking {
        val build = buildTemplateData(
            entry(),
            detectedContext().copy(mangaTitle = "", chapterNumber = "", chapterName = "")
        )
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", defaultSource(), build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("", out)
    }

    /**
     * The host decides whether to prompt on this same value, so the two must
     * not drift: whenever `{source}` would render something, the prompt is
     * skipped, and whenever it would render nothing, the prompt still appears.
     * A drift here means either asking the user what we already know, or
     * creating a card with a silently empty field.
     */
    @Test
    fun theKotlinAndHandlebarsSourcesAgreeOnWhenThereIsASource() = runBlocking {
        val cases = listOf(
            MangaSourceInfo(mangaTitle = "Kagura Bachi", chapterNumber = "134"),
            MangaSourceInfo(mangaTitle = "Kagura Bachi"),
            MangaSourceInfo(chapterNumber = "134"),
            MangaSourceInfo(chapterName = "Back to the port", page = 8, pageCount = 16),
            MangaSourceInfo()
        )
        for (info in cases) {
            val build = buildTemplateData(
                entry(),
                AnkiNoteContext(
                    fullQuery = "x",
                    mangaTitle = info.mangaTitle,
                    chapterNumber = info.chapterNumber,
                    chapterName = info.chapterName,
                    page = info.page,
                    pageCount = info.pageCount
                )
            )
            val errors = mutableListOf<String>()
            val rendered = engine.renderField("{source}", defaultSource(), build, errors)
            assertTrue("errors: $errors", errors.isEmpty())
            assertEquals("${info.describe()} -> rendered", info.sourceLabel, rendered)

            val settings = AnkiSettings(
                sourcePromptEnabled = true,
                sourcePromptInPopup = true
            )
            assertEquals(
                "${info.describe()} -> prompt",
                info.sourceLabel.isBlank(),
                settings.shouldPromptSource(inApp = false, detectedSource = info.sourceLabel)
            )
        }
    }

    /**
     * `{source}` resolves against a template that never defines it — a
     * hand-written one, or one pasted before the app had its own markers. That
     * is the case the engine-owned `APP_PARTIALS` block exists for.
     */
    @Test
    fun sourceMarkerBuildsItselfAgainstATemplateThatHasNoSourcePartial() = runBlocking {
        val bare = "{{#*inline \"expression\"}}{{definition.expression}}{{/inline}}"
        val build = buildTemplateData(entry(), detectedContext())
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", bare, build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("Kagura Bachi Ch. 134", out)
    }

    /**
     * The nested `context.source` stays the raw typed text, so a template can
     * tell "what the user answered" from "what the card will say". It is a
     * handlebars path, not a marker — the marker regex has no `.` in it.
     */
    @Test
    fun contextSourceStaysTheRawTypedValue() = runBlocking {
        val custom = "{{#*inline \"source\"}}[{{context.source}}]{{/inline}}"
        val build = buildTemplateData(
            entry(),
            detectedContext().copy(source = "My Book Ch. 3")
        )
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", custom, build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("[My Book Ch. 3]", out)
    }

    /**
     * Regression, verified on device: Yomitan's default template *already*
     * defines a `source` partial, so a user who pasted it kept that definition
     * and beat the app's. The rule lived in the partial, so the detection filled
     * in, the prompt was correctly skipped, and the card's Source field still
     * came out empty. The value is resolved in the template data instead, which
     * no template can override.
     *
     * The pasted template below also carries a custom `jp_mining_glossary`
     * partial, exactly as the device's did — which is why migrating the stored
     * template by matching its text would not have been a fix.
     */
    @Test
    fun sourceMarkerFillsItselfOnAPastedYomitanTemplate() = runBlocking {
        val pasted = """
            {{#*inline "sentence"}}
                {{~#if definition.cloze}}{{{definition.cloze.sentence}}}{{/if~}}
            {{/inline}}

            {{#*inline "source"}}
                {{~#if source}}{{{source}}}{{/if~}}
            {{/inline}}

            {{#*inline "jp_mining_glossary"}}
                <div class="yomitan-glossary">{{#each definition.glossary}}{{this}}{{/each}}</div>
            {{~/inline~}}
        """.trimIndent()
        val build = buildTemplateData(entry(), detectedContext())
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", pasted, build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("Kagura Bachi Ch. 134", out)
    }

    /** A user's own layout for `{source}` still wins, and can read the parts. */
    @Test
    fun aUserLayoutForSourceStillWins() = runBlocking {
        val custom = "{{#*inline \"source\"}}{{mangaTitle}} p.{{page}}{{/inline}}"
        val build = buildTemplateData(entry(), detectedContext())
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", custom, build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("Kagura Bachi p.8", out)
    }

    @Test
    fun sourcePromptIsSkippedOnlyWhenTheMetadataCanAnswer() {
        val on = AnkiSettings(sourcePromptEnabled = true, sourcePromptInPopup = true)
        // Detected: the prompt must never open over a reader page.
        assertFalse(on.shouldPromptSource(inApp = false, detectedSource = "Kagura Bachi Ch. 134"))
        assertFalse(on.shouldPromptSource(inApp = false, detectedSource = "Kagura Bachi"))
        // Nothing detected: the toggle still does what it says.
        assertTrue(on.shouldPromptSource(inApp = false, detectedSource = ""))
        // Toggle off: no prompt either way.
        val off = AnkiSettings()
        assertFalse(off.shouldPromptSource(inApp = false, detectedSource = ""))
        assertFalse(off.shouldPromptSource(inApp = false, detectedSource = "Kagura Bachi Ch. 134"))
    }

    /**
     * The in-app host always has nothing detected (getting there means MangaJisho
     * is in the foreground, not the reader), so it prompts exactly as before.
     */
    @Test
    fun theInAppHostAlwaysFallsBackToThePrompt() {
        val on = AnkiSettings(sourcePromptEnabled = true, sourcePromptInApp = true)
        assertTrue(on.shouldPromptSource(inApp = true, detectedSource = ""))
        // Per-host gating is unchanged by the detection.
        assertFalse(on.shouldPromptSource(inApp = false, detectedSource = ""))
    }

    /**
     * The one-line source a card format is meant to build out of the detected
     * values. This is the whole point of exposing them separately, so it is
     * pinned end to end: context -> template data -> handlebars.
     */
    @Test
    fun mangaSourceVariablesRenderIntoOneLine() = runBlocking {
        val build = buildTemplateData(entry(), detectedContext())
        val errors = mutableListOf<String>()
        val out = engine.renderField(
            "{mangaTitle} Ch.{chapterNumber} p.{page}/{pageCount} ({readerApp})",
            defaultSource(),
            build,
            errors
        )
        assertTrue(errors.isEmpty())
        assertEquals("Kagura Bachi Ch.134 p.8/16 (Komikku)", out)
    }

    @Test
    fun mangaSourceKebabMarkersRenderTheSameParts() = runBlocking {
        val build = buildTemplateData(entry(), detectedContext())
        val errors = mutableListOf<String>()
        val out = engine.renderField(
            "{manga-title}|{chapter-number}|{chapter-name}|{page}|{page-count}|{reader-app}",
            defaultSource(),
            build,
            errors
        )
        assertTrue(errors.isEmpty())
        assertEquals("Kagura Bachi|134|Back to the port|8|16|Komikku", out)
    }

    /** Nothing detected (a non-reader app, or the integration turned off). */
    @Test
    fun mangaSourceMarkersAreEmptyWithoutADetection() = runBlocking {
        val build = buildTemplateData(entry(), AnkiNoteContext(fullQuery = "x"))
        val errors = mutableListOf<String>()
        val out = engine.renderField(
            "{manga-title}|{chapter-number}|{page}",
            defaultSource(),
            build,
            errors
        )
        assertTrue(errors.isEmpty())
        assertEquals("||", out)
    }

    /**
     * Regression: a user who pasted the default template *before* the source
     * markers existed has no `manga-title` partial in it, and every card came
     * out as `{manga-title-render-error} Ch.{chapter-number-render-error}`.
     * App-owned markers are now defined by the engine, not by the template
     * asset, so they resolve against any template.
     */
    @Test
    fun appMarkersResolveAgainstATemplateThatPredatesThem() = runBlocking {
        // A hand-written template with no partials at all.
        val bare = "{{#*inline \"expression\"}}{{definition.expression}}{{/inline}}"
        val build = buildTemplateData(entry(), detectedContext())
        val errors = mutableListOf<String>()
        val out = engine.renderField(
            "{manga-title} Ch.{chapter-number} p.{page}",
            bare,
            build,
            errors
        )
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("Kagura Bachi Ch.134 p.8", out)
    }

    /** A user's own definition of an app marker still wins over the built-in. */
    @Test
    fun aUserPartialCanOverrideAnAppMarker() = runBlocking {
        val custom = "{{#*inline \"source\"}}OVERRIDDEN{{/inline}}"
        val build = buildTemplateData(entry(), detectedContext())
        val errors = mutableListOf<String>()
        val out = engine.renderField("{source}", custom, build, errors)
        assertTrue("errors: $errors", errors.isEmpty())
        assertEquals("OVERRIDDEN", out)
    }

    private fun detectedContext() = AnkiNoteContext(
        fullQuery = "x",
        mangaTitle = "Kagura Bachi",
        chapterNumber = "134",
        chapterName = "Back to the port",
        page = 8,
        pageCount = 16,
        readerApp = "Komikku"
    )

    @Test
    fun cardListSwipeSettingsRoundTrip() {
        val settings = AnkiSettings(
            swipeLeftAction = app.mangajisho.anki.AnkiSwipeAction.NONE,
            swipeRightAction = app.mangajisho.anki.AnkiSwipeAction.DELETE,
            confirmDelete = false
        )
        val restored = AnkiSettings.fromJson(settings.toJson().toString())
        assertEquals(
            app.mangajisho.anki.AnkiSwipeAction.NONE,
            restored.swipeLeftAction
        )
        assertEquals(
            app.mangajisho.anki.AnkiSwipeAction.DELETE,
            restored.swipeRightAction
        )
        assertFalse(restored.confirmDelete)
        // Defaults: swiping left deletes, swiping right does nothing.
        val defaults = AnkiSettings.fromJson(AnkiSettings().toJson().toString())
        assertEquals(
            app.mangajisho.anki.AnkiSwipeAction.DELETE,
            defaults.swipeLeftAction
        )
        assertEquals(
            app.mangajisho.anki.AnkiSwipeAction.NONE,
            defaults.swipeRightAction
        )
        assertTrue(defaults.confirmDelete)
        // Legacy payloads used a single `swipeDirection`; it migrates to that side.
        val legacyLeft = AnkiSettings.fromJson("""{"enable":true}""")
        assertEquals(
            app.mangajisho.anki.AnkiSwipeAction.DELETE,
            legacyLeft.swipeLeftAction
        )
        assertEquals(
            app.mangajisho.anki.AnkiSwipeAction.NONE,
            legacyLeft.swipeRightAction
        )
        val legacyRight = AnkiSettings.fromJson("""{"enable":true,"swipeDirection":"RIGHT"}""")
        assertEquals(
            app.mangajisho.anki.AnkiSwipeAction.NONE,
            legacyRight.swipeLeftAction
        )
        assertEquals(
            app.mangajisho.anki.AnkiSwipeAction.DELETE,
            legacyRight.swipeRightAction
        )
    }

    // ---- Redundant / self-healing persistence ----

    @Test
    fun parseOrNullRejectsMissingAndCorrupt() {
        assertNull(AnkiSettings.parseOrNull(null))
        assertNull(AnkiSettings.parseOrNull(""))
        assertNull(AnkiSettings.parseOrNull("   "))
        // Truncated JSON (a plausible corrupted write) must NOT parse as
        // defaults — returning null is what lets load() use a backup.
        assertNull(AnkiSettings.parseOrNull("""{"enable":true,"cardFormats":["""))
        assertNull(AnkiSettings.parseOrNull("not json at all"))
    }

    @Test
    fun parseOrNullAcceptsValidAndKeepsFullConfig() {
        val settings = AnkiSettings(
            fieldTemplate = "{{expression}}",
            cardFormats = listOf(
                AnkiCardFormat(
                    deck = "Japanese",
                    model = "Basic",
                    fields = mapOf("Front" to AnkiField("{expression}"))
                )
            )
        )
        val parsed = AnkiSettings.parseOrNull(settings.toJson().toString())
        assertNotNull(parsed)
        assertEquals("Japanese", parsed!!.cardFormats.first().deck)
        assertEquals("Basic", parsed.cardFormats.first().model)
        assertEquals("{{expression}}", parsed.fieldTemplate)
    }

    @Test
    fun browserEnabledFlagRoundTripsAndDefaultsOn() {
        val settings = AnkiSettings(
            cardFormats = listOf(
                AnkiCardFormat(deck = "Japanese", model = "Basic", enabledInBrowser = false),
                AnkiCardFormat(deck = "Names", model = "JMnedict")
            )
        )
        val parsed = AnkiSettings.parseOrNull(settings.toJson().toString())!!
        assertEquals(false, parsed.cardFormats[0].enabledInBrowser)
        assertEquals(true, parsed.cardFormats[1].enabledInBrowser)
        // Legacy payloads predate the key; absent means enabled.
        val legacy = AnkiSettings.fromJson("""{"cardFormats":[{"deck":"A","model":"B"}]}""")
        assertEquals(true, legacy.cardFormats.first().enabledInBrowser)
    }

    @Test
    fun fromJsonFallsBackToDefaultsOnlyWhenNothingParses() {
        // fromJson keeps the old contract (never null) for call sites that
        // don't need the distinction.
        assertEquals(AnkiSettings(), AnkiSettings.fromJson("{broken"))
        assertEquals("cat", AnkiSettings.fromJson("""{"tags":["cat"]}""").tags.single())
    }

    @Test
    fun schemaVersionIsPersisted() {
        val json = AnkiSettings().toJson()
        assertEquals(AnkiSettings.CURRENT_SCHEMA_VERSION, json.optInt("schemaVersion", -1))
    }

    @Test
    fun apiKeyCanBeMigratedFromLegacyJsonButIsNeverSerialized() {
        val legacy = AnkiSettings.fromJson(
            """{"apiKey":"legacy-secret","server":"https://anki.example"}"""
        )

        assertEquals("legacy-secret", legacy.apiKey)
        val persisted = legacy.toJson().toString()
        assertFalse(persisted.contains("apiKey"))
        assertFalse(persisted.contains("legacy-secret"))
        assertEquals("", AnkiSettings.fromJson(persisted).apiKey)
    }

    @Test
    fun removedSettingsAreDiscardedWhenLegacyConfigurationIsLoaded() {
        val legacy = AnkiSettings.fromJson(
            """{"checkAllModels":true,"duplicateCheckFirst":true,"displayTagsAndFlags":"ALWAYS","noteGuiMode":"EDIT","downloadTimeoutMs":1234}"""
        ).toJson()

        assertFalse(legacy.has("checkAllModels"))
        assertFalse(legacy.has("duplicateCheckFirst"))
        assertFalse(legacy.has("displayTagsAndFlags"))
        assertFalse(legacy.has("noteGuiMode"))
        assertFalse(legacy.has("downloadTimeoutMs"))
    }

    // ---- Template rendering ----

    @Test
    fun screenshotMarkerRendersStoredFile() = runBlocking {
        val upload = ScreenshotUpload(
            byteArrayOf(1, 2, 3),
            "mangajisho_screenshot_20260927_000000_000.png",
            "image/png"
        )
        val build = buildTemplateData(
            entry(),
            AnkiNoteContext(fullQuery = "猫"),
            screenshotFileName = upload.fileName
        )
        val errors = mutableListOf<String>()
        val out = engine.renderField("{screenshot}", defaultSource(), build, errors)
        assertTrue(errors.isEmpty())
        assertTrue(out.contains("""<img src="${upload.fileName}""""))
    }

    @Test
    fun screenshotMarkerEmptyWithoutFile() = runBlocking {
        val build = buildTemplateData(entry(), AnkiNoteContext(fullQuery = "猫"))
        val errors = mutableListOf<String>()
        val out = engine.renderField("{screenshot}", defaultSource(), build, errors)
        assertTrue(errors.isEmpty())
        assertEquals("", out)
    }

    @Test
    fun noteBuilderPassesScreenshotThrough() = runBlocking {
        val format = AnkiCardFormat(
            deck = "Japanese",
            model = "Basic",
            fields = mapOf("Picture" to AnkiField("{screenshot}"))
        )
        val built = AnkiNoteBuilder.createNote(
            entry(),
            format,
            AnkiNoteContext(fullQuery = "猫"),
            emptyList(),
            templateSource = defaultSource(),
            screenshotFileName = "shot.png"
        )
        assertTrue(built.note.fields["Picture"]!!.contains("shot.png"))
        assertTrue(built.errors.isEmpty())
    }
}
