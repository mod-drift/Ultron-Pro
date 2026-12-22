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

/** The chat page receives the three things required by the front desk, which are assembled by the app and replaced with fake ones for testing. */
class DeskChatDeps(
    /** The front desk where this session resides; the session record will be read when requested for the first time and adjusted in io. */
    val desk: (conversationId: String) -> FrontDesk,
    /** The front-end tool executor used by the chat page; [DeskWords] is given by the chat page (check that this paragraph is indeed typed by the user in this conversation, and hand over the entire sentence). */
    val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    /**
     * Create a new text frontend for this session based on the model in the current settings; if there is no model, it will be null (send it to stop and guide you to the model settings).
     * A new one is created for each round (reply, report), so if the model is changed in the settings, the new one will be used in the next sentence.
     */
    val brain: (conversationId: String, mainOverride: ModelChoice?) -> DeskBrain?,
    /** Title the first sentence of a conversation that has no title and has not been saved for one round (see [com.wangzan101.ultronpro.chat.ConversationTitler.ensure]). */
    val title: suspend (conversationId: String, first: String) -> Unit = { _, _ -> },
    /** The front desk shared with the external entrance (one reply queue for the same conversation); when it is null, create a copy of the chat page according to the above steps (for testing). */
    val turns: DeskTurns? = null,
)

/**
 * (a) The first layer between the chat page and the front desk, following the session on the screen: the taskboard for the session (cards and "in-progress" notes);
 * When the page is open, the foreground of this session is connected, and the background report is handled here; when the page is not available, it is not connected, and the report is left to Doudi (write back to the session, send notification), and no additional throttling is done here.
 */
internal class ChatDesk(private val vm: ChatViewModel, private val session: ChatSession, private val deps: DeskChatDeps) {
    private val _ui = session._ui
    private val turns = deps.turns ?: DeskTurns(vm.store, deps.executor, deps.title, vm.scope, vm.io)
    private val lines = HashMap<String, DeskChatOps>()
    private val _pendingTitles = MutableStateFlow<Map<String, String>>(emptyMap())
    val pendingTitles = _pendingTitles.asStateFlow()
    private val shown = MutableStateFlow(false)
    private val children = ConcurrentHashMap<String, Boolean>()

    /** Whether the chat page is on the screen (the interface is reported according to the life cycle); by default, if it is not present, the report will be left to the bottom. */
    fun pageShown(value: Boolean) {
        shown.value = value
    }

    /** The page is open, and this conversation is on the screen. */
    fun showing(conversationId: String) = shown.value && _ui.value.conversationId == conversationId

    /**
     * This session is picked up by the front desk. The dialogue of the subtask sent by the front desk ([com.wangzan101.ultronpro.chat.ConversationStore.deskParent]) does not start a new front desk:
     * The words typed there still speak directly to its task (interject when running, answer when waiting for an answer, open a new one when empty). New conversations that have not yet been numbered will be picked up by the front desk.
     * Whether or not the sub-dialogue is determined when dispatched is recorded once.
     */
    fun handles(conversationId: String?): Boolean =
        conversationId == null || !children.getOrPut(conversationId) { vm.store.deskParent(conversationId) != null }

    /** Sessions of the same generation share the same entry. When the number is reused after deletion, the old entry will not be used even if the deletion notice has not yet arrived. */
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

    /** The sidebar uses the first original message to be replied to to identify the chat that has not yet been completed. The end of the old generation cannot change it. */
    fun pendingTitleChanged(conversationId: String, line: DeskChatOps, title: String?) = synchronized(lines) {
        if (lines[conversationId] === line) {
            _pendingTitles.update { if (title == null) it - conversationId else it + (conversationId to title) }
        }
    }

    /** When confirming deletion, the text waiting for reply will be discarded, and batch deletion will not wait for its turn to clean up the files. */
    fun discardTextReplies(conversationId: String) {
        val line = synchronized(lines) { lines[conversationId] }
        line?.discardTextReplies()
    }

    /** Connect the text replies (including queued messages) that have not been written into the history; [tracked] are the remaining lines on the screen that have not been matched into the history. */
    fun withPendingReplies(conversationId: String, saved: List<Exchange>, tracked: List<Exchange> = emptyList()): List<Exchange> {
        val line = synchronized(lines) { lines[conversationId] } ?: return saved + tracked
        val pending = line.pendingReplies()
        if (pending.isEmpty() || line.epoch != vm.store.epoch(conversationId)) return saved + tracked
        // The call-back process was discontinued after writing and two copies of the history could be obtained at the same time.
        val savedIds = saved.mapTo(HashSet()) { it.runId }
        val pendingIds = pending.mapTo(HashSet()) { it.runId }
        val merged = saved.toMutableList()
        for (reply in pending) {
            if (reply.runId in savedIds) continue
            // As in the case of the drop-off, insert it back at the time of the statement and keep the order already in the list at the same time.
            val after = merged.indexOfLast { (it.timeMs ?: Long.MIN_VALUE) <= reply.startedAt }
            merged.add(after + 1, reply)
        }
        return merged + tracked.filterNot { it.runId in pendingIds }
    }

    /** There is an option clicked on the question card: the original words are directly returned to the task [taskId] dispatched by this session on the screen, without going through the front-end model. */
    fun answer(taskId: String, words: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).answer(taskId, words) }
    }

    /** Click Stop on the progress bar or question card: Stop the task [taskId] dispatched by this session on the screen. */
    fun cancel(taskId: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).cancel(taskId) }
    }

    /** The stop key of the input box: Stops everything on the screen that the front desk sent out and is still running if the front desk has not finished replying to this session. */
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
        // Only the old entrance is dropped, and do not disconnect the new call with the duplicate number and its stop button. The backstage task does not touch.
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
        // The dialogue between the children is not a front desk, nor is it connected
        if (!withContext(vm.io) { handles(id) }) return@coroutineScope
        val desk = withContext(vm.io) { deps.desk(id) }
        val surface = line(id)
        var handle: AutoCloseable? = null
        try {
            // The page is open and the front desk is open; the other entrances (e.g., the call) are not being robbed, it's broken, empty and then retakes
            if (attach) launch { desk.attached.collect { if (it == null) handle = desk.attach(surface) } }
            // Look with the interface: the panel was empty when the dialogue re-engineered, and the number was still to be filled
            combine(desk.active, _ui) { views, _ -> views }.collect { views ->
                _ui.update { if (it.conversationId == id && it.deskTasks != views) it.copy(deskTasks = views) else it }
            }
        } finally {
            handle?.close()
        }
    }
}

/**
 * A session front desk in the chat page: a user typed to the front desk of the session ([DeskLine], shared with external entrance), which returns a section of the question flowed into the answer
 * ([Exchange.deskReply]), the dispatched tasks are hung into cards under the same round ([Exchange.deskTasks]).
 * When there are changes in the background and this session is open on the page, the front desk will say something and save it as a line `desk_report`; when the page is not there, it will return false and leave it to the divulge.
 *
 * Replies and reports come one by one (reply to the next sentence only after replying to the previous sentence, see [DeskLine.queue]): the input box can still be sent while the front desk is still replying, and the sent one will be queued at the back, and the dispatch order will not be lost due to rush to talk.
 * A sentence with attachments is directly dispatched into a new task ([sendFiles]) without going through the front-end model.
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

    /** The conversation generation of the front desk used by this entry; replace it with a new entry ([ChatDesk.line]) when deleting and reusing the number. */
    val epoch: Long get() = line.epoch

    /** If the reply has not been completed (including reports, queued replies) and attachment distribution; the stop key of the input box will be stopped together. */
    private val replies = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()
    private val textReplies = ConcurrentHashMap.newKeySet<Job>()

    /** The text sent will stay at the entrance of this generation of dialogue in the order of sending. When switching away, the reply fragment will continue to be recovered and released after the reply coroutine is completed. */
    private val pendingText = linkedMapOf<String, Exchange>()

    fun pendingReplies(): List<Exchange> = synchronized(pendingText) { pendingText.values.toList() }

    private class Stopped : CancellationException("Chat stopped")

    /** Stop the front-end work of this session and do not cancel the report delivery cycle of the permanent front-end. */
    fun stopReplies() { replies.toList().forEach { it.cancel(Stopped()) } }

    /** Invalidate the queuing round first, and then cancel the model; tasks that have been dispatched are still processed by the original deletion process. */
    fun discardTextReplies() {
        synchronized(pendingText) {
            pendingText.clear()
            page.pendingTitleChanged(conversationId, this, null)
        }
        // Returns may end at the same time; toList will be the first item after reading the size of 1.
        textReplies.toTypedArray().forEach { it.cancel() }
    }

    private fun acceptsReply(runId: String): Boolean =
        synchronized(pendingText) { runId in pendingText } && epoch == vm.store.epoch(conversationId)

    private fun <T : Job> tracked(job: T): T = job.also {
        replies += job
        job.invokeOnCompletion { replies -= job }
    }

    /** Attachments are also sent this time when they are still being imported into the current session and have not yet been assigned to subtasks. */
    fun trackAttachmentImport(job: Job) { tracked(job) }

    /**
     * LDKL is to be handed over to the receptionist: immediately add a line of user bubbles and "thinking" and respond in the backstage.
     * If there is no model configured, it will not be sent. It will be stopped on the interface and guided to model settings, and false will be returned.
     * Edit resend [beforeSend] to be executed after finding the model used this time, and will not be sent if the old round fails.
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
            // Line up in the order in which you are sent; stop only canceling your reply and not cancel your position waiting to drop the library.
            withContext(NonCancellable) {
                line.queue.withLock {
                    var answering = false
                    try {
                        // The model is still active in the original context where it can be cancelled.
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
            // Stopped in the queue and haven’t started replying yet: This round is also over, don’t keep spinning in circles
            if (cause != null) update(runId) { if (it.status == ExchangeStatus.Working) it.copy(status = ExchangeStatus.Done(it.deskReply.orEmpty(), null)) else it }
            synchronized(pendingText) {
                pendingText.remove(runId)
                page.pendingTitleChanged(conversationId, this, pendingText.values.firstOrNull()?.goal)
            }
        }
        return true
    }

    /**
     * The message with the attachment: [goal] is a [text] plus file line, which is already in the working area of this session (the bubble and "re-examine" is here).
     * Without going through the front-end model (the front-end tool does not accept files), it is directly dispatched as a new background task: the file is copied into its sub-session, and the card is hung under this round.
     * There's no running the same thing, so the input box doesn't get busy. [title] is the title on the card.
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
        // Enter the protection of finally before sending back, and the user sentence will be saved as soon as you stop.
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
                    // Stop attachment preparation but also finish it; the task number that has been dispatched cannot be lost due to waiting for the reply lock.
                    line.queue.withLock { line.persist(Turn(goal, "", DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks)) }
                }
            }
        })
    }

    /**
     * Copy the files in the workspace of this session into the workspace of the child session [child]; if one file is not copied, the entire file will not be sent (returns null).
     * This batch of files has been imported according to the upper limit of a single file, and the total amount is at least the total size when they are imported; when the total is less than the default total, the remaining quota is still used to copy other historical attachments.
     */
    private suspend fun copyFiles(child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val workspace = vm.branchWorkspace ?: return null
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = workspace.copyInboxForRetry(conversationId, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    /**
     * The page is open to report on the session. Start, queue, progress is visible in real time in the progress bar, and you have to deal with the problem card in the conversation, without saying another sentence;
     * If it is completed, write the complete result of the backend as a one-line report, and if it stops, write the original text of the task rewrite as one line, without being relayed by the front-end model; if it is not completed, the front-end will tell you (the reason, what has been done, next step) and write a one-line report.
     * If the page is not there, no model is configured, and the front desk says nothing, return false (leave it to Doudi); when the front desk says it failed, remove this line, throw it, and leave it to Doudi.
     * The stop button only stops the sentence that the front desk said: write down part of what is said, and leave the unsaid word to the bottom; the original text of the finished result will not be modeled and will not be canceled with the stop.
     */
    override suspend fun deliver(report: DeskReport): Boolean {
        if (!page.showing(conversationId)) return false
        when (val event = report.event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress,
            is DeskEvent.NeedsAnswer, is DeskEvent.NeedsAction -> return true
            // When you're locked, you're gonna stop the results from talking or turning into a loop, so you're not going to [replies]
            is DeskEvent.Succeeded -> return line.queue.withLock { result(event.taskId, DeskNotifier.rowText(report).orEmpty()) }
            // Stopped: The original text of the task rewriting instructions is written in one line, and it is not paraphrased by the front-end model just like it is done.
            is DeskEvent.Cancelled -> return event.note?.let { note -> line.queue.withLock { result(event.taskId, note) } } ?: true
            else -> Unit
        }
        return supervisorScope {
            var kept = false
            // The separate reporting of independence cannot stop the FrontDesk-based delivery agreement.
            val reply = tracked(async(start = CoroutineStart.LAZY) { notice(report) { kept = true } })
            try {
                reply.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (e is Stopped) kept else throw e
            }
        }
    }

    /** If it fails, let the front desk say something; when you stop, write down part of it and call [kept]. */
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

    /** The original text of the completed results is written in one line (if the page is changed, it will not be written, return false and leave it to the divination). */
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
            // Document cards, small-application cards, photographs and audio and video: Read the session to go to IO, not to block the results, or to stop throwing them away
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

    /** Where did the front desk say and what was sent in this round, enter [runId] to ask and answer. */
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

    /** A report to the front desk: bring the task number (used when it needs to reply or make up for the conversation), followed by the changes to the task this time. */
    private fun noticeText(report: DeskReport): String {
        val head = "task_id ${report.event.taskId} · " + tr(R.string.desk_report_line, report.title, DeskNotifier.line(report.event))
        // Not done: it's only after the progress confirmed before failure that it's given to the front desk
        val progress = (report.event as? DeskEvent.Failed)?.progress ?: return head
        return head + "\n" + progress
    }

    /** The small label on the line after the front desk adds, replies, or cancels an existing task. */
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
     * The round that is normally finished will be read aloud automatically according to the setting; the round that is stopped will not be read (the round that is stopped in the task path is Canceled and will not be read).
     * A round that only assigns tasks but does not speak will not be read: the migrated reading entrance will also parse the reading model first for empty text, and an error will be reported if the parsing fails.
     * The report is completed on the background thread; the deduplication key and the task path are read and written in [ChatViewModel.scope], so switch back there and do it again.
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
        /** The number prefix of the front round (see [DeskTurn.RUN_PREFIX]): only used to identify this round, there is no running record to see. */
        const val RUN_PREFIX = DeskTurn.RUN_PREFIX
    }
}
