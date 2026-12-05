package app.mangajisho

import app.mangajisho.anki.AnkiButtonRenderer
import app.mangajisho.anki.AnkiDuplicateChecker
import app.mangajisho.anki.AnkiNote
import app.mangajisho.anki.AnkiNoteBuilder
import app.mangajisho.anki.ButtonMode
import app.mangajisho.anki.DuplicateBehavior
import app.mangajisho.anki.DuplicateScope
import app.mangajisho.anki.OverwriteMode
import app.mangajisho.anki.backend.AnkiBackend
import app.mangajisho.anki.backend.AnkiCapabilities
import app.mangajisho.anki.backend.AnkiConnectBackend
import app.mangajisho.anki.backend.AnkiException
import app.mangajisho.anki.backend.buildDuplicateQuery
import app.mangajisho.anki.backend.escapeQuery
import app.mangajisho.anki.backend.getRootDeckName
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.UnknownServiceException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnkiPhase1Test {

    // ---- Marker-substitution tests live in AnkiTemplateTest (engine) ----

    // ---- Overwrite merge modes ----

    @Test
    fun overwriteModes() {        val get = AnkiNoteBuilder::getOverwrittenField
        assertEquals("new", get("old", "new", OverwriteMode.OVERWRITE))
        assertEquals("old\nnew", get("old", "new", OverwriteMode.APPEND))
        assertEquals("new\nold", get("old", "new", OverwriteMode.PREPEND))
        assertEquals("old", get("old", "new", OverwriteMode.COALESCE))
        assertEquals("new", get("", "new", OverwriteMode.COALESCE))
        assertEquals("new", get("old", "new", OverwriteMode.COALESCE_NEW))
        assertEquals("old", get("old", "", OverwriteMode.COALESCE_NEW))
        assertEquals("old", get("old", "new", OverwriteMode.SKIP))
        assertEquals("new", get("", "new", OverwriteMode.APPEND))
    }

    // ---- Duplicate queries ----

    @Test
    fun duplicateQueryBuilding() {
        // Exact Yomitan `_getNoteQuery` shape: whole query quoted, field name
        // lowercased, `"deck:<name>"` prefix for deck scopes.
        assertEquals(
            "\"expression:食べる\"",
            buildDuplicateQuery("Expression", "食べる", null, "collection")
        )
        assertEquals(
            "\"deck:Japanese\" \"expression:食べる\"",
            buildDuplicateQuery("Expression", "食べる", "Japanese", "deck")
        )
        // Quotes are stripped like Yomitan's _escapeQuery.
        assertEquals("aabb", escapeQuery("aa\"bb\""))
        assertEquals("Japanese", getRootDeckName("Japanese::Manga"))
        assertEquals("Japanese", getRootDeckName("Japanese"))
    }

    @Test
    fun deckRootConversion() {
        val (scope, deck) = AnkiNoteBuilder.resolveDuplicateScope(
            DuplicateScope.DECK_ROOT, "Japanese::Manga"
        )
        assertEquals(DuplicateScope.DECK, scope)
        assertEquals("Japanese", deck)
    }

    @Test
    fun presentModesFollowDuplicateBehavior() {
        val present = AnkiDuplicateChecker::presentModes
        // Present in deck always shows the ADDED icon; the add-anyway
        // sub-button follows the behavior (absent under PREVENT).
        assertEquals(
            ButtonMode.ADDED to ButtonMode.ADD_DUPLICATE,
            present(DuplicateBehavior.NEW)
        )
        assertEquals(
            ButtonMode.ADDED to ButtonMode.OVERWRITE,
            present(DuplicateBehavior.OVERWRITE)
        )
        assertEquals(
            ButtonMode.ADDED to null,
            present(DuplicateBehavior.PREVENT)
        )
    }

    @Test
    fun probeKeyUsesFirstField() {
        val key = AnkiDuplicateChecker.probeKeyFor(
            AnkiNote(
                mapOf("Expression" to "食べる", "Reading" to "たべる"),
                emptyList(), "Japanese", "Basic"
            )
        )
        assertEquals(
            AnkiDuplicateChecker.ProbeKey("Japanese", "Basic", "Expression", "食べる"),
            key
        )
        assertNull(
            AnkiDuplicateChecker.probeKeyFor(
                AnkiNote(emptyMap(), emptyList(), "D", "M")
            )
        )
        assertNull(
            AnkiDuplicateChecker.probeKeyFor(
                AnkiNote(mapOf("F" to "  "), emptyList(), "D", "M")
            )
        )
    }

    @Test
    fun probeQueryUsesRootDeckForDeckRootScope() {
        // The probe builds its query with the *selected* scope, so the button
        // matches what the add will do. DECK_ROOT on `test::test2` queries the
        // root `test` (which Anki's `deck:` search expands to include the
        // subdeck), so a note in `test` is flagged as a duplicate of the
        // `test::test2` format; DECK keeps the full subdeck name.
        val note = AnkiNote(
            fields = mapOf("Word" to "静"),
            tags = emptyList(),
            deckName = "test::test2",
            modelName = "JP-Mining"
        )
        assertEquals(
            "\"deck:test::test2\" \"word:静\"",
            AnkiDuplicateChecker.duplicateQueryFor(note, DuplicateScope.DECK)
        )
        assertEquals(
            "\"deck:test\" \"word:静\"",
            AnkiDuplicateChecker.duplicateQueryFor(note, DuplicateScope.DECK_ROOT)
        )
        assertEquals(
            "\"word:静\"",
            AnkiDuplicateChecker.duplicateQueryFor(note, DuplicateScope.COLLECTION)
        )
    }

    @Test
    fun duplicateQueryForNoteUsesFirstField() {
        val note = AnkiNote(
            fields = mapOf("Expression" to "食べる", "Reading" to "たべる"),
            deckName = "Japanese",
            modelName = "Basic"
        )
        val query = AnkiDuplicateChecker.duplicateQueryFor(note, DuplicateScope.DECK)
        assertEquals("\"deck:Japanese\" \"expression:食べる\"", query)
        assertNull(
            AnkiDuplicateChecker.duplicateQueryFor(
                note.copy(fields = emptyMap()), DuplicateScope.COLLECTION
            )
        )
    }

    // ---- Note validity ----

    @Test
    fun noteValidity() {
        assertTrue(
            AnkiNoteBuilder.isNoteValid(
                AnkiNote(mapOf("F" to "x"), emptyList(), "D", "M")
            )
        )
        assertFalse(AnkiNoteBuilder.isNoteValid(AnkiNote(mapOf("F" to "x"), emptyList(), "", "M")))
        assertFalse(AnkiNoteBuilder.isNoteValid(AnkiNote(mapOf("F" to "x"), emptyList(), "D", "")))
        assertFalse(AnkiNoteBuilder.isNoteValid(AnkiNote(emptyMap(), emptyList(), "D", "M")))
    }

    // ---- Anki action URLs ----

    @Test
    fun parseAnkiAction() {
        assertEquals(3 to 1, AnkiButtonRenderer.parseAnkiAction("mangajisho-anki://add?entry=3&format=1"))
        assertNull(AnkiButtonRenderer.parseAnkiAction("https://example.com/?query=x"))
        assertNull(AnkiButtonRenderer.parseAnkiAction("mangajisho-anki://add?entry=x&format=1"))
        assertNull(AnkiButtonRenderer.parseAnkiAction("?query=食べる"))
    }

    @Test
    fun parseAnkiDuplicateAction() {
        assertEquals(
            3 to 1,
            AnkiButtonRenderer.parseAnkiDuplicateAction(
                "mangajisho-anki://duplicate?entry=3&format=1"
            )
        )
        // The add host is not the duplicate host, and vice versa.
        assertNull(
            AnkiButtonRenderer.parseAnkiDuplicateAction(
                "mangajisho-anki://add?entry=3&format=1"
            )
        )
        assertNull(AnkiButtonRenderer.parseAnkiAction("mangajisho-anki://duplicate?entry=3&format=1"))
        assertNull(AnkiButtonRenderer.parseAnkiDuplicateAction("https://example.com/?query=x"))
        assertNull(
            AnkiButtonRenderer.parseAnkiDuplicateAction(
                "mangajisho-anki://duplicate?entry=x&format=1"
            )
        )
    }

    @Test
    fun buttonContainerRendersPerFormat() {
        val buttons = listOf(
            AnkiButtonRenderer.Button(
                0,
                app.mangajisho.anki.AnkiButtonState(0),
                "MangaJisho",
                app.mangajisho.anki.AddNoteIcon.FILLED
            )
        )
        val html = AnkiButtonRenderer.renderContainer(2, buttons)
        assertTrue(html.contains("mangajisho-anki://add?entry=2&format=0"))
        // Yomitan position: actions float at the top of the entry header.
        assertTrue(html.contains("class=\"actions\""))
        assertTrue(html.contains("class=\"note-actions-container\""))
        assertTrue(html.contains("class=\"action-button-container\""))
        assertTrue(html.contains("data-card-format-index=\"0\""))
        // One shared plus glyph, style carried by data-icon.
        assertTrue(html.contains("data-icon=\"FILLED\""))
        assertTrue(html.contains("mj-anki-glyph"))
        assertEquals("", AnkiButtonRenderer.renderContainer(2, emptyList()))
    }

    @Test
    fun buttonContainerRendersAllStyles() {
        // NONE renders no button at all (skipped in buttonsForEntry), so the
        // data-icon renderer only ever sees the other styles.
        assertEquals(14, app.mangajisho.anki.AddNoteIcon.entries.size)
        val renderStyles = app.mangajisho.anki.AddNoteIcon.entries
            .filter { it != app.mangajisho.anki.AddNoteIcon.NONE }
        val buttons = renderStyles.mapIndexed { i, icon ->
            AnkiButtonRenderer.Button(
                i,
                app.mangajisho.anki.AnkiButtonState(i),
                "F$i",
                icon
            )
        }
        val html = AnkiButtonRenderer.renderContainer(0, buttons)
        renderStyles.forEach { icon ->
            assertTrue(html.contains("data-icon=\"${icon.name}\""))
        }
        // Exactly one shared plus glyph per button.
        assertEquals(
            buttons.size,
            html.split("mj-anki-glyph").size - 1
        )
    }

    @Test
    fun noButtonStyleRendersNoButton() {
        val buttons = AnkiButtonRenderer.buttonsForEntry(
            listOf(
                app.mangajisho.anki.AnkiCardFormat(
                    deck = "Default",
                    model = "Basic",
                    icon = app.mangajisho.anki.AddNoteIcon.NONE
                ),
                app.mangajisho.anki.AnkiCardFormat(
                    deck = "Default",
                    model = "Basic",
                    icon = app.mangajisho.anki.AddNoteIcon.FILLED
                )
            )
        )
        assertEquals(1, buttons.size)
        assertEquals(app.mangajisho.anki.AddNoteIcon.FILLED, buttons[0].icon)
    }

    @Test
    fun buttonInnerMatchesContainerContent() {
        // Patch parity: the JS in-place update must produce exactly what a
        // full rebuild emits for the same button (all modes incl. throbber).
        val modes = listOf(
            app.mangajisho.anki.ButtonMode.ADD,
            app.mangajisho.anki.ButtonMode.LOADING,
            app.mangajisho.anki.ButtonMode.ADDED
        )
        modes.forEach { mode ->
            val button = AnkiButtonRenderer.Button(
                0,
                app.mangajisho.anki.AnkiButtonState(0, mode, disabled = false),
                "F",
                app.mangajisho.anki.AddNoteIcon.FILLED
            )
            val inner = AnkiButtonRenderer.renderButton(0, button)
            val container = AnkiButtonRenderer.renderContainer(0, listOf(button))
            assertTrue("mode $mode", container.contains(inner))
        }
    }

    @Test
    fun buttonLoadingStateRendersThrobber() {        val buttons = listOf(
            AnkiButtonRenderer.Button(
                0,
                app.mangajisho.anki.AnkiButtonState(
                    0, app.mangajisho.anki.ButtonMode.LOADING, disabled = false
                ),
                "MangaJisho",
                app.mangajisho.anki.AddNoteIcon.FILLED
            )
        )
        val html = AnkiButtonRenderer.renderContainer(0, buttons)
        // Non-clickable throbber: span (not a link), loading mode, CSS spinner.
        assertTrue(html.contains("data-mode=\"loading\""))
        assertTrue(html.contains("class=\"mj-spinner\""))
        assertTrue(html.contains("<span class=\"mj-anki-button\""))
        assertFalse(html.contains("mangajisho-anki://add"))
        assertFalse(html.contains("mj-anki-glyph"))
    }

    @Test
    fun buttonAddedStateRendersCardIcon() {
        val buttons = listOf(
            AnkiButtonRenderer.Button(
                0,
                app.mangajisho.anki.AnkiButtonState(
                    0, app.mangajisho.anki.ButtonMode.ADDED, disabled = false
                ),
                "MangaJisho",
                app.mangajisho.anki.AddNoteIcon.FILLED
            )
        )
        val html = AnkiButtonRenderer.renderContainer(0, buttons)
        // Note-card icon stack: a link to the matched duplicate card, added
        // mode, distinct title.
        assertTrue(html.contains("class=\"mj-anki-stack\""))
        assertTrue(html.contains("data-mode=\"added\""))
        assertTrue(html.contains("Already in Anki (MangaJisho)"))
        assertTrue(html.contains("<a class=\"mj-anki-button\""))
        assertTrue(html.contains("mangajisho-anki://duplicate?entry=0&format=0"))
        assertFalse(html.contains("mangajisho-anki://add"))
        assertFalse(html.contains("mj-anki-dots"))
        // Exactly one glyph (the card, not the plus).
        assertEquals(1, html.split("mj-anki-glyph").size - 1)
    }

    @Test
    fun buttonAddedStateRendersAddAnywayStack() {
        fun added(anyway: app.mangajisho.anki.ButtonMode?) =
            AnkiButtonRenderer.renderContainer(
                0,
                listOf(
                    AnkiButtonRenderer.Button(
                        0,
                        app.mangajisho.anki.AnkiButtonState(
                            0,
                            app.mangajisho.anki.ButtonMode.ADDED,
                            disabled = false,
                            addAnyway = anyway
                        ),
                        "MangaJisho",
                        app.mangajisho.anki.AddNoteIcon.FILLED,
                        addAnyway = anyway
                    )
                )
            )
        // NEW behavior: dotted connector down to a purple add link.
        val duplicate = added(app.mangajisho.anki.ButtonMode.ADD_DUPLICATE)
        assertTrue(duplicate.contains("class=\"mj-anki-stack\""))
        assertTrue(duplicate.contains("class=\"mj-anki-dots\""))
        assertTrue(duplicate.contains("data-mode=\"add-duplicate\""))
        assertTrue(duplicate.contains("mangajisho-anki://add?entry=0&format=0"))
        assertTrue(duplicate.contains("mj-anki-add-anyway"))
        assertEquals(2, duplicate.split("mj-anki-glyph").size - 1)
        // OVERWRITE behavior: orange add link.
        val overwrite = added(app.mangajisho.anki.ButtonMode.OVERWRITE)
        assertTrue(overwrite.contains("data-mode=\"overwrite\""))
        assertTrue(overwrite.contains("mangajisho-anki://add?entry=0&format=0"))
        // PREVENT behavior: icon only, no sub-button.
        val prevented = added(null)
        assertFalse(prevented.contains("mj-anki-dots"))
        assertFalse(prevented.contains("mangajisho-anki://add"))
    }

    @Test
    fun buttonsForEntryMatchesStatesByFormatIndex() {
        val formats = listOf(
            app.mangajisho.anki.AnkiCardFormat(name = "Off"),
            app.mangajisho.anki.AnkiCardFormat(
                name = "On", deck = "D", model = "M"
            )
        )
        // States omit the unconfigured format: the ADDED state must still
        // land on format 1 instead of shifting to position 0.
        val states = listOf(
            app.mangajisho.anki.AnkiButtonState(
                1, app.mangajisho.anki.ButtonMode.ADDED, disabled = false
            )
        )
        val buttons = AnkiButtonRenderer.buttonsForEntry(formats, states)
        assertEquals(1, buttons.size)
        assertEquals(1, buttons[0].formatIndex)
        assertEquals(
            app.mangajisho.anki.ButtonMode.ADDED,
            buttons[0].state.mode
        )
        // No states -> UNKNOWN default.
        val fallback = AnkiButtonRenderer.buttonsForEntry(formats, null)
        assertEquals(
            app.mangajisho.anki.ButtonMode.UNKNOWN,
            fallback[0].state.mode
        )
    }

    @Test
    fun legacyIconNamesMigrate() {
        val icons = app.mangajisho.anki.AddNoteIcon.values().associateBy { it.name }
        fun migrated(name: String?) =
            app.mangajisho.anki.AddNoteIcon.fromPersistedName(name)
        assertEquals(icons["FILLED"], migrated("BIG_CIRCLE"))
        assertEquals(icons["MINIMAL"], migrated("SMALL_CIRCLE"))
        assertEquals(icons["ROUNDED"], migrated("BIG_SQUARE"))
        assertEquals(icons["ROUNDED"], migrated("BIG_DIAMOND"))
        assertEquals(icons["DIAMOND"], migrated("ELEVATED"))
        assertEquals(icons["FILLED"], migrated("bogus"))
        assertEquals(icons["FILLED"], migrated(null))
        // New names round-trip exactly (incl. NONE, DIAMOND variants).
        app.mangajisho.anki.AddNoteIcon.entries.forEach { icon ->
            assertEquals(icon, migrated(icon.name))
        }
        // Round-trips through settings JSON.
        val settings = app.mangajisho.anki.AnkiSettings(
            cardFormats = listOf(
                app.mangajisho.anki.AnkiCardFormat(icon = icons["OUTLINED"]!!)
            )
        )
        val restored = app.mangajisho.anki.AnkiSettings.fromJson(
            settings.toJson().toString()
        )
        assertEquals(icons["OUTLINED"], restored.cardFormats.first().icon)
        // Legacy persisted name still loads.
        val legacy = settings.toJson().toString().replace("OUTLINED", "BIG_DIAMOND")
        assertEquals(
            icons["ROUNDED"],
            app.mangajisho.anki.AnkiSettings.fromJson(legacy).cardFormats.first().icon
        )
    }

    // ---- AnkiConnect transport shaping ----

    @Test
    fun ankiConnectEnvelopeAndParsing() = runBlocking {
        var lastBody = ""
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, body ->
                lastBody = body
                """{"result": ["Default"], "error": null}"""
            }
        )
        assertEquals(listOf("Default"), backend.deckNames())
        val sent = JSONObject(lastBody)
        assertEquals("deckNames", sent.getString("action"))
        assertEquals(6, sent.getInt("version"))
    }

    @Test
    fun ankiConnectResolvesNoteDeckViaCardsInfo() = runBlocking {
        val actions = mutableListOf<String>()
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, body ->
                val action = JSONObject(body).getString("action")
                actions.add(action)
                when (action) {
                    "notesInfo" -> """{"result":[{"noteId":5,"cards":[10]}],"error":null}"""
                    "cardsInfo" -> """{"result":[{"deckName":"Japanese::Manga"}],"error":null}"""
                    else -> """{"result":null,"error":"unexpected $action"}"""
                }
            }
        )
        assertEquals("Japanese::Manga", backend.noteDeckName(5))
        assertEquals(listOf("notesInfo", "cardsInfo"), actions)

        // A note with no cards cannot name a deck.
        val cardless = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, _ -> """{"result":[{"noteId":6,"cards":[]}],"error":null}""" }
        )
        assertNull(cardless.noteDeckName(6))
    }

    @Test
    fun ankiConnectErrorMapping() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, _ -> """{"result": null, "error": "collection is not available"}""" }
        )
        try {
            backend.deckNames()
            throw AssertionError("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.ANKI_ERROR, e.kind)
        }
    }

    @Test
    fun ankiConnectAcceptsBareResultFromAnOldClient() = runBlocking {
        // AnkiConnect returns the raw result (no {result, error} envelope) when
        // the client declares version <= 4. The parser must still accept it.
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, _ -> "6" }
        )
        assertEquals(6, backend.version())

        val arrayBackend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, _ -> """["Default"]""" }
        )
        assertEquals(listOf("Default"), arrayBackend.deckNames())
    }

    @Test
    fun ankiConnectNamesTheBodyWhenTheResponseIsNotJson() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, _ -> "<html>captive portal</html>" }
        )
        try {
            backend.version()
            throw AssertionError("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.UNREACHABLE, e.kind)
            assertTrue(e.message!!.startsWith("Invalid AnkiConnect response:"))
            assertTrue(e.message!!.contains("captive portal"))
        }
    }

    @Test
    fun ankiConnectEmptyResponseIsReportedExplicitly() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, _ -> "" }
        )
        try {
            backend.version()
            throw AssertionError("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.UNREACHABLE, e.kind)
            assertTrue(e.message!!.contains("Empty AnkiConnect response"))
        }
    }

    @Test
    fun cleartextBlockIsReportedAsAPolicyProblem() {
        val url = "http://10.0.0.100:8765"
        val e = AnkiConnectBackend.classifyTransportError(
            url,
            UnknownServiceException(
                "CLEARTEXT communication to 10.0.0.100 not permitted by network security policy"
            )
        )
        assertEquals(AnkiException.Kind.UNREACHABLE, e.kind)
        assertTrue(e.message!!.contains("blocked plain HTTP"))
        assertTrue(e.message!!.contains(url))
        assertFalse(e.message!!.startsWith("Cannot reach AnkiConnect"))
    }

    @Test
    fun ordinaryTransportFailureKeepsTheReachabilityMessage() {
        val url = "http://10.0.0.100:8765"
        val e = AnkiConnectBackend.classifyTransportError(url, IOException("Connection refused"))
        assertEquals(AnkiException.Kind.UNREACHABLE, e.kind)
        assertTrue(e.message!!.startsWith("Cannot reach AnkiConnect at $url"))
    }

    @Test
    fun manifestPermitsCleartextForAnkiConnect() {
        fun read(vararg candidates: String): String =
            candidates.map(::File).firstOrNull { it.isFile }?.readText()
                ?: throw AssertionError("not found from ${File(".").absolutePath}")

        val manifest = read("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        assertTrue(
            "manifest must reference the network security config",
            manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\"")
        )
        val config = read(
            "src/main/res/xml/network_security_config.xml",
            "app/src/main/res/xml/network_security_config.xml"
        )
        assertTrue(
            "network security config must permit cleartext for LAN AnkiConnect",
            config.contains("cleartextTrafficPermitted=\"true\"")
        )
    }

    @Test
    fun canAddNotesDetailFallsBackOnUnsupportedAction() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, _ -> """{"result": null, "error": "unsupported action"}""" }
        )
        val note = AnkiNote(mapOf("F" to "x"), emptyList(), "D", "M")
        assertNull(backend.canAddNotesWithDetail(listOf(note)))
    }

    @Test
    fun ankiConnectRetrieveMediaFileDecodesBase64() = runBlocking {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val base64 = java.util.Base64.getEncoder().encodeToString(payload)
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, _ -> """{"result": "$base64", "error": null}""" }
        )
        assertTrue(backend.capabilities.canRetrieveMedia)
        assertArrayEquals(payload, backend.retrieveMediaFile("pic.png"))
    }

    @Test
    fun ankiConnectRetrieveMediaFileReturnsNullWhenMissing() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, _ -> """{"result": false, "error": null}""" }
        )
        assertNull(backend.retrieveMediaFile("missing.png"))
    }

    @Test
    fun ankiConnectUpdateRejectsUnknownField() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            allowInsecureHttp = { true },
            transport = { _, body ->
                when (JSONObject(body).getString("action")) {
                    "notesInfo" ->
                        """{"result":[{"noteId":1,"modelName":"Basic","fields":{}}],"error":null}"""
                    "modelFieldNames" -> """{"result":["Front","Back"],"error":null}"""
                    else -> """{"result":null,"error":null}"""
                }
            }
        )
        try {
            backend.updateNoteFields(1L, mapOf("Nope" to "x"))
            throw AssertionError("expected AnkiException")
        } catch (e: AnkiException) {
            assertEquals(AnkiException.Kind.ANKI_ERROR, e.kind)
        }
        // A known field is accepted.
        backend.updateNoteFields(1L, mapOf("Front" to "x"))
    }

    // ---- Note-builder engine tests live in AnkiTemplateTest ----

    @Test
    fun universalOverwriteToggle() {
        val format = app.mangajisho.anki.AnkiCardFormat(
            fields = mapOf("F" to app.mangajisho.anki.AnkiField("{x}", OverwriteMode.APPEND))
        )
        val perField = app.mangajisho.anki.AnkiSettings()
        assertEquals(OverwriteMode.APPEND, perField.effectiveOverwriteMode(format, "F"))
        assertEquals(OverwriteMode.OVERWRITE, perField.effectiveOverwriteMode(format, "Missing"))
        val universal = perField.copy(
            useUniversalOverwrite = true,
            universalOverwriteMode = OverwriteMode.PREPEND
        )
        assertEquals(OverwriteMode.PREPEND, universal.effectiveOverwriteMode(format, "F"))
        // JSON round-trip preserves the toggle.
        val restored = app.mangajisho.anki.AnkiSettings.fromJson(universal.toJson().toString())
        assertEquals(true, restored.useUniversalOverwrite)
        assertEquals(OverwriteMode.PREPEND, restored.universalOverwriteMode)
        assertEquals(OverwriteMode.PREPEND, restored.effectiveOverwriteMode(format, "F"))
    }
}
