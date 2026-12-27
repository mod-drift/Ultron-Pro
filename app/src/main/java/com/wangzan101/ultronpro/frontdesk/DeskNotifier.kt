package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.GeneratedAudio
import com.wangzan101.ultronpro.core.agent.GeneratedPhoto
import com.wangzan101.ultronpro.core.agent.GeneratedVideo
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.ActionKind
import com.wangzan101.ultronpro.core.frontdesk.DeskEvent
import com.wangzan101.ultronpro.core.frontdesk.DeskReport
import com.wangzan101.ultronpro.core.frontdesk.DeskSink
import com.wangzan101.ultronpro.core.frontdesk.ReportPolicy
import com.wangzan101.ultronpro.core.miniapp.MiniAppMark
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.trPlural
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.ui.MarkdownModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** The most recent round of backend tasks is reserved for reporting that line, see [DeskNotifier.taskOutput]. */
data class TaskOutput(
    val files: List<SharedFile> = emptyList(),
    val miniapps: List<MiniAppMark> = emptyList(),
    val photos: List<GeneratedPhoto> = emptyList(),
    val videos: List<GeneratedVideo> = emptyList(),
    val audios: List<GeneratedAudio> = emptyList(),
)

/** A front-end notification to send: click [conversationId]; [needsYou] When set to true, it runs the "Need You to Handle" channel. */
data class DeskNotice(val conversationId: String, val title: String, val text: String, val needsYou: Boolean)

/**
 * When there is no entry point online, the front desk has a catch: the closing report is written back to the session as a single line of front desk reply (`status = desk_report`); Which are the following notifications
 * [ReportPolicy.notifies] Fixed (for those who have finished or whose prerequisites are not met, issue them; Start, queue, and progress not posted; Answering, confirming, and taking over is handled by the task itself
 * Notification reminders with buttons, no more posts here).
 * Which lines to write: only the closing ones—if completed, write the full result provided by the backend; if not, write the sentence "This one: didn't succeed...". Start, queue, progress, and tasks you need to handle and not write
 * (The progress bar and question card on the chat page show the real-time status of tasks, not the rows in the conversation). Write down the line with the most recent exported file of that task, saved and written small applications, generated images, and audio and video ([[taskOutput]),
 * When you open a conversation, file cards, mini app cards, photos, and audio and video appear below, just like when the page is open. The front desk is following the run. At the end of the run, the task no longer sends "Task complete" by itself.
 * ([DeskRegistry.reportsEnding]), so there is only this one to complete a task.
 * Only when this session has no entry point does it come here (the user isn't watching it), so it sends regardless of whether ULTRON-PRO is in the foreground or not.
 */
class DeskNotifier(
    private val conversations: ConversationStore,
    private val notify: (DeskNotice) -> Unit,
) : DeskSink {
    override suspend fun record(conversationId: String, report: DeskReport) {
        val event = report.event
        if (event is DeskEvent.Queued) return
        val line = line(event)
        val outcome = rowText(report)
        if (outcome != null) withContext(Dispatchers.IO) {
            val output = taskOutput(conversations, event.taskId)
            conversations.append(conversationId, Turn(userText = "", outcome = outcome, status = STATUS,
                runId = DeskTurn.RUN_PREFIX + UUID.randomUUID(), deskTasks = listOf(event.taskId), miniapps = output.miniapps,
                photos = output.photos, videos = output.videos, audios = output.audios), output.files)
        }
        // Which notifications are sent are determined by ReportPolicy
        if (!ReportPolicy.notifies(event)) return
        val needsYou = event is DeskEvent.NeedsAnswer || event is DeskEvent.NeedsAction
        // Notification not rendering Markdown: Remove the mark from the body; The line that rewrites the conversation retains the original text, and the chat page renders as usual
        val text = MarkdownModel.toPlainText(line).ifBlank { line }
        notify(DeskNotice(conversationId, report.title, text, needsYou))
    }

    companion object {
        /** The front desk backs up to the status of the line in the conversation. */
        const val STATUS = DeskTurn.REPORT_STATUS
        private const val TAG = "UltronProDesk"

        /**
         * The closing report returns to the line of the session: 'Completed' is the complete original result (if the result is empty, return 'This matter: done'), and the pause is the original explanation, not 'This matter:...' and then continue with the completed progress;
         * Start, queue, progress, and tasks you need to handle without writing lines, set to null.
         */
        fun rowText(report: DeskReport): String? = when (val event = report.event) {
            is DeskEvent.Succeeded -> event.answer.trim().ifBlank { tr(R.string.desk_report_line, report.title, line(event)) }
            // Pause: If there is an explanation, write the original explanation (what was done before stopping)
            is DeskEvent.Cancelled -> event.note ?: tr(R.string.desk_report_line, report.title, line(event))
            // Not completed: After that sentence, the progress confirmed before failure is added
            is DeskEvent.Failed -> listOfNotNull(tr(R.string.desk_report_line, report.title, line(event)), event.progress).joinToString("\n")
            else -> null
        }

        /**
         * Background task [taskId] (its subsession) The most recent leftover report on the line drawn after the report: exported file (file card),
         * Saved mini-applications and several batches written into mini-apps (mini-app cards, the "Recorded..." line), and generated images and audio and video (photo slots, audio-video cards).
         * The report is recorded in that round, and even if the task is resumed after the task, it won't become a new round. Empty when not available or unreadable. If you need to read the disk, don't set it on the main thread.
         */
        fun taskOutput(conversations: ConversationStore, taskId: String): TaskOutput =
            runCatching { conversations.records(taskId).lastOrNull() }.getOrNull()
                ?.let { (turn, files) -> TaskOutput(files, turn.miniapps, turn.photos, turn.videos, turn.audios) } ?: TaskOutput()

        /** A single sentence for a task change (without the task name), according to interface language. */
        fun line(event: DeskEvent): String = when (event) {
            is DeskEvent.Started -> tr(R.string.desk_report_started)
            is DeskEvent.Queued -> trPlural(R.plurals.queue_ahead, event.position)
            is DeskEvent.Progress -> event.line
            is DeskEvent.NeedsAnswer -> tr(R.string.desk_report_needs_answer, event.prompt)
            is DeskEvent.NeedsAction -> tr(when (event.kind) {
                ActionKind.Confirm -> R.string.desk_report_needs_confirm
                ActionKind.Takeover -> R.string.desk_report_needs_takeover
                ActionKind.Prerequisite -> R.string.desk_report_needs_prerequisite
            })
            is DeskEvent.Succeeded -> tr(R.string.desk_report_succeeded, event.answer)
            is DeskEvent.Failed -> tr(R.string.desk_report_failed, event.reason)
            is DeskEvent.Cancelled -> tr(R.string.desk_report_cancelled)
        }

        /** Send it through the task notification channel: if you want to handle it, go to 'Need your handling'; for others, go to the results channel; Open that conversation. */
        fun post(context: Context, notice: DeskNotice) {
            try {
                TaskService.ensureChannels(context)
                val channel = if (notice.needsYou) TaskService.CHANNEL_ATTENTION else TaskService.CHANNEL_RESULT
                context.getSystemService(NotificationManager::class.java).notify(TaskService.nextResultId(),
                    Notification.Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(notice.title)
                        .setContentText(notice.text)
                        .setStyle(Notification.BigTextStyle().bigText(notice.text))
                        .setContentIntent(TaskService.openApp(context, notice.conversationId))
                        .setAutoCancel(true)
                        .build())
            } catch (e: Exception) {
                // If notifications cannot be sent (such as lack of notification permissions), the report has been written back to the session, and you can still view it when opening the session.
                UltronProLog.w(TAG, "could not post desk notice", e)
            }
        }
    }
}
