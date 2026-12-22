package com.wangzan101.ultronpro.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelTextTest {

    @Test fun splitPrefersParagraphThenSentenceAndStaysWithinLimit() {
        val p1 = "a".repeat(120)
        val p2 = "b".repeat(120)
        assertEquals(listOf(p1, p2), ChannelText.split("$p1\n\n$p2", maxLen = 200))

        // Lines are not changed by cutting after the end of the sentence rather than by cutting in the middle of the sentence.
        val text = "The first sentence is finished.".repeat(20) + "Final sentence"
        val chunks = ChannelText.split(text, maxLen = 50)
        assertTrue(chunks.all { it.length <= 50 })
        assertTrue(chunks.dropLast(1).all { it.endsWith("。") })
        assertEquals(text, chunks.joinToString(""))

        val english = "This is one sentence. ".repeat(10).trim()
        assertTrue(ChannelText.split(english, maxLen = 60).dropLast(1).all { it.endsWith(".") })
    }

    @Test fun hardCutKeepsSurrogatePairTogether() {
        val text = "Medium".repeat(1999) + "😀" + "Man"
        assertEquals(listOf("Medium".repeat(1999), "Ma'am"), ChannelText.split(text, maxLen = 2000))
        assertEquals(emptyList<String>(), ChannelText.split("  ", maxLen = 2000))
    }

    /** When cutting at a newline, the indentation (code, stack) of the next line at the beginning is retained; the blank line in the middle is still removed. */
    @Test fun splitAtLineBreakKeepsNextLineIndent() {
        assertEquals(listOf("x".repeat(40), "    y = 1"), ChannelText.split("x".repeat(40) + "\n    y = 1", maxLen = 45))
        assertEquals(listOf("x".repeat(40), "  y = 1"), ChannelText.split("x".repeat(40) + "\n\n  \n  y = 1", maxLen = 45))
        // When you cut open in spaces (no line break), the next one will be taken out of the same space as before
        assertEquals(listOf("a".repeat(40), "b".repeat(10)), ChannelText.split("a".repeat(40) + "   " + "b".repeat(10), maxLen = 45))
    }

    /** Only plain text channels retain indentation; Markdown channel incisions are not padded with fences, and the indentation at the beginning of the line may be regarded as formatting and should be removed as usual. */
    @Test fun prepareKeepsIndentOnlyForPlainText() {
        val text = "x".repeat(40) + "\n    y = 1"
        assertEquals(listOf("x".repeat(40), "    y = 1"), ChannelText.prepare(text, ChannelMarkup.Plain, 45))
        assertEquals(listOf("x".repeat(40), "y = 1"), ChannelText.prepare(text, ChannelMarkup.Markdown, 45))
        assertEquals(listOf("x".repeat(40), "y = 1"), ChannelText.prepare(text, ChannelMarkup.SlackMrkdwn, 45))
    }

    @Test fun markdownIsConvertedPerChannel() {
        val md = "## Title\n**Bold** and *Italic*,~~Delete it.~~,See [Document](https://x.dev/a?b=1&c=2)\n- First\n> References\n`a*b*c`\n```kotlin\nval x = 1 < 2\n```"

        assertEquals(md, ChannelText.format(md, ChannelMarkup.Markdown))

        assertEquals(
            "*Title*\n*Bold* and _Italic_,~Delete it.~,See <https://x.dev/a?b=1&amp;c=2|Document>\n• First\n> References\n`a*b*c`\n```val x = 1 &lt; 2```",
            ChannelText.format(md, ChannelMarkup.SlackMrkdwn),
        )

        assertEquals(
            "Title\nBold and italic, delete, see documentation (https://x.dev/a?b=1&c=2)\n• First item\nQuote\na*b*c\nval x = 1 < 2",
            ChannelText.format(md, ChannelMarkup.Plain),
        )
    }

    @Test fun snakeCaseAndBareAsterisksAreLeftAlone() {
        val text = "run my_tool_name with 2 * 3 * 4"
        assertEquals(text, ChannelText.format(text, ChannelMarkup.Plain))
        assertEquals(text, ChannelText.format(text, ChannelMarkup.SlackMrkdwn))
    }

    /** Pairs of triple backticks within a line are inline code, not code block fences; the words inside cannot be discarded as language tags. */
    @Test fun inlineTripleBackticksKeepTheirContent() {
        val mid = "Start with ```npm install``` and refresh it"
        assertEquals("Run npm install and refresh it", ChannelText.format(mid, ChannelMarkup.Plain))
        assertEquals("Run `npm install` first, then refresh", ChannelText.format(mid, ChannelMarkup.SlackMrkdwn))
        assertEquals(mid, ChannelText.format(mid, ChannelMarkup.Markdown))

        val lead = "```npm test``` is a test order"
        assertEquals("npm test is a test command", ChannelText.format(lead, ChannelMarkup.Plain))
        assertEquals("`npm test`. Test order", ChannelText.format(lead, ChannelMarkup.SlackMrkdwn))

        val withStars = "run ```a*b*c``` and ```1 < 2```"
        assertEquals("run a*b*c and 1 < 2", ChannelText.format(withStars, ChannelMarkup.Plain))
        assertEquals("run `a*b*c` and `1 &lt; 2`", ChannelText.format(withStars, ChannelMarkup.SlackMrkdwn))

        // Use triple backticks to wrap code with single backticks in CommonMark
        val nested = "write ```a`b``` here"
        assertEquals("write a`b here", ChannelText.format(nested, ChannelMarkup.Plain))
    }

    /** The unmatched three backticks in the line are not fences, and the following text is emitted as is. */
    @Test fun unpairedInlineTripleBackticksDoNotSwallowText() {
        val text = "`` 'for code \n next"
        assertEquals(text, ChannelText.format(text, ChannelMarkup.Plain))
        assertEquals(text, ChannelText.format(text, ChannelMarkup.SlackMrkdwn))
    }

    /** The code block at the beginning of the line remains the same: the language mark is removed, the content is retained as is, the preceding and following paragraphs are not adhered, and the ``` in the line within the block is not ended in advance. */
    @Test fun fencedCodeBlockFollowedByParagraphStillWorks() {
        val md = "The last \n```kotlin\nval x = 1\n```\nt2 next"
        assertEquals("Previous\nval x = 1\nNext paragraph", ChannelText.format(md, ChannelMarkup.Plain))
        assertEquals("The last \n```val x = 1```\nt2 next", ChannelText.format(md, ChannelMarkup.SlackMrkdwn))

        val inside = "```markdown\nuse ```x``` here\n```"
        assertEquals("use ```x``` here", ChannelText.format(inside, ChannelMarkup.Plain))
    }
}
