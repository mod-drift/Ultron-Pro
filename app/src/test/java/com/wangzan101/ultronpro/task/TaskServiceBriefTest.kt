package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.miniapp.PageValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The supplementary instructions attached when the front desk dispatches tasks are handed over to the service along with the request to start the task; if not attached, this item will not be included. */
class TaskServiceBriefTest {
    @Test fun startCarriesBrief() {
        val extras = TaskService.startExtras("I'll book the tickets for tomorrow morning", conversationId = "c1", messageId = null, brief = "x").toMap()
        assertEquals("x", extras[TaskService.EXTRA_BRIEF])
        assertEquals("I'll book the tickets for tomorrow morning", extras[TaskService.EXTRA_GOAL])
        assertEquals("c1", extras[TaskService.EXTRA_CONVERSATION])
        assertFalse(TaskService.EXTRA_MESSAGE_ID in extras)
        val plain = TaskService.startExtras("Tickets", conversationId = null, messageId = null, brief = null).toMap()
        assertFalse(TaskService.EXTRA_BRIEF in plain)
        assertFalse(TaskService.EXTRA_CONVERSATION in plain)
    }

    /** Only the words sent from the mini-application page are entered into the task with the page value tag; words that come in from elsewhere (pasted, shared, transferred from the front desk) happen to be with them and are removed, and will not be regarded as page values. */
    @Test fun onlyPageAsksCarryPageValueMarks() {
        val asked = "Cha " + PageValues.mark("Milk")
        assertEquals("Milk", TaskService.startExtras(asked, "c1", null, brief = asked).toMap()[TaskService.EXTRA_GOAL])
        assertEquals("Milk", TaskService.startExtras(asked, "c1", null, brief = asked).toMap()[TaskService.EXTRA_BRIEF])
        assertEquals(asked, TaskService.startExtras(asked, "c1", null, null, fromPage = true).toMap()[TaskService.EXTRA_GOAL])
    }
}
