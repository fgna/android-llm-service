package de.fgna.androidllmservice

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import org.commonmark.node.Block
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

private val responseMarkdownParser = Parser.builder().build()

/** Native styled text only: HTML stays literal, links and images show their labels without actions or loading. */
internal fun markdownResponse(source: String): AnnotatedString = buildAnnotatedString {
    appendMarkdownChildren(responseMarkdownParser.parse(source))
}

private fun AnnotatedString.Builder.appendMarkdownChildren(parent: Node, depth: Int = 0) {
    var child = parent.firstChild
    while (child != null) {
        appendMarkdown(child, depth)
        if (child is Block && child.next != null) {
            // A nested list continues the item on the next line; paragraphs stay visibly separate.
            append(if (parent is ListItem && child.next is ListBlock) "\n" else "\n\n")
            if (parent is ListItem && child.next !is ListBlock) append("  ".repeat(depth))
        }
        child = child.next
    }
}

private fun AnnotatedString.Builder.appendMarkdown(node: Node, depth: Int) {
    when (node) {
        is Text -> append(node.literal)
        is StrongEmphasis, is Heading -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            appendMarkdownChildren(node, depth)
        }
        is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
            appendMarkdownChildren(node, depth)
        }
        is Code -> appendCode(node.literal)
        is FencedCodeBlock -> appendCode(node.literal.removeSuffix("\n"))
        is IndentedCodeBlock -> appendCode(node.literal.removeSuffix("\n"))
        is SoftLineBreak, is HardLineBreak -> append('\n')
        is HtmlInline -> append(node.literal)
        is HtmlBlock -> append(node.literal.removeSuffix("\n"))
        is ThematicBreak -> append('—')
        is ListBlock -> {
            var number = (node as? OrderedList)?.startNumber ?: 1
            var item = node.firstChild
            while (item != null) {
                append("  ".repeat(depth))
                append(if (node is OrderedList) "${number++}. " else "• ")
                appendMarkdownChildren(item, depth + 1)
                if (item.next != null) append('\n')
                item = item.next
            }
        }
        else -> appendMarkdownChildren(node, depth)
    }
}

private fun AnnotatedString.Builder.appendCode(code: String) = withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
    append(code)
}
