package com.wangzan101.ultronpro.channel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelGroupMentionsTest {
    /** Things posted by @ULTRON-PRO in the group: code blocks are expressed through indentation, and the blank space at the beginning of each line of the stack is part of the original text. */
    private val pasted = "Why did you do it wrong?\n```\n    def foo():\n        return 1\n```\n    at com.foo.Bar(Bar.java:12)\n        at com.foo.Baz(Baz.java:34)"

    @Test
    fun `code blocks and indented lines keep their spaces`() {
        assertEquals(pasted, ChannelGroupMentions.extractUserIdMention("<@123> $pasted", "123"))
        assertEquals(pasted, ChannelGroupMentions.extractTelegramGroupText("@UltronPro_Bot $pasted", "ultronpro_bot", isReplyToBot = false))
    }

    @Test
    fun `extra spaces inside a plain line still collapse`() {
        // The spaces that you hit in the text are identical and one, marking the gaps on both sides, and removing the blanks at the end
        assertEquals("check battery", ChannelGroupMentions.extractUserIdMention("<@!123>   check   battery", "123"))
        assertEquals("check battery", ChannelGroupMentions.extractTelegramGroupText("@UltronPro_Bot   check   battery", "ultronpro_bot", isReplyToBot = false))
        assertEquals("", ChannelGroupMentions.extractUserIdMention("<@123>   ", "123"))
        //The text after the end of the code block remains as usual
        assertEquals("```\n  a  b\n```\ncheck battery", ChannelGroupMentions.extractUserIdMention("<@123> ```\n  a  b\n```\ncheck   battery", "123"))
    }

    @Test
    fun `no mention means no message`() {
        assertNull(ChannelGroupMentions.extractUserIdMention("hello <@124>", "123"))
        assertNull(ChannelGroupMentions.extractUserIdMention("hello", null))
        assertNull(ChannelGroupMentions.extractTelegramGroupText("hello @ultronpro_bot2", "ultronpro_bot", isReplyToBot = false))
        // No, no, no, no, no, no, no, no, no, no
        assertEquals("hi there", ChannelGroupMentions.extractTelegramGroupText("hi there", "ultronpro_bot", isReplyToBot = true))
    }

    @Test
    fun `a mention with nothing after it is bare, anything carried makes it a request`() {
        // All channels remove the text after @: only @ is ignored, and the words, attachments or references are collected as usual
        val bare = ChannelGroupMentions.extractUserIdMention("<@123>  ", "123")!!
        assertTrue(ChannelGroupMentions.isBareMention(bare, hasAttachments = false, quotesMessage = false))
        assertTrue(ChannelGroupMentions.isBareMention(
            ChannelGroupMentions.extractTelegramGroupText("@ultronpro_bot", "ultronpro_bot", isReplyToBot = false)!!,
            hasAttachments = false, quotesMessage = false))
        assertFalse(ChannelGroupMentions.isBareMention("check battery", hasAttachments = false, quotesMessage = false))
        assertFalse(ChannelGroupMentions.isBareMention(bare, hasAttachments = true, quotesMessage = false))
        assertFalse(ChannelGroupMentions.isBareMention(bare, hasAttachments = false, quotesMessage = true))
    }
}
