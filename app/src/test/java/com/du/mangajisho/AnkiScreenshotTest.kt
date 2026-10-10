package com.du.mangajisho

import com.du.mangajisho.anki.AnkiCardFormat
import com.du.mangajisho.anki.AnkiCardRecord
import com.du.mangajisho.anki.AnkiField
import com.du.mangajisho.anki.AnkiNoteBuilder
import com.du.mangajisho.anki.AnkiNoteContext
import com.du.mangajisho.anki.AnkiSettings
import com.du.mangajisho.anki.CardImageState
import com.du.mangajisho.anki.ScreenshotUpload
import com.du.mangajisho.anki.cardImageState
import com.du.mangajisho.anki.screenshotExtension
import com.du.mangajisho.anki.screenshotFieldFor
import com.du.mangajisho.anki.screenshotFileName
import com.du.mangajisho.anki.setScreenshotValue
import com.du.mangajisho.anki.imageFileNames
import com.du.mangajisho.anki.screenshotMimeType
import com.du.mangajisho.anki.template.AnkiTemplateEngine
import com.du.mangajisho.anki.template.buildTemplateData
import com.du.mangajisho.anki.usesScreenshotMarker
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
            swipeLeftAction = com.du.mangajisho.anki.AnkiSwipeAction.NONE,
            swipeRightAction = com.du.mangajisho.anki.AnkiSwipeAction.DELETE,
            confirmDelete = false
        )
        val restored = AnkiSettings.fromJson(settings.toJson().toString())
        assertEquals(
            com.du.mangajisho.anki.AnkiSwipeAction.NONE,
            restored.swipeLeftAction
        )
        assertEquals(
            com.du.mangajisho.anki.AnkiSwipeAction.DELETE,
            restored.swipeRightAction
        )
        assertFalse(restored.confirmDelete)
        // Defaults: swiping left deletes, swiping right does nothing.
        val defaults = AnkiSettings.fromJson(AnkiSettings().toJson().toString())
        assertEquals(
            com.du.mangajisho.anki.AnkiSwipeAction.DELETE,
            defaults.swipeLeftAction
        )
        assertEquals(
            com.du.mangajisho.anki.AnkiSwipeAction.NONE,
            defaults.swipeRightAction
        )
        assertTrue(defaults.confirmDelete)
        // Legacy payloads used a single `swipeDirection`; it migrates to that side.
        val legacyLeft = AnkiSettings.fromJson("""{"enable":true}""")
        assertEquals(
            com.du.mangajisho.anki.AnkiSwipeAction.DELETE,
            legacyLeft.swipeLeftAction
        )
        assertEquals(
            com.du.mangajisho.anki.AnkiSwipeAction.NONE,
            legacyLeft.swipeRightAction
        )
        val legacyRight = AnkiSettings.fromJson("""{"enable":true,"swipeDirection":"RIGHT"}""")
        assertEquals(
            com.du.mangajisho.anki.AnkiSwipeAction.NONE,
            legacyRight.swipeLeftAction
        )
        assertEquals(
            com.du.mangajisho.anki.AnkiSwipeAction.DELETE,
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
