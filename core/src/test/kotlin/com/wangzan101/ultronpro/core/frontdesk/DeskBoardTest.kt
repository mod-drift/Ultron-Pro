package com.wangzan101.ultronpro.core.frontdesk

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBoardTest {
    private fun steps(vararg s: String) = s.map { DeskStep(it, 0L) }

    @Test
    fun rendersEachPhaseOnItsOwnLine() {
        val views = listOf(
            DeskTaskView("t1", "Room reservations", DeskTaskPhase.Running, "Looking for the schedule", null, steps = steps("Synchronising folder failed: %s: %s", "Looking for the schedule")),
            DeskTaskView("t2", "Check the delivery", DeskTaskPhase.Queued, null, 2),
            DeskTaskView("t3", "Ordering dinner", DeskTaskPhase.NeedsYou, "Which one?", null, steps = steps("a", "b", "Which one?")),
            DeskTaskView("t4", "Call a car", DeskTaskPhase.Done, "A room booked", null, steps = steps("Call the car", "A room booked")),
            DeskTaskView("t5", "Tickets", DeskTaskPhase.Failed, "The conference room is full", null),
            DeskTaskView("t6", "Send Email", DeskTaskPhase.Cancelled, null, null),
        )
        assertEquals(
            listOf(
                "- task_id t1 · Book a meeting room · running · Open calendar → Find schedule",
                "- task_id t2 · Check express delivery · queued (position 2)",
                "- task_id t3 · Order food · needs_you · a → b → Which hotel do you want to book?",
                "- task_id t4 · Call a taxi · done · Booked room A",
                "- task_id t5 · Buy tickets · failed · The conference room is full",
                "- task_id t6 · Send email · canceled",
            ).joinToString("\n"),
            DeskBoard.render(views),
        )
    }

    // What users do (issues, takeover, preconditions) is shown in the original text, and options are available when they are available
    @Test
    fun whatTheTaskIsWaitingOnIsListedInFull() {
        val question = "Small applications are already in place (t27e- pick-up code, version 1). Notification sources can only be opened on your own: Open small applications, click \"data source\" in menus, open \"take code notification\" and click \"go to notice user rights\" to ULTRON-PRO. Should you open it now?"
        val asking = DeskTaskView("t1", "Fetching the code", DeskTaskPhase.NeedsYou, deskLine(question), null, steps = steps(*listOfNotNull(deskLine(question)).toTypedArray()),
            need = DeskNeed(question, listOf("Now go get it", "Not yet")))
        val board = DeskBoard.render(listOf(asking))!!
        assertTrue(board, "waiting 1KT 2KT user 4KT $question" in board)
        val takeover = DeskTaskView("t2", "Payments", DeskTaskPhase.NeedsYou, "You need to confirm it yourself", null, need = DeskNeed("You're gonna have to confirm the payment on the \"pay\" page", action = ActionKind.Takeover))
        assertTrue(DeskBoard.render(listOf(takeover))!!.endsWith("waiting 1KT 2KT 3KT for: to confirm payment on the \"pay\" page"))
    }

    @Test
    fun runningWithoutRecentFallsBackToLine() {
        assertEquals(
            "- task_id t1 · Book meeting room · running · Open calendar",
            DeskBoard.render(listOf(DeskTaskView("t1", "Room reservations", DeskTaskPhase.Running, "Synchronising folder failed: %s: %s", null))),
        )
    }

    @Test
    fun tasksHeadingPointsToTaskCard() {
        assertTrue(DeskBackground.TASKS_HEADING.contains("task card"))
    }

    @Test
    fun memoryLookedUpOncePerUserText() = runBlocking {
        var views = listOf(DeskTaskView("t1", "Room reservations", DeskTaskPhase.Running, null, null))
        val asked = mutableListOf<String>()
        val background = deskBackground({ views }, { asked += it; "Memory ${asked.size}" })
        val first = background.render("Get me a seat")!!
        views = listOf(DeskTaskView("t1", "Room reservations", DeskTaskPhase.Done, "It's set", null))
        val second = background.render("Get me a seat")!!
        assertEquals(listOf("Get me a seat"), asked)
        assertTrue(first.contains("Memory 1") && second.contains("Memory 1"))
        // Each time the task board is redrawn: the second time is already done.
        assertTrue(second.contains("· done · It's set."))
        assertTrue(background.render("What time is it?")!!.contains("Memory 2"))
        assertEquals(listOf("Get me a seat", "What time is it?"), asked)
    }

    @Test
    fun queuedWithoutKnownPositionSaysQueued() {
        assertEquals("- task_id t1 - Check delivery queued", DeskBoard.render(listOf(DeskTaskView("t1", "Check the delivery", DeskTaskPhase.Queued, null, null))))
    }

    @Test
    fun emptyBoardIsNull() {
        assertNull(DeskBoard.render(emptyList()))
    }

    @Test
    fun backgroundJoinsBoardAndMemory() = runBlocking {
        val views = listOf(DeskTaskView("t1", "Room reservations", DeskTaskPhase.Running, null, null))
        val asked = mutableListOf<String>()
        val both = deskBackground({ views }, { asked += it; "Likes to lean against the window" }).render("Get me a seat")!!
        assertEquals(listOf("Get me a seat"), asked)
        assertEquals(
            DeskBackground.TASKS_HEADING + "\n- task_id t1 · Room reservations · running\n\n" + DeskBackground.MEMORY_HEADING + "\nLikes to lean against the window.",
            both,
        )
        assertEquals(DeskBackground.MEMORY_HEADING + "\n likes to lean against windows", deskBackground({ emptyList() }, { "Likes to lean against the window" }).render("x"))
        assertNull(deskBackground({ emptyList() }, { null }).render("x"))
        assertNull(deskBackground({ emptyList() }, { " " }).render("x"))
    }

    @Test
    fun failingMemoryLeavesBoard() = runBlocking {
        val views = listOf(DeskTaskView("t1", "Room reservations", DeskTaskPhase.Running, null, null))
        assertEquals(
            DeskBackground.TASKS_HEADING + "\n-task_id t1 Booking Conference Room . running",
            deskBackground({ views }, { error("index broken") }).render("Get me a seat"),
        )
    }

    @Test
    fun noMemoryLookupWithoutUserWords() = runBlocking {
        var asked = false
        assertNull(deskBackground({ emptyList() }, { asked = true; "x" }).render(""))
        assertEquals(false, asked)
    }
}
