package app.mangajisho

import app.mangajisho.anki.AnkiCardFormat
import app.mangajisho.anki.AnkiField
import app.mangajisho.anki.AnkiNoteBuilder
import app.mangajisho.anki.AnkiNoteContext
import app.mangajisho.anki.CardFormatType
import de.manhhao.hoshi.GlossaryEntry
import de.manhhao.hoshi.LookupResult
import de.manhhao.hoshi.TermResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Regression: card fields must not start with template whitespace. A real note
 * on-device had ~89 leading newlines in every populated field.
 */
class AnkiFieldWhitespaceTest {

    private fun defaultSource(): String {
        val candidates = listOf(
            File("src/main/assets/anki/default-field-templates.handlebars"),
            File("app/src/main/assets/anki/default-field-templates.handlebars")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("default template asset not found")
    }

    private fun entry(): LookupResult = LookupResult(
        matched = "陽だまり",
        deinflected = "陽だまり",
        process = emptyArray(),
        term = TermResult(
            "陽だまり",
            "ひだまり",
            "",
            0,
            arrayOf(GlossaryEntry("Jitendex", "[\"sunny spot\"]", "n", "")),
            emptyArray(),
            emptyArray()
        ),
        preprocessorSteps = 0
    )

    @Test
    fun noteFieldsHaveNoLeadingWhitespace() {
        val format = AnkiCardFormat(
            type = CardFormatType.TERM,
            name = "t",
            fields = linkedMapOf(
                "Word" to AnkiField("{expression}"),
                "WordReading" to AnkiField("{furigana-plain}"),
                "WordPitch" to AnkiField("{pitch-accents}"),
                "Sentence" to AnkiField("{sentence}"),
                "Definition" to AnkiField("{glossary}"),
                "AudioDict" to AnkiField("{audio}"),
                "Picture" to AnkiField("{screenshot}"),
                "Frequency" to AnkiField("{frequencies}")
            )
        )
        val build = runBlocking {
            AnkiNoteBuilder.createNote(
                entry = entry(),
                format = format,
                context = AnkiNoteContext("陽だまり", "陽だまりでとかされたい"),
                extraTags = emptyList(),
                templateSource = defaultSource()
            )
        }
        build.note.fields.forEach { (name, value) ->
            val firstNonWs = value.indexOfFirst { !it.isWhitespace() }
            println("FIELD $name len=${value.length} leadingWs=${if (firstNonWs < 0) value.length else firstNonWs}")
            assertEquals(
                "$name starts with whitespace: ${value.take(20).replace("\n", "\\n")}",
                true,
                firstNonWs <= 0
            )
        }
    }

    @Test
    fun noteFieldsRemoveWhitespaceBetweenJapaneseCharacters() {
        val format = AnkiCardFormat(
            type = CardFormatType.TERM,
            name = "t",
            fields = linkedMapOf(
                "Sentence" to AnkiField("{sentence}"),
                "OCR" to AnkiField("{ocr-text}"),
                "Expression" to AnkiField("{expression}"),
                "Mixed" to AnkiField("日本 語 and English")
            )
        )
        val spacedEntry = entry().copy(
            matched = "陽 だまり",
            term = entry().term.copy(expression = "陽 だまり")
        )
        val build = runBlocking {
            AnkiNoteBuilder.createNote(
                entry = spacedEntry,
                format = format,
                context = AnkiNoteContext(
                    fullQuery = "陽 だまり",
                    sentence = "陽 だまり で とかされたい",
                    ocrText = "陽 だまり で とかされたい"
                ),
                extraTags = emptyList(),
                templateSource = defaultSource()
            )
        }

        assertEquals("陽だまりでとかされたい", build.note.fields["Sentence"])
        assertEquals("陽だまりでとかされたい", build.note.fields["OCR"])
        assertEquals("陽だまり", build.note.fields["Expression"])
        assertEquals("日本語 and English", build.note.fields["Mixed"])
    }
}
