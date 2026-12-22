package com.wangzan101.ultronpro.ui

import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.i18n.ChineseTexts
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import com.wangzan101.ultronpro.chat.ui.AttachmentMessage
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.ChatViewModel
import com.wangzan101.ultronpro.chat.ui.ScreenCopy

/** Quoted on the dialogue page: always with attachments, without references in the title; the answer is copied to plain text. The text is in core's QuoteMessageTest. */
class QuoteMessageTest {
    @get:Rule val texts = ChineseTexts()

    private val ultronpro = QuoteMessage.Quote(QuoteMessage.From.UltronPro, "Tomorrow morning, the rain will turn in the afternoon")

    // Quote and attachment: attachment line after line and split into rows
    @Test fun quotesAndAttachmentsTogether() {
        val goal = ChatViewModel.withAttachments(QuoteMessage.compose(ultronpro, "You can change it like this"), listOf("/workspace/inbox/a.pdf" to 2048L))
        val q = QuoteMessage.parse(goal)
        assertEquals(ultronpro, q.quote)
        val a = AttachmentMessage.parse(q.words)
        assertEquals("You can change it like this", a.words)
        assertEquals(listOf("a.pdf"), a.files.map { it.name })
        // Quote and attachments only, no words written
        val only = QuoteMessage.parse(ChatViewModel.withAttachments(QuoteMessage.compose(ultronpro, ""), listOf("/workspace/inbox/a.pdf" to 2048L)))
        assertEquals(ultronpro, only.quote)
        assertEquals("a.pdf", AttachmentMessage.plain(only.words))
    }

    // No reference to this phrase in title, notice
    @Test fun titlesSkipTheQuote() {
        val goal = QuoteMessage.compose(ultronpro, "You want an umbrella?")
        assertEquals("You want an umbrella?", ChatCopy.plainTitle(goal))
        assertEquals("You want an umbrella?", ScreenCopy.plain(goal))
    }

    @Test fun answersCopyAsPlainText() {
        assertEquals(
            "Shanghai is clear today,For more details. Weather\n\nPoints\n\n• Morning. 12 degrees\n• p.m. 20 degrees\n\n1. Bring an umbrella.\n2. Put on your coat.\n\n> Keep your eyes on the cooling.\n\nval x = 1\n\nUrban\tWeather\nShanghai\tClear",
            MarkdownModel.toPlainText(
                "Shanghai today**Clear**,For more details. [Weather](https://example.com)\n\n## Points\n\n- Morning. 12 degrees\n- p.m. *20* degrees\n\n1. Bring an umbrella.\n2. Put on your coat.\n\n> Keep your eyes on the cooling.\n\n" +
                    "```kotlin\nval x = 1\n```\n\n---\n\n| City | Weather |\n| --- | --- |\n| Shanghai | Sunny |",
            ),
        )
        assertEquals("", MarkdownModel.toPlainText(""))
    }
}
