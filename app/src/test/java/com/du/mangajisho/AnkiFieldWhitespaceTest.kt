package com.du.mangajisho

import com.du.mangajisho.anki.AnkiCardFormat
import com.du.mangajisho.anki.AnkiField
import com.du.mangajisho.anki.AnkiNoteBuilder
import com.du.mangajisho.anki.AnkiNoteContext
import com.du.mangajisho.anki.CardFormatType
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
}
