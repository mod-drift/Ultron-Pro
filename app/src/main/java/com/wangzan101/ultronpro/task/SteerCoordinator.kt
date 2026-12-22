package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.InputReceipt
import com.wangzan101.ultronpro.core.run.RunInbox
import java.util.UUID

/**
 * The sending and receiving, destination and withdrawal of words interrupted during a task. The entire interrupt logic in the original TaskRun has been moved here.
 * The TaskRun transient field ([loop]/[stopPressed]/[mcpExternalId]) that needs to be read is injected through lambda and the current value is read.
 */
internal class SteerCoordinator(
    private val service: TaskService,
    private val conversationId: String,
    private val state: TaskRunState,
    private val inbox: RunInbox,
    private val loop: () -> AgentLoop?,
    private val stopPressed: () -> Boolean,
    private val mcpExternalId: () -> String?,
) {
    /** The reply after the interruption is removed will be attached to it when the first sentence in this batch of interruptions is given to the model. */
    private val steerJoin = SteerJoin()

    /**
     * New original words of the same conversation while the task is in progress will be handed over to the next model step; the preparation phase will also be queued in Inbox first.
     * [messageId] is the number given to this sentence by the interface, and the interface marks its destination accordingly (see [SteerNote]).
     */
    fun steer(text: String, messageId: String = UUID.randomUUID().toString()) {
        synchronized(service.taskState.shownLock) {
            state._steers.value = state._steers.value + SteerNote(messageId, text, SteerState.Pending)
            // When the inbox is in, tell the user that the request for the model is withdrawn and the next step is to think with that
            if (inbox.steer(messageId, text) == InputReceipt.Accepted) markSteers(setOf(messageId), SteerState.Received, from = SteerState.Pending)
            else {
                if (stopPressed()) markSteers(setOf(messageId), SteerState.Cancelled)
                else {
                    markSteers(setOf(messageId), SteerState.Next)
                    service.deferMessage(conversationId, text, messageId)
                }
            }
        }
    }

    /** Remote append only belongs to the current task; it is mutually exclusive with status publishing, and the inbox will then atomically check whether it has ended/cancelled. */
    fun steerRemote(text: String): String? = synchronized(state.publishLock) delivery@{
        if (state.ended || stopPressed() || mcpExternalId() == null || state._state.value !is TaskState.Running) return@delivery null
        if (loop()?.state?.value?.let { it !is TaskState.Running } == true) return@delivery null
        val id = UUID.randomUUID().toString()
        synchronized(service.taskState.shownLock) {
            // Remember the message first, then wake up the model; consumption events may occur immediately, and Joined cannot be changed back to Received.
            state._steers.value = state._steers.value + SteerNote(id, text, SteerState.Received, remote = true)
            if (inbox.steerCurrent(id, text) != InputReceipt.Accepted) {
                state._steers.value = state._steers.value.filterNot { it.id == id }
                return@delivery null
            }
            id
        }
    }

    /** Withdraw the sentence inserted on the mobile phone and the model has not been taken away; the sentence that has been taken away, ended or added by the computer (inbox rejection) returns false, and the destination remains unchanged. */
    fun withdrawSteer(messageId: String): Boolean = synchronized(service.taskState.shownLock) {
        if (!inbox.withdrawSteer(messageId)) return@synchronized false
        markSteers(setOf(messageId), SteerState.Withdrawn)
        true
    }

    /** Mobile phone calls can be transferred to the next task; remote calls can only be used for the current task, and any unconsumed items will be invalidated without changing the source and permissions. */
    fun handoffUnconsumed(cancelled: Boolean = stopPressed()) {
        val left = inbox.handoffUnconsumed()
        val (discard, next) = left.partition { cancelled || it.currentTaskOnly }
        markSteers(discard.map { it.messageId }.toSet(), SteerState.Cancelled)
        markSteers(next.map { it.messageId }.toSet(), SteerState.Next)
        next.forEach { service.deferMessage(conversationId, it.text, it.messageId) }
    }

    fun joinedSteers(): List<String> = joined().map { it.text }

    /** One-to-one correspondence with [joinedSteers]: the reply that is interrupted by each interruption is an empty string. */
    fun joinedInterrupted(): List<String> = joined().map { it.interrupted.orEmpty() }

    /** One-to-one correspondence with [joinedSteers]: each interjection is given to the reply that has been finished before the model, and the rest is an empty string. */
    fun joinedFinished(): List<String> = joined().map { it.finished.orEmpty() }

    private fun joined() = state._steers.value.filter { it.state == SteerState.Joined }

    private fun joinSteer(id: String) {
        synchronized(service.taskState.shownLock) { state._steers.value = steerJoin.joined(state._steers.value, id) }
    }

    /** Change the sentences [ids] to [to]; when giving [from], only change the ones that are still in that state (accepting and handing over the model may be reversed, and will not be changed back). */
    private fun markSteers(ids: Set<String>, to: SteerState, from: SteerState? = null) {
        if (ids.isEmpty()) return
        synchronized(service.taskState.shownLock) {
            state._steers.value = state._steers.value.map { if (it.id in ids && (from == null || it.state == from)) it.copy(state = to) else it }
        }
    }

    // Provides liveEvents delegate for TaskRun (interjection related events)
    fun onInterrupted(detail: String) { steerJoin.interrupted(detail) }
    fun onFinished(detail: String) { steerJoin.finished(detail) }
    fun onSteerReceived(detail: String) { joinSteer(detail) }
}
