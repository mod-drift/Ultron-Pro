package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quote the previous message: write it into the words to give the appearance of the model, truncate, and tear it back, leaving the old words as they are; the saved rounds are referenced. */
class QuoteMessageTest {
    private val ultronpro = QuoteMessage.Quote(QuoteMessage.From.UltronPro, "Tomorrow morning, the rain will turn in the afternoon")

    @Test fun theModelSeesWhoIsQuotedAndWhat() {
        assertEquals(
            "> [Quoting your earlier reply]\n> There will be light rain tomorrow morning\n> It will clear up in the afternoon\n\nDo you need to bring an umbrella?",
            QuoteMessage.compose(ultronpro, "You want an umbrella?"),
        )
        assertEquals(
            "> [Quoting my earlier message]\n> Help me find out what's going on.\n\nI'll change it for the day after tomorrow.",
            QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "Help me find out what's going on"), "I'll change it for the day after tomorrow"),
        )
        // The empty lines in the quote are written as a single "" and the whole piece is still connected
        assertEquals(
            "> [Quoting your earlier reply]\n> First paragraph\n>\n> Second paragraph\n\nContinue",
            QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, "First \n\n2"), "Go on"),
        )
    }

    @Test fun noQuoteLeavesTheWordsAlone() {
        assertEquals("Check the weather", QuoteMessage.compose(null, "Check the weather"))
        assertEquals("Check the weather", QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, "  "), "Check the weather"))
    }

    @Test fun longQuotesAreClipped() {
        val long = "Word".repeat(QuoteMessage.MAX_CHARS + 50)
        val clipped = QuoteMessage.clip(long)
        assertEquals(QuoteMessage.MAX_CHARS + 1, clipped.length)
        assertTrue(clipped.endsWith("…"))
        assertEquals("Short", QuoteMessage.clip("  Short \n"))
        val sent = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, long), "It's too long")
        assertEquals(clipped, QuoteMessage.parse(sent).quote?.text)
    }

    /** The reference is truncated by unit to MAX_CHARS: When the cut point falls in the middle of the emoji, go back one space and do not end with half a proxy; if the entire emoji is within the upper limit, it will remain the same. */
    @Test fun aQuoteIsNotCutInsideAnEmoji() {
        val long = "Word".repeat(QuoteMessage.MAX_CHARS - 1) + "There's more behind the twilight"
        assertEquals("Word".repeat(QuoteMessage.MAX_CHARS - 1) + "…", QuoteMessage.clip(long))
        val fits = "Word".repeat(QuoteMessage.MAX_CHARS - 2) + "🎉"
        assertEquals(fits, QuoteMessage.clip(fits))
    }

    @Test fun parsesBackWhatWasComposed() {
        val p = QuoteMessage.parse(QuoteMessage.compose(ultronpro, "You want an umbrella?"))
        assertEquals(ultronpro, p.quote)
        assertEquals("You want an umbrella?", p.words)
        val blank = QuoteMessage.parse(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "a\n\nb"), "c"))
        assertEquals("a\n\nb", blank.quote?.text)
        assertEquals("c", blank.words)
    }

    // The line was not quoted in the old conversation: it was as it was; the Mandarin, starting with "" was not used as a reference
    @Test fun oldMessagesHaveNoQuote() {
        assertNull(QuoteMessage.parse("Check the weather").quote)
        assertEquals("Check the weather", QuoteMessage.parse("Check the weather").words)
        assertNull(QuoteMessage.parse("This is behind my own \n").quote)
        assertEquals("This is behind my own \n", QuoteMessage.words("This is behind my own \n"))
    }

    // The original of the wheel that was saved with the reference; what was quoted in the model above?
    @Test fun storedTurnsKeepTheQuote() {
        val goal = QuoteMessage.compose(ultronpro, "You want an umbrella?")
        val context = (Conversation.context(listOf(Turn(goal, "- Yes, sir", "succeeded")))!!.parts.single() as Part.Text).text
        assertTrue(context.contains("[Quoting your earlier reply]"))
        assertTrue(context.contains("There's a rain in the morning"))
    }

    // ----Multi-paragraph quotation and annotation ----

    // When single, unnoted, follow old format, and match old compose by bytes
    @Test fun singleUnannotatedQuoteKeepsTheOldFormat() {
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.UltronPro,
            listOf(QuoteMessage.AnnotatedQuote("Tomorrow morning, the rain will turn in the afternoon")),
        )
        assertEquals(
            "> [Quoting your earlier reply]\n> There will be light rain tomorrow morning\n> It will clear up in the afternoon\n\nDo you need to bring an umbrella?",
            QuoteMessage.compose(q, "You want an umbrella?"),
        )
    }

    @Test fun multipleQuotesWithNotesRoundTrip() {
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.UltronPro,
            listOf(
                QuoteMessage.AnnotatedQuote("There's a rain in the morning", "What day does tomorrow mean?"),
                QuoteMessage.AnnotatedQuote("I suggest you bring an umbrella"),
            ),
        )
        val sent = QuoteMessage.compose(q, "You want an umbrella?")
        assertEquals(
            "> [Quoting your earlier reply]\n> 1. It will rain slightly tomorrow morning\n> Note: What day does tomorrow refer to here? \n> 2. It is recommended to bring an umbrella. It will clear up in the afternoon\n\nDo you need to bring an umbrella?",
            sent,
        )
        val p = QuoteMessage.parseQuotes(sent)
        assertEquals(q, p.quotes)
        assertEquals("You want an umbrella?", p.words)
    }

    // Do not output "Note: " without annotation
    @Test fun emptyNotesProduceNoNoteLine() {
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.UltronPro,
            listOf(
                QuoteMessage.AnnotatedQuote("First paragraph"),
                QuoteMessage.AnnotatedQuote("Second paragraph"),
            ),
        )
        val sent = QuoteMessage.compose(q, "")
        assertEquals(
            "> [Quoting your earlier reply]\n> 1. First paragraph\n> 2. Second paragraph",
            sent,
        )
        assertFalse(sent.contains("Notes"))
        assertEquals(q, QuoteMessage.parseQuotes(sent).quotes)
    }

    // Multiline quotes, quotes, start with "1." without serialing with entry numbers
    @Test fun multiLinePassageAndLeadingNumberSurvive() {
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.UltronPro,
            listOf(QuoteMessage.AnnotatedQuote("1. First \n2", "Open the lecture")),
        )
        val sent = QuoteMessage.compose(q, "Go on")
        assertEquals(
            "> [Quoting your earlier reply]\n> 1. 1. Firstly\n> 2. Secondly\n> Comment: Expand the talk\n\nContinue",
            sent,
        )
        assertEquals(q, QuoteMessage.parseQuotes(sent).quotes)
    }

    // Cumulative cut-off of the total quotations: Article I is fully used and Article II is closed by the remaining amount
    @Test fun cumulativeQuoteTextIsClipped() {
        val long = "Word".repeat(600)
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.UltronPro,
            listOf(
                QuoteMessage.AnnotatedQuote(long),
                QuoteMessage.AnnotatedQuote(long),
            ),
        )
        val p = QuoteMessage.parseQuotes(QuoteMessage.compose(q, "Word"))
        val items = p.quotes!!.items
        assertEquals(2, items.size)
        assertEquals(600, items[0].text.length)
        assertEquals(QuoteMessage.MAX_CHARS - 600 + 1, items[1].text.length)
    }

    // The old single-line format can also be read back by parseQuotes: equal value to a non-notation reference
    @Test fun parsesOldSingleFormatAsOneUnannotatedQuote() {
        val p = QuoteMessage.parseQuotes("> [Quoting your earlier reply]\n> There's a rain in the morning.\n\nYou want an umbrella?")
        assertEquals(
            QuoteMessage.Quotes(
                QuoteMessage.From.UltronPro,
                listOf(QuoteMessage.AnnotatedQuote("There's a rain in the morning", "")),
            ),
            p.quotes,
        )
        assertEquals("You want an umbrella?", p.words)
    }

    // A roundup: Old single-line references can only be read in multiple paragraphs - serial numbers are kept in the number of the entry, list text, if the content itself is a numbered list, and in the same bytes as the new multi-number format.
    // Stuck this and reminds that the old number list quote will lose its original serial number tag.
    @Test fun oldNumberedListQuoteIsReadAsMultipleItems() {
        val p = QuoteMessage.parseQuotes("> [Quoting your earlier reply]\n> 1. First of all,\n> 2. Second\n\nWord")
        assertEquals(
            QuoteMessage.Quotes(
                QuoteMessage.From.UltronPro,
                listOf(QuoteMessage.AnnotatedQuote("First of all,"), QuoteMessage.AnnotatedQuote("Second")),
            ),
            p.quotes,
        )
        assertEquals("Word", p.words)
    }

    @Test fun parseQuotesWithoutQuoteReturnsNull() {
        val p = QuoteMessage.parseQuotes("Check the weather")
        assertNull(p.quotes)
        assertEquals("Check the weather", p.words)
    }
}
