package com.du.mangajisho

import com.du.mangajisho.anki.AnkiCardBrowser
import com.du.mangajisho.anki.AnkiCardFormat
import com.du.mangajisho.anki.AnkiCardRecord
import com.du.mangajisho.anki.AnkiCardStore
import com.du.mangajisho.anki.AnkiSettings
import com.du.mangajisho.anki.DuplicateScope
import com.du.mangajisho.anki.AnkiNote
import com.du.mangajisho.anki.ScreenshotUpload
import com.du.mangajisho.anki.backend.AnkiBackend
import com.du.mangajisho.anki.backend.AnkiCapabilities
import com.du.mangajisho.anki.backend.buildBrowserQuery
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Anki-tab browser tests: the deck+note-type query shape and dedup, the
 * newest-first index built from note ids, lazy windowed paging, field mapping
 * (expression/sentence extraction + HTML stripping), and the local screenshot
 * merge that keeps the existing row/detail UI working.
 */
class AnkiCardBrowserTest {

    private fun tempStore(): AnkiCardStore {
        val root = Files.createTempDirectory("mj-anki-browser").toFile()
        return AnkiCardStore(File(root, "created_cards.json"), File(root, "cards"))
    }

    private fun settingsOf(vararg deckModel: Pair<String, String>): AnkiSettings =
        AnkiSettings(
            cardFormats = deckModel.mapIndexed { index, (deck, model) ->
                AnkiCardFormat(name = "format$index", deck = deck, model = model)
            }
        )

    private fun note(noteId: Long, vararg fields: Pair<String, String>): JSONObject {
        val fieldsObj = JSONObject()
        fields.forEachIndexed { index, (name, value) ->
            fieldsObj.put(name, JSONObject().put("value", value).put("order", index))
        }
        return JSONObject()
            .put("noteId", noteId)
            .put("modelName", "Jitendex")
            .put("fields", fieldsObj)
            .put("tags", "")
    }

    /** In-memory backend: canned ids per query and canned notes per id. */
    private class FakeBackend(
        private val idsByQuery: Map<String, List<Long>>,
        private val notes: Map<Long, JSONObject>,
        private val retrievableMedia: Map<String, ByteArray>? = null
    ) : AnkiBackend {
        var lastQueries: List<String> = emptyList()
        override val capabilities = AnkiCapabilities(canRetrieveMedia = retrievableMedia != null)
        override suspend fun version(): Int = 6
        override suspend fun deckNames(): List<String> = emptyList()
        override suspend fun modelNames(): List<String> = emptyList()
        override suspend fun modelFieldNames(modelName: String): List<String> = emptyList()
        override suspend fun canAddNotesWithDetail(notes: List<AnkiNote>): List<Boolean>? = null
        override suspend fun canAddNotes(notes: List<AnkiNote>): List<Boolean> = notes.map { true }
        override suspend fun addNote(note: AnkiNote): Long = 0L
        override suspend fun findNotes(query: String): List<Long> = idsByQuery[query] ?: emptyList()
        override suspend fun findNotesMulti(queries: List<String>): List<List<Long>> {
            lastQueries = queries
            return queries.map { idsByQuery[it] ?: emptyList() }
        }
        override suspend fun findDuplicates(note: AnkiNote, scope: DuplicateScope): List<Long> =
            emptyList()
        override suspend fun notesInfo(noteIds: List<Long>): List<JSONObject> =
            noteIds.mapNotNull { notes[it] }
        override suspend fun storeMediaFile(fileName: String, dataBase64: String): String = fileName
        override suspend fun retrieveMediaFile(fileName: String): ByteArray? =
            retrievableMedia?.get(fileName)
        override suspend fun updateNoteFields(noteId: Long, fields: Map<String, String>) {}
        override suspend fun deleteNotes(noteIds: List<Long>) {}
        override suspend fun suspend(noteIds: List<Long>) {}
        override suspend fun guiBrowse(noteIds: List<Long>) {}
        override suspend fun sync() {}
    }

    private fun browser(
        backend: FakeBackend,
        settings: AnkiSettings,
        store: AnkiCardStore = tempStore(),
        pageSize: Int = 20
    ): Pair<AnkiCardBrowser, AnkiCardStore> {
        val b = AnkiCardBrowser(
            settings = { settings },
            backendProvider = { backend },
            localStoreProvider = { store },
            pageSize = pageSize
        )
        return b to store
    }

    @Test
    fun browserQueryTargetsDeckAndNoteType() {
        assertEquals(
            "\"deck:Japanese::Mining\" \"note:Jitendex\"",
            buildBrowserQuery("Japanese::Mining", "Jitendex")
        )
    }

    @Test
    fun browserQueryStripsQuotes() {
        assertEquals(
            "\"deck:My Deck\" \"note:Basic\"",
            buildBrowserQuery("My \"Deck\"", "Basic")
        )
    }

    @Test
    fun uniquePairsDeduplicateAndDropBlanks() {
        val formats = listOf(
            AnkiCardFormat(deck = "Japanese", model = "Jitendex"),
            AnkiCardFormat(deck = "Japanese", model = "Jitendex"), // duplicate setup
            AnkiCardFormat(deck = "Names", model = "JMnedict"),
            AnkiCardFormat(deck = "", model = "NoDeck"),
            AnkiCardFormat(deck = "NoModel", model = "")
        )
        assertEquals(
            listOf("Japanese" to "Jitendex", "Names" to "JMnedict"),
            AnkiCardBrowser.uniqueDeckModelPairs(formats)
        )
    }

    @Test
    fun formatsDisabledInBrowserAreSkipped() {
        val formats = listOf(
            AnkiCardFormat(deck = "Japanese", model = "Jitendex"),
            AnkiCardFormat(deck = "Names", model = "JMnedict", enabledInBrowser = false),
            AnkiCardFormat(deck = "Kanji", model = "Kanji", enabledInBrowser = false)
        )
        assertEquals(
            listOf("Japanese" to "Jitendex"),
            AnkiCardBrowser.uniqueDeckModelPairs(formats)
        )
    }

    @Test
    fun refreshBuildsNewestFirstIndexAcrossQueries() = runBlocking {
        val q1 = buildBrowserQuery("Japanese", "Jitendex")
        val q2 = buildBrowserQuery("Names", "JMnedict")
        val backend = FakeBackend(
            idsByQuery = mapOf(q1 to listOf(100L, 300L), q2 to listOf(200L)),
            notes = mapOf(
                100L to note(100L, "Expression" to "old"),
                200L to note(200L, "Expression" to "mid"),
                300L to note(300L, "Expression" to "new")
            )
        )
        val (browser, _) = browser(
            backend,
            settingsOf("Japanese" to "Jitendex", "Names" to "JMnedict")
        )

        browser.refresh()

        assertEquals(listOf(q1, q2), backend.lastQueries)
        assertEquals(listOf(300L, 200L, 100L), browser.cards.value.map { it.noteId })
        assertFalse(browser.hasMore.value)
    }

    @Test
    fun loadMoreStreamsWindowsAndStopsAtEnd() = runBlocking {
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to (1L..5L).toList()),
            notes = (1L..5L).associateWith { note(it, "Expression" to "e$it") }
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"), pageSize = 2)

        browser.refresh()
        assertEquals(listOf(5L, 4L), browser.cards.value.map { it.noteId })
        assertTrue(browser.hasMore.value)

        browser.loadMore()
        assertEquals(listOf(5L, 4L, 3L, 2L), browser.cards.value.map { it.noteId })
        assertTrue(browser.hasMore.value)

        browser.loadMore()
        assertEquals(listOf(5L, 4L, 3L, 2L, 1L), browser.cards.value.map { it.noteId })
        assertFalse(browser.hasMore.value)

        browser.loadMore() // no-op past the end
        assertEquals(5, browser.cards.value.size)
    }

    @Test
    fun refreshIfNeededDoesNotReloadUntilStale() = runBlocking {
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(1L)),
            notes = mapOf(1L to note(1L, "Expression" to "e"))
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"))

        browser.refreshIfNeeded()
        backend.lastQueries = emptyList()
        browser.refreshIfNeeded()
        assertTrue("no reload while fresh", backend.lastQueries.isEmpty())

        browser.markStale()
        browser.refreshIfNeeded()
        assertEquals(listOf(query), backend.lastQueries)
    }

    @Test
    fun noteFieldsMapExpressionSentenceAndStripHtml() = runBlocking {
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(42L)),
            notes = mapOf(
                42L to note(
                    42L,
                    "Expression" to "<b>猫</b>",
                    "Reading" to "ねこ",
                    "Sentence" to "<span>猫が<em>いる</em></span>",
                    "Glossary" to "<ol><li>cat</li></ol>"
                )
            )
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"))

        browser.refresh()

        val record = browser.cards.value.single()
        assertEquals("猫", record.expression)
        assertEquals("ねこ", record.reading)
        assertEquals("猫がいる", record.sentence)
        assertEquals(42L, record.dateAdded)
        assertEquals("Jitendex", record.model)
        assertEquals(listOf("Expression", "Reading", "Sentence", "Glossary"), record.fields.keys.toList())
    }

    @Test
    fun localScreenshotIsMergedIntoAnkiCard() = runBlocking {
        val store = tempStore()
        store.upsert(
            AnkiCardRecord(noteId = 7L, expression = "old", fields = mapOf("Expression" to "old")),
            ScreenshotUpload(byteArrayOf(1, 2, 3), "mangajisho_screenshot.png", "image/png")
        )
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(7L)),
            notes = mapOf(
                7L to note(
                    7L,
                    "Expression" to "new",
                    "Picture" to "<img src=\"mangajisho_screenshot.png\" />"
                )
            )
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"), store = store)

        browser.refresh()

        val record = browser.cards.value.single()
        assertEquals("new", record.expression) // fields come from Anki
        assertNotNull("screenshot path from the local cache", record.screenshotPath)
        assertTrue(record.screenshotPath!!.endsWith("mangajisho_screenshot.png"))
    }

    @Test
    fun staleLocalScreenshotReplacedByAnkiImage() = runBlocking {
        // The card's image was changed in Anki (new filename). The old local
        // copy is still on disk but must not win: the browser resolves the
        // image the card currently references and fetches it.
        val store = tempStore()
        store.upsert(
            AnkiCardRecord(
                noteId = 7L,
                expression = "old",
                fields = mapOf("Picture" to "<img src=\"old.png\" />")
            ),
            ScreenshotUpload(byteArrayOf(1, 2, 3), "old.png", "image/png")
        )
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(7L)),
            notes = mapOf(7L to note(7L, "Picture" to "<img src=\"new.png\" />")),
            retrievableMedia = mapOf("new.png" to byteArrayOf(9, 9, 9))
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"), store = store)

        browser.refresh()

        val path = browser.cards.value.single().screenshotPath
        assertNotNull("new Anki image fetched instead of the stale local copy", path)
        assertTrue(path!!.endsWith("new.png"))
        assertFalse("stale local copy must not be used", path.endsWith("old.png"))
    }

    @Test
    fun hardRefreshClearsStaleCacheAndReloadsFromAnki() = runBlocking {
        val store = tempStore()
        // A stale local record whose field image was changed in Anki.
        store.upsert(
            AnkiCardRecord(
                noteId = 7L,
                expression = "old",
                fields = mapOf("Picture" to "<img src=\"old.png\" />")
            ),
            ScreenshotUpload(byteArrayOf(1, 2, 3), "old.png", "image/png")
        )
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(7L)),
            notes = mapOf(7L to note(7L, "Expression" to "new", "Picture" to "<img src=\"new.png\" />")),
            retrievableMedia = mapOf("new.png" to byteArrayOf(9, 9, 9))
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"), store = store)

        browser.refresh()
        // Before the hard refresh the stale local screenshot is still present.
        assertTrue(File(store.mediaDirPath, "old.png").isFile)

        browser.hardRefresh()

        // Cache wiped, then the note re-read from Anki with its current image.
        assertTrue(File(store.mediaDirPath, "old.png").isFile.not())
        val record = browser.cards.value.single()
        assertEquals("new", record.expression)
        assertTrue(record.screenshotPath!!.endsWith("new.png"))
    }

    @Test
    fun removeAndPatchFieldsMutateLoadedList() = runBlocking {
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(1L, 2L)),
            notes = mapOf(
                1L to note(1L, "Expression" to "one"),
                2L to note(2L, "Expression" to "two")
            )
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"))

        browser.refresh()
        browser.patchFields(2L, mapOf("Expression" to "<b>edited</b>", "Sentence" to "s"))
        assertEquals("edited", browser.cards.value.first { it.noteId == 2L }.expression)

        browser.remove(1L)
        assertEquals(listOf(2L), browser.cards.value.map { it.noteId })
    }

    @Test
    fun prependAddsNewestWhenInitialized() = runBlocking {
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(1L)),
            notes = mapOf(1L to note(1L, "Expression" to "one"))
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"))

        browser.refresh()
        browser.prepend(AnkiCardRecord(noteId = 99L, expression = "fresh"))
        assertEquals(listOf(99L, 1L), browser.cards.value.map { it.noteId })
    }

    @Test
    fun screenshotResolvedFromCardImageFieldWithoutStoreRecord() = runBlocking {
        val store = tempStore()
        File(store.mediaDirPath).mkdirs()
        File(store.mediaDirPath, "pic.png").writeBytes(byteArrayOf(1, 2, 3))
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(9L)),
            notes = mapOf(9L to note(9L, "Word" to "x", "Picture" to "<img src=\"pic.png\" />"))
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"), store = store)

        browser.refresh()

        val record = browser.cards.value.single()
        assertNotNull("screenshot resolved from the card's <img> field", record.screenshotPath)
        assertTrue(record.screenshotPath!!.endsWith("pic.png"))
    }

    @Test
    fun screenshotNullWhenReferencedMediaNotCached() = runBlocking {
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(9L)),
            notes = mapOf(9L to note(9L, "Picture" to "<img src=\"missing.png\" />"))
        )
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"))

        browser.refresh()

        assertNull(browser.cards.value.single().screenshotPath)
    }

    @Test
    fun missingMediaFetchedFromAnkiAndCached() = runBlocking {
        val query = buildBrowserQuery("Japanese", "Jitendex")
        val backend = FakeBackend(
            idsByQuery = mapOf(query to listOf(5L)),
            notes = mapOf(5L to note(5L, "Picture" to "<img src=\"remote.png\" />")),
            retrievableMedia = mapOf("remote.png" to byteArrayOf(9, 8, 7))
        )
        val store = tempStore()
        val (browser, _) = browser(backend, settingsOf("Japanese" to "Jitendex"), store = store)

        browser.refresh()

        val path = browser.cards.value.single().screenshotPath
        assertNotNull("media fetched from Anki and cached", path)
        assertTrue(File(path!!).isFile)
        assertTrue(path.endsWith("remote.png"))
    }
}
