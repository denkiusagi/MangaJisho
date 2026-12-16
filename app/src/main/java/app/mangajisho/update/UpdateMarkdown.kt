package app.mangajisho.update

import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser
import java.net.URI

data class MarkdownSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val link: String? = null
)

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val spans: List<MarkdownSpan>) : MarkdownBlock
    data class Paragraph(val spans: List<MarkdownSpan>) : MarkdownBlock
    data class ListBlock(val ordered: Boolean, val items: List<List<MarkdownBlock>>) : MarkdownBlock
    data class Quote(val blocks: List<MarkdownBlock>) : MarkdownBlock
    data class CodeBlock(val text: String) : MarkdownBlock
    data object Divider : MarkdownBlock
}

object UpdateMarkdown {

    private val parser: Parser = Parser.builder().build()

    private data class InlineStyle(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val code: Boolean = false,
        val link: String? = null
    )

    fun parse(markdown: String): List<MarkdownBlock> {
        val document = parser.parse(markdown.replace("\r\n", "\n").replace('\r', '\n'))
        return blocks(document)
    }

    fun sanitizeLink(url: String): String? = runCatching {
        val uri = URI(url.trim())
        val scheme = uri.scheme?.lowercase()
        val allowed = scheme == "http" || scheme == "https"
        if (allowed && !uri.host.isNullOrBlank()) uri.toString() else null
    }.getOrNull()

    private fun blocks(parent: Node): List<MarkdownBlock> {
        val out = ArrayList<MarkdownBlock>()
        var child = parent.firstChild
        while (child != null) {
            block(child)?.let { out += it }
            child = child.next
        }
        return out
    }

    private fun block(node: Node): MarkdownBlock? = when (node) {
        is Heading -> MarkdownBlock.Heading(node.level.coerceIn(1, 6), inlines(node, InlineStyle()))
        is Paragraph -> {
            val spans = inlines(node, InlineStyle())
            if (spans.isEmpty()) null else MarkdownBlock.Paragraph(spans)
        }
        is BulletList -> listBlock(node, ordered = false)
        is OrderedList -> listBlock(node, ordered = true)
        is BlockQuote -> MarkdownBlock.Quote(blocks(node))
        is FencedCodeBlock -> MarkdownBlock.CodeBlock(node.literal.trimEnd('\n'))
        is IndentedCodeBlock -> MarkdownBlock.CodeBlock(node.literal.trimEnd('\n'))
        is ThematicBreak -> MarkdownBlock.Divider
        is HtmlBlock -> null
        is ListItem -> {
            val inner = blocks(node)
            if (inner.isEmpty()) null else MarkdownBlock.Quote(inner)
        }
        else -> {
            val inner = blocks(node)
            if (inner.isEmpty()) null else MarkdownBlock.Quote(inner)
        }
    }

    private fun listBlock(node: Node, ordered: Boolean): MarkdownBlock.ListBlock {
        val items = ArrayList<List<MarkdownBlock>>()
        var child = node.firstChild
        while (child != null) {
            if (child is ListItem) {
                items += blocks(child)
            }
            child = child.next
        }
        return MarkdownBlock.ListBlock(ordered = ordered, items = items)
    }

    private fun inlines(parent: Node, style: InlineStyle): List<MarkdownSpan> {
        val out = ArrayList<MarkdownSpan>()
        fun emit(span: MarkdownSpan) {
            if (span.text.isEmpty()) return
            val last = out.lastOrNull()
            if (last != null &&
                last.bold == span.bold &&
                last.italic == span.italic &&
                last.code == span.code &&
                last.link == span.link &&
                !last.text.endsWith("\n") &&
                !span.text.startsWith("\n")
            ) {
                out[out.lastIndex] = last.copy(text = last.text + span.text)
            } else {
                out += span
            }
        }

        fun visit(node: Node?, current: InlineStyle) {
            var child = node?.firstChild
            while (child != null) {
                when (child) {
                    is Text -> emit(MarkdownSpan(child.literal, current.bold, current.italic, current.code, current.link))
                    is Code -> emit(MarkdownSpan(child.literal, current.bold, current.italic, code = true, link = current.link))
                    is Emphasis -> {
                        val nested = current.copy(italic = true)
                        val inner = ArrayList<MarkdownSpan>()
                        collect(child, nested, inner)
                        inner.forEach(::emit)
                    }
                    is StrongEmphasis -> {
                        val nested = current.copy(bold = true)
                        val inner = ArrayList<MarkdownSpan>()
                        collect(child, nested, inner)
                        inner.forEach(::emit)
                    }
                    is Link -> {
                        val url = sanitizeLink(child.destination.orEmpty())
                        val nested = current.copy(link = url)
                        val inner = ArrayList<MarkdownSpan>()
                        collect(child, nested, inner)
                        inner.forEach(::emit)
                    }
                    is Image -> {
                        val inner = ArrayList<MarkdownSpan>()
                        collect(child, current, inner)
                        inner.forEach(::emit)
                    }
                    is SoftLineBreak -> emit(MarkdownSpan(" ", current.bold, current.italic, current.code, current.link))
                    is HardLineBreak -> emit(MarkdownSpan("\n", current.bold, current.italic, current.code, current.link))
                    is HtmlInline -> Unit
                    else -> visit(child, current)
                }
                child = child.next
            }
        }

        visit(parent, style)
        return out
    }

    private fun collect(parent: Node, style: InlineStyle, out: MutableList<MarkdownSpan>) {
        var child = parent.firstChild
        while (child != null) {
            when (child) {
                is Text -> out += MarkdownSpan(child.literal, style.bold, style.italic, style.code, style.link)
                is Code -> out += MarkdownSpan(child.literal, style.bold, style.italic, code = true, link = style.link)
                is Emphasis -> collect(child, style.copy(italic = true), out)
                is StrongEmphasis -> collect(child, style.copy(bold = true), out)
                is Link -> collect(child, style.copy(link = sanitizeLink(child.destination.orEmpty())), out)
                is Image -> collect(child, style, out)
                is SoftLineBreak -> out += MarkdownSpan(" ", style.bold, style.italic, style.code, style.link)
                is HardLineBreak -> out += MarkdownSpan("\n", style.bold, style.italic, style.code, style.link)
                is HtmlInline -> Unit
                else -> collect(child, style, out)
            }
            child = child.next
        }
    }
}
