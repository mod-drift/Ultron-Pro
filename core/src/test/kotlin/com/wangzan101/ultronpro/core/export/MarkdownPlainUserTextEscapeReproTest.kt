package com.wangzan101.ultronpro.core.export

import com.wangzan101.ultronpro.core.export.markdown.MarkdownExportBackend
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/**
 * When the entire literal text of the user text is written into the exported .md by [MarkdownExportBackend],
 * The -, +, N., N) at the beginning of the line and the paired ~~, the entire line === were once released as they are,
 * Interpreted by the renderer as unordered/ordered lists, strikethroughs, and setext titles, the exported file does not match the original text of the dialogue.
 */
class MarkdownPlainUserTextEscapeReproTest {
    @Test fun userLiteralListMarkersStrikethroughAndSetextSurviveEscaped() = kotlinx.coroutines.runBlocking {
        val userText = "- a.m. 9 A meeting at the beginning.\n+ Alternative Time\n1. Article I\n2) Article II\n~~Line Text~~\nTitle Line\n===\n  - Indent List\n  1. Indentation Order\n   ===\n  \n- Empty list after line"
        val document = ExportDocument(
            meta = ExportMeta("c1", "Title", 1_000L, "test", "en"),
            blocks = listOf(
                ExportBlock.UserMessage(ExportIds.user(0), userText, null, null, emptyList(), emptyList(), null),
            ),
            assets = emptyList(),
        )
        val root = createTempDir()
        try {
            MarkdownExportBackend().render(document, Reader, DirectoryExportSink(root)) {}
            val text = File(root, "document.md").readText()
            assertTrue("User body should appear in the export file", text.contains("Morning, 9. Meeting at point"))
            val lines = text.lines()
            assertTrue("Line beginning - Should be converted to \\ - Actual: $lines", lines.any { it == "\\ - Morning 9 point meeting" })
            assertTrue("Line beginning + Should be transposed to \\+", lines.any { it == "\\+ Alternate Time" })
            assertTrue("Line 1 1. Should be transposed", lines.any { it == "1\\. Article 1" })
            assertTrue("Line Header 2) Right parenthesis to be transposed", lines.any { it == "2\\) Article II" })
            assertTrue("Match ~~ Should be converted to \\~\\~", lines.any { it == "\\~\\~Line Text\\~\\~" })
            assertTrue("Line = = (setext underline) should be transposed", lines.any { it == "\\===" })
            assertFalse("Line Head - should not be written as unsequenced", lines.any { it.startsWith("- Morning") })
            assertFalse("The beginning of the row should not be written as a non-sequence table", lines.any { it.startsWith("+Alternative") })
            assertFalse("N. lines should not be written in the original form as orderly lists", lines.any { it == "1. Article 1" })
            assertFalse("N) Lines should not be written in the original form as an orderly list", lines.any { it == "2) Article 2" })
            assertFalse("~~ should not be retained as it is", lines.any { it == "~~ underlined text ~~" })
            assertFalse("= = Should not be retained as is", lines.any { it == "===" })
            assertTrue("1 - 3 indented - also transposed", lines.any { it == "  \\ - Indentation List" })
            assertTrue("1-3 indented space for N. should also be converted", lines.any { it == "  1\\. Indentation sequence" })
            assertTrue("1-3 indented = = = space should also be converted", lines.any { it == "   \\===" })
            assertTrue("The new line should still be identified after indenting empty lines", lines.any { it == "\\ - Empty List" })
        } finally {
            root.deleteRecursively()
        }
    }

    private object Reader : ExportAssetReader {
        override suspend fun open(asset: ExportAsset): InputStream = ByteArrayInputStream(ByteArray(0))
    }
}
