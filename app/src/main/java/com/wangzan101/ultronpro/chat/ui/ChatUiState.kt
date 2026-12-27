package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.uiLocale
import com.wangzan101.ultronpro.chat.SharedDraft
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailure
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.NoticeTurn
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.learn.memory.MemoryNote
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.learn.skills.SkillNote
import com.wangzan101.ultronpro.settings.Problem
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.task.REMINDER_RUN_PREFIX
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import com.wangzan101.ultronpro.task.QueuedFollowUp
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage

enum class StepState { Ok, Run, Wait, Dim }

/**
 * An action in a step: what was done ([label], the tool's interface term, not the tool name), what was done, and the result (effect in the run log).
 * When you click this step, list each item one by one—the line of titles is a summary. If you want to see exactly what it clicks and what it typed, see here.
 */

/**
 * A line in the execution process, derived from actual actions (activities in the running event): [title] What was done (the read class merged into "Viewed WeChat Chat List"),
 * [reason] is the purpose the model wrote for that step (blank when not written), [subtitle] is the explanation when it fails, usually blank.
 */
data class StepRow(val step: Int, val title: String, val subtitle: String, val state: StepState, val reason: String = "") {
    /** This step is described on the interface: the model itself is speaking, without the tools used at times. */
    val text: String get() = if (shouldHideRawReason(reason)) title else reason.ifEmpty { title }

    companion object {
        /**
         * When the interface language is a non-Chinese environment (for example, the current language is English), and the model does not follow instructions to output the intent containing Chinese characters,
         * Avoid displaying abrupt, awkward Chinese on the interface; revert to localized action titles (such as Tap · WeChat）。
         * "Like Chinese" requires kanji and no kana: Japanese written language almost always mixes kana (particles/conjugations), and only kana can separate Japanese from kanji,
         * Otherwise, the Japanese intent written by the model according to the language command in the Japanese interface will be completely hidden.
         */
        internal fun shouldHideRawReason(reason: String, isChineseLocale: Boolean = uiLocale().language == "zh"): Boolean {
            if (reason.isEmpty()) return false
            if (isChineseLocale) return false
            return reason.any { it in '\u4e00'..'\u9fa5' } && reason.none { it in '\u3040'..'\u30ff' }
        }
    }
}

sealed interface ExchangeStatus {
    data object Working : ExchangeStatus
    data object WaitingUnlock : ExchangeStatus
    /** During payment takeover, [item]/[amount]/[address] are listed separately on the card. */
    data class NeedsTakeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : ExchangeStatus
    data class NeedsInput(val prompt: String, val options: List<String>?) : ExchangeStatus
    /**
     * Wait for the user to agree to the payment operation once (only this one time can be agreed to); [title] "You need your consent:<Action>", [body] one field per line (App, Object, Full Content, Amount).
     * [key] is the number for this declaration; the button carries it, and tapping it on the old card does not count.
     */
    /** [taskWide] cards are often given to "All types allowed within this mission." */
    data class NeedsConfirmation(val title: String, val body: String, val key: Int, val taskWide: Boolean = false) : ExchangeStatus
    /** Stop and wait; [resumable] Click "Continue" to continue; otherwise, the card will automatically continue once the condition is met (the card does not show "Continue"). */
    data class Paused(val why: String, val resumable: Boolean = true) : ExchangeStatus
    /** Not yet started, already in the start queue; It starts automatically when it's your turn, and you can only cancel. */
    data class Queued(val why: String) : ExchangeStatus
    /**
     * [verified] means the process was completed but not verified, [note] is the cause; At this point, do not check the green checkmark. [unconfirmed] are the answers where the source still couldn't be found after verification,
     * Listed item by item on the card. [reviewed] is false means nothing has been checked (no verifiable values in chat or answers): no marking. [evidence] Only the "basis:" paragraph written by the model itself in old records is included; The new answer source is taken from the run log (see [SourceScreen]).
     */
    data class Done(
        val answer: String, val evidence: String?, val verified: Boolean = true, val note: String? = null,
        val unconfirmed: List<String> = emptyList(), val reviewed: Boolean = true,
    ) : ExchangeStatus {
        val unverifiedLine: String? get() = when {
            unconfirmed.isNotEmpty() -> tr(R.string.chat_unconfirmed, unconfirmed.joinToString(tr(R.string.list_sep)))
            verified || !reviewed -> null
            else -> note?.let { tr(R.string.chat_unverified_because, it) } ?: tr(R.string.chat_unverified)
        }
    }
    data class Failed(val reason: String) : ExchangeStatus
    /**
     * The user stopped. [summary] is the explanation added after stopping (what was done or what was not finished), treated as the answer for this round; If it's not finished or there's nothing to explain, it's null.
     * [summarizing] while still writing ("Organizing what has been done...").
     */
    data class Cancelled(val summary: String? = null, val summarizing: Boolean = false) : ExchangeStatus
}

/**
 * Q&A: A user's sentence, execution process, current state or result. [live] indicates a task (with steps) that was executed after opening the app this time.
 * [runId] is the runtime record that can be viewed after the task ends; Null when running or without recording.
 */
data class Exchange(
    val goal: String,
    val steps: List<StepRow>,
    val status: ExchangeStatus,
    val live: Boolean,
    val runId: String? = null,
    /** When the model request is in progress, only the state is displayed, without disguising the wait as a single execution step. */
    val waitingForModel: Boolean = false,
    /** The visible text already provided by the model in this request; May be a progress note or response before completion. */
    val draft: String? = null,
    /** Memory hints under the result card (remembered / updated / forgotten / want me to do this all the way from now on). */
    val memoryNotes: List<MemoryNote> = emptyList(),
    /** This time, the memory entry number used (recorded in code, not described by the model). */
    val usedMemory: List<String> = emptyList(),
    /** Skill hints under the result card (learned / recently unresponsive, disabled for now). */
    val skillNotes: List<SkillNote> = emptyList(),
    /** This round exports files to "Download/ULTRON-PRO" and displays as file cards. */
    val files: List<SharedFile> = emptyList(),
    /** This round of audio generated by ULTRON-PRO and left in the workspace is displayed as an audio card. */
    val audios: List<com.wangzan101.ultronpro.core.agent.GeneratedAudio> = emptyList(),
    /** This round of ULTRON-PRO generates and leaves images in the workspace, displayed as photo frames. */
    val photos: List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto> = emptyList(),
    /** This round of ULTRON-PRO generates and leaves videos in the workspace, displayed as video cards. */
    val videos: List<com.wangzan101.ultronpro.core.agent.GeneratedVideo> = emptyList(),
    /** This round of small apps saved by ULTRON-PRO, several batches written into the app, are displayed as mini-app cards and the line "Entered..." */
    val miniapps: List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark> = emptyList(),
    /** The moment the app starts following after opening it this time (milliseconds); Unknown when 0. */
    val startedAt: Long = 0L,
    /** The time taken at the end; Null when not finished or unknown start time. */
    val elapsedMs: Long? = null,
    /** Actions actually performed up to this point (running events); [steps] Launched by it. */
    val activities: List<RunEvent.Activity> = emptyList(),
    /** The model writes messages for each step (progress description or call intent), numbered accordingly. */
    val notes: Map<Int, String> = emptyMap(),
    /** What is being done at this moment: the progress of the model step or when several steps are done without the model; There is no time for emptiness. */
    val line: String = "",
    /** The conversation occupying the phone while waiting for the phone seat ([line] says 'wait for it'); Click that line to open it. Null when not waiting for a seat or not knowing who it is. */
    val seatHolder: String? = null,
    /** Messages inserted by users during tasks and where they go. */
    val steers: List<SteerNote> = emptyList(),
    /** The site remaining running in the background after this round (see [Turn.keptPage]); Not left as null. */
    val keptPage: String? = null,
    /** The reason that page was later closed ([Turn.keptPageClosed]); Still open or unknown as null. */
    val keptPageClosed: String? = null,
    val edited: Boolean = false,
    val editHistory: List<String> = emptyList(),
    /**
     * Front desk replies this round (chatting to the front desk): No null indicates this line is front desk Q&A; draw as front desk bubbles, do not draw task cards;
     * Empty threads are still in my mind (draw three dots). If the task is done but the front desk doesn't say a word (only assigns the order), don't draw the bubble.
     */
    val deskReply: String? = null,
    /** The task numbers assigned (or reported to) by the front desk for this round are in order; Each item has a task card drawn below this Q&A. */
    val deskTasks: List<String> = emptyList(),
    /** This round of reception is a small tag for adding calls, replying to, or canceling existing tasks (only displayed when opened this time, no trade). */
    val deskTool: String? = null,
    /** Which voice call was said in this round ([com.wangzan101.ultronpro.core.agent.Turn.callId]); Typing the message is null. */
    val callId: String? = null,
    /** Save the moment of this round; Those that have not been saved (in progress) are null. Calls that are not spoken are scheduled into the conversation using it. */
    val atMs: Long? = null,
    /** Which AI said this round ([com.wangzan101.ultronpro.core.agent.Turn.via]); In ULTRON-PRO, it is typed as null. */
    val via: String? = null,
)

/**
 * The run with a record to view. Notification alerts ([NoticeTurn]) and fixed reminders are both written directly into the conversation by ULTRON-PRO. The task has never been run; their numbers are just used to recognize them:
 * On the interface, click 'View Process', 'Source', and 'Restart' to give it, but in that round, none of them are available (otherwise, clicking in will only say 'Record expired').
 * Recognize the cycle and match the saved copy ([[ChatViewModel] as [[Exchange.runId]) and continue using the original number.
 */
val Exchange.recordedRun: String? get() = runId?.takeUnless {
    it.startsWith(NoticeTurn.RUN_PREFIX) || it.startsWith(DeskChatOps.RUN_PREFIX) || it.startsWith(REMINDER_RUN_PREFIX)
}

/**
 * This round of newly dispatched missions. The first item reported on the front desk line (if there are no users) is the one being reported ([deskRef]), so it's not considered new;
 * During the round of reports, the receptionist who casually sent someone was lined up at the back, considered a new faction. "Things in this conversation" are listed here.
 */
val Exchange.deskCards: List<String> get() = if (goal.isEmpty()) deskTasks.drop(1) else deskTasks

/** Which line at the front desk reported which item was reported; Not reported as null. */
val Exchange.deskRef: String? get() = if (goal.isEmpty()) deskTasks.firstOrNull() else null

/** Whether to draw or not on the front desk's line: still thinking (three dots), talking, or not returning to Chengdu to draw; After completing the task, he didn't say a word (only assigned the order) and didn't draw air bubbles. */
internal fun deskReplyShown(ex: Exchange): Boolean =
    ex.deskReply != null && (ex.status == ExchangeStatus.Working || ex.deskReply.isNotBlank() || ex.status is ExchangeStatus.Failed)

/** The small text below the interjection; I won't write about it before I have gone anywhere. [paused] The task is waiting for user to process, indicating that this sentence will only take effect after continuation. */
fun steerLabel(state: SteerState, paused: Boolean = false): String? = when (state) {
    SteerState.Pending, SteerState.Withdrawn -> null
    SteerState.Received -> tr(if (paused) R.string.steer_received_paused else R.string.steer_received)
    SteerState.Joined -> tr(R.string.steer_joined)
    SteerState.Next -> tr(R.string.steer_next)
    SteerState.Cancelled -> tr(R.string.steer_cancelled)
}

/**
 * Can you recall editing when interrupted? The floating capsule is inserted with the screen, the browser page with selected characters comes with the page description, and when retrieved, the input box starts with
 * `[[screen:…]]` Which line or several lines of page description are original text; deleting them means losing the screen and page; if damaged, the page is unrecognizable. These two types are not allowed for editing.
 */
internal fun editableSteer(text: String): Boolean = !UserScreenMessage.has(text) && AttachedPage.parse(text).page == null

/**
 * Select and wait for the attachment to be sent with the next sentence: content address ([uri]), name, and size; Copied into the conversation workspace only when sent.
 * The input box above [photo] is a thumbnail, and the rest are file cards.
 */
data class PendingAttachment(
    val uri: String,
    val name: String,
    val size: Long,
    val photo: Boolean = AttachmentMessage.isPhoto(name),
    val workspaceConversationId: String? = null,
    val workspacePath: String? = null,
)

enum class PipMode { Running, NeedsYou, Done }

/**
 * Picture-in-picture only shows the picture: states rely solely on border light (green is working, orange breathing is for you to handle), and tasks you need to do are in dialogue cards.
 * [closed]: The user has turned off the small screen for this task, leaving only a small button in the lower right corner (click it to open it; When you process it, it turns orange.
 * Turn off this one task, and the next task will still show a small screen as usual.
 */
data class PipUi(
    val visible: Boolean = false,
    val mode: PipMode = PipMode.Running,
    val expanded: Boolean = false,
    val closed: Boolean = false,
)

enum class ComposerMode {
    /** If there are no tasks, sending them means new ones. */
    Idle,
    /** Tasks directly opened in this dialogue are running (either with attachments or from old dialogues): Give a stop button when you haven't typed; The typed words were still handed over to the front desk. */
    Busy,
    /** The agent is waiting for a response; sending it is an answer. */
    Answer,
}

/** When sending a follow-up message during a task in the floating capsule, who should you give this message to: current task (next to bring it), or the next task in this conversation (go to the chat page and no longer use it). */
enum class FollowUpMode { Steer, Queue }

data class ChatUi(
    val conversationId: String? = null,
    val exchanges: List<Exchange> = emptyList(),
    /** Affiliated project group ID; Before sending the first sentence of a new conversation, it is only saved as a draft/interface; when sending the first message, it is written to a nearby file. */
    val projectId: String? = null,
    /** The main model used for the next task in this dialogue; If the first sentence is not sent, choose to keep it only within the interface process. */
    val mainModel: MainModelUi = MainModelUi(),
    /** Conditions missing when the last transmission was intercepted; Empty means not blocked. */
    val blocked: List<Problem>? = null,
    val pip: PipUi = PipUi(),
    val composer: ComposerMode = ComposerMode.Idle,
    /** This dialogue is clearly queued, and the next item that hasn't started yet (in order); Remove from here after starting or canceling. */
    val queued: List<QueuedFollowUp> = emptyList(),
    /** Tasks assigned by the front desk and their respective stages (in order of dispatch); Items in progress are displayed in the "In Progress" bar above the input box, with each item corresponding to a card in the dialogue. */
    val deskTasks: List<com.wangzan101.ultronpro.core.frontdesk.DeskTaskView> = emptyList(),
    val takeoverStage: Takeover.Stage = Takeover.Stage.None,
    /** When the sandbox is ready, there is an attachment button next to the input box. */
    val attachEnabled: Boolean = false,
    val input: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    /** Copying attachments into the workspace (during sending). */
    val importing: Boolean = false,
    /** confiscated attachments (too large or unreadable); Empty and not prompted. */
    val rejectedAttachments: List<AttachmentFailure> = emptyList(),
    /** The number of counts exceeding the single charge ([AttachTray.LIMIT]) is not added; No prompt for 0. */
    val overLimit: Int = 0,
    /** The system shares content newly pre-filled in for new conversations; Displayed only in the input box, no task triggered. */
    val sharedDraft: SharedDraft? = null,
    /** When the current session already has a draft, the system share received in the backend is posted here for now, waiting for the user to confirm whether to replace or cancel. */
    val pendingSharedDraft: SharedDraft? = null,
    /** The quote above the input box should be sent along with the next sentence (swipe the message, long-press to select "Quote" or select "Quote and Comment"); Not null. Retain with session drafts. */
    val quote: QuoteMessage.Quotes? = null,
    /** Active in-place edit session for a previously sent user message (`u<turn>`). */
    val editing: EditingMessage? = null,
)

data class ComposerDraft(
    val input: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    val quote: QuoteMessage.Quotes? = null,
    val sharedDraft: SharedDraft? = null,
    val importing: Boolean = false,
    val rejected: List<AttachmentFailure> = emptyList(),
    val overLimit: Int = 0,
    val projectId: String? = null,
) {
    val hasContent: Boolean get() = input.isNotEmpty() || attachments.isNotEmpty() || quote != null || importing || rejected.isNotEmpty()
    fun applyTo(ui: ChatUi) = ui.copy(input = input, attachments = attachments, quote = quote,
        sharedDraft = sharedDraft, importing = importing,
        rejectedAttachments = rejected, overLimit = overLimit, projectId = projectId ?: ui.projectId)
}

internal fun ChatUi.draft() = ComposerDraft(input, attachments, quote, sharedDraft,
    importing, rejectedAttachments, overLimit, projectId)

data class EditingMessage(
    val turnIndex: Int,
    val originalGoal: String,
    val previewText: String,
    val hasLaterTurns: Boolean,
    val hasReply: Boolean,
    val hasNonTextPayload: Boolean,
    val stashedDraft: ComposerDraft,
)

/**
 * When switching dialogues, the interface is rebuilt uniformly: tasks and input content belong to their respective dialogues, while attachment buttons belong to devices and are not lost during dialogue reconstruction.
 * Each switching path starts from here, then resumes the target dialogue with their own draft. System sharing can explicitly include its own text and attachments.
 * In-place editing also belongs to the original dialogue: editing ends when switching, and the draft before editing has been left in the original dialogue by [ChatSession.keepDraft].
 */
internal fun ChatUi.rebuildForConversation(
    conversationId: String?,
    exchanges: List<Exchange> = emptyList(),
    takeoverStage: Takeover.Stage = Takeover.Stage.None,
    input: String = "",
    sharedDraft: SharedDraft? = null,
    attachments: List<PendingAttachment> = emptyList(),
    projectId: String? = null,
) = copy(
    conversationId = conversationId,
    exchanges = exchanges,
    projectId = projectId,
    blocked = null,
    pip = PipUi(),
    composer = ComposerMode.Idle,
    input = input,
    queued = emptyList(),
    deskTasks = emptyList(),
    takeoverStage = takeoverStage,
    attachments = attachments,
    importing = false,
    rejectedAttachments = emptyList(),
    overLimit = 0,
    sharedDraft = sharedDraft,
    pendingSharedDraft = null,
    quote = null,
    editing = null,
)
