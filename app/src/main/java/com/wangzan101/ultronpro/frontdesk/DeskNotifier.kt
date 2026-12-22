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

/** The line left to report in the latest round of the background task, see [DeskNotifier.taskOutput]. */
data class TaskOutput(
    val files: List<SharedFile> = emptyList(),
    val miniapps: List<MiniAppMark> = emptyList(),
    val photos: List<GeneratedPhoto> = emptyList(),
    val videos: List<GeneratedVideo> = emptyList(),
    val audios: List<GeneratedAudio> = emptyList(),
)

/** A reception notice to send: point in [conversationId]; [needsYou] to go to the "You Need to Handle" channel when true is in. */
data class DeskNotice(val conversationId: String, val title: String, val text: String, val needsYou: Boolean)

/**
 * No access to the front desk on the online channel: closed report to return to the desk as a line (`status = desk_report`); which additional notice will be sent by
 * [ReportPolicy.notifies] Defined (ending, the preconditions are not met; the start, queue, and progress are not posted; the task itself needs to answer, confirm, and take over
 * Notification reminders with buttons will not be posted here).
 * Write what line: just finish it -- write the full text from the backstage, not the sentence "This: failed...". Start, queue, schedule, and do not write
 * (The progress bar and question card on the chat page show the real-time status of the task, not the lines in the session). The written line contains the files exported in the latest round of the task, the small applications saved and written, the generated images and audio and video ([taskOutput]),
 * The file cards, small-application cards, photos and audio videos are shown below when opening the session, as they are written when the page is open. The task is no longer " mission accomplished " when the front desk closes
 * ([DeskRegistry.reportsEnding]), so there is only this one when a task is completed.
 * This session will only come here if there is no entry (the user is not looking at it), so it will be sent regardless of whether ULTRON-PRO is in the foreground or not.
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
        // Which notifications are determined by ReportPolicy
        if (!ReportPolicy.notifies(event)) return
        val needsYou = event is DeskEvent.NeedsAnswer || event is DeskEvent.NeedsAction
        // Notify that Markdown: body is not re-redacted; keep the original text of the line to which the session is written and chat pages are re-rendered
        val text = MarkdownModel.toPlainText(line).ifBlank { line }
        notify(DeskNotice(conversationId, report.title, text, needsYou))
    }

    companion object {
        /** The front desk writes back the status of the row in the session. */
        const val STATUS = DeskTurn.REPORT_STATUS
        private const val TAG = "UltronProDesk"

        /**
         * The line for the end report to return to the session: the complete text (reverting this text when it is empty) and the completed text is the completed text, and the incomplete text is the completed text
         * Start, queue, progress, if you want to process the row without writing, it is null.
         */
        fun rowText(report: DeskReport): String? = when (val event = report.event) {
            is DeskEvent.Succeeded -> event.answer.trim().ifBlank { tr(R.string.desk_report_line, report.title, line(event)) }
            // Stopped: If there is an explanation, write the original explanation (what did you do before stopping)
            is DeskEvent.Cancelled -> event.note ?: tr(R.string.desk_report_line, report.title, line(event))
            // Not done: progress confirmed before the sentence failed
            is DeskEvent.Failed -> listOfNotNull(tr(R.string.desk_report_line, report.title, line(event)), event.progress).joinToString("\n")
            else -> null
        }

        /**
         * The background task [taskId] (its sub-session) left behind in the latest round, what is drawn next to the reporting line: the exported file (file card),
         * The small applications stored and several batches written in the small applications (small applications cards, rows of "Recorded"), the resulting images and audio videos (photograms, audio and video cards).
         * When reporting, it will be recorded in the reporting round. If the task is continued after the task, it will not become a new round. If there is none or cannot be read, it will be empty. To read the disk, do not call it in the main thread.
         */
        fun taskOutput(conversations: ConversationStore, taskId: String): TaskOutput =
            runCatching { conversations.records(taskId).lastOrNull() }.getOrNull()
                ?.let { (turn, files) -> TaskOutput(files, turn.miniapps, turn.photos, turn.videos, turn.audios) } ?: TaskOutput()

        /** A sentence about the change of a task (without task name), according to the interface language. */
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

        /** Send it on the channel that you are told to go "need you to go" and the rest of the channel; click on the session. */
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
                // If no notice (no notice authority, etc.) is given, the report is available for return and the opening of the session is visible.
                UltronProLog.w(TAG, "could not post desk notice", e)
            }
        }
    }
}
