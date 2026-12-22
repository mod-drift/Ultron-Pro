package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.task.ownResultNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The number of "mission accomplished" and the number of entries added to the front desk when a mission ends: the front desk is following the one that runs at the front desk
 * Tasks that are not being followed by the front desk (another task opened directly in a sub-session, a task that will be sent after the process is gone, or a task that the front desk session has deleted) will still be sent by themselves.
 */
class DeskResultNoticeTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    private class FakeRun(override val conversationId: String, override val key: String, initial: TaskState) : DeskRun {
        val flow = MutableStateFlow(initial)
        override val state: StateFlow<TaskState> get() = flow
        override fun steer(words: String) = true
        override fun answer(words: String) {}
        override fun cancel() {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    private inner class Rig {
        val store = ConversationStore(tmp.newFolder())
        val runs = MutableStateFlow<List<DeskRun>>(emptyList())
        val notices = mutableListOf<DeskNotice>()
        val port = AppDeskTaskPort(store, runs, { runs.value }, { _, _, _ -> }, { 1 }, scope, { "It didn't start" }, { "It's broken" })
        val registry = DeskRegistry(store, port, DeskNotifier(store) { synchronized(notices) { notices += it } }, { null })

        /** When the page is not available, the front desk will send a message and return the sub-session number. */
        suspend fun dispatch(words: String): String =
            registry.executor("p", AnyWords).execute(DeskTools.DISPATCH, buildJsonObject { put("words", words) })["task_id"]!!.jsonPrimitive.content

        /** Run [run] and end with [end]. Press [ownResultNotice] on the task to decide whether to send or not, and return how many messages it sent (0 or 1). */
        fun taskNotices(run: FakeRun, end: TaskState, restored: Boolean = false): Int {
            val delivery = Delivery.Result("result:${run.key}", run.conversationId, "Okay", restored = restored)
            return if (ownResultNotice(delivery, run.key, end, registry::reportsEnding)) 1 else 0
        }

        fun deskNotices() = synchronized(notices) { notices.size }
    }

    private suspend fun eventually(what: String, check: () -> Boolean) {
        try {
            withTimeout(5_000) { while (!check()) delay(10) }
        } catch (e: Exception) {
            throw AssertionError("timed out waiting for $what", e)
        }
    }

    @Test fun aDeskFollowedRunNotifiesExactlyOnce() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("Check the weather")
        val run = FakeRun(child, "k1", TaskState.Running(1, "Open the weather"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }

        val end = TaskState.Succeeded("Clear")
        run.flow.value = end
        val own = rig.taskNotices(run, end)
        eventually("desk report") { rig.deskNotices() == 1 }
        assertEquals(0, own)
        assertEquals(1, rig.deskNotices() + own)
    }

    // After the session ended, the user typed one more thing: the front desk did not follow the run, the job was sent.
    @Test fun aRunTypedInTheChildNotifiesItself() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("Check the weather")
        val first = FakeRun(child, "k1", TaskState.Running(1, "Open the weather"))
        rig.runs.value = listOf(first)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        first.flow.value = TaskState.Succeeded("Clear")
        eventually("desk report") { rig.deskNotices() == 1 }
        rig.runs.value = emptyList()

        val second = FakeRun(child, "k2", TaskState.Running(1, "And then we'll find out"))
        rig.runs.value = listOf(second)
        val end = TaskState.Succeeded("Tomorrow's cloudy")
        second.flow.value = end
        delay(200)
        assertEquals(1, rig.taskNotices(second, end))
        assertEquals("desk stays quiet about a run it does not follow", 1, rig.deskNotices())
    }

    // The process is back to the ground, the outcome of the process is: the mission is being taken on its own and the front desk is not the same as the same.
    @Test fun aRecoveredResendNotifiesItself() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("Check the weather")
        val run = FakeRun(child, "k1", TaskState.Running(1, "Open the weather"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        assertEquals(1, rig.taskNotices(run, TaskState.Succeeded("Clear"), restored = true))
        assertTrue(ownResultNotice(Delivery.Result("result:k1", child, "Clear", restored = true), null, TaskState.Idle) { _, _ -> true })
    }

    // The front desk session was deleted (the reception has been removed) or the user cancelled it (the reception is not spoken) and the mission was sent.
    @Test fun noLiveDeskOrACancelMeansTheTaskNotifies() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("Check the weather")
        val run = FakeRun(child, "k1", TaskState.Running(1, "Open the weather"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        assertTrue(rig.registry.reportsEnding("k1", TaskState.Succeeded("Clear")))
        assertFalse(rig.registry.reportsEnding("k1", TaskState.Cancelled))
        assertFalse(rig.registry.reportsEnding("k1", TaskState.Running(2, "Still doing it")))
        rig.registry.forget("p")
        assertFalse(rig.registry.reportsEnding("k1", TaskState.Succeeded("Clear")))
    }

    // The one that stops at the front desk and asks the user, the page is not available: only the message with the reply box on the task itself; the front desk does not write a line (chat page with a problem card) and does not send another.
    @Test fun aDeskFollowedQuestionWritesNoLineAndNoSecondNotification() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("Tickets")
        val run = FakeRun(child, "k1", TaskState.Running(1, "Open the ticket"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        run.flow.value = TaskState.WaitingInput("What time's the car?")
        eventually("the desk sees the question") {
            rig.registry.desk("p").active.value.any { it.taskId == child && it.need?.prompt == "What time's the car?" }
        }
        assertTrue(rig.store.turns("p").none { it.status == DeskNotifier.STATUS })
        assertEquals(0, rig.deskNotices())
    }
}
