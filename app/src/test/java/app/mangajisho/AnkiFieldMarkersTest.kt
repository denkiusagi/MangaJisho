package app.mangajisho

import app.mangajisho.anki.AnkiField
import app.mangajisho.anki.AnkiSettings
import app.mangajisho.anki.OverwriteMode
import app.mangajisho.anki.template.AnkiFieldMarkers
import app.mangajisho.anki.template.AnkiTemplateEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The card-setup field picker lists whatever the Handlebars template defines,
 * so these tests pin the extraction the picker depends on: a marker the user
 * adds to their template has to appear, one they delete has to disappear, and
 * the app's own markers have to survive a template that never mentions them.
 */
class AnkiFieldMarkersTest {

    private val template = """
        {{#*inline "expression"}}{{{definition.expression}}}{{/inline}}
        {{~#*inline "jlpt-level"}}{{definition.jlpt}}{{/inline~}}
        {{#*inline "glossary"}}{{#each definition.glossary}}{{{this}}}{{/each}}{{/inline}}
        {{#*inline "expression"}}{{definition.expression}}{{/inline}}
    """.trimIndent()

    private fun defaultSource(): String {
        val candidates = listOf(
            File("src/main/assets/anki/default-field-templates.handlebars"),
            File("app/src/main/assets/anki/default-field-templates.handlebars")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("default template asset not found from ${File(".").absolutePath}")
    }

    @Test
    fun partialsAreExtractedInDocumentOrderWithoutDuplicates() {
        assertEquals(
            listOf("expression", "jlpt-level", "glossary"),
            AnkiFieldMarkers.inlinePartials(template)
        )
    }

    @Test
    fun escapedQuotesInAPartialNameAreUnescaped() {
        val source = """{{#*inline "weird\"name"}}{{x}}{{/inline}}"""
        assertEquals(listOf("weird\"name"), AnkiFieldMarkers.inlinePartials(source))
    }

    @Test
    fun appMarkersSurviveATemplateThatSaysNothingAboutThem() {
        val available = AnkiFieldMarkers.available("{{#*inline \"mine\"}}x{{/inline}}")
        assertTrue(available.contains("mine"))
        AnkiFieldMarkers.APP_MARKERS.forEach { marker ->
            assertTrue(
                "app marker $marker must always be offered",
                available.contains(marker)
            )
        }
    }

    @Test
    fun aMarkerDefinedByBothSourcesIsListedOnce() {
        val source = """{{#*inline "source"}}x{{/inline}}"""
        assertEquals(
            1,
            AnkiFieldMarkers.available(source).count { it == "source" }
        )
    }

    /** The bundled Yomitan default is the first thing most users ever see. */
    @Test
    fun theBundledTemplateProvidesTheYomitanMarkers() {
        val default = defaultSource()
        val available = AnkiFieldMarkers.available(default)
        listOf(
            "expression", "reading", "furigana", "glossary", "glossary-plain",
            "sentence", "sentence-furigana", "pitch-accents", "audio",
            "screenshot", "source", "page"
        ).forEach {
            assertTrue("$it must be offered by the default template", available.contains(it))
        }
        // The app adds one thing the Yomitan template has no equivalent of.
        assertTrue(available.contains("sentenceWithFurigana"))
    }

    /** The catalogue and the dispatcher must never disagree about what exists. */
    @Test
    fun everyOfferedMarkerIsResolvableAgainstItsOwnTemplate() {
        val engine = AnkiTemplateEngine()
        val defined = engine.definedPartials(template)
        AnkiFieldMarkers.inlinePartials(template).forEach {
            assertTrue("$it is offered but dispatch cannot see it", defined.contains(it))
        }
        assertEquals(
            AnkiFieldMarkers.inlinePartials(template).toSet(),
            defined
        )
    }

    @Test
    fun searchMatchesAnywhereCaseInsensitivelyAndEmptyKeepsEverything() {
        val markers = listOf("expression", "reading", "sentence-furigana")
        assertEquals(markers, AnkiFieldMarkers.filter(markers, ""))
        assertEquals(markers, AnkiFieldMarkers.filter(markers, "   "))
        assertEquals(listOf("sentence-furigana"), AnkiFieldMarkers.filter(markers, "ENCE-FUR"))
        assertTrue(AnkiFieldMarkers.filter(markers, "zzz").isEmpty())
    }

    @Test
    fun theExtractedCatalogueSurvivesASettingsRoundTrip() {
        val markers = AnkiFieldMarkers.available(template)
        val settings = AnkiSettings(availableMarkers = markers)
        val parsed = AnkiSettings.fromJson(settings.toJson().toString())
        assertEquals(markers, parsed.availableMarkers)
        assertTrue(parsed.cardFormats.isNotEmpty())
    }

    @Test
    fun anOlderPayloadWithoutTheCatalogueStillLoads() {
        val parsed = AnkiSettings.fromJson("""{"enable":true}""")
        assertEquals(emptyList<String>(), parsed.availableMarkers)
        assertTrue(parsed.enable)
    }

    @Test
    fun theCatalogueSurvivesAlongsideTheFormatsItDescribes() {
        val settings = AnkiSettings(
            availableMarkers = listOf("expression"),
            cardFormats = listOf(
                AnkiSettings.defaultCardFormats()[0].copy(
                    fields = mapOf(
                        "Expression" to AnkiField("{expression}", OverwriteMode.PREPEND)
                    )
                )
            )
        )
        val parsed = AnkiSettings.fromJson(settings.toJson().toString())
        assertEquals(listOf("expression"), parsed.availableMarkers)
        assertEquals(OverwriteMode.PREPEND, parsed.cardFormats[0].fields["Expression"]?.overwriteMode)
    }

    @Test
    fun legacyGlossaryStripedFieldMappingIsMigratedOnLoad() {
        val parsed = AnkiSettings.fromJson(
            """
            {"cardFormats":[
              {"deck":"Japanese","model":"Tentou","fields":{
                "Definition":{"value":"{glossary-striped}","overwriteMode":"OVERWRITE"},
                "LegacyString":"{glossary-striped}"
              }}
            ]}
            """.trimIndent()
        )
        val fields = parsed.cardFormats.single().fields
        assertEquals("{glossary-stripped}", fields.getValue("Definition").value)
        assertEquals("{glossary-stripped}", fields.getValue("LegacyString").value)
        assertEquals("{glossary-stripped}", parsed.toJson()
            .getJSONArray("cardFormats").getJSONObject(0)
            .getJSONObject("fields").getJSONObject("Definition")
            .getString("value"))
    }

    /** Every mode gets a label and a description that is not the enum name. */
    @Test
    fun everyOverwriteModeIsExplained() {
        OverwriteMode.values().forEach { mode ->
            assertTrue(mode.label.isNotBlank())
            assertTrue(mode.description.isNotBlank())
            assertFalse(mode.description.contains("_"))
        }
        assertEquals(6, OverwriteMode.values().toSet().map { it.label }.size)
    }
}