package app.mangajisho

import app.mangajisho.anki.AnkiCardPageBuilder
import app.mangajisho.anki.AnkiCardRecord
import app.mangajisho.anki.AnkiCardSource
import app.mangajisho.anki.AnkiCardStore
import app.mangajisho.anki.ScreenshotUpload
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Anki local cache tests: bounded metadata, date-added round-trip + legacy
 * migration, per-record backup recovery, local screenshot media, and the
 * detail page builder.
 */
class AnkiCardStoreTest {

    private data class Sandbox(val store: AnkiCardStore, val file: java.io.File, val media: java.io.File)

    private fun sandbox(name: String = "mj-anki-store"): Sandbox {
        val root = Files.createTempDirectory(name).toFile()
        val file = java.io.File(root, "created_cards.json")
        val media = java.io.File(root, "cards")
        return Sandbox(AnkiCardStore(file, media), file, media)
    }

    private fun tempStore(): AnkiCardStore = sandbox().store

    private fun record(
        noteId: Long,
        expression: String = "猫",
        dateAdded: Long = 0L,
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
        dateAdded = dateAdded,
        source = source
    )

    @Test
    fun `upsert replaces the same note id and keeps its date added`() {
        val store = tempStore()
        store.upsert(record(1, dateAdded = 100).copy(deck = "First"))
        store.upsert(record(2, dateAdded = 300))
        store.upsert(record(1, expression = "犬", dateAdded = 999).copy(deck = "Latest"))

        val updated = store.get(1)
        assertEquals("Latest", updated?.deck)
        assertEquals(100L, updated?.dateAdded)
        assertNotNull(store.get(2))
    }

    @Test
    fun `persists only small metadata and reloads it by note id`() {
        val box = sandbox("mj-anki-reload")
        box.store.upsert(record(42, expression = "猫", dateAdded = 10))

        val reloaded = AnkiCardStore(box.file, box.media)
        val rec = reloaded.get(42)
        assertNotNull(rec)
        assertEquals(42L, rec!!.noteId)
        assertEquals(10L, rec.dateAdded)
        assertEquals("Japanese", rec.deck)
        assertTrue("field HTML is read from Anki, never duplicated locally", rec.fields.isEmpty())
    }

    @Test
    fun `metadata count is capped without writing a whole-history json file`() {
        val box = sandbox("mj-anki-cap")
        val store = AnkiCardStore(box.file, box.media, maxMetadataRecords = 2)
        store.upsert(record(1, dateAdded = 1))
        store.upsert(record(2, dateAdded = 2))
        store.upsert(record(3, dateAdded = 3))

        assertNull(store.get(1))
        assertNotNull(store.get(2))
        assertNotNull(store.get(3))
        assertEquals(
            2,
            java.io.File(box.file.parentFile, "card_metadata")
                .listFiles()!!.count { it.name.endsWith(".json") }
        )
        assertTrue("field-history JSON must not be created", !box.file.exists())
    }

    @Test
    fun `clearCache wipes records and cached media files`() {
        val store = tempStore()
        store.upsert(
            record(7, dateAdded = 1),
            ScreenshotUpload(byteArrayOf(1, 2, 3), "shot.png", "image/png")
        )
        assertNotNull(store.get(7))
        assertTrue(java.io.File(store.mediaDirPath, "shot.png").isFile)

        store.clearCache()

        assertNull(store.get(7))
        assertTrue(java.io.File(store.mediaDirPath, "shot.png").isFile.not())
        // Reloading from disk stays empty (the per-note metadata directory is empty).
        val reloaded = AnkiCardStore(
            java.io.File(java.io.File(store.mediaDirPath).parentFile, "created_cards.json"),
            java.io.File(store.mediaDirPath)
        )
        assertNull(reloaded.get(7))
    }

    @Test
    fun `reads legacy createdAt as dateAdded`() {
        val box = sandbox("mj-anki-legacy")
        box.file.writeText("""[{"noteId":3,"expression":"猫","createdAt":123}]""")

        val store = AnkiCardStore(box.file, box.media)
        assertEquals(123L, store.get(3)?.dateAdded)
    }

    @Test
    fun `falls back to a per-note backup and repairs its primary when corrupt`() {
        val box = sandbox("mj-anki-backup")
        box.store.upsert(record(1, dateAdded = 10).copy(deck = "Old"))
        box.store.upsert(record(1, dateAdded = 20).copy(deck = "New"))
        val metadata = java.io.File(box.file.parentFile, "card_metadata/1.json")
        // The per-note .bak holds the previous good metadata row.
        metadata.writeText("{not json")

        val recovered = AnkiCardStore(box.file, box.media)
        assertEquals("Old", recovered.get(1)?.deck)
        // The corrupt primary was repaired from its small backup.
        assertTrue(metadata.readText().contains("Old"))
    }

    @Test
    fun `stores screenshot bytes under the effective filename`() {
        val store = tempStore()
        val bytes = byteArrayOf(1, 2, 3, 4)
        val saved = store.upsert(
            record(7, dateAdded = 1),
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
    fun `field HTML is not written into the local metadata cache`() {
        val store = tempStore()
        store.upsert(record(5, expression = "猫", dateAdded = 1))
        assertTrue(store.get(5)!!.fields.isEmpty())
    }

    @Test
    fun `upserting a replacement screenshot removes the old cached copy`() {
        val store = tempStore()
        val first = store.upsert(
            record(9, dateAdded = 1),
            ScreenshotUpload(byteArrayOf(1, 2), "old.png", "image/png")
        )
        val oldPath = java.io.File(first.screenshotPath!!)

        val updated = store.upsert(
            record(9, dateAdded = 1).copy(screenshotPath = first.screenshotPath),
            ScreenshotUpload(byteArrayOf(9, 8, 7), "new.png", "image/png")
        )

        val newPath = java.io.File(updated.screenshotPath!!)
        assertTrue(newPath.isFile)
        assertTrue(byteArrayOf(9, 8, 7).contentEquals(newPath.readBytes()))
        assertTrue(!oldPath.exists())
    }

    @Test
    fun `stripHtml removes furigana readings and tags`() {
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
