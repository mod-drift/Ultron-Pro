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

// Task service: concurrent quota, inquiry queue and channel receipt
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
 * When a task is completed, do you want to send a "Task Completed" notification yourself? Run [runKey] and end it with [end]. The front desk will follow it at the moment and tell you the ending.
 * ([deskReportsEnding]), the one in the front desk is the only sound; it will be sent after the process is gone ([Delivery.Result.restored]),
 * I can't find which time it was run, so I send it myself just like other situations.
 */
internal fun ownResultNotice(
    delivery: Delivery.Result,
    runKey: String?,
    end: TaskState,
    deskReportsEnding: (runKey: String, end: TaskState) -> Boolean,
): Boolean = delivery.restored || runKey == null || !deskReportsEnding(runKey, end)

/**
 * The upper limit of the total number of tasks: wide constant (see [TaskCapacity]), the number of tasks operating the phone at the same time is managed by [seatLimit].
 * Every time it is decided to start or queue, it is published to [TaskCenterState.parallelLimit] (it is the same number as soon as it is built), and the front desk predicts based on the same number.
 */
internal fun TaskService.limit(): ParallelLimit =
    ParallelLimit(TaskCapacity.max(lowRam), null).also { taskState._parallelLimit.value = it }

/**
 * Number of mobile seats. Called in the lock of the seat and registration desk: the settings in the read-only memory and the [TaskService.lowRam] written down when opening the service,
 * Do not block reading and writing, and do not take other locks.
 */
internal fun TaskService.seatLimit(): ParallelLimit =
    ParallelCapability.detect(Build.VERSION.SDK_INT, lowRam, ParallelCapability.DEFAULT_MAX)

/** The smallest slot in the registry that no one uses; only called within the registry's lock. */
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

/** The user explicitly selected "queuing": if there are still tasks in this conversation, they will be written into the persistent queue; if they happen to be empty, they will be started on the spot. */
internal fun TaskService.queueFollowUp(threadId: String, text: String, messageId: String, source: QueuedSource) {
    val item = QueuedFollowUp(messageId, threadId, text, System.currentTimeMillis(), source)
    if (center.deferOrStart(threadId, text, messageId, source)) {
        // This dialog is just empty: do not join the queue first, go directly to startNew; if another task comes in the meantime, tryStart will put its atom back into the queue.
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

/** Start a queued item; first confirm that it has been written to the disk. If it cannot be started, put it back in the queue. Don't stop in the claim state. */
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
 * When the plan built in the channel is completed, it will bring with it the channel in which it was built; that channel still recognizes the owner and has dialogue before sending it back.
 * Otherwise (unbind, change the owner), return to today's practice: the result will remain on the local machine.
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
 * Each newly registered task is only confirmed once and does not forward the running phase. Immediately enter the reliable delivery ledger and occupy the sending sequence,
 * Network sending occurs in the background; repeated messages will not create a task and therefore will not be confirmed again.
 */
internal fun TaskService.acceptChannel(run: TaskRun) {
    val peer = run.channelPeer ?: return
    // The task scheduled to be sent back to the channel at the scheduled time is not the message just sent by the owner, and "received" will not be returned.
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
 * Add a "stopped" line to the canceled channel task in the queue: a "thinking" placeholder was sent during registration, the placeholder is recorded as a task, and is only deleted when the results and questions are delivered.
 * Those who are canceled in the queue will not go to the end of the queue, and will be kept until they are filled. Just like the registration confirmation, try your best to send it. If you can't send it, forget about it. If the channel has been deleted, you will not be blocked from canceling it.
 */
internal fun TaskService.tellChannelCancelledWhileQueued(run: TaskRun) {
    val peer = run.channelPeer ?: return
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        runCatching { outbox.deliver(channelFor(peer), peer, queuedCancelDelivery(peer, run.key, run.conversationId)) }
            .onFailure { UltronProLog.w(TAG, "queued cancel notice failed", it) }
    }
}
