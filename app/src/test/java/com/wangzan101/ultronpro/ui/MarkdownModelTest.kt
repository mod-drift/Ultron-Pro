package com.wangzan101.ultronpro.ui

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownModelTest {
    private fun para(md: String) = (MarkdownModel.parse(md).single() as MdBlock.Para).text

    @Test
    fun inlineStyles() {
        val t = para("a ** rough ** * tilt * ~~ delete ~~ 7KT b")
        assertEquals("a Crude Tilt Delete code b", t.text)
        fun styleOf(word: String) = t.spanStyles.single { t.text.substring(it.start, it.end) == word }.item
        assertEquals(FontWeight.SemiBold, styleOf("Crude").fontWeight)
        assertEquals(FontStyle.Italic, styleOf("Tilt").fontStyle)
        assertEquals(TextDecoration.LineThrough, styleOf("Delete").textDecoration)
        assertEquals(FontFamily.Monospace, styleOf("code").fontFamily)
    }

    @Test
    fun linksOnlyForOpenableSchemes() {
        val t = para("[Official network](https://example.com) and [Script](javascript:alert(1))")
        assertEquals("Network and scripts", t.text)
        val links = t.getLinkAnnotations(0, t.length)
        assertEquals(1, links.size)
        assertEquals("https://example.com", (links.single().item as LinkAnnotation.Url).url)
        assertEquals("Official network", t.text.substring(links.single().start, links.single().end))
    }

    @Test
    fun lineBreaksKept() {
        assertEquals("First line, \n, second line, \n, third line", para("First line, \n, second line, \n, third line").text)
    }

    @Test
    fun headingsCodeQuoteRule() {
        val b = MarkdownModel.parse("# Title\n\n## Subheading\n\n```kotlin\nval x = 1\n```\n\n> References\n\n---\n")
        assertEquals(MdBlock.Heading::class, b[0]::class)
        assertEquals(1, (b[0] as MdBlock.Heading).level)
        assertEquals(2, (b[1] as MdBlock.Heading).level)
        assertEquals(MdBlock.Code("kotlin", "val x = 1"), b[2])
        assertEquals("References", ((b[3] as MdBlock.Quote).blocks.single() as MdBlock.Para).text.text)
        assertEquals(MdBlock.Rule, b[4])
    }

    @Test
    fun codeBlockLanguageTag() {
        val fenced = MarkdownModel.parse("```bash -e\necho hi\n```").single() as MdBlock.Code
        assertEquals("bash -e", fenced.info)
        assertEquals("bash", fenced.language)

        val plain = MarkdownModel.parse("```\n{\"ok\": true}\n```").single() as MdBlock.Code
        assertEquals("", plain.info)
        assertEquals("", plain.language)

        val indented = MarkdownModel.parse("    val a = 1").single() as MdBlock.Code
        assertEquals("", indented.language)
    }

    @Test
    fun nestedLists() {
        val l = MarkdownModel.parse("1. One \n - A \n - Ethy \n2").single() as MdBlock.ListBlock
        assertEquals(1, l.start)
        assertTrue(l.tight)
        assertEquals(2, l.items.size)
        val inner = l.items[0][1] as MdBlock.ListBlock
        assertNull(inner.start)
        assertEquals(listOf("Ace", "B"), inner.items.map { (it.single() as MdBlock.Para).text.text })
        assertEquals(3, (MarkdownModel.parse("3. Three \n4. Four").single() as MdBlock.ListBlock).start)
    }

    @Test
    fun tableRowsPaddedToHeader() {
        val t = MarkdownModel.parse("|\n|---|\n|** Apple ** |5 |\n| Pear |\n").single() as MdBlock.Table
        assertEquals(listOf("Name", "Price"), t.header.map { it.text })
        assertEquals(listOf(listOf("Apple", "5"), listOf("Pear", "")), t.rows.map { r -> r.map { it.text } })
    }

    /** If the streaming output is written halfway or the format is broken, the result will be output as usual without throwing an exception. */
    @Test
    fun partialAndMalformedInputNeverThrows() {
        val code = MarkdownModel.parse("Here: \n```py\nprint(1)").last() as MdBlock.Code
        assertEquals("print(1)", code.code)
        assertEquals("** didn't finish", para("** didn't finish").text)
        assertEquals("| a | b |\n|--", para("| a | b |\n|--").text)
        assertEquals(emptyList<MdBlock>(), MarkdownModel.parse(""))
        val deep = MarkdownModel.parse(">".repeat(500) + " It's deep")
        assertTrue(deep.isNotEmpty())
        MarkdownModel.parse("[x](  \n ![](<) <div> \u0000 ` `` *_*_ \\")
    }

    @Test
    fun streamingPreviewFormatsUnclosedInlineSyntax() {
        val bold = (MarkdownModel.parseStreaming("First, the point of **").single() as MdBlock.Para).text
        assertEquals("First, the point is,", bold.text)
        assertEquals(FontWeight.SemiBold, bold.spanStyles.single().item.fontWeight)
        assertEquals("First", (MarkdownModel.parseStreaming("First, **").single() as MdBlock.Para).text.text)

        val code = (MarkdownModel.parseStreaming("Use `command '").single() as MdBlock.Para).text
        assertEquals("With command", code.text)
        assertEquals(FontFamily.Monospace, code.spanStyles.single().item.fontFamily)

        val strike = (MarkdownModel.parseStreaming("Old ~~").single() as MdBlock.Para).text
        assertEquals("Old", strike.text)
        assertEquals(TextDecoration.LineThrough, strike.spanStyles.single().item.textDecoration)
    }

    @Test
    fun streamingPreviewHidesIncompleteLinksAndKeepsBlockLayout() {
        val link = (MarkdownModel.parseStreaming("Look, it's a good idea").single() as MdBlock.Para).text
        assertEquals("Look, the network", link.text)
        assertTrue(link.getLinkAnnotations(0, link.length).isEmpty())
        assertEquals("Look, the network", (MarkdownModel.parseStreaming("Look, [IN FRENCH]").single() as MdBlock.Para).text.text)

        val heading = MarkdownModel.parseStreaming("# Title \n\n - List Item")
        assertTrue(heading[0] is MdBlock.Heading)
        assertTrue(heading[1] is MdBlock.ListBlock)
        assertEquals(MdBlock.Code("kotlin", "val x = 1"), MarkdownModel.parseStreaming("```kotlin\nval x = 1").single())
        assertEquals(MdBlock.Code("", "[x](https://unfinished"), MarkdownModel.parseStreaming("```\n[x](https://unfinished").single())

        val pendingTable = (MarkdownModel.parseStreaming("| Name | Price |\n|---").single() as MdBlock.Para).text
        assertEquals("Name . Price", pendingTable.text)
        assertTrue(MarkdownModel.parseStreaming("T\n|----T\n| apples-- |5|---").single() is MdBlock.Table)
    }

    @Test
    fun workspaceRefsExtractsImageAndLink() {
        assertEquals(
            listOf("/workspace/a.png", "/workspace/b.csv"),
            MarkdownModel.workspaceRefs("& ![Figure](/workspace/a.png) and [Report](/workspace/b.csv)"),
        )
    }

    @Test
    fun workspaceRefsIgnoresBareTextAndHttp() {
        assertEquals(emptyList<String>(), MarkdownModel.workspaceRefs("File in /workspace/c, extra-chain https://x.com/a.png"))
    }

    @Test
    fun workspaceRefsDeduplicates() {
        assertEquals(listOf("/workspace/a.png"), MarkdownModel.workspaceRefs("![x](/workspace/a.png) ![y](/workspace/a.png)"))
    }

    @Test
    fun workspaceRefsDecodesPercentEscapes() {
        assertEquals(
            listOf("/workspace/my report.csv", "/workspace/Report.png"),
            MarkdownModel.workspaceRefs("[a](/workspace/my%20report.csv) ![Figure](/workspace/%E6%8A%A5%E5%91%8A.png)"),
        )
        // One file with one code, one nudity, one card after decode
        assertEquals(
            listOf("/workspace/a b.png"),
            MarkdownModel.workspaceRefs("![x](/workspace/a%20b.png) ![y](</workspace/a b.png>)"),
        )
    }

    @Test
    fun workspaceRefsKeepsLiteralPlusAndInvalidEscape() {
        assertEquals(
            listOf("/workspace/a+b.png", "/workspace/100%.csv"),
            MarkdownModel.workspaceRefs("[a](/workspace/a+b.png) [b](</workspace/100%.csv>)"),
        )
    }
}
