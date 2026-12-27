package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.BranchWorkspace
import com.wangzan101.ultronpro.chat.RetryAttachmentStatus
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.DeskBrain
import com.wangzan101.ultronpro.core.frontdesk.DeskEvent
import com.wangzan101.ultronpro.core.frontdesk.DeskReport
import com.wangzan101.ultronpro.core.frontdesk.DeskSurface
import com.wangzan101.ultronpro.core.frontdesk.DeskToolExecutor
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.DeskWords
import com.wangzan101.ultronpro.core.frontdesk.FrontDesk
import com.wangzan101.ultronpro.frontdesk.DeskLine
import com.wangzan101.ultronpro.frontdesk.DeskNotifier
import com.wangzan101.ultronpro.frontdesk.DeskTurnSink
import com.wangzan101.ultronpro.frontdesk.DeskTurns
import com.wangzan101.ultronpro.frontdesk.TaskOutput
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.Problem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The chat page requires three things from the front end, assembled by the app, and replaced with fake ones for testing. */
class DeskChatDeps(
    /** The front desk where this conversation is always present; The first time you want it, it reads the session record and moves up in io. */
    val desk: (conversationId: String) -> FrontDesk,
    /** Front-end tool executors for chat pages; [DeskWords] Provided by the chat page (verify that this passage was indeed typed by the user in this conversation, provide the full sentence). */
    val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    /**
     * Create a new text forefront for this session using the model settings at this moment; If no model is assigned, it is null (send to intercept, guide to set the model).
     * Each round (reply, report) is created anew, so the model is changed in the settings, and the next sentence uses the new one.
     */
    val brain: (conversationId: String, mainOverride: ModelChoice?) -> DeskBrain?,
    /** For sessions that have not yet had a title or saved a round, start the title by the first sentence (see [com.wangzan101.ultronpro.chat.ConversationTitler.ensure]). */
    val title: suspend (conversationId: String, first: String) -> Unit = { _, _ -> },
    /** One front desk round shared with the external entrance (one reply queue for the same conversation); When null, create your own chat page according to the above (for testing). */
    val turns: DeskTurns? = null,
)

/**
 * The layer between the chat page and the front end, following the conversation on the screen: collect the task board for this conversation (check the card and the "Ingoing" bar);
 * When the page is open, it connects to the front end of the session, and the backend reports are reported from here; When the page is off, don't take it; leave the report to the backup (write back to the session, send notifications). No additional cost-cutting measures here.
 */
internal class ChatDesk(private val vm: ChatViewModel, private val session: ChatSession, private val deps: DeskChatDeps) {
    private val _ui = session._ui
    private val turns = deps.turns ?: DeskTurns(vm.store, deps.executor, deps.title, vm.scope, vm.io)
    private val lines = HashMap<String, DeskChatOps>()
    private val _pendingTitles = MutableStateFlow<Map<String, String>>(emptyMap())
    val pendingTitles = _pendingTitles.asStateFlow()
    private val shown = MutableStateFlow(false)
    private val children = ConcurrentHashMap<String, Boolean>()

    /** Whether the chat page is on the screen (the interface is reported by lifecycle); Default is not present; all reports are left to the bottom line. */
    fun pageShown(value: Boolean) {
        shown.value = value
    }

    /** The page was open, and the conversation was displayed on the screen. */
    fun showing(conversationId: String) = shown.value && _ui.value.conversationId == conversationId

    /**
     * This session is taken by the front desk. Dialogue for subtasks sent out by the front desk ([com.wangzan101.ultronpro.chat.ConversationStore.deskParent]) does not start a new front desk:
     * When typing there, you still say directly to its mission (interrupt while running, answer when waiting for an answer, open a new item when empty). The new conversation that has not yet been numbered is picked up by the front desk.
     * Whether the sub-dialogue is set when dispatched is recorded once.
     */
    fun handles(conversationId: String?): Boolean =
        conversationId == null || !children.getOrPut(conversationId) { vm.store.deskParent(conversationId) != null }

    /** Same generation sessions share a single entry point. When reusing the number after deletion, even if the deletion notice has not yet arrived, the old entry will not be used. */
    fun line(conversationId: String): DeskChatOps {
        val epoch = vm.store.epoch(conversationId)
        return synchronized(lines) {
            lines[conversationId]?.takeIf { it.epoch == epoch }
                ?: DeskChatOps(conversationId, vm, session, deps, this, turns.line(conversationId)).also {
                    lines[conversationId] = it
                    _pendingTitles.update { titles -> titles - conversationId }
                }
        }
    }

    /** The sidebar recognizes the chat that hasn't been settled yet, using the first reply's original sentence. The ending of the old generation cannot be changed. */
    fun pendingTitleChanged(conversationId: String, line: DeskChatOps, title: String?) = synchronized(lines) {
        if (lines[conversationId] === line) {
            _pendingTitles.update { if (title == null) it - conversationId else it + (conversationId to title) }
        }
    }

    /** When confirming deletion, discard the text waiting for the reply; batch deletion does not wait for it to clean up files. */
    fun discardTextReplies(conversationId: String) {
        val line = synchronized(lines) { lines[conversationId] }
        line?.discardTextReplies()
    }

    /** Continue with text replies not yet in the history (including queue messages); [tracked] is the remaining rows on the screen that have not yet matched history. */
    fun withPendingReplies(conversationId: String, saved: List<Exchange>, tracked: List<Exchange> = emptyList()): List<Exchange> {
        val line = synchronized(lines) { lines[conversationId] } ?: return saved + tracked
        val pending = line.pendingReplies()
        if (pending.isEmpty() || line.epoch != vm.store.epoch(conversationId)) return saved + tracked
        // After finishing, I recall the co-administrator before exiting; rereading history might result in two copies at the same time.
        val savedIds = saved.mapTo(HashSet()) { it.runId }
        val pendingIds = pending.mapTo(HashSet()) { it.runId }
        val merged = saved.toMutableList()
        for (reply in pending) {
            if (reply.runId in savedIds) continue
            // Just like placing a trade, insert back at the time of speech, keeping the order already in the list at the same moment.
            val after = merged.indexOfLast { (it.timeMs ?: Long.MIN_VALUE) <= reply.startedAt }
            merged.add(after + 1, reply)
        }
        return merged + tracked.filterNot { it.runId in pendingIds }
    }

    /** On the question card, I clicked an option: the original message is directly sent back to the task sent by this session on the screen [taskId], without going through the frontend model. */
    fun answer(taskId: String, words: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).answer(taskId, words) }
    }

    /** Stop on the progress bar or issue card: Stop the task sent by this session on the screen [taskId]. */
    fun cancel(taskId: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).cancel(taskId) }
    }

    /** Input box stop key: Stop any messages the front desk hasn't finished replying to in the current conversation, and every item it sends out or is still running. */
    fun stopAll() {
        val id = _ui.value.conversationId ?: return
        line(id).stopReplies()
        _ui.value.deskTasks.forEach { cancel(it.taskId) }
    }

    fun start() {
        vm.scope.launch {
            combine(_ui.map { it.conversationId }.distinctUntilChanged(), shown) { id, s -> id to s }
                .distinctUntilChanged()
                .collectLatest { (id, s) -> if (id != null) follow(id, s) }
        }
        // Only discard the old entry; do not disconnect the new reply with the reuse number from its stop button. Don't touch backend tasks.
        vm.scope.launch(vm.io) {
            vm.store.deletions.collect { id ->
                children.remove(id)
                val line = synchronized(lines) { lines[id] }
                if (line != null && line.epoch != vm.store.epoch(id)) {
                    synchronized(lines) {
                        if (lines[id] === line) {
                            lines.remove(id)
                            _pendingTitles.update { it - id }
                        }
                    }
                    line.discardTextReplies()
                }
            }
        }
    }

    private suspend fun follow(id: String, attach: Boolean) = coroutineScope {
        // Subtask dialogues are neither created in the foreground nor connected
        if (!withContext(vm.io) { handles(id) }) return@coroutineScope
        val desk = withContext(vm.io) { deps.desk(id) }
        val surface = line(id)
        var handle: AutoCloseable? = null
        try {
            // The page opens before connecting to the front end; When other access points (such as calls) are connected, they don't rush to rush; when they are disconnected or available, they are reconnected
            if (attach) launch { desk.attached.collect { if (it == null) handle = desk.attach(surface) } }
            // Looking at the interface status together: when changing dialogues to rebuild the interface, the task board was cleared, and even if the numbers didn't change, they had to be restored
            combine(desk.active, _ui) { views, _ -> views }.collect { views ->
                _ui.update { if (it.conversationId == id && it.deskTasks != views) it.copy(deskTasks = views) else it }
            }
        } finally {
            handle?.close()
        }
    }
}

/**
 * The front desk of a conversation on the chat page: The user types and hands it to the front desk of the conversation ([DeskLine], shared with external entrances), and its replies flow into the Q&A segment by segment
 * ([[Exchange.deskReply]), and the dispatched task is placed on the card below the same round ([Exchange.deskTasks]).
 * When the backend has changes that need to be said or the page is open, the frontend can say a sentence and save it as a line `desk_report`; Returns false when the page is not in existence, leaving it to the bottom line.
 *
 * Replies and reports are sent one by one (reply to the next after the previous sentence, see [DeskLine.queue]): When the front desk is still replying, the input box can still be sent, and the outgoing ones are queued later, so the assigned order won't be lost due to interruptions.
 * A sentence with an attachment is sent directly as a new task without going through the front-end model ([sendFiles]).
 */
internal class DeskChatOps(
    private val conversationId: String,
    private val vm: ChatViewModel,
    session: ChatSession,
    private val deps: DeskChatDeps,
    private val page: ChatDesk,
    private val line: DeskLine,
) : DeskSurface {
    private val _ui = session._ui

    /** The front desk used for this entrance to handle a round of dialogue; When reusing the renumbered code after deletion, replace it with a new entry ([ChatDesk.line]). */
    val epoch: Long get() = line.epoch

    /** If you haven't finished replying (including reports and queuing reply) and attachments, distribute them; Stop the input box stop button simultaneously. */
    private val replies = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()
    private val textReplies = ConcurrentHashMap.newKeySet<Job>()

    /** Text sending remains at the entrance of the current generation's dialogue in the order sent; when switching away, continue collecting the reply fragment, and release it after the reply coroutine finishes. */
    private val pendingText = linkedMapOf<String, Exchange>()

    fun pendingReplies(): List<Exchange> = synchronized(pendingText) { pendingText.values.toList() }

    private class Stopped : CancellationException("Chat stopped")

    /** Stop the front desk work for this session and do not cancel the reporting cycle of the permanent front desk report. */
    fun stopReplies() { replies.toList().forEach { it.cancel(Stopped()) } }

    /** First, disable the queue turn, then cancel the model; Tasks that have already been dispatched will still be processed according to the original deletion process. */
    fun discardTextReplies() {
        synchronized(pendingText) {
            pendingText.clear()
            page.pendingTitleChanged(conversationId, this, null)
        }
        // Replies may end simultaneously; toList will directly take the first item after reading size 1.
        textReplies.toTypedArray().forEach { it.cancel() }
    }

    private fun acceptsReply(runId: String): Boolean =
        synchronized(pendingText) { runId in pendingText } && epoch == vm.store.epoch(conversationId)

    private fun <T : Job> tracked(job: T): T = job.also {
        replies += job
        job.invokeOnCompletion { replies -= job }
    }

    /** Attachments are also included in this send when the current session is imported and not yet assigned to subtasks. */
    fun trackAttachmentImport(job: Job) { tracked(job) }

    /**
     * Hand the [text] (with reference included) to the front end: immediately add a line of user bubbles and "Thinking about", and the reply flows in the background.
     * If no model is assigned, it won't be posted. The interface will block and guide you to model settings, returning false.
     * Edit resent [beforeSend] is executed after finding the model used this time, and is not sent if the truncation of the old round fails.
     */
    fun send(
        text: String,
        editHistory: List<String> = emptyList(),
        beforeSend: (() -> Boolean)? = null,
    ): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId))
        if (brain == null) {
            _ui.update { it.copy(blocked = listOf(Problem.NoModel)) }
            return false
        }
        if (beforeSend?.invoke() == false) return false
        line.remember(text)
        vm.flushPendingMainModel(conversationId)
        line.name(text)
        val runId = newRunId()
        val startedAt = vm.clock()
        val row = Exchange(
            text,
            emptyList(),
            ExchangeStatus.Working,
            live = true,
            runId = runId,
            startedAt = startedAt,
            deskReply = "",
            editHistory = editHistory,
        )
        synchronized(pendingText) {
            pendingText[runId] = row
            if (pendingText.size == 1) page.pendingTitleChanged(conversationId, this, text)
        }
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        val job = vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val replyContext = currentCoroutineContext()
            // First, queue in the order of dispatch; Stop only canceling the reply, not the waiting position for inventory processing.
            withContext(NonCancellable) {
                line.queue.withLock {
                    var answering = false
                    try {
                        // The model still runs in its original cancelable context.
                        withContext(replyContext) {
                            if (acceptsReply(runId)) {
                                answering = true
                                answer(brain, text, runId, startedAt)
                            }
                        }
                    } catch (e: CancellationException) {
                        if (!answering && acceptsReply(runId)) {
                            line.persist(Turn(text, "", DeskTurn.STATUS, runId = runId, atMs = startedAt))
                        }
                        throw e
                    }
                }
            }
        }
        replies += job
        textReplies += job
        job.invokeOnCompletion { cause ->
            replies -= job
            textReplies -= job
            // Stopped in line and not yet replying: This round is finished, no more spinning around
            if (cause != null) update(runId) { if (it.status == ExchangeStatus.Working) it.copy(status = ExchangeStatus.Done(it.deskReply.orEmpty(), null)) else it }
            synchronized(pendingText) {
                pendingText.remove(runId)
                page.pendingTitleChanged(conversationId, this, pendingText.values.firstOrNull()?.goal)
            }
        }
        return true
    }

    /**
     * A message sent with an attachment: [goal] is [text] plus file line, and the file is already in the workspace of this session (the bubble and "ask again" are shown here).
     * Without going through the foreground model (frontend tools don't accept files), it directly sends a new backend task: copy files into its subsessions, and the card hangs below this round.
     * Whether or not you have a task running, it doesn't make the input box busy. [title] is the title on the card.
     */
    fun sendFiles(text: String, goal: String, files: List<Pair<String, Long>>, title: String, editHistory: List<String> = emptyList()) {
        val typed = line.remember(text)
        vm.flushPendingMainModel(conversationId)
        line.name(text)
        val runId = newRunId()
        val startedAt = vm.clock()
        val row = Exchange(goal, emptyList(), ExchangeStatus.Working, live = true, runId = runId, startedAt = startedAt, deskReply = "",
            editHistory = editHistory)
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        // Before sending back, it enters the protection range of finally, and clicking stop immediately afterward also saves the user's sentence.
        tracked(vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var tasks = emptyList<String>()
            var failure: String? = null
            try {
                currentCoroutineContext().ensureActive()
                val (dispatched, reason) = line.dispatchFiles(typed, title) { child -> copyFiles(child, files)?.let { ChatReduce.withAttachments(text, it) } }
                failure = reason
                tasks = dispatched
            } finally {
                withContext(NonCancellable) {
                    update(runId) { it.copy(deskTasks = tasks, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done("", null)) }
                    // Stop preparing attachments and wrap them up; Assigned task numbers cannot be lost while waiting for a callback lock.
                    line.queue.withLock { line.persist(Turn(goal, "", DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks)) }
                }
            }
        })
    }

    /**
     * Copy files from this session workspace into the workspace of the subsession [child]; One achievement without copying is not distributed as a whole (returns null).
     * This batch of files was imported at the maximum limit of individual files, with the total amount at least equal to the sum of their import sizes; If the total does not reach the default total, the remaining quota will continue to be used to copy the remaining historical attachments.
     */
    private suspend fun copyFiles(child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val workspace = vm.branchWorkspace ?: return null
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = workspace.copyInboxForRetry(conversationId, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    /**
     * When the page opens this session, say a report. Start, queue, and progress are all visible in real time on the progress bar. When asked to handle issues stuck in conversations, you don't have to say a word;
     * Once completed, write the complete backend result in the original text as a one-line report; if paused, write the task completion in the original text as a one-line explanation, without relaying the front-end model; If it fails, the front desk will explain the reasons (reasons, what has been done, and next steps), and write a one-line report.
     * Returns false when the page is missing, no model is provided, or the front desk says nothing (leave it to the bottom line); The front desk says if you fail, remove this line and throw it out, leaving it as a backup.
     * The stop button only stops the one message the front desk says: write down part of what you say, leave the blank to the bottom line; If the result is completed, the original text will not be modeled and will not be canceled accordingly.
     */
    override suspend fun deliver(report: DeskReport): Boolean {
        if (!page.showing(conversationId)) return false
        when (val event = report.event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress,
            is DeskEvent.NeedsAnswer, is DeskEvent.NeedsAction -> return true
            // If you get stopped when you reply to lock, you won't enter the conversation or provide a backup, so you don't go [replies]
            is DeskEvent.Succeeded -> return line.queue.withLock { result(event.taskId, DeskNotifier.rowText(report).orEmpty()) }
            // Pause: The task completion explanation was written on a single line, as if it had been done without being paraphrased by the front desk model
            is DeskEvent.Cancelled -> return event.note?.let { note -> line.queue.withLock { result(event.taskId, note) } } ?: true
            else -> Unit
        }
        return supervisorScope {
            var kept = false
            // Separate reports are canceled, and FrontDesk's resident delivery processes cannot also be stopped.
            val reply = tracked(async(start = CoroutineStart.LAZY) { notice(report) { kept = true } })
            try {
                reply.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (e is Stopped) kept else throw e
            }
        }
    }

    /** If it doesn't work, the front desk will say something; When stopping, say part of it and write it down and tune [kept]. */
    private suspend fun notice(report: DeskReport, kept: () -> Unit): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId)) ?: return false
        return line.queue.withLock {
            if (!page.showing(conversationId)) return@withLock false
            val taskId = report.event.taskId
            val runId = newRunId()
            val startedAt = vm.clock()
            _ui.update {
                if (it.conversationId != conversationId) it
                else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Working, live = true, runId = runId,
                    startedAt = startedAt, deskReply = "", deskTasks = listOf(taskId)))
            }
            val reply = StringBuilder()
            val tasks = mutableListOf(taskId)
            suspend fun finishNotice(text: String, stopped: Boolean) = withContext(NonCancellable) {
                val output = line.taskOutput(taskId)
                update(runId) { it.copy(deskReply = text, status = ExchangeStatus.Done(text, null), files = output.files, miniapps = output.miniapps,
                    photos = output.photos, videos = output.videos, audios = output.audios) }
                if (!stopped) autoRead(runId)
                line.persist(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = startedAt, deskTasks = tasks, miniapps = output.miniapps,
                    photos = output.photos, videos = output.videos, audios = output.audios), output.files)
            }
            try {
                line.notice(brain, noticeText(report), taskId, reply, tasks, sink(runId))
            } catch (e: CancellationException) {
                val text = reply.toString()
                if (e is Stopped && text.isNotBlank()) {
                    finishNotice(text, stopped = true)
                    kept()
                } else remove(runId)
                throw e
            } catch (e: Throwable) {
                remove(runId)
                throw e
            }
            val text = reply.toString()
            if (text.isBlank() && tasks.size == 1) {
                remove(runId)
                return@withLock false
            }
            kept()
            finishNotice(text, stopped = false)
            true
        }
    }

    /** The results are completed and written as a one-line report (if the page is removed, it won't be written and returns false to provide a backup). */
    private suspend fun result(taskId: String, text: String): Boolean {
        if (!page.showing(conversationId) || text.isBlank()) return false
        val runId = newRunId()
        val at = vm.clock()
        _ui.update {
            if (it.conversationId != conversationId) it
            else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Done(text, null), live = true, runId = runId,
                startedAt = at, deskReply = text, deskTasks = listOf(taskId)))
        }
        autoRead(runId)
        withContext(NonCancellable) {
            // File cards, app cards, photos, and audio/video supplements: Read subsessions must go through IO, not block the original result, and do not discard it immediately after stopping
            val output = line.taskOutput(taskId)
            if (output != TaskOutput()) update(runId) {
                it.copy(files = output.files, miniapps = output.miniapps, photos = output.photos, videos = output.videos, audios = output.audios)
            }
            line.persist(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = at, deskTasks = listOf(taskId), miniapps = output.miniapps,
                photos = output.photos, videos = output.videos, audios = output.audios), output.files)
        }
        return true
    }

    private suspend fun answer(brain: DeskBrain, text: String, runId: String, startedAt: Long) {
        line.reply(brain, text, runId, startedAt, sink(runId))
    }

    /** Wherever the front desk speaks and sends out this round, it is drawn into the [runId] question and answer. */
    private fun sink(runId: String) = object : DeskTurnSink {
        override suspend fun said(now: String) {
            update(runId) { it.copy(deskReply = now) }
        }

        override fun dispatched(taskId: String) {
            update(runId) { it.copy(deskTasks = it.deskTasks + taskId) }
        }

        override fun handled(tool: String, taskId: String?) {
            toolLabel(tool, taskId)?.let { label -> update(runId) { it.copy(deskTool = label) } }
        }

        override fun finished(spoken: String, failure: String?, stopped: Boolean) {
            update(runId) { it.copy(deskReply = spoken, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done(spoken, null)) }
            if (!stopped) autoRead(runId)
        }
    }

    /** A report to the front desk: bring the task number (used when replying or catching up), followed by the changes in this task. */
    private fun noticeText(report: DeskReport): String {
        val head = "task_id ${report.event.taskId} · " + tr(R.string.desk_report_line, report.title, DeskNotifier.line(report.event))
        // Failure to complete: The progress confirmed before failure is submitted to the front desk so it can say what step has been accomplished
        val progress = (report.event as? DeskEvent.Failed)?.progress ?: return head
        return head + "\n" + progress
    }

    /** After the front desk adds a call, replies to, or cancels an existing task, the small tag on that line. */
    private fun toolLabel(name: String, taskId: String?): String? {
        val title = _ui.value.deskTasks.firstOrNull { it.taskId == taskId }?.title.orEmpty()
        return when (name) {
            DeskTools.ADD -> tr(R.string.desk_tool_added, title)
            DeskTools.ANSWER -> tr(R.string.desk_tool_answered, title)
            DeskTools.CANCEL -> tr(R.string.desk_tool_cancelled, title)
            else -> null
        }
    }

    private fun update(runId: String, change: (Exchange) -> Exchange) {
        synchronized(pendingText) { pendingText[runId]?.let { pendingText[runId] = change(it) } }
        _ui.update { ui ->
            if (ui.conversationId != conversationId) ui
            else ui.copy(exchanges = ui.exchanges.map { if (it.runId == runId) change(it) else it })
        }
    }

    /**
     * After the normal round is finished, the set will automatically read aloud; Stopped unread (a round of paused task paths is Cancelled and also not read).
     * Only assigned tasks, no spoken round of read: After migration, the reading entry will parse the model first for empty text, and if parsing fails, an error will be reported.
     * Reports are wrapped up on background threads; The deduplicate key is read and written in [ChatViewModel.scope] just like the task path, so switch back there to do it.
     */
    private fun autoRead(runId: String) {
        vm.scope.launch {
            val ui = _ui.value
            if (ui.conversationId != conversationId) return@launch
            ui.exchanges.firstOrNull { it.runId == runId && !it.deskReply.isNullOrBlank() }?.let(vm.live::maybeAutoRead)
        }
    }

    private fun remove(runId: String) = _ui.update { ui ->
        if (ui.conversationId != conversationId) ui else ui.copy(exchanges = ui.exchanges.filterNot { it.runId == runId })
    }

    private fun newRunId() = DeskTurn.RUN_PREFIX + UUID.randomUUID()

    companion object {
        /** The prefix for the front desk round (see [DeskTurn.RUN_PREFIX]): only used to recognize this round; no run records are available to view. */
        const val RUN_PREFIX = DeskTurn.RUN_PREFIX
    }
}
