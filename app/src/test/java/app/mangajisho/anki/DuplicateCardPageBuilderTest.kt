package app.mangajisho.anki

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateCardPageBuilderTest {

    private fun record(
        deck: String = "",
        fields: Map<String, String> = emptyMap()
    ) = AnkiCardRecord(
        noteId = 1L,
        expression = fields.entries.firstOrNull { it.value.isNotBlank() }?.value.orEmpty(),
        deck = deck,
        fields = fields
    )

    private fun html(
        record: AnkiCardRecord,
        previewFields: List<AnkiPreviewField> = emptyList(),
        media: Map<String, String> = emptyMap()
    ) = DuplicateCardPageBuilder.build(
        record = record,
        previewFields = previewFields,
        media = media,
        dark = false,
        backgroundHex = "#ffffff",
        textHex = "#000000",
        mutedHex = "#777777"
    )

    // ---- default: every field, labelled by its own name ----

    @Test
    fun withNoConfigurationEveryFieldIsListedUnderItsOwnName() {
        val page = html(
            record(fields = linkedMapOf("Expression" to "食べる", "Reading" to "たべる"))
        )
        assertTrue(page.contains("Already in Anki"))
        assertTrue(page.contains("<div class=\"mj-dup-field-name\">Expression</div>"))
        assertTrue(page.contains("<div class=\"mj-dup-field-name\">Reading</div>"))
        assertTrue(page.contains("食べる"))
        assertTrue(page.contains("たべる"))
    }

    @Test
    fun blankFieldsAreSkippedInTheDefaultListing() {
        val page = html(record(fields = linkedMapOf("Expression" to "猫", "Sentence" to "")))
        assertTrue(page.contains("Expression"))
        assertFalse(page.contains("<div class=\"mj-dup-field-name\">Sentence</div>"))
    }

    @Test
    fun resolveRowsDefaultsToEveryFieldInOrder() {
        val rows = DuplicateCardPageBuilder.resolveRows(
            record(fields = linkedMapOf("A" to "1", "B" to "2")),
            previewFields = emptyList()
        )
        assertEquals(listOf("A" to "1", "B" to "2"), rows)
    }

    // ---- configured rows ----

    @Test
    fun configuredRowShowsTheFirstCandidateTheCardHas() {
        val rows = DuplicateCardPageBuilder.resolveRows(
            record(fields = linkedMapOf("Word" to "猫", "Expression" to "ignored")),
            previewFields = listOf(AnkiPreviewField("Word", listOf("Expression", "Word")))
        )
        // "Expression" is listed first, so it wins even though the card also has "Word".
        assertEquals(listOf("Word" to "ignored"), rows)

        val onlyWord = DuplicateCardPageBuilder.resolveRows(
            record(fields = linkedMapOf("Word" to "猫")),
            previewFields = listOf(AnkiPreviewField("Word", listOf("Expression", "Word")))
        )
        assertEquals(listOf("Word" to "猫"), onlyWord)
    }

    @Test
    fun aRowWithNoMatchingFieldDisappears() {
        val rows = DuplicateCardPageBuilder.resolveRows(
            record(fields = linkedMapOf("Expression" to "猫")),
            previewFields = listOf(
                AnkiPreviewField("Word", listOf("Expression")),
                AnkiPreviewField("Glossary", listOf("Glossary", "Meaning"))
            )
        )
        assertEquals(listOf("Word" to "猫"), rows)
    }

    @Test
    fun oneConfigurationServesSeveralNoteTypes() {
        val config = listOf(
            AnkiPreviewField("Word", listOf("Expression", "Word")),
            AnkiPreviewField("Glossary", listOf("Glossary", "Meaning"))
        )
        val noteA = record(fields = linkedMapOf("Expression" to "猫", "Glossary" to "a cat"))
        val noteB = record(fields = linkedMapOf("Word" to "犬", "Meaning" to "a dog"))
        assertEquals(
            listOf("Word" to "猫", "Glossary" to "a cat"),
            DuplicateCardPageBuilder.resolveRows(noteA, config)
        )
        assertEquals(
            listOf("Word" to "犬", "Glossary" to "a dog"),
            DuplicateCardPageBuilder.resolveRows(noteB, config)
        )
    }

    @Test
    fun fieldNameMatchingIsExactFirstThenCaseInsensitive() {
        val rows = DuplicateCardPageBuilder.resolveRows(
            record(fields = linkedMapOf("GLOSSARY" to "found", "Reading" to "r")),
            previewFields = listOf(AnkiPreviewField("Glossary", listOf("Glossary")))
        )
        assertEquals(listOf("Glossary" to "found"), rows)
    }

    @Test
    fun aBlankLabelFallsBackToTheMatchedFieldName() {
        val rows = DuplicateCardPageBuilder.resolveRows(
            record(fields = linkedMapOf("Expression" to "猫")),
            previewFields = listOf(AnkiPreviewField("", listOf("Expression")))
        )
        assertEquals(listOf("Expression" to "猫"), rows)
    }

    @Test
    fun configuredRowsRenderWithTheirLabels() {
        val page = html(
            record(fields = linkedMapOf("Expression" to "猫", "Meaning" to "a cat")),
            previewFields = listOf(AnkiPreviewField("Word", listOf("Expression", "Word")))
        )
        assertTrue(page.contains("<div class=\"mj-dup-field-name\">Word</div>"))
        assertTrue(page.contains("猫"))
        // The unconfigured field is not shown at all.
        assertFalse(page.contains("a cat"))
    }

    // ---- deck, escaping, sanitizing ----

    @Test
    fun rendersDeckWhenKnown() {
        val page = html(record(deck = "Japanese::Manga", fields = linkedMapOf("A" to "1")))
        assertTrue(page.contains("<div class=\"mj-dup-deck\">"))
        assertTrue(page.contains("Japanese::Manga"))
        assertFalse(html(record(deck = "")).contains("<div class=\"mj-dup-deck\">"))
    }

    @Test
    fun plainTextValuesAreEscapedButHtmlIsNot() {
        val page = html(
            record(fields = linkedMapOf("Symbol" to "a < b & c", "Glossary" to "<b>bold</b>"))
        )
        assertTrue(page.contains("a &lt; b &amp; c"))
        assertFalse(page.contains("a < b"))
        assertTrue(page.contains("<b>bold</b>"))
    }

    @Test
    fun sanitizeGlossaryStripsActiveContent() {
        val dirty = "<script>alert(1)</script><p onclick=\"evil()\">hi</p>" +
            "<a href=\"javascript:evil()\">x</a><img src=x onerror=evil()>"
        val clean = DuplicateCardPageBuilder.sanitizeGlossary(dirty)
        assertFalse(clean.contains("<script"))
        assertFalse(clean.contains("alert(1)"))
        assertFalse(clean.contains("onclick"))
        assertFalse(clean.contains("onerror"))
        assertFalse(clean.contains("javascript:"))
        assertTrue(clean.contains("hi"))
        assertTrue(clean.contains("x</a>"))

        val page = html(record(fields = linkedMapOf("Glossary" to dirty)))
        assertFalse(page.contains("<script>alert(1)"))
        assertFalse(page.contains("onclick"))
    }

    @Test
    fun htmlEntitiesCannotObfuscateActiveUrlsOrFilePaths() {
        val dirty = "<a href=\"java&#x73;cript:evil()\">safe text</a>" +
            "<img src=\"file:///data/data/private.png\">" +
            "<img src=\"../private.png\">"
        val clean = DuplicateCardPageBuilder.sanitizeGlossary(dirty)

        assertFalse(clean.contains("javascript:"))
        assertFalse(clean.contains("file:///"))
        assertFalse(clean.contains("../private.png"))
        assertTrue(clean.contains("safe text"))
    }

    @Test
    fun inlineStylesAndSvgAreRemovedWhileFuriganaAndTablesRemain() {
        val dirty = "<div style=\"background:url(https://tracker.invalid/x)\">" +
            "<ruby>猫<rt>ねこ</rt></ruby><table><tr><td>cat</td></tr></table>" +
            "<svg onload=\"evil()\"><script>evil()</script></svg></div>"
        val clean = DuplicateCardPageBuilder.sanitizeGlossary(dirty)

        assertFalse(clean.contains("style=\""))
        assertFalse(clean.contains("tracker.invalid"))
        assertFalse(clean.contains("<svg"))
        assertFalse(clean.contains("onload"))
        assertTrue(clean.contains("<ruby>猫<rt>ねこ</rt></ruby>"))
        assertTrue(clean.contains("<table>"))
        assertTrue(clean.contains("cat"))
    }

    @Test
    fun furiganaSurvivesAsMarkup() {
        val page = html(record(fields = linkedMapOf("Reading" to "<ruby>食<rt>た</rt></ruby>")))
        assertTrue(page.contains("<ruby>食<rt>た</rt></ruby>"))
    }

// ---- images are field content, not an always-on block ----

@Test
fun aPictureFieldIsInlinedRatherThanLeftBroken() {
    // What a `{screenshot}` field actually stores: a bare media filename, which
    // cannot resolve against the preview WebView's https origin.
    val card = record(fields = linkedMapOf("Picture" to "<img src=\"shot.jpg\" />"))
    val data = "data:image/jpeg;base64,AAAA"
    val page = html(card, media = mapOf("shot.jpg" to data))
    assertTrue(page.contains("<img src=\"$data\""))
    assertFalse(page.contains("shot.jpg\" />"))
}

@Test
fun anImageAppearsOnlyWhenADisplayedFieldReferencesOne() {
    // No picture field mapped => no image anywhere on the page.
    val card = record(
        fields = linkedMapOf(
            "Word" to "猫",
            "Picture" to "<img src=\"shot.jpg\" />"
        )
    )
    val data = "data:image/jpeg;base64,AAAA"
    val onlyWord = html(
        card,
        previewFields = listOf(AnkiPreviewField("Word", listOf("Word"))),
        media = mapOf("shot.jpg" to data)
    )
    assertFalse(onlyWord.contains("<img"))
    assertFalse(onlyWord.contains("mj-dup-image"))

    val withPicture = html(
        card,
        previewFields = listOf(AnkiPreviewField("Picture", listOf("Picture"))),
        media = mapOf("shot.jpg" to data)
    )
    assertTrue(withPicture.contains("<img src=\"$data\""))
}

@Test
fun anUnresolvableImageBecomesAPlaceholderNotABrokenGlyph() {
    val card = record(fields = linkedMapOf("Picture" to "<img src=\"gone.jpg\" />"))
    val page = html(card, media = emptyMap())
    assertFalse(page.contains("<img"))
    assertTrue(page.contains("[image unavailable]"))
}

@Test
fun inlineImagesLeavesRemoteAndDataUrisAlone() {
    val already = "<img src=\"data:image/png;base64,AAAA\" />"
    assertEquals(already, DuplicateCardPageBuilder.inlineImages(already, emptyMap()))
    val remote = "<img src=\"https://example.com/a.png\" />"
    assertEquals(remote, DuplicateCardPageBuilder.inlineImages(remote, emptyMap()))
    val rooted = "<img src=\"/collection/a.png\" />"
    assertEquals(rooted, DuplicateCardPageBuilder.inlineImages(rooted, emptyMap()))
}

@Test
fun imageDataUriReadsFileAndDetectsMime() {
        val dir = kotlin.io.path.createTempDirectory("mj-dup").toFile()
        try {
            val png = File(dir, "shot.png")
            png.writeBytes(byteArrayOf(1, 2, 3, 4))
            val uri = DuplicateCardPageBuilder.imageDataUri(png.absolutePath)
            assertTrue(uri!!.startsWith("data:image/png;base64,"))
            assertTrue(uri.endsWith("AQIDBA=="))

            val jpg = File(dir, "shot.JPG")
            jpg.writeBytes(byteArrayOf(9, 9))
            assertTrue(
                DuplicateCardPageBuilder.imageDataUri(jpg.absolutePath)!!
                    .startsWith("data:image/jpeg;base64,")
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun imageDataUriIsNullForMissingOrEmpty() {
        assertNull(DuplicateCardPageBuilder.imageDataUri(null))
        assertNull(DuplicateCardPageBuilder.imageDataUri(""))
        assertNull(DuplicateCardPageBuilder.imageDataUri("Z:\\definitely\\missing.png"))
        val empty = File(
            kotlin.io.path.createTempDirectory("mj-dup-empty").toFile(), "empty.png"
        ).apply { writeBytes(ByteArray(0)) }
        assertNull(DuplicateCardPageBuilder.imageDataUri(empty.absolutePath))
    }
}
