package com.du.mangajisho

import com.du.mangajisho.anki.AnkiCardPageBuilder
import com.du.mangajisho.anki.AnkiCardRecord
import com.du.mangajisho.anki.AnkiCardSource
import com.du.mangajisho.anki.AnkiCardStore
import com.du.mangajisho.anki.ScreenshotUpload
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Anki tab history tests: newest-first ordering (future-proof for imported
 * cards), upsert-by-note-id, JSON round-trip preserving field order, local
 * screenshot media, edit-mode field updates, and the detail page builder.
 */
class AnkiCardStoreTest {

    private fun tempStore(): AnkiCardStore {
        val root = Files.createTempDirectory("mj-anki-store").toFile()
        return AnkiCardStore(
            cardsFile = java.io.File(root, "created_cards.json"),
            mediaDir = java.io.File(root, "cards")
        )
    }

    private fun record(
        noteId: Long,
        expression: String = "猫",
        createdAt: Long = 0L,
        source: AnkiCardSource = AnkiCardSource.APP,
        fields: Map<String, String> = linkedMapOf(
            "Expression" to "<a>$expression</a>",
            "Glossary" to "<ol><li>cat</li></ol>"
        ),
        screenshotPath: String? = null
    ) = AnkiCardRecord(
        noteId = noteId,
        expression = expression,
        sentence = "猫が好き",
        deck = "Japanese",
        model = "MangaJisho",
        formatName = "MangaJisho",
        fields = fields,
        screenshotPath = screenshotPath,
        createdAt = createdAt,
        source = source
    )

    @Test
    fun `sorts newest first with note id tie-break`() {
        val sorted = AnkiCardStore.sort(
            listOf(
                record(1, createdAt = 100),
                record(3, createdAt = 300),
                record(2, createdAt = 300),
                record(4, createdAt = 200)
            )
        )
        assertEquals(listOf(3L, 2L, 4L, 1L), sorted.map { it.noteId })
    }

    @Test
    fun `imported cards sort by their timestamp too`() {
        val sorted = AnkiCardStore.sort(
            listOf(
                record(1, createdAt = 100, source = AnkiCardSource.APP),
                record(2, createdAt = 300, source = AnkiCardSource.IMPORTED)
            )
        )
        assertEquals(AnkiCardSource.IMPORTED, sorted.first().source)
    }

    @Test
    fun `upsert replaces the same note id and keeps its position`() {
        val store = tempStore()
        store.upsert(record(1, createdAt = 100))
        store.upsert(record(2, createdAt = 300))
        store.upsert(record(1, expression = "犬", createdAt = 999), null)

        assertEquals(2, store.cards.value.size)
        val updated = store.cards.value.first { it.noteId == 1L }
        assertEquals("犬", updated.expression)
        assertEquals(100L, updated.createdAt)
        assertEquals(listOf(2L, 1L), store.cards.value.map { it.noteId })
    }

    @Test
    fun `persists and reloads with field order`() {
        val root = Files.createTempDirectory("mj-anki-reload").toFile()
        val file = java.io.File(root, "created_cards.json")
        val media = java.io.File(root, "cards")

        AnkiCardStore(file, media).upsert(record(42, expression = "猫", createdAt = 10))

        val reloaded = AnkiCardStore(file, media)
        assertEquals(1, reloaded.cards.value.size)
        val rec = reloaded.cards.value.first()
        assertEquals(42L, rec.noteId)
        assertEquals(listOf("Expression", "Glossary"), rec.fields.keys.toList())
    }

    @Test
    fun `stores screenshot bytes under the effective filename`() {
        val store = tempStore()
        val bytes = byteArrayOf(1, 2, 3, 4)
        val saved = store.upsert(
            record(7, createdAt = 1),
            ScreenshotUpload(bytes, "mangajisho_screenshot_x.jpg", "image/jpeg")
        )
        val path = saved.screenshotPath
        assertNotNull(path)
        val file = java.io.File(path!!)
        assertTrue(file.isFile)
        assertTrue(bytes.contentEquals(file.readBytes()))
        assertTrue(file.name == "mangajisho_screenshot_x.jpg")
    }

    @Test
    fun `updateFields refreshes the list expression from the Expression field`() {
        val store = tempStore()
        store.upsert(record(5, expression = "猫", createdAt = 1))

        val updated = store.updateFields(
            5,
            linkedMapOf("Expression" to "<ruby>猫<rt>ねこ</rt></ruby>", "Glossary" to "cat")
        )

        assertNotNull(updated)
        assertEquals("猫", updated!!.expression)
    }

    @Test
    fun `updateFields with a screenshot overwrites the old media file`() {
        val store = tempStore()
        val first = store.upsert(
            record(9, createdAt = 1),
            ScreenshotUpload(byteArrayOf(1, 2), "old.png", "image/png")
        )
        val oldPath = java.io.File(first.screenshotPath!!)

        val updated = store.updateFields(
            9,
            mapOf("Expression" to "<b>猫</b>"),
            ScreenshotUpload(byteArrayOf(9, 8, 7), "new.png", "image/png")
        )

        assertNotNull(updated)
        val newPath = java.io.File(updated!!.screenshotPath!!)
        assertTrue(newPath.isFile)
        assertTrue(byteArrayOf(9, 8, 7).contentEquals(newPath.readBytes()))
        assertTrue(!oldPath.exists())
    }

    @Test
    fun `stripHtml removes ruby readings and tags`() {
        assertEquals(
            "猫",
            AnkiCardStore.stripHtml("<ruby>猫<rt>ねこ</rt><rp>(</rp></ruby>")
        )
    }

    @Test
    fun `page builder renders every field and escapes the field name`() {
        val html = AnkiCardPageBuilder.build(
            record = record(
                1,
                fields = linkedMapOf(
                    "A & B" to "<b>bold</b>",
                    "Empty" to ""
                )
            ),
            dark = true,
            backgroundHex = "#121212",
            textHex = "#ffffff",
            mutedHex = "#aaaaaa",
            borderHex = "#333333"
        )
        assertTrue(html.contains("A &amp; B"))
        assertTrue(html.contains("<b>bold</b>"))
        assertTrue(html.contains("(empty)"))
        assertTrue(html.contains(AnkiCardPageBuilder.IMAGE_OPEN_URL))
    }
}
