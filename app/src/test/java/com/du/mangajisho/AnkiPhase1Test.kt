package com.du.mangajisho

import com.du.mangajisho.anki.AnkiButtonRenderer
import com.du.mangajisho.anki.AnkiDuplicateChecker
import com.du.mangajisho.anki.AnkiNote
import com.du.mangajisho.anki.AnkiNoteBuilder
import com.du.mangajisho.anki.ButtonMode
import com.du.mangajisho.anki.DuplicateBehavior
import com.du.mangajisho.anki.DuplicateScope
import com.du.mangajisho.anki.OverwriteMode
import com.du.mangajisho.anki.backend.AnkiConnectBackend
import com.du.mangajisho.anki.backend.AnkiException
import com.du.mangajisho.anki.backend.buildDuplicateQuery
import com.du.mangajisho.anki.backend.escapeQuery
import com.du.mangajisho.anki.backend.getRootDeckName
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
    fun duplicateStateResolution() {
        val resolve = AnkiDuplicateChecker::resolveState
        assertEquals(ButtonMode.DISABLED, resolve(false, emptyList(), DuplicateBehavior.NEW))
        assertEquals(ButtonMode.ADD, resolve(true, emptyList(), DuplicateBehavior.NEW))
        assertEquals(ButtonMode.ADD_DUPLICATE, resolve(true, listOf(1), DuplicateBehavior.NEW))
        assertEquals(ButtonMode.OVERWRITE, resolve(true, listOf(1), DuplicateBehavior.OVERWRITE))
        assertEquals(ButtonMode.DISABLED, resolve(true, listOf(1), DuplicateBehavior.PREVENT))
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
    fun buttonContainerRendersPerFormat() {
        val buttons = listOf(
            AnkiButtonRenderer.Button(
                0,
                com.du.mangajisho.anki.AnkiButtonState(0),
                "MangaJisho",
                com.du.mangajisho.anki.AddNoteIcon.FILLED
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
        assertTrue(html.contains("mj-anki-plus"))
        assertEquals("", AnkiButtonRenderer.renderContainer(2, emptyList()))
    }

    @Test
    fun buttonContainerRendersAllSevenStyles() {
        assertEquals(7, com.du.mangajisho.anki.AddNoteIcon.values().size)
        val buttons = com.du.mangajisho.anki.AddNoteIcon.values().mapIndexed { i, icon ->
            AnkiButtonRenderer.Button(
                i,
                com.du.mangajisho.anki.AnkiButtonState(i),
                "F$i",
                icon
            )
        }
        val html = AnkiButtonRenderer.renderContainer(0, buttons)
        com.du.mangajisho.anki.AddNoteIcon.values().forEach { icon ->
            assertTrue(html.contains("data-icon=\"${icon.name}\""))
        }
        // Exactly one shared plus glyph per button.
        assertEquals(
            buttons.size,
            html.split("mj-anki-plus").size - 1
        )
    }

    @Test
    fun legacyIconNamesMigrate() {
        val icons = com.du.mangajisho.anki.AddNoteIcon.values().associateBy { it.name }
        fun migrated(name: String?) =
            com.du.mangajisho.anki.AddNoteIcon.fromPersistedName(name)
        assertEquals(icons["FILLED"], migrated("BIG_CIRCLE"))
        assertEquals(icons["MINIMAL"], migrated("SMALL_CIRCLE"))
        assertEquals(icons["ROUNDED"], migrated("BIG_SQUARE"))
        assertEquals(icons["ROUNDED"], migrated("BIG_DIAMOND"))
        assertEquals(icons["DIAMOND"], migrated("ELEVATED"))
        assertEquals(icons["FILLED"], migrated("bogus"))
        assertEquals(icons["FILLED"], migrated(null))
        // Round-trips through settings JSON.
        val settings = com.du.mangajisho.anki.AnkiSettings(
            cardFormats = listOf(
                com.du.mangajisho.anki.AnkiCardFormat(icon = icons["OUTLINED"]!!)
            )
        )
        val restored = com.du.mangajisho.anki.AnkiSettings.fromJson(
            settings.toJson().toString()
        )
        assertEquals(icons["OUTLINED"], restored.cardFormats.first().icon)
        // Legacy persisted name still loads.
        val legacy = settings.toJson().toString().replace("OUTLINED", "BIG_DIAMOND")
        assertEquals(
            icons["ROUNDED"],
            com.du.mangajisho.anki.AnkiSettings.fromJson(legacy).cardFormats.first().icon
        )
    }

    // ---- AnkiConnect transport shaping ----

    @Test
    fun ankiConnectEnvelopeAndParsing() = runBlocking {
        var lastBody = ""
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            transport = { _, body ->
                lastBody = body
                """{"result": ["Default"], "error": null}"""
            }
        )
        assertEquals(listOf("Default"), backend.deckNames())
        val sent = JSONObject(lastBody)
        assertEquals("deckNames", sent.getString("action"))
        assertEquals(2, sent.getInt("version"))
    }

    @Test
    fun ankiConnectErrorMapping() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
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
    fun canAddNotesDetailFallsBackOnUnsupportedAction() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "http://127.0.0.1:8765" },
            transport = { _, _ -> """{"result": null, "error": "unsupported action"}""" }
        )
        val note = AnkiNote(mapOf("F" to "x"), emptyList(), "D", "M")
        assertNull(backend.canAddNotesWithDetail(listOf(note)))
    }

    // ---- Note-builder engine tests live in AnkiTemplateTest ----

    @Test
    fun universalOverwriteToggle() {
        val format = com.du.mangajisho.anki.AnkiCardFormat(
            fields = mapOf("F" to com.du.mangajisho.anki.AnkiField("{x}", OverwriteMode.APPEND))
        )
        val perField = com.du.mangajisho.anki.AnkiSettings()
        assertEquals(OverwriteMode.APPEND, perField.effectiveOverwriteMode(format, "F"))
        assertEquals(OverwriteMode.OVERWRITE, perField.effectiveOverwriteMode(format, "Missing"))
        val universal = perField.copy(
            useUniversalOverwrite = true,
            universalOverwriteMode = OverwriteMode.PREPEND
        )
        assertEquals(OverwriteMode.PREPEND, universal.effectiveOverwriteMode(format, "F"))
        // JSON round-trip preserves the toggle.
        val restored = com.du.mangajisho.anki.AnkiSettings.fromJson(universal.toJson().toString())
        assertEquals(true, restored.useUniversalOverwrite)
        assertEquals(OverwriteMode.PREPEND, restored.universalOverwriteMode)
        assertEquals(OverwriteMode.PREPEND, restored.effectiveOverwriteMode(format, "F"))
    }
}
