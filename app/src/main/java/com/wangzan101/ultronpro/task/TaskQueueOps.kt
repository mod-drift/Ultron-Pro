package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.i18n.tr
import android.os.Build
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.Conversation
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Channel
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.RunDeliveryIds
import com.wangzan101.ultronpro.core.run.SendOutcome
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.task.TaskService.Companion.TAG
import com.wangzan101.ultronpro.task.TaskService.Companion.nextResultId
import com.wangzan101.ultronpro.task.TaskService.Companion.notifyDelivery
import com.wangzan101.ultronpro.task.TaskService.Companion.start

//Task service: concurrent quota, inquiry queue and channel receipt
internal fun TaskService.localDeliveryChannel() = LocalChannel { _, delivery ->
    if (delivery is Delivery.Ask) {
        center.byConversation(delivery.threadId)?.let(::refreshNotifications)
        SendOutcome.Delivered
    } else {
        val run = center.byConversation(delivery.threadId)
        val resultId = nextResultId()
        val own = delivery !is Delivery.Result ||
            ownResultNotice(delivery, run?.key, run?.state?.value ?: TaskState.Idle, (application as UltronProApp).deskReportsEnding)
        notifyDelivery(this, delivery, resultId, ownResult = own)
    }
}

/**
 * When the mission is finished, you will not send a "mission complete" notification: Run [runKey] by [end], have a desk following it and will say the end
 * ([deskReportsEnding]) is not sent, the one in the front desk is the only sound; it will be sent after the process is gone ([Delivery.Result.restored]),
 * No one can find the one that ran, and it's going to be the same as the rest.
 */
internal fun ownResultNotice(
    delivery: Delivery.Result,
    runKey: String?,
    end: TaskState,
    deskReportsEnding: (runKey: String, end: TaskState) -> Boolean,
): Boolean = delivery.restored || runKey == null || !deskReportsEnding(runKey, end)

/**
 * The upper limit of the total number of tasks: a wide constant (see [TaskCapacity]), the number of tasks operating the phone at the same time is managed by [seatLimit].
 * Every time it is decided whether to start or queue, it is published to [TaskCenterState.parallelLimit] (it is the same number as soon as it is built), and the front desk predicts based on the same number.
 */
internal fun TaskService.limit(): ParallelLimit =
    ParallelLimit(TaskCapacity.max(lowRam), null).also { taskState._parallelLimit.value = it }

/**
 *Number of mobile seats. Called in the lock of the seat and registration area: the settings in the read-only memory and [TaskService.lowRam] recorded when opening the service,
 * No blocking reading or writing, no other locks.
 */
internal fun TaskService.seatLimit(): ParallelLimit =
    ParallelCapability.detect(Build.VERSION.SDK_INT, lowRam, ParallelCapability.DEFAULT_MAX)

/** The smallest slots in the registry are not used; they are only called within the registry lock. */
internal fun TaskService.freeSlot(): Int {
    val used = center.runs().map { it.slot }.toSet()
    return generateSequence(0) { it + 1 }.first { it !in used }
}

/** This conversation will start on the spot if it is empty; if there are any tasks, they will stay in the persistent queue and be handed over when it ends ([onRunEnded]). Check and stay in the same lock. */
internal fun TaskService.deferMessage(threadId: String, text: String, messageId: String) {
    val item = QueuedFollowUp(messageId, threadId, text, System.currentTimeMillis(), QueuedSource.Fallback)
    if (center.deferOrStart(threadId, text, messageId, QueuedSource.Fallback)) startFollowUp(item)
    else keepForeground()
}

/** Users clearly chose "queuing": this conversation and the mission were put in a permanent queue; it started right away when it was empty. */
internal fun TaskService.queueFollowUp(threadId: String, text: String, messageId: String, source: QueuedSource) {
    val item = QueuedFollowUp(messageId, threadId, text, System.currentTimeMillis(), source)
    if (center.deferOrStart(threadId, text, messageId, source)) {
        // This conversation is empty: no first in line, straight ahead, startNew; if this middle mission comes up, tryStart will put its atom back in line
        startFollowUp(item)
    } else {
        keepForeground()
    }
}

/** Get the next item in this conversation; only get one item, registered or put back by startNew. */
internal fun TaskService.drainReady(conversationId: String?) {
    if (teachingBlocks()) return
    center.takeReady(conversationId).forEach(::startFollowUp)
}

/** Start a queued item; first confirm that it has been written to the disk. If it cannot be started, put it back in the queue. Do not stop in the claim state. */
internal fun TaskService.startFollowUp(item: QueuedFollowUp) {
    if (!center.persistFollowUp(item)) return
    runCatching {
        startNew(item.text, item.conversationId, provenance = item.provenance, followUp = item,
            channelPeer = item.channelPeer, channelMessageId = item.channelMessageId)
    }.onFailure { center.followUps.add(item) }
}

internal fun TaskService.channelFor(peer: ChannelPeer): Channel = when (peer.channelId) {
    LocalChannel.ID -> localChannel
    else -> checkNotNull((application as com.wangzan101.ultronpro.UltronProApp).channels.channelFor(peer.channelId)) {
        "unknown channel ${peer.channelId}"
    }
}

/**
 * When the plan built in the channel is completed, it will bring the channel in which it was built; that channel still recognizes the owner and has dialogue before sending it back.
 * Otherwise (distie, change owner) back to today's practice: the result is to stay on the plane.
 */
internal fun TaskService.triggerChannelPeer(intent: android.content.Intent): ChannelPeer? {
    val id = intent.getStringExtra(TaskService.EXTRA_CHANNEL_ID) ?: return null
    val peer = ChannelPeer(id, intent.getStringExtra(TaskService.EXTRA_PEER_ID).orEmpty(),
        intent.getStringExtra(TaskService.EXTRA_TRIGGER_CHANNEL_THREAD).orEmpty(), intent.getStringExtra(TaskService.EXTRA_PEER_GROUP))
    val channel = (application as com.wangzan101.ultronpro.UltronProApp).channels.channelFor(id) ?: return null
    return peer.takeIf { runCatching { channel.isAlive(it) }.getOrDefault(false) }
}

internal fun TaskService.acknowledgeChannel(peer: ChannelPeer?, messageId: String?) {
    if (peer != null && messageId != null) channelFor(peer).acknowledge(messageId)
}

/**
 * Each newly registered task is only confirmed once and the running phase is not forwarded. Immediately enter the reliable delivery ledger and occupy the sending sequence,
 * Network sending is performed in the background; repeated messages will not create a task, so they will not be confirmed again.
 */
internal fun TaskService.acceptChannel(run: TaskRun) {
    val peer = run.channelPeer ?: return
    // The time-bound call-backing mission is not just from the owner
    if (run.provenance.origin == com.wangzan101.ultronpro.core.run.RunOrigin.Trigger) return
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        outbox.deliver(channelFor(peer), peer,
            Delivery.Notice(RunDeliveryIds.accepted(run.key), peer.threadId, tr(R.string.channel_task_accepted)))
    }
}

/** The task in the queue is canceled (has been removed from the queue): it has not started running, and is directly recorded as canceled; the next task behind it will be picked up. */
internal fun TaskService.cancelQueued(run: TaskRun) {
    run.handoffUnconsumed(cancelled = true)
    run.mcpExternalId?.let { (application as com.wangzan101.ultronpro.UltronProApp).remoteTasks.ended(it, TaskState.Cancelled, run.steers.value, run.runId.value, run.sharedFiles.value) }
    run.triggerWindowKey?.let { key ->
        TriggerRuntime.actionFailed(this, key, Conversation.CANCELLED_OUTCOME)
    }
    run.end(TaskState.Cancelled)
    recordTurn(ConversationStore.shared(this), run, TaskState.Cancelled, null, audios = run.audios.value, videos = run.videos.value)
    run.mcpExternalId = null
    publishRuns()
    tellChannelCancelledWhileQueued(run)
    center.queued().forEachIndexed { i, q -> q.queue(i + 1) }
    drainReady(run.conversationId)
}

/**
 * The list of cancelled channels is supplemented by a "stopped": "thinking" is given to the registration, and is given a place by the mission, only to delete it when the results and questions are delivered
 * The paragraph where the queue is cancelled does not end, and remains. As much as the registration confirmation does, it is not; the channels are deleted and the cancellation is not blocked.
 */
internal fun TaskService.tellChannelCancelledWhileQueued(run: TaskRun) {
    val peer = run.channelPeer ?: return
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        runCatching { outbox.deliver(channelFor(peer), peer, queuedCancelDelivery(peer, run.key, run.conversationId)) }
            .onFailure { UltronProLog.w(TAG, "queued cancel notice failed", it) }
    }
}
