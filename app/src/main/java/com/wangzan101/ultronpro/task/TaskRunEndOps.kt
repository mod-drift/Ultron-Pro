package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.Service.STOP_FOREGROUND_REMOVE

import com.wangzan101.ultronpro.i18n.tr
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.memory.MemoryRuntime
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.Conversation
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update
import com.wangzan101.ultronpro.core.cap.web.KeptPageClose
import com.wangzan101.ultronpro.task.TaskService.Companion.openApp
import com.wangzan101.ultronpro.task.TaskService.Companion.ACTION_CLOSE_KEPT_PAGE
import com.wangzan101.ultronpro.task.TaskService.Companion.CHANNEL_PROGRESS
import com.wangzan101.ultronpro.task.TaskService.Companion.ID_PROGRESS
import com.wangzan101.ultronpro.task.TaskService.Companion.ID_KEPT
import com.wangzan101.ultronpro.task.TaskService.Companion.REQUEST_CLOSE_KEPT
import com.wangzan101.ultronpro.task.TaskService.Companion.TAG
import com.wangzan101.ultronpro.task.TaskService.Companion.cancel
import com.wangzan101.ultronpro.task.TaskService.Companion.answer

// Task service: finishing the run, retained pages and conversation records
/**
 * After finishing, write an explanation and record it as the answer for this round (the ending is still cancelled). Use process-level scope to write in the background: without blocking the ending, next thing, and click stop again, the service exit is also completed.
 * If it is written well or cannot be written, it will be removed from "Organizing".
 */
internal fun TaskService.summarizeStop(run: TaskRun, runId: String, draft: String?, store: ConversationStore) {
    MemoryRuntime.of(this).scope.launch(store.meter(run.conversationId)) {
        try {
            val text = runCatching { run.stopSummary(draft) }.onFailure { UltronProLog.w(TAG, "stop summary failed", it) }.getOrNull()
            if (text != null) withContext(Dispatchers.IO) {
                runCatching { store.updateTurn(run.conversationId, runId) { it.copy(outcome = text, outcomeSystemType = null) } }
                    .onFailure { UltronProLog.w(TAG, "could not save stop summary", it) }
            }
        } finally {
            taskState._summarizing.update { it - runId }
            taskState._closing.update { it - run.conversationId }
        }
    }
}

/** The failure notification still only gives a short reason; the confirmed progress is added in the dialogue, and the next "continue" will not treat it as if it has not been done. */
internal fun TaskService.summarizeFailure(run: TaskRun, runId: String, reason: String, store: ConversationStore) {
    MemoryRuntime.of(this).scope.launch {
        try {
            val text = runCatching { run.checkpointSummary() }
                .onFailure { if (it is CancellationException) throw it; UltronProLog.w(TAG, "failure summary failed", it) }.getOrNull()
            if (text != null) withContext(Dispatchers.IO) {
                runCatching { store.updateTurn(run.conversationId, runId) { it.copy(outcome = reason + "\n" + text) } }
                    .onFailure { UltronProLog.w(TAG, "could not save failure summary", it) }
            }
        } finally {
            taskState._closing.update { it - run.conversationId }
        }
    }
}

/** After the tasks are completed: exit the front desk when they are all over; if there are other tasks, hand them over to the front desk and release the queued tasks. */
internal fun TaskService.onRunEnded(run: TaskRun, store: ConversationStore) {
    val wasShown = taskState.shownRun === run
    val started = center.onEnded(run)
    // At the end, the screen lock held by the replacement is given to the one who released it first; if it is not released (the queued one is cancelled, there are tasks running in the same conversation), it is released.
    run.wakeHandoff?.let { lease ->
        run.wakeHandoff = null
        started.firstOrNull()?.let { it.wakeHandoff = lease } ?: lease.release()
    }
    publishRuns()
    if (wasShown) started.firstOrNull { it.conversationId == run.conversationId }?.show()
    // When the dialogue is free, it starts the next task left for it, without waiting for other dialogue tasks.
    val ready = center.takeReady(run.conversationId)
    if (center.runs().isEmpty()) {
        if (ready.isNotEmpty()) {
            ready.forEach(::startFollowUp)
            return
        }
        // There is still one page running in the background: the foreground notification is replaced by it, and the service does not return (the process is supported by it); when it is closed, it exits by [onKeptPage]
        val kept = keeper.page.value
        if (kept != null) {
            synchronized(notifyLock) {
                startForeground(ID_KEPT, keptNotification(kept))
                getSystemService(NotificationManager::class.java).cancel(id(ID_PROGRESS, run))
            }
            foreground = null
            taskState._busy.value = false
            return
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Get the number first and then release it: the new task that arrives after you release it will bring an updated number, and the stopSelf here will not stop it.
        val id = lastStartId
        taskState._busy.value = false
        stopSelf(id)
        return
    }
    // First change it to "Preparing": the released task may happen to be taken over by the front desk, and the notification cannot still say queuing.
    started.forEach { it.dequeue() }
    if (foreground === run) center.running().firstOrNull()?.let { next ->
        foreground = next
        startInForeground(next, progressNotification(next, next.state.value))
    }
    synchronized(notifyLock) { getSystemService(NotificationManager::class.java).cancel(id(ID_PROGRESS, run)) }
    started.forEach {
        launch(it, store)
        refreshNotifications(it)
    }
    center.queued().forEachIndexed { i, q -> q.queue(i + 1) }
    center.running().forEach(::refreshNotifications)
    ready.forEach(::startFollowUp)
}

/**
 * The remaining page has changed: if it is still there, send (or change) its permanent notification - when no tasks are running, it will be the foreground notification; if it is turned off, remove the notification.
 * If there is no task at this time, exit the front desk and stop the service.
 */
internal fun TaskService.onKeptPage(page: com.wangzan101.ultronpro.cap.web.KeptPage?) {
    val nm = getSystemService(NotificationManager::class.java)
    synchronized(notifyLock) {
        val idle = center.runs().isEmpty()
        if (page != null) {
            if (idle && foreground == null) startForeground(ID_KEPT, keptNotification(page)) else nm.notify(ID_KEPT, keptNotification(page))
            return
        }
        nm.cancel(ID_KEPT)
        if (!idle || taskState._busy.value) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }
}

/** Permanent notifications for the page left in the background: site, how long is left until automatic closing (countdown), buttons "Close web page" and "Open conversation". */
internal fun TaskService.keptNotification(page: com.wangzan101.ultronpro.cap.web.KeptPage): Notification {
    val close = PendingIntent.getService(
        this, REQUEST_CLOSE_KEPT, Intent(this, TaskService::class.java).setAction(ACTION_CLOSE_KEPT_PAGE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Builder(this, CHANNEL_PROGRESS)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(tr(R.string.kept_notif_title))
        .setContentText(page.host)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        // The time will count down to the moment when it automatically turns off (the notification text will not expire)
        .setWhen(page.closesAt).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        .setContentIntent(openApp(page.conversationId))
        .addAction(Notification.Action.Builder(null, tr(R.string.kept_close), close).build())
        .addAction(Notification.Action.Builder(null, tr(R.string.kept_open_chat), openApp(page.conversationId)).build())
        .build()
}

/**
 * In the above text for the model, is the page of the round of leaving the page still open at the moment: if it is marked as "keep" but is no longer there (ULTRON-PRO has exited midway), it will be counted as closed.
 */
internal fun TaskService.withKeptState(t: Turn): Turn =
    if (t.keptPage != null && t.keptPageClosed == null && keeper.page.value?.runId != t.runId) t.copy(keptPageClosed = KeptPageClose.AppExit.wire) else t

/** A round will be recorded at the end of the mission, and you can bring it with you for reference in subsequent messages. Failure to write to disk does not affect the task results. */
internal fun TaskService.recordTurn(store: ConversationStore, run: TaskRun, end: TaskState, runId: String?, files: List<SharedFile> = emptyList(),
    audios: List<com.wangzan101.ultronpro.core.agent.GeneratedAudio> = emptyList(),
    photos: List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto> = emptyList(),
    videos: List<com.wangzan101.ultronpro.core.agent.GeneratedVideo> = emptyList(),
    steers: List<String> = emptyList(), groups: List<String> = emptyList(), interrupted: List<String> = emptyList(),
    finished: List<String> = emptyList()) {
    val goal = run.shownGoal
    val turn = when (end) {
        // Those that have not been verified (there are no verifiable values in chats and answers) will be recorded as succeeded as those that have been verified; those that have been verified but failed to be verified will be recorded as unverified
        is TaskState.Succeeded -> if (end.doubtful) Turn(goal, end.answer, "unverified", end.note, unconfirmed = end.unconfirmed, verified = false)
            else Turn(goal, end.answer, "succeeded", verified = end.verified.takeIf { end.reviewed })
        is TaskState.Failed -> Turn(goal, end.reason, "failed")
        TaskState.Cancelled -> Turn(goal, Conversation.CANCELLED_OUTCOME, "cancelled", outcomeSystemType = "task_cancelled")
        else -> return
    }.copy(runId = runId, remoteTaskId = run.mcpExternalId, steers = steers, groups = groups, interruptedReplies = interrupted, finishedReplies = finished,
        audios = audios, photos = photos, videos = videos, miniapps = run.miniapps.value)
        // This round left a page: write down the sites (already closed along with the reasons), and the dialogue page will be displayed accordingly in that round.
        .let { t -> keeper.recordFor(runId)?.let { (host, closed) -> t.copy(keptPage = host, keptPageClosed = closed) } ?: t }
    // Bring the conversation generation when it was created: If the conversation is deleted before the end, it cannot be written back this round (deleted conversations will not be written back)
    runCatching { store.append(run.conversationId, turn, files, runEpoch = run.conversationEpoch) }
        .onFailure { UltronProLog.w(TAG, "could not save conversation turn", it) }
}
