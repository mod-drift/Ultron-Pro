package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "The story of this conversation": every piece of the front desk, the new one, the one that reported the round, does not duplicate. */
class DeskTaskItemsTest {
    private val exchanges = listOf(
        Turn("Get me a copy of the paper and check the exchange rate", "Okay, both are in the back.", DeskTurn.STATUS, deskTasks = listOf("c1", "c2")),
        Turn("", "Book: Done", DeskTurn.REPORT_STATUS, deskTasks = listOf("c1")),
        Turn("Look at the weather tomorrow", "Okay.", DeskTurn.STATUS, deskTasks = listOf("c3")),
    ).map(ChatReduce::fromTurn)

    @Test fun listsEveryDispatchedTaskNewestFirstWithItsWords() {
        val items = deskTaskItems(exchanges, emptyList())
        assertEquals(listOf("c3", "c2", "c1"), items.map { it.taskId })
        assertEquals("Look at the weather tomorrow", items[0].goal)
        assertEquals("Get me a copy of the paper and check the exchange rate", items[2].goal)
        assertNull(items[0].view)
    }

    @Test fun activeTasksCarryTheirViewAndOwnWords() {
        val view = DeskTaskView("c2", "Exchange rate checks", DeskTaskPhase.Running, line = null, position = null, goal = "Check the dollar exchange rate")
        val late = DeskTaskView("c9", "It's from somewhere else", DeskTaskPhase.Queued, line = null, position = 1)
        val items = deskTaskItems(exchanges, listOf(view, late))
        assertEquals(listOf("c9", "c3", "c2", "c1"), items.map { it.taskId })
        assertEquals(view, items[2].view)
        assertEquals("Check the dollar exchange rate", items[2].goal)
        assertEquals("", items[0].goal)
    }
}
