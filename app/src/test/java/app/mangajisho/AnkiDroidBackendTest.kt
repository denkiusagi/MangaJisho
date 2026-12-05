package app.mangajisho

import app.mangajisho.anki.AnkiNote
import app.mangajisho.anki.DuplicateScope
import app.mangajisho.anki.backend.AnkiDroidBackend
import app.mangajisho.anki.backend.AnkiException
import app.mangajisho.anki.backend.DroidNote
import app.mangajisho.anki.backend.DroidProvider
import app.mangajisho.anki.backend.buildDroidDuplicateQuery
import app.mangajisho.anki.backend.droidBase64Decode
import app.mangajisho.anki.backend.escapeDroidQuery
import app.mangajisho.anki.backend.joinFields
import app.mangajisho.anki.backend.mapFieldsToModelOrder
import app.mangajisho.anki.backend.splitFields
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** In-memory [DroidProvider]; records inserts/updates/queries for assertions. */
private class FakeDroidProvider(
    var installed: Boolean = true,
    var permission: Boolean = true,
    var decks: List<Pair<Long, String>> = listOf(1L to "Japanese"),
    var models: Map<Long, Pair<String, List<String>>> = mapOf(
        100L to ("Basic" to listOf("Front", "Back"))
    ),
    var notes: MutableMap<Long, DroidNote> = mutableMapOf(),
    var nextId: Long = 1000L,
    var moveSucceeds: Boolean = true,
    var deleteSucceeds: Boolean = true
) : DroidProvider {
    var lastInsertFlds: String? = null
    var lastBrowserQuery: String? = null
    var movedCards: MutableList<Pair<Long, Long>> = mutableListOf()
    var syncedPackage: String? = null
    var browserResults: List<Long> = emptyList()
    var lastMediaBytes: ByteArray? = null
    var lastMediaName: String? = null
    var lastMediaExt: String? = null

    override fun providerPackage(): String? = if (installed) "com.ichi2.anki" else null
    override fun specVersion(): Int = if (installed) 2 else -1
    override fun hasPermission(): Boolean = permission
    override fun deckNames(): List<Pair<Long, String>> = decks
    override fun modelNames(): List<Pair<Long, String>> =
        models.map { (id, nameToFields) -> id to nameToFields.first }
    override fun modelFieldNames(modelId: Long): List<String> =
        models[modelId]?.second ?: emptyList()

    override fun insertNote(modelId: Long, fldsJoined: String, tagsSpaceSeparated: String): Long {
        lastInsertFlds = fldsJoined
        val id = nextId++
        notes[id] = DroidNote(
            id,
            modelId,
            splitFields(fldsJoined),
            tagsSpaceSeparated.split(' ').filter { it.isNotEmpty() }
        )
        return id
    }

    override fun moveNoteCardsToDeck(noteId: Long, deckId: Long): Boolean {
        if (moveSucceeds) movedCards.add(noteId to deckId)
        return moveSucceeds
    }

    override fun getNote(noteId: Long): DroidNote? = notes[noteId]

    override fun updateNoteFlds(noteId: Long, fldsJoined: String): Boolean {
        val existing = notes[noteId] ?: return false
        notes[noteId] = existing.copy(fields = splitFields(fldsJoined))
        return true
    }

    override fun deleteNote(noteId: Long): Boolean =
        if (deleteSucceeds) notes.remove(noteId) != null else false

    override fun findNoteIdsByBrowserQuery(query: String): List<Long> {
        lastBrowserQuery = query
        return browserResults
    }

    override fun insertMedia(bytes: ByteArray, preferredName: String, extension: String): String {
        lastMediaBytes = bytes
        lastMediaName = preferredName
        lastMediaExt = extension
        return "$preferredName.$extension"
    }

    override fun sendSync(ankiDroidPackage: String) {
        syncedPackage = ankiDroidPackage
    }
}

private fun note() = AnkiNote(
    fields = mapOf("Front" to "食べる", "Back" to "to eat"),
    tags = listOf("mangajisho"),
    deckName = "Japanese",
    modelName = "Basic"
)

class AnkiDroidBackendTest {

    @Test
    fun fieldSeparatorRoundTrip() {
        assertEquals(listOf("a", "b", "c"), splitFields(joinFields(listOf("a", "b", "c"))))
        assertEquals(emptyList<String>(), splitFields(""))
    }

    @Test
    fun fieldsMapToModelOrder() {
        assertEquals(
            listOf("back-val", "front-val"),
            mapFieldsToModelOrder(
                mapOf("Front" to "front-val", "Back" to "back-val"),
                listOf("Back", "Front")
            )
        )
        assertEquals(
            listOf("x", ""),
            mapFieldsToModelOrder(mapOf("Front" to "x"), listOf("Front", "Back"))
        )
    }

    @Test
    fun duplicateBrowserQueryShape() {
        // Yomitan's whole-term quoting: `"deck:X" "note:Y" "field:value"`.
        // Quoting ONLY the field name (`"field":value`) matches nothing
        // on-device (verified against real AnkiDroid data), so the whole
        // `field:value` term is quoted instead.
        assertEquals(
            "\"note:Basic\" \"Front:食べる\"",
            buildDroidDuplicateQuery("Front", "食べる", "Basic", null)
        )
        assertEquals(
            "\"deck:Japanese\" \"note:Basic\" \"Front:食べる\"",
            buildDroidDuplicateQuery("Front", "食べる", "Basic", "Japanese")
        )
        assertEquals("aabb", escapeDroidQuery("aa\"bb\""))
    }

    @Test
    fun deckModelListing() = runBlocking {
        val backend = AnkiDroidBackend(FakeDroidProvider())
        assertEquals(listOf("Japanese"), backend.deckNames())
        assertEquals(listOf("Basic"), backend.modelNames())
        assertEquals(listOf("Front", "Back"), backend.modelFieldNames("Basic"))
    }

    @Test
    fun addNoteOrdersFieldsAndMovesCards() = runBlocking {
        val provider = FakeDroidProvider(
            models = mapOf(100L to ("Basic" to listOf("Back", "Front")))
        )
        val backend = AnkiDroidBackend(provider)
        val id = backend.addNote(note())
        // Stored in the model's field order, 0x1f-joined.
        assertEquals(joinFields(listOf("to eat", "食べる")), provider.lastInsertFlds)
        assertEquals(listOf(id to 1L), provider.movedCards)
    }

    @Test
    fun failedCardMoveIsReportedAndInsertedNoteIsRolledBack() = runBlocking {
        val provider = FakeDroidProvider(moveSucceeds = false)
        val backend = AnkiDroidBackend(provider)

        try {
            backend.addNote(note())
            fail("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.ANKI_ERROR, e.kind)
        }
        assertTrue("failed add must not leave a default-deck note", provider.notes.isEmpty())
    }

    @Test
    fun addNoteMissingDeckOrModelErrors() = runBlocking {
        val backend = AnkiDroidBackend(FakeDroidProvider())
        try {
            backend.addNote(note().copy(deckName = "Nope"))
            fail("expected AnkiException")
        } catch (e: AnkiException) {
            assertTrue(e.message!!.contains("Nope"))
        }
        try {
            backend.addNote(note().copy(modelName = "Nope"))
            fail("expected AnkiException")
        } catch (e: AnkiException) {
            assertTrue(e.message!!.contains("Nope"))
        }
    }

    @Test
    fun findDuplicatesUsesBrowserSyntax() = runBlocking {
        val provider = FakeDroidProvider().apply { browserResults = listOf(7L) }
        val backend = AnkiDroidBackend(provider)
        assertEquals(listOf(7L), backend.findDuplicates(note(), DuplicateScope.DECK))
        assertEquals(
            "\"deck:Japanese\" \"note:Basic\" \"Front:食べる\"",
            provider.lastBrowserQuery
        )
        backend.findDuplicates(note(), DuplicateScope.COLLECTION)
        assertEquals(
            "\"note:Basic\" \"Front:食べる\"",
            provider.lastBrowserQuery
        )
        backend.findDuplicates(note().copy(deckName = "Japanese::Manga"), DuplicateScope.DECK_ROOT)
        assertEquals(
            "\"deck:Japanese\" \"note:Basic\" \"Front:食べる\"",
            provider.lastBrowserQuery
        )
        // DECK keeps the full subdeck name: Anki's `deck:` search already
        // covers child decks, so rooting here made DECK match a *parent* deck's
        // notes (and overwrite the wrong deck's note).
        backend.findDuplicates(note().copy(deckName = "Japanese::Manga"), DuplicateScope.DECK)
        assertEquals(
            "\"deck:Japanese::Manga\" \"note:Basic\" \"Front:食べる\"",
            provider.lastBrowserQuery
        )
        // Blank first field matches nothing.
        assertEquals(
            emptyList<Long>(),
            backend.findDuplicates(note().copy(fields = mapOf("Front" to "")), DuplicateScope.DECK)
        )
    }

    @Test
    fun updateNoteFieldsMergesFullArrayAndRejectsUnknownFields() = runBlocking {
        val provider = FakeDroidProvider(
            notes = mutableMapOf(5L to DroidNote(5L, 100L, listOf("old-front", "old-back"), emptyList()))
        )
        val backend = AnkiDroidBackend(provider)
        backend.updateNoteFields(5L, mapOf("Back" to "new-back"))
        assertEquals(listOf("old-front", "new-back"), provider.notes[5L]!!.fields)
        // A field the note type doesn't have is rejected, not silently dropped
        // (this is the bug that made screenshot edits not reach Anki).
        try {
            backend.updateNoteFields(5L, mapOf("Unknown" to "x"))
            fail("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.ANKI_ERROR, e.kind)
        }
        try {
            backend.updateNoteFields(999L, mapOf("Back" to "x"))
            fail("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.ANKI_ERROR, e.kind)
        }
    }

    @Test
    fun deleteNotesRemovesThem() = runBlocking {
        val provider = FakeDroidProvider(
            notes = mutableMapOf(5L to DroidNote(5L, 100L, listOf("f", "b"), emptyList()))
        )
        val backend = AnkiDroidBackend(provider)
        backend.deleteNotes(listOf(5L))
        assertEquals(null, provider.notes[5L])
    }

    @Test
    fun deleteNotesFailsWhenProviderDoesNotConfirmDeletion() = runBlocking {
        val provider = FakeDroidProvider(
            notes = mutableMapOf(5L to DroidNote(5L, 100L, listOf("f", "b"), emptyList())),
            deleteSucceeds = false
        )
        val backend = AnkiDroidBackend(provider)

        try {
            backend.deleteNotes(listOf(5L))
            fail("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.ANKI_ERROR, e.kind)
        }
        assertTrue("failed delete must leave the provider record intact", provider.notes.containsKey(5L))
    }

    @Test
    fun notesInfoShapeFitsOverwriteMerge() = runBlocking {        val provider = FakeDroidProvider(
            notes = mutableMapOf(5L to DroidNote(5L, 100L, listOf("f", "b"), listOf("t")))
        )
        val backend = AnkiDroidBackend(provider)
        val info = backend.notesInfo(listOf(5L)).single()
        assertEquals("f", info.getJSONObject("fields").getJSONObject("Front").getString("value"))
        assertEquals("b", info.getJSONObject("fields").getJSONObject("Back").getString("value"))
    }

    @Test
    fun notInstalledAndPermissionErrors() = runBlocking {
        val missing = AnkiDroidBackend(FakeDroidProvider(installed = false))
        try {
            missing.version()
            fail("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.UNREACHABLE, e.kind)
        }
        val denied = AnkiDroidBackend(FakeDroidProvider(permission = false))
        try {
            denied.deckNames()
            fail("expected AnkiException")
        } catch (e: AnkiException) {
            assertTrue(e.message!!.contains("grant", ignoreCase = true))
        }
    }

    @Test
    fun syncSendsDoSyncIntent() = runBlocking {
        val provider = FakeDroidProvider()
        AnkiDroidBackend(provider).sync()
        assertEquals("com.ichi2.anki", provider.syncedPackage)
    }

    @Test
    fun unsupportedCapabilitiesThrow() = runBlocking {
        val backend = AnkiDroidBackend(FakeDroidProvider())
        assertTrue(backend.capabilities.canCheckDuplicates)
        assertTrue(backend.capabilities.canAddNotes)
        assertTrue(backend.capabilities.canSync)
        assertTrue(backend.capabilities.canStoreMedia)
        try {
            backend.suspend(listOf(1L))
            fail("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.UNSUPPORTED, e.kind)
        }
    }

    @Test
    fun retrieveMediaFileFallsBackToSafReader() = runBlocking {
        val bytes = byteArrayOf(9, 8, 7)
        var asked: String? = null
        val backend = AnkiDroidBackend(
            FakeDroidProvider(),
            mediaReader = { name -> asked = name; bytes }
        )
        val result = backend.retrieveMediaFile("paste-abc.jpg")
        assertTrue(result!!.contentEquals(bytes))
        assertEquals("paste-abc.jpg", asked)
    }

    @Test
    fun retrieveMediaFileRejectsUnsafeNames() = runBlocking {
        var asked = false
        val backend = AnkiDroidBackend(
            FakeDroidProvider(),
            mediaReader = { asked = true; byteArrayOf(1) }
        )
        assertEquals(null, backend.retrieveMediaFile("../secret.png"))
        assertEquals(null, backend.retrieveMediaFile("a/b.png"))
        assertTrue("fallback must not run for unsafe names", !asked)
    }

    @Test
    fun storeMediaFilePassesBytesThrough() = runBlocking {
        droidBase64Decode = { java.util.Base64.getDecoder().decode(it) }
        try {
            val provider = FakeDroidProvider()
            val backend = AnkiDroidBackend(provider)
            val base = "mangajisho_audio_jpod101_20260926_063049_451"
            val stored = backend.storeMediaFile("$base.mp3", "eA==")
            // Single extension: preferred carries none, ext travels separately.
            assertEquals("$base.mp3", stored)
            assertEquals(base, provider.lastMediaName)
            assertEquals("mp3", provider.lastMediaExt)
            assertTrue(provider.lastMediaBytes!!.contentEquals(byteArrayOf(0x78.toByte())))
        } finally {
            droidBase64Decode = { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }
        }
    }
}
