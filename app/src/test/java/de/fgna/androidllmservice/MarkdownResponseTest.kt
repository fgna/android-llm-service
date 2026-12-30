package de.fgna.androidllmservice

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownResponseTest {
    @Test
    fun rendersNestedEmphasisAndParagraphs() {
        val result = markdownResponse("A **bold and *italic*** answer.\n\nAnother paragraph.")
        assertEquals("A bold and italic answer.\n\nAnother paragraph.", result.text)
        assertEquals(listOf("bold and italic"), result.styledText { it.fontWeight == FontWeight.Bold })
        assertEquals(listOf("italic"), result.styledText { it.fontStyle == FontStyle.Italic })
    }

    @Test
    fun rendersBulletsNumberingAndNestedLists() {
        val result = markdownResponse("- First\n- Second\n  - Nested\n\n3. Three\n4. Four")
        assertEquals("• First\n• Second\n  • Nested\n\n3. Three\n4. Four", result.text)
    }

    @Test
    fun preservesCodeWhitespaceAndLiteralMarkdown() {
        val result = markdownResponse("Use `**literal**`.\n\n```kotlin\nval n = 1\n  **code**\n```\n\n    indented()")
        assertEquals("Use **literal**.\n\nval n = 1\n  **code**\n\nindented()", result.text)
        assertEquals(listOf("**literal**", "val n = 1\n  **code**", "indented()"),
            result.styledText { it.fontFamily == FontFamily.Monospace })
        assertTrue(result.styledText { it.fontWeight == FontWeight.Bold }.isEmpty())
    }

    @Test
    fun preservesPlainTextAndLineBreaks() {
        assertEquals("Hello, world!\nStill here.\n\nNext paragraph.",
            markdownResponse("Hello, world!\nStill here.\n\nNext paragraph.").text)
        assertEquals("line\nbreak", markdownResponse("line  \nbreak").text)
        assertEquals("", markdownResponse("").text)
    }

    @Test
    fun keepsIncompleteResponsesReadableAndCanRenderTheirCompletion() {
        assertEquals("Answer **par", markdownResponse("Answer **par").text)
        assertEquals("Answer part", markdownResponse("Answer **part**").text)
        val code = markdownResponse("```\npartial **code")
        assertEquals("partial **code", code.text)
        assertEquals(listOf("partial **code"), code.styledText { it.fontFamily == FontFamily.Monospace })
    }

    @Test
    fun htmlAndRemoteResourcesRemainInertText() {
        val html = "<script>alert('hello')</script>\n\n<img src=\"https://example.com/image\">"
        assertEquals(html, markdownResponse(html).text)
        val result = markdownResponse("[link](javascript:alert) ![image label](https://example.com/image) <https://example.com>")
        assertEquals("link image label https://example.com", result.text)
        assertTrue(result.getStringAnnotations(0, result.length).isEmpty())
        assertTrue(result.getLinkAnnotations(0, result.length).isEmpty())
    }

    private fun AnnotatedString.styledText(matches: (androidx.compose.ui.text.SpanStyle) -> Boolean) =
        spanStyles.filter { matches(it.item) }.map { text.substring(it.start, it.end) }
}
