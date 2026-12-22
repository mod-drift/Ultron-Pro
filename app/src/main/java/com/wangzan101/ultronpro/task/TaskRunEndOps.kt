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

//Task service: finishing the run, remaining pages and conversation records
/**
 * Write an explanation after the end and record it as the answer for this round (the ending is still cancelled). Use process-level scope to write in the background: without blocking the ending, next thing, and click stop again, the service exit is also completed.
 * The blog is a blog that has been written and written off, and is not written.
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

/** The failure notification is still only short-term; the dialogue adds the confirmed progress, and the next "continue" will not be considered as a failure. */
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

/** After the task is completed: exit the front desk when it is over; if there are other tasks, hand them over to the front desk and release the queued tasks. */
internal fun TaskService.onRunEnded(run: TaskRun, store: ConversationStore) {
    val wasShown = taskState.shownRun === run
    val started = center.onEnded(run)
    // The screen locks that the replacement has left out when the end ends; the undisturbed (the row is cancelled, the same conversation is running) release
    run.wakeHandoff?.let { lease ->
        run.wakeHandoff = null
        started.firstOrNull()?.let { it.wakeHandoff = lease } ?: lease.release()
    }
    publishRuns()
    if (wasShown) started.firstOrNull { it.conversationId == run.conversationId }?.show()
    // The dialogue is empty and the next task that will be left to it, without any other dialogue
    val ready = center.takeReady(run.conversationId)
    if (center.runs().isEmpty()) {
        if (ready.isNotEmpty()) {
            ready.forEach(::startFollowUp)
            return
        }
        // And a page was left in the backstage: the front desk was replaced with it, the service was not backlined (the process was supported by it); the [onKeptPage] was withdrawn when it was shut down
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
        // Get the number first and then release it: the new task that arrives after releasing it will bring an updated number, and the stopSelf here will not stop it.
        val id = lastStartId
        taskState._busy.value = false
        stopSelf(id)
        return
    }
    // Change to "preparation": release may be on the front desk, but the notice does not say line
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
 * The remaining page has changed: if it is still there, send (or change) its permanent notification - when there is no task running, it will be the foreground notification; if it is turned off, remove the notification.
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

/** The page on the backstage is a permanent announcement: site, how long (calculated) will be left before the automatic level, but the button "Close the web" opens the dialogue. */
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
        // The moment the time is counted to the automatic level
        .setWhen(page.closesAt).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        .setContentIntent(openApp(page.conversationId))
        .addAction(Notification.Action.Builder(null, tr(R.string.kept_close), close).build())
        .addAction(Notification.Action.Builder(null, tr(R.string.kept_open_chat), openApp(page.conversationId)).build())
        .build()
}

/**
 * The above for the model.,Is that page still open?:Remember "Keep it" and it's gone.(UltronPro I quit halfway through.)It's...,Set to be closed.
 */
internal fun TaskService.withKeptState(t: Turn): Turn =
    if (t.keptPage != null && t.keptPageClosed == null && keeper.page.value?.runId != t.runId) t.copy(keptPageClosed = KeptPageClose.AppExit.wire) else t

/** A round will be recorded at the end of the task, which can be used for reference in subsequent messages. Failure to write to disk does not affect the task results. */
internal fun TaskService.recordTurn(store: ConversationStore, run: TaskRun, end: TaskState, runId: String?, files: List<SharedFile> = emptyList(),
    audios: List<com.wangzan101.ultronpro.core.agent.GeneratedAudio> = emptyList(),
    photos: List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto> = emptyList(),
    videos: List<com.wangzan101.ultronpro.core.agent.GeneratedVideo> = emptyList(),
    steers: List<String> = emptyList(), groups: List<String> = emptyList(), interrupted: List<String> = emptyList(),
    finished: List<String> = emptyList()) {
    val goal = run.shownGoal
    val turn = when (end) {
        // Unreconcilable (no recognizable value in chats, answers) is marked as succeeded; only those who have been checked but have not been verified are recorded unverified
        is TaskState.Succeeded -> if (end.doubtful) Turn(goal, end.answer, "unverified", end.note, unconfirmed = end.unconfirmed, verified = false)
            else Turn(goal, end.answer, "succeeded", verified = end.verified.takeIf { end.reviewed })
        is TaskState.Failed -> Turn(goal, end.reason, "failed")
        TaskState.Cancelled -> Turn(goal, Conversation.CANCELLED_OUTCOME, "cancelled", outcomeSystemType = "task_cancelled")
        else -> return
    }.copy(runId = runId, remoteTaskId = run.mcpExternalId, steers = steers, groups = groups, interruptedReplies = interrupted, finishedReplies = finished,
        audios = audios, photos = photos, videos = videos, miniapps = run.miniapps.value)
        // This round left a page: the site was recorded (which had been closed with the reasons) and the dialogue page was shown below that round
        .let { t -> keeper.recordFor(runId)?.let { (host, closed) -> t.copy(keptPage = host, keptPageClosed = closed) } ?: t }
    // Bring the dialogue that was created: if it is deleted before its conclusion, the cycle will not be returned (it will not be written back)
    runCatching { store.append(run.conversationId, turn, files, runEpoch = run.conversationEpoch) }
        .onFailure { UltronProLog.w(TAG, "could not save conversation turn", it) }
}
