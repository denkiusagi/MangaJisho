package app.mangajisho.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateMarkdownTest {

    private fun resource(name: String): String =
        javaClass.getResource("/update/$name")!!.readText(Charsets.UTF_8)

    @Test
    fun `parses headings paragraphs lists emphasis and code`() {
        val blocks = UpdateMarkdown.parse(
            """
            ### Highlights

            - **Bold idea:** some *italic* text with `code`.
            - A [link](https://example.com) here.

            1. First
            2. Second
            """.trimIndent()
        )
        val heading = blocks[0] as MarkdownBlock.Heading
        assertEquals(3, heading.level)
        assertEquals("Highlights", heading.spans.joinToString("") { it.text })

        val list = blocks[1] as MarkdownBlock.ListBlock
        assertFalse(list.ordered)
        assertEquals(2, list.items.size)
        val firstItem = list.items[0].single() as MarkdownBlock.Paragraph
        val bold = firstItem.spans.first { it.bold }
        assertEquals("Bold idea:", bold.text)
        assertTrue(firstItem.spans.any { it.italic && it.text == "italic" })
        assertTrue(firstItem.spans.any { it.code && it.text == "code" })

        val secondItem = list.items[1].single() as MarkdownBlock.Paragraph
        val link = secondItem.spans.first { it.link != null }
        assertEquals("https://example.com", link.link)
        assertEquals("link", link.text)

        val ordered = blocks[2] as MarkdownBlock.ListBlock
        assertTrue(ordered.ordered)
        assertEquals(2, ordered.items.size)
    }

    @Test
    fun `only http and https links are allowed`() {
        assertEquals("https://example.com/path", UpdateMarkdown.sanitizeLink("https://example.com/path"))
        assertEquals("http://example.com", UpdateMarkdown.sanitizeLink("http://example.com"))
        assertNull(UpdateMarkdown.sanitizeLink("javascript:alert(1)"))
        assertNull(UpdateMarkdown.sanitizeLink("intent://x"))
        assertNull(UpdateMarkdown.sanitizeLink("file:///etc/passwd"))
        assertNull(UpdateMarkdown.sanitizeLink("https://"))
        val blocks = UpdateMarkdown.parse("[bad](javascript:alert(1))")
        val spans = (blocks.single() as MarkdownBlock.Paragraph).spans
        assertEquals("bad", spans.joinToString("") { it.text })
        assertTrue(spans.none { it.link != null })
    }

    @Test
    fun `html is dropped and code blocks are preserved`() {
        val blocks = UpdateMarkdown.parse("Hello <b>world</b>\n\n```\nval x = 1\nval y = 2\n```")
        val spans = (blocks.first() as MarkdownBlock.Paragraph).spans
        assertEquals("Hello world", spans.joinToString("") { it.text })
        val code = blocks.last() as MarkdownBlock.CodeBlock
        assertEquals("val x = 1\nval y = 2", code.text)
    }

    @Test
    fun `hard breaks become newlines and soft breaks become spaces`() {
        val blocks = UpdateMarkdown.parse("line one  \nline two\nline three")
        val text = (blocks.single() as MarkdownBlock.Paragraph).spans.joinToString("") { it.text }
        assertEquals("line one\nline two line three", text)
    }

    @Test
    fun `parses the real changelog notes`() {
        val sections = ChangelogParser.parse(resource("changelog.md"))
        val notes = sections[AppVersion(0, 1, 0)]!!
        val blocks = UpdateMarkdown.parse(notes)
        assertTrue(blocks.first() is MarkdownBlock.Paragraph)
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.level == 3 })
        val lists = blocks.filterIsInstance<MarkdownBlock.ListBlock>()
        assertEquals(2, lists.size)
        val highlightItems = lists.first().items
        assertTrue(highlightItems.isNotEmpty())
        val first = highlightItems.first().first() as MarkdownBlock.Paragraph
        assertTrue(first.spans.first().bold)
    }
}
