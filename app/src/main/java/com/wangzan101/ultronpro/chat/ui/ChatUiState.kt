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
 * An action in one step: what was done ([label], the interface term of the tool, not the tool name), what was done, and what the result was (the effect in the running record).
 * When you click on this step, list them one by one - the title of one line is a summary. If you want to see what it clicked and typed, look here.
 */

/**
 * A line in the execution process, from what actually happened (activity in running events): what did [title] do? (reading class combined into "Talk List of Micro-Accessed") and how to do it?
 * [reason] is the intention written by the model for that step (empty when not written), [subtitle] is the explanation when it fails, and is usually empty.
 */
data class StepRow(val step: Int, val title: String, val subtitle: String, val state: StepState, val reason: String = "") {
    /** This step is the interface: the model itself, without the tools. */
    val text: String get() = if (shouldHideRawReason(reason)) title else reason.ifEmpty { title }

    companion object {
        /**
         * When the interface language is a non-Chinese environment (for example, the current language is English) and the model does not follow the instructions and outputs an intention that contains Chinese characters,
         * Avoid displaying abrupt and blunt Chinese on the interface, and fall back to localized action titles (such as Tap · WeChat).
         * The Chinese-like requirement is Chinese and does not contain a pseudonym: Japanese writing is almost always a pseudonym (as a proxy for /), and only a pseudonym can separate Japanese from the Chinese
         * Otherwise, the Japanese meaning written by the model according to the language instructions in the Japanese interface will be completely hidden.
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
    /** [item]/[amount]/[address] are listed separately on the card when payment is taken over. */
    data class NeedsTakeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : ExchangeStatus
    data class NeedsInput(val prompt: String, val options: List<String>?) : ExchangeStatus
    /**
     * When the user agrees to a costly operation(I can only agree to this once.);[title]"and I want you to agree.:<Actions>」,[body] One Field in a Line(App, objects, complete content, amount)。
     * [key] is the number of this declaration. The button carries it. Clicking on the old card does not count.
     */
    /** The [taskWide] card is more than "all the same in this mission." */
    data class NeedsConfirmation(val title: String, val body: String, val key: Int, val taskWide: Boolean = false) : ExchangeStatus
    /** Stop and wait; [resumable] time "continue" and do it again, otherwise the conditions will be met (not "continue" on the card). */
    data class Paused(val why: String, val resumable: Boolean = true) : ExchangeStatus
    /** It has not started yet and is queued in the start queue; it will start automatically when it is the turn and can only be canceled. */
    data class Queued(val why: String) : ExchangeStatus
    /**
     * If [verified] is false, it means it has been completed but failed to be verified, and [note] is the reason; there is no green check in this case. [unconfirmed] refers to a few places in the answer where the source has not been found after checking.
     * [reviewed] is not checked for anything (no matchable value in chat, answer): no label is given. [evidence] only has a "base:" section written by the model in the old record; new answer source is taken from the running record (see [SourceScreen]).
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
     * The user stopped. [summary] is the explanation added after stopping (what has been done and what has not been done), which is regarded as the answer for this round; it is null when it has not been written yet and there is nothing to explain.
     * The [summarizing] was still written ( "Doing what is done...").
     */
    data class Cancelled(val summary: String? = null, val summarizing: Boolean = false) : ExchangeStatus
}

/**
 * One question and one answer: the user’s words, execution process, current status or result. [live] indicates the task (with steps) that will be run after opening the app this time.
 * [runId] is the running record that can be viewed after the task is completed; it is null when running or there is no record.
 */
data class Exchange(
    val goal: String,
    val steps: List<StepRow>,
    val status: ExchangeStatus,
    val live: Boolean,
    val runId: String? = null,
    /** Only the status is displayed when the model request is in progress, and the waiting is not disguised as an execution step. */
    val waitingForModel: Boolean = false,
    /** Visible text that has been given by the model for this request; it may become a progress note or reply before completion. */
    val draft: String? = null,
    /** Memory prompts under the result card (remembered / updated / forgotten / do you want me to do this in the future). */
    val memoryNotes: List<MemoryNote> = emptyList(),
    /** The memory entry number used this time (recorded by the code, not the model readme). */
    val usedMemory: List<String> = emptyList(),
    /** Skill tips under the result card (learned / deactivated if it doesn’t work recently). */
    val skillNotes: List<SkillNote> = emptyList(),
    /** This wheel is exported to a file "Down with /ULTRON-PRO" and is shown as a file card. */
    val files: List<SharedFile> = emptyList(),
    /** The audio generated by ULTRON-PRO in this round and left in the workspace is displayed as an audio card. */
    val audios: List<com.wangzan101.ultronpro.core.agent.GeneratedAudio> = emptyList(),
    /** The pictures generated by ULTRON-PRO in this round and left in the workspace are displayed in a photo grid. */
    val photos: List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto> = emptyList(),
    /** The videos generated by ULTRON-PRO in this round and left in the workspace are displayed as video cards. */
    val videos: List<com.wangzan101.ultronpro.core.agent.GeneratedVideo> = emptyList(),
    /** This round of small applications for ULTRON-PRO, several batches of them, shows the line of small applications cards and "Recorded in...". */
    val miniapps: List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark> = emptyList(),
    /** The time (milliseconds) when the app started to follow after opening it this time; it is 0 if it is not known. */
    val startedAt: Long = 0L,
    /** The calculated time at the end; it is null when it has not ended or the start time is not known. */
    val elapsedMs: Long? = null,
    /** What has actually been done up to this point (running event); [steps] is derived from it. */
    val activities: List<RunEvent.Activity> = emptyList(),
    /** If the model writes for each step (progress description or calling intention), press the step number. */
    val notes: Map<Int, String> = emptyMap(),
    /** What are you doing at the moment: the model step, or the progress of several steps without going through the model; if not, it is empty. */
    val line: String = "",
    /** The conversation that you take on while waiting for your cell phone seat ([line] written for it); the line that you click opens it. It's not for the seat or for the null when you don't know who. */
    val seatHolder: String? = null,
    /** The user’s words inserted here during the task and their destination. */
    val steers: List<SteerNote> = emptyList(),
    /** The page of the site that will be left running in the background after this round (see [Turn.keptPage]); if not left, it will be null. */
    val keptPage: String? = null,
    /** The reason why the page was closed later ([Turn.keptPageClosed]); it is still open or not known, which is null. */
    val keptPageClosed: String? = null,
    val edited: Boolean = false,
    val editHistory: List<String> = emptyList(),
    /**
     * This round of responses from the front desk (when chatting to the front desk): If not null, it means that this line is a question and answer from the front desk, drawn as a front desk bubble, and no task card is drawn;
     * The blank string is still thinking. It's done, but the front desk didn't say a word (only a single one) without drawing bubbles.
     */
    val deskReply: String? = null,
    /** The task numbers assigned by the front desk in this round (or reported), in order; draw a task card under this question and answer for each item. */
    val deskTasks: List<String> = emptyList(),
    /** A small label when the front desk adds, replies to, or cancels an existing task in this round (only displayed when it is opened this time, not placed). */
    val deskTool: String? = null,
    /** Which voice call was said in this round ([com.wangzan101.ultronpro.core.agent.Turn.callId]); the typed chat is null. */
    val callId: String? = null,
    /** Save the time of this round; the ones that have not yet been saved (in progress) are null. Click on the unspoken call to put it into the conversation. */
    val atMs: Long? = null,
    /** Which AI said this round of words ([com.wangzan101.ultronpro.core.agent.Turn.via]); in ULTRON-PRO, the value is null. */
    val via: String? = null,
)

/**
 * The run for which a run record is available. Notification reminders ([NoticeTurn]) and fixed reminders are written directly into the conversation by ULTRON-PRO. No tasks have been run. Its number is only used to identify it:
 * The interface is "viewing the process", source, and start again, and there is no one else (or the only way to get in is to say "the records are out of date".
 * Recognize the round and match it with the saved one (press [Exchange.runId] in [ChatViewModel]) and still use the original number.
 */
val Exchange.recordedRun: String? get() = runId?.takeUnless {
    it.startsWith(NoticeTurn.RUN_PREFIX) || it.startsWith(DeskChatOps.RUN_PREFIX) || it.startsWith(REMINDER_RUN_PREFIX)
}

/**
 * This round of new tasks are sent out. The first item in the line reported by the front desk (if there is no user) is the reported item ([deskRef]), which is not considered new;
 * The line line that you're in is new. "What's in this conversation" is in it.
 */
val Exchange.deskCards: List<String> get() = if (goal.isEmpty()) deskTasks.drop(1) else deskTasks

/** Which item is reported in the front desk report line; if it is not reported, it is null. */
val Exchange.deskRef: String? get() = if (goal.isEmpty()) deskTasks.firstOrNull() else null

/** Do not draw any words in the front desk line: I am still thinking (three points), I have spoken, or I have not returned to Chengdu to draw; I have done it but did not say a word (only sent an order) and do not draw air bubbles. */
internal fun deskReplyShown(ex: Exchange): Boolean =
    ex.deskReply != null && (ex.status == ExchangeStatus.Working || ex.deskReply.isNotBlank() || ex.status is ExchangeStatus.Failed)

/** The small line below the interjection; don’t write it when you haven’t gone yet. [paused] When the task is waiting for the user to process, it means that this sentence will not take effect until it is continued. */
fun steerLabel(state: SteerState, paused: Boolean = false): String? = when (state) {
    SteerState.Pending, SteerState.Withdrawn -> null
    SteerState.Received -> tr(if (paused) R.string.steer_received_paused else R.string.steer_received)
    SteerState.Joined -> tr(R.string.steer_joined)
    SteerState.Next -> tr(R.string.steer_next)
    SteerState.Cancelled -> tr(R.string.steer_cancelled)
}

/**
 * Interjection of whether the edit can be retrieved. The suspended capsule is inserted with the screen, and the word inserted on the browser page is inserted with the page description. When it is retrieved, the input box begins with
 * `[[screen:…]]` That line or lines describe the original text of the page. If you delete it, you will lose the screen and page. If you change it, you will not be able to recognize the page. These two types are not allowed for editing.
 */
internal fun editableSteer(text: String): Boolean = !UserScreenMessage.has(text) && AttachedPage.parse(text).page == null

/**
 * Select the attachments waiting to be sent with the next sentence: content address ([uri]), name and size; copy them into the conversation workspace when sending.
 * [photo] is a thumbnail above the input box, and the rest are small file cards.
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
 * Picture-in-picture only displays the picture: the status only depends on the border light (green is working, orange breathing requires you to deal with), and what you are asked to do is in the dialogue card.
 * [closed]: The user has closed the small screen of this task, leaving only a small button in the lower right corner (click it to open it again; it turns orange when you want to handle it).
 * Turn off just this task, and the next task will still have a small screen.
 */
data class PipUi(
    val visible: Boolean = false,
    val mode: PipMode = PipMode.Running,
    val expanded: Boolean = false,
    val closed: Boolean = false,
)

enum class ComposerMode {
    /** If there is no task, sending it out will be a new task. */
    Idle,
    /** The task opened directly in this conversation is running (opened with attachments, or in the old conversation): give a stop button when there is no typing; the typing will still be handed over to the front desk. */
    Busy,
    /** Agent is waiting for the answer, and the answer is sent out. */
    Answer,
}

/** When sending a supplementary message while a task is in progress in the floating capsule, who should this sentence be given to: the current task (bring it to the next step), or the next task of this conversation (the chat page will go to the front desk, and it will no longer be used). */
enum class FollowUpMode { Steer, Queue }

data class ChatUi(
    val conversationId: String? = null,
    val exchanges: List<Exchange> = emptyList(),
    /** The id of the project group it belongs to; the new conversation is only saved in the draft/interface state before the first sentence is sent, and is written to the side file when the first message is sent. */
    val projectId: String? = null,
    /** The main model used for the next task of this dialogue; when the first sentence is not sent, the choice is to only stay in the interface process. */
    val mainModel: MainModelUi = MainModelUi(),
    /** The condition that was missing when the last send was blocked; empty means it was not blocked. */
    val blocked: List<Problem>? = null,
    val pip: PipUi = PipUi(),
    val composer: ComposerMode = ComposerMode.Idle,
    /** This dialogue clearly lists the next items that are queued and have not yet started (in order); remove them from here after starting or canceling. */
    val queued: List<QueuedFollowUp> = emptyList(),
    /** This session is organized by the front desk and the respective stages (in order of assignment); each of the in-services notes shown above the input box corresponds to a card in the dialogue. */
    val deskTasks: List<com.wangzan101.ultronpro.core.frontdesk.DeskTaskView> = emptyList(),
    val takeoverStage: Takeover.Stage = Takeover.Stage.None,
    /** There is an attachment button next to the input box only when the sandbox is ready. */
    val attachEnabled: Boolean = false,
    val input: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    /** Copying attachments into the workspace (when sending). */
    val importing: Boolean = false,
    /** Confiscated attachments (too large or unreadable); no prompt if empty. */
    val rejectedAttachments: List<AttachmentFailure> = emptyList(),
    /** The number of items that exceeds the number that can be attached at one time ([AttachTray.LIMIT]) and is not added; if it is 0, no prompt will be given. */
    val overLimit: Int = 0,
    /** The system shares the content just prefilled into the new conversation; it is only for input box display and will not trigger tasks. */
    val sharedDraft: SharedDraft? = null,
    /** When there is a draft in the current session, the system share received in the background is hung here first, waiting for the user to confirm the replacement or cancellation. */
    val pendingSharedDraft: SharedDraft? = null,
    /** Enter the reference above the box that you want to send with the next sentence (sliding message, long-select `reference' or selected text `reference and comment ' ); no null. The draft of the accompanying message is kept. */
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
 * The interface is rebuilt uniformly when changing conversations: tasks and input content belong to their respective conversations, and attachment button capabilities belong to the device and will not be lost with conversation reconstruction.
 * Each switching path starts here, and then resumes its own draft of the target dialogue. System sharing can explicitly fill in its own text and attachments.
 * In-place editing also belongs to the original conversation: editing ends when switching, and the draft before editing has been left in the original conversation by [ChatSession.keepDraft].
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
