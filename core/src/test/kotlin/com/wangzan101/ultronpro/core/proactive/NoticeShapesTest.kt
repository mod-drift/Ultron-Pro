package com.wangzan101.ultronpro.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeShapesTest {
    private fun rec(pkg: String, title: String, text: String) = NoticeRecord("k", pkg, 1, title, text)
    private fun shaped(pkg: String, title: String, text: String) = NoticeShapes.apply(rec(pkg, title, text))

    // The QQ group announcement on the real machine: Title "The Group's Name" and text "Someone: That Word"
    @Test fun qqGroup() {
        for (title in listOf("3-year 2-year parent group (13 new messages)", "3-year 2-year parent group", "Three years, two classes")) {
            val r = shaped("com.tencent.mobileqq", title, "Tomorrow at 3:00 p.m")
            assertEquals("3-year 2-year parent group", r.title)
            assertEquals("Mr. Wang", r.sender)
            assertEquals("The parents meeting is tomorrow at 3:00 p.m", r.text)
            assertEquals(true, r.group)
            assertEquals("Tomorrow at 3:00 p.m", r.said)
        }
        assertEquals("Mr. Wang", shaped("com.tencent.tim", "Parents (2 new messages)", "Yes, sir").sender)
    }

    // QQ private chat: There's no "Someone:" in the text, the title is the other
    @Test fun qqPrivate() {
        val r = shaped("com.tencent.mobileqq", "Zhang San (2 new messages)", "Tomorrow?")
        assertEquals("Zhang San", r.title)
        assertNull(r.sender)
        assertEquals("Tomorrow?", r.text)
        assertEquals(false, r.group)
        assertEquals("Tomorrow?", r.said)
        // The name in the text is the title, and it's private
        val same = shaped("com.tencent.mobileqq", "Zhang San", "Are you coming tomorrow?")
        assertNull(same.sender)
        assertEquals("Tomorrow?", same.text)
        assertEquals(false, same.group)
    }

    // * * * * * * * * * The words are the words of the * * * the words of the * * the words of the * * * the words of the * * the words of the * * * the words of the * * the words of the * * the words of the * * the words of the * * the words of the * the words of the * *, the words of the * * the words of the * *, the words of the *, the words of the * *, the words of the * *, the words of the * *, the words of the *, the words of the * *, the words of the * *, the words of the * * *, the words of the * *, the words of the * *, the words of the * *, the words of the *, the words of the * *, the *, the words, the words of the
    @Test fun wechat() {
        val private = shaped("com.tencent.mm", "Zhang San", "Are you coming tomorrow?")
        assertEquals("Zhang San", private.title)
        assertNull(private.sender)
        assertEquals("Tomorrow?", private.text)
        assertEquals(false, private.group)
        val group = shaped("com.tencent.mm", "Parents", "Mr. Wang, we're meeting tomorrow")
        assertEquals("Mr. Wang", group.sender)
        assertEquals("Tomorrow's meeting", group.text)
        assertEquals(true, group.group)
        // No number of bars, no "person: " (can't see if it's a group): just take the number off, nothing else
        assertEquals("Mr. Wang", shaped("com.tencent.mm", "Parents", "Tomorrow's meeting").sender)
        val plain = shaped("com.tencent.mm", "Micro-credit payments", "You have a new collection")
        assertEquals("You have a new receipt", plain.text)
        assertNull(plain.sender)
        assertNull(plain.group)
    }

    // It's too long, it's a fake, there's no space behind it, there's no space behind it, there's no space behind it
    @Test fun textThatIsNotSomeoneSayingSomethingIsLeftAlone() {
        val pkg = "com.tencent.mobileqq"
        for (text in listOf("x".repeat(41) + "Hello", "Web site, http://a.b:. Look at this", "Time: Tomorrow", "Teacher Wang: ", "Just one word")) {
            val r = shaped(pkg, "Parents", text)
            assertEquals(text, text.trim(), r.text.trim())
            assertNull(text, r.sender)
        }
    }

    // Other App notifications remain unsettled; session styles, no session names (private conversations)
    @Test fun otherAppsAndMessagingStyleAreUntouched() {
        val other = rec("com.shop", "Orders (2 new messages)", "Passenger service: shipped")
        assertSame(other, NoticeShapes.apply(other))
        val styled = NoticeRecord("k", "com.tencent.mobileqq", 1, "Group (2 new messages)", "A:B", listOf(NoticeMessage("Ace", "B", 1)), conversation = true)
        assertSame(styled, NoticeShapes.apply(styled))
    }

    // Session style grouping (any App): The system writes the title "Meaning name: Speaker" and the session name is given. Title is changed to a session name -- otherwise everyone in the same group speaks as another session
    @Test fun messagingStyleGroupsUseTheSystemsConversationName() {
        fun styled(title: String, conv: String?, group: Boolean?, sender: String) = NoticeShapes.apply(NoticeFilter.sanitize(NoticeRecord(
            "k", "org.chat.any", 1, title, "That sentence", listOf(NoticeMessage(sender, "That sentence", 1)), conversation = true, group = group, conversationTitle = conv)))
        val a = styled("Weekend Climbing Mountaines:", "Weekend climbing the mountains", true, "Zhang San")
        val b = styled("Weekend climbers: Lee Siu", "Weekend climbing the mountains", true, "Li Siu")
        assertEquals("Weekend climbing the mountains", a.title)
        assertEquals(a.title, b.title)
        assertEquals(true, a.group)
        assertEquals("Zhang San", a.messages.single().sender)
        // The system doesn't say "group": if you have a meeting name, you're a group
        assertEquals(true, styled("Weekend Climbing Mountaines:", "Weekend climbing the mountains", null, "Zhang San").group)
        // The speaker in the title, the one that shows the model, takes him
        assertEquals("Zhang San", a.sender)
        assertEquals("Li Siu", b.sender)
        assertEquals("That's the sentence", a.said)
        assertNull(styled("Weekend climbing the mountains", "Weekend climbing the mountains", true, "Zhang San").sender)
        // Speaker is a meeting name: no more
        assertNull(styled("Zhang San", "Zhang San", false, "Zhang San").sender)
        // The system says it's not a group, but it has a session name: it's not obvious
        val unsure = styled("Remarks: Three", "Remarks", false, "Zhang San")
        assertNull(unsure.group)
        assertEquals("Remarks", unsure.title)
        assertEquals(false, unsure.titleIsSpeaker)
        // The group had no conference names: the title was the speaker, no session, no note; the title was still valid
        val nameless = styled("Zhang San", null, true, "Zhang San")
        assertEquals("Zhang San", nameless.title)
        assertTrue(nameless.titleIsSpeaker)
        assertEquals(true, nameless.group)
        // Private: No conference name. Title is the other
        val p = styled("Zhang San", null, false, "Zhang San")
        assertEquals("Zhang San", p.title)
        assertEquals(false, p.group)
        // If the session name has only blank spaces and no control characters, it will be treated as if there are no
        assertEquals("Weekend Climbing Mountaines:", styled("Weekend Climbing Mountaines:", " \u200B ", true, "Zhang San").title)
    }

    // Known miscalculation (in the notes): QQ is a word from the other side of the chat, "Time: Tomorrow" is what the group called "Time" says; the conversation is still on the other side
    @Test fun knownMisreadKeepsTheConversation() {
        val r = shaped("com.tencent.mobileqq", "Zhang San", "Tomorrow")
        assertEquals("Zhang San", r.title)
        assertEquals("Time", r.sender)
    }

    // All over the place after the break-down: the verdicts, the reminders, the events summarized, the sequences in the inbox, who said the group, the title of the clean session
    @Test fun shapedRecordIsWhatEveryConsumerSees() {
        val r = NoticeShapes.apply(NoticeRecord("k", "com.tencent.mobileqq", 10, "Parents (3 new messages)", "Tomorrow's meeting"))
        val input = NoticeTriage.buildInput(listOf(TriageItem(r)), "English")
        assertTrue(input, "Parents" in input && "Tomorrow's meeting" in input && "New Message" !in input)
        // Whether we talk or we talk about models, outside the untrustworthy section
        assertTrue(input, input.lines().contains("chat: group"))
        val hints = NoticeHints()
        hints.sync(listOf(r), mapOf("k" to TriageMark.Done(10, TriageVerdict(TriageDecision.Surface, "why"))), true)
        assertEquals("Parents" to "Tomorrow's meeting", hints.state.value.list.single().let { it.title to it.text })
        val buffer = LearnBuffer()
        buffer.capture(r)
        val event = buffer.begin("com.tencent.mobileqq").single()
        assertEquals("Parents" to "Tomorrow's meeting", event.title to event.text)
        assertEquals(true, event.group)
        assertTrue(NoticeLearn.buildInput("com.tencent.mobileqq", listOf(event), emptyList(), "English").lines().contains("chat: group"))
        val inbox = NoticeInbox()
        inbox.add(r)
        inbox.add(NoticeShapes.apply(NoticeRecord("k", "com.tencent.mobileqq", 20, "Parents (4 new messages)", "Copy that")))
        assertEquals(listOf("Tomorrow's meeting", "Copy that"), inbox.snapshot().history.getValue("k").map { it.text })
        assertEquals(listOf("Parents", "Parents"), inbox.snapshot().history.getValue("k").map { it.title })
        // The heading of the same group of different numbers calculates the same contact
        assertEquals(
            ContactIdentity.of("com.tencent.mobileqq", "k", "Parents (3 new messages)")!!.id,
            ContactIdentity.of(r.packageName, r.key, r.title)!!.id,
        )
    }
}
