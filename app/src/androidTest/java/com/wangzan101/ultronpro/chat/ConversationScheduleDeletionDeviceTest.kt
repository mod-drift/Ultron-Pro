package com.wangzan101.ultronpro.chat

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.task.TriggerRuntime
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The production wiring and real files of the real machine walking app: deleting the history does not delete the plan, and only writes a new history for the retained reminders. */
@RunWith(AndroidJUnit4::class)
class ConversationScheduleDeletionDeviceTest {
    @Test
    fun deletedConversationKeepsItsPlanAndStartsFreshHistoryOnNextDelivery() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as UltronProApp
        val suffix = UUID.randomUUID().toString()
        val conversationId = "test-delete-schedule-$suffix"
        val planId = "test-plan-$suffix"
        val nextAt = System.currentTimeMillis() + 3_600_000
        val plan = TriggerDefinition(
            id = planId,
            threadId = conversationId,
            goal = "Time alarm",
            nextAtMs = nextAt,
            intervalMs = 86_400_000,
            reminderText = "New Reminder",
        )
        val notifications = app.getSystemService(NotificationManager::class.java)
        try {
            app.conversations.append(conversationId, Turn("Old Task", "Old Results", "succeeded"))
            app.conversations.setTitle(conversationId, "Old History")
            TriggerRuntime.schedule(app, plan)
            assertEquals(1, app.conversationDeleter.impact(conversationId).schedules)

            app.conversationDeleter.delete(conversationId)

            assertEquals(emptyList<Turn>(), app.conversations.turns(conversationId))
            assertEquals(null, app.conversations.title(conversationId))
            assertEquals(plan, TriggerRuntime.list(app).singleOrNull { it.id == planId })

            TriggerRuntime.runNow(app, planId)

            val turns = app.conversations.turns(conversationId)
            assertEquals(1, turns.size)
            assertEquals("Time alarm", turns.single().userText)
            assertEquals("New Reminder", turns.single().outcome)
            assertTrue(turns.single().runId?.startsWith("reminder:$planId:") == true)
            assertEquals(nextAt, TriggerRuntime.list(app).single { it.id == planId }.nextAtMs)
        } finally {
            TriggerRuntime.snapshot(app).windows.filter { it.triggerId == planId }.forEach {
                notifications.cancel(it.key.hashCode())
            }
            TriggerRuntime.remove(app, planId)
            app.conversations.delete(conversationId)
        }
    }
}
