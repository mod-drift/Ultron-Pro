package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.voicecall.VoiceCallFeedItem.Said
import com.wangzan101.ultronpro.voicecall.VoiceCallFeedItem.Speaker
import com.wangzan101.ultronpro.voicecall.VoiceCallFeedItem.Task
import com.wangzan101.ultronpro.core.frontdesk.DeskStep
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallFeedTest {

    private fun VoiceCallFeed.said() = items.value.filterIsInstance<Said>().map { Triple(it.speaker, it.text, it.partial) }

    @Test fun `partial user speech is replaced in place and settles on final`() {
        val feed = VoiceCallFeed()
        feed.onUser("Help me", isFinal = false)
        feed.onUser("Check the weather for me", isFinal = false)
        assertEquals(listOf(Triple(Speaker.User, "Check the weather for me", true)), feed.said())
        feed.onUser("Help me check the weather.", isFinal = true)
        assertEquals(listOf(Triple(Speaker.User, "Help me check the weather.", false)), feed.said())
        feed.onUser("And a clock", isFinal = true)
        assertEquals(2, feed.items.value.size)
    }

    @Test fun `assistant draft grows in one bubble and an interruption keeps what was said`() {
        val feed = VoiceCallFeed()
        feed.onUser("Weather", isFinal = true)
        feed.onAssistantDraft("Okay")
        feed.onAssistantDraft("Okay, let me see")
        assertEquals(Triple(Speaker.UltronPro, "Okay, let me see", true), feed.said().last())
        feed.onAssistant("Okay, let me see")
        assertEquals(Triple(Speaker.UltronPro, "Okay, let me see", false), feed.said().last())
        feed.onAssistantDraft("Tomorrow's cloudy")
        assertEquals("A new paragraph after the interruption is added", 3, feed.items.value.size)
    }

    @Test fun `blank text is ignored`() {
        val feed = VoiceCallFeed()
        feed.onUser("  ", isFinal = true)
        feed.onAssistant("")
        assertTrue(feed.items.value.isEmpty())
    }

    private fun view(
        id: String,
        phase: DeskTaskPhase,
        line: String?,
        steps: List<String> = emptyList(),
    ) = DeskTaskView(id, "Title$id", phase, line, null, steps = steps.map { DeskStep(it, 0L) })

    @Test fun `each desk task gets one card that collects its progress`() {
        val feed = VoiceCallFeed()
        // The call was closed by the previous party, not the card; the usual card is still being done.
        feed.onTasks(listOf(view("old", DeskTaskPhase.Done, "Last time"), view("t0", DeskTaskPhase.Running, "Synchronising folder failed: %s: %s")))
        assertEquals(listOf("t0"), feed.items.value.filterIsInstance<Task>().map { it.taskId })
        feed.onTasks(
            listOf(
                view("old", DeskTaskPhase.Done, "Last time"),
                view("t0", DeskTaskPhase.Running, "Read the calendar", listOf("Synchronising folder failed: %s: %s", "Read the calendar")),
                view("t1", DeskTaskPhase.Queued, null),
            ),
        )
        var cards = feed.items.value.filterIsInstance<Task>()
        assertEquals(listOf("t0", "t1"), cards.map { it.taskId })
        assertEquals(listOf("Synchronising folder failed: %s: %s", "Read the calendar"), cards[0].steps)
        assertTrue(cards[1].running)
        feed.onTasks(listOf(view("t0", DeskTaskPhase.Done, "It's done", listOf("Synchronising folder failed: %s: %s", "Read the calendar")), view("t1", DeskTaskPhase.Running, "Open the weather")))
        cards = feed.items.value.filterIsInstance<Task>()
        assertEquals(listOf("Synchronising folder failed: %s: %s", "Read the calendar", "It's done"), cards[0].steps)
        assertFalse(cards[0].running)
        assertEquals("Heading t0", cards[0].title)
        assertEquals(listOf("Open the weather"), cards[1].steps)
        assertEquals("The same job doesn't open cards", 2, cards.size)
    }

    @Test fun `a new call starts empty and a task that ended before it gets no card`() {
        val feed = VoiceCallFeed()
        assertTrue(feed.items.value.isEmpty())
        // The last one on the panel when the call was opened was from before: not from the card; then from the new one
        feed.onTasks(listOf(view("old", DeskTaskPhase.Done, "It's set")))
        assertTrue(feed.items.value.isEmpty())
        feed.onTasks(listOf(view("old", DeskTaskPhase.Done, "It's set"), view("t1", DeskTaskPhase.Running, "Open the weather")))
        assertEquals(listOf("t1"), feed.items.value.filterIsInstance<Task>().map { it.taskId })
    }

    @Test fun `every step of the full history is kept`() {
        val feed = VoiceCallFeed()
        feed.onTasks(listOf(view("t0", DeskTaskPhase.Running, "b", steps = listOf("a", "b"))))
        feed.onTasks(
            listOf(
                view(
                    "t0", DeskTaskPhase.Running, "f",
                    steps = listOf("a", "b", "c", "d", "e", "f"),
                ),
            ),
        )
        val task = feed.items.value.single() as Task
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), task.steps)
    }

    @Test fun `a task first seen mid-run seeds its card with the steps it already has`() {
        val feed = VoiceCallFeed()
        feed.onTasks(listOf(view("t0", DeskTaskPhase.Running, "c", steps = listOf("a", "b", "c"))))
        val task = feed.items.value.single() as Task
        assertEquals(listOf("a", "b", "c"), task.steps)
    }

    @Test fun `a repeated update with no new lines adds no step`() {
        val feed = VoiceCallFeed()
        val snapshot = listOf(view("t0", DeskTaskPhase.Running, "Open the weather", steps = listOf("Open the weather")))
        feed.onTasks(snapshot)
        feed.onTasks(snapshot)
        val task = feed.items.value.single() as Task
        assertEquals(listOf("Open the weather"), task.steps)
        assertTrue(task.running)
    }

    @Test fun `the feed keeps only the latest items`() {
        val feed = VoiceCallFeed(maxItems = 3)
        repeat(5) { feed.onUser("$it sentence", isFinal = true) }
        assertEquals(listOf("Paragraph 2", "Paragraph 3", "Paragraph 4"), feed.said().map { it.second })
    }
}
