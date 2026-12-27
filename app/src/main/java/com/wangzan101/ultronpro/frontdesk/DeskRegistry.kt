package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.AndroidBranchWorkspace
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.RetryAttachmentStatus
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.frontdesk.DeskBackground
import com.wangzan101.ultronpro.core.frontdesk.DeskLedger
import com.wangzan101.ultronpro.core.frontdesk.DeskSink
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskEntry
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPort
import com.wangzan101.ultronpro.core.frontdesk.DeskToolExecutor
import com.wangzan101.ultronpro.core.frontdesk.DeskWords
import com.wangzan101.ultronpro.core.frontdesk.FrontDesk
import com.wangzan101.ultronpro.core.frontdesk.ReportPolicy
import com.wangzan101.ultronpro.core.frontdesk.deskBackground
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.miniapp.MiniApps
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import com.wangzan101.ultronpro.task.TaskRun
import com.wangzan101.ultronpro.task.TaskService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/** Copy files from the foreground session [parent] workspace inbox/ into the subsession [child], and return the copied (sandbox path, bytes). */
internal suspend fun carryInboxFiles(workspace: AndroidBranchWorkspace, parent: String, child: String): List<Pair<String, Long>> =
    workspace.copyWholeInbox(parent, child)
        .filter { it.status == RetryAttachmentStatus.COPIED && it.sizeBytes != null }
        .map { it.path to it.sizeBytes!! }

/**
 * Each session has one permanent frontend, numbered by session number: when building, retrieve previously assigned tasks from the `deskTasks` recorded in the session.
 * Each entry point (chat page, voice call ......) From here, you get the same foreend, its tool executor, and the background before each model adjustment; After deleting the session, its frontend is also closed.
 * Each foreend runs within its own [SupervisorJob] scope; an error in one foreground coroutine does not affect others.
 */
class DeskRegistry(
    private val conversations: ConversationStore,
    private val tasks: DeskTaskPort,
    private val sink: DeskSink,
    private val memory: suspend (String) -> String?,
    /** User mini apps, each line with a name and purpose (arranged by the user's sentence); No, the master switch is null when off. */
    private val miniApps: suspend (String) -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    context: CoroutineContext = Dispatchers.Default,
) {
    constructor(app: UltronProApp) : this(app, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private constructor(app: UltronProApp, scope: CoroutineScope) : this(
        app.conversations,
        AppDeskTaskPort(
            app.conversations,
            app.taskState.runs.map { list -> list.map { TaskRunDesk(app, it) } },
            { app.taskState.runs.value.map { TaskRunDesk(app, it) } },
            { words, child, brief -> TaskService.start(app, words, child, brief = brief) },
            // Total task limit: When starting a process, set by device. The task service publishes as soon as you decide whether to start or queue. Both sides see the same number (phone seats counted separately).
            { app.taskState.parallelLimit.value.max },
            scope,
            { tr(R.string.desk_task_not_started) },
            { tr(R.string.task_interrupted) },
            carryFiles = { parent, child -> runBlocking { carryInboxFiles(AndroidBranchWorkspace(app), parent, child) } },
            carryResult = { source, child -> runBlocking { DeskResultFiles.carry(app, app.conversations, source, child) } },
            documentsOf = { id -> DeskResultFiles.documents(app, app.conversations, id) },
            projectOf = app.workspaceResolver::projectIdOf,
            closing = app.taskState.closing,
            appLabel = { ConfirmationNotifier.appLabel(app, it) },
        ),
        DeskNotifier(app.conversations) { DeskNotifier.post(app, it) },
        AppDeskMemory(
            { app.memory.store().let { it.reloadIfNeeded(); it.items.value } },
        )::recall,
        miniApps = { said -> withContext(Dispatchers.IO) { MiniApps.get(app).deskIndex(said) } },
    )

    private val root = SupervisorJob()
    private val scope = CoroutineScope(root + context)

    private class Desk(val desk: FrontDesk, val ledger: DeskLedger, val scope: CoroutineScope)

    private val desks = HashMap<String, Desk>()

    init {
        scope.launch { conversations.deletions.collect(::forget) }
    }

    /** The front desk of this session; The first time is to build time and accept the task recorded in the conversation. */
    fun desk(conversationId: String): FrontDesk = entry(conversationId).desk

    /** The front desk for this session has already been established; Never built it as null (not for it when only looking at it). */
    fun existing(conversationId: String): FrontDesk? = synchronized(desks) { desks[conversationId]?.desk }

    /**
     * Provide a front-end tool executor for the entry: share the ledger with the front-end and assign assigned tasks to the front-end for follow-up.
     * [words] Provided by the entry (verify that this passage was indeed said by the user at this entrance, hand over the full sentence).
     */
    fun executor(conversationId: String, words: DeskWords): DeskToolExecutor {
        val entry = entry(conversationId)
        return DeskToolExecutor(tasks, entry.ledger, words, clock, conversationId) { entry.desk.track(it.taskId, it.title) }
    }

    /** Before each model adjustment, the front-end provides background: the task board for this session, the relevant memory of the sentence, and the user's small app. */
    fun background(conversationId: String): DeskBackground =
        deskBackground({ desk(conversationId).active.value }, memory, miniApps)

    /**
     * When running [runKey] ends with [[end], is there a frontwoman who is currently following this run and will say the ending (the page is open and spoken in chat,
     * A notification will be sent as a backup when you're not around). If so, the front desk is the only voice; the task no longer sends "Mission complete" by itself.
     * Not counted: another run directly opened in a subsession (port not with it), foreground session deleted (frontend removed), process restart but not reconnected,
     * Users cancel it themselves (the front desk doesn't mention it), and some haven't finished yet.
     */
    fun reportsEnding(runKey: String, end: TaskState): Boolean {
        if (end !is TaskState.Terminal || !ReportPolicy.saysEnding(end)) return false
        val taskId = tasks.followedTaskOf(runKey) ?: return false
        return synchronized(desks) { desks.values.any { it.desk.tracks(taskId) } }
    }

    /** Session deleted: Removed its foreground (no background tasks). */
    fun forget(conversationId: String) {
        val removed = synchronized(desks) { desks.remove(conversationId) } ?: return
        removed.scope.cancel()
    }

    private fun entry(conversationId: String): Desk {
        synchronized(desks) { desks[conversationId]?.let { return it } }
        val restored = restoredEntries(conversationId)
        val entry = synchronized(desks) {
            // When two entrances come at the same time, only the one that went in first is left behind.
            desks[conversationId]?.let { return it }
            val deskScope = CoroutineScope(scope.coroutineContext + SupervisorJob(root))
            val ledger = DeskLedger()
            Desk(FrontDesk(conversationId, deskScope, tasks, ledger, ReportPolicy(clock), sink, clock), ledger, deskScope)
                .also { desks[conversationId] = it }
        }
        // Return to read the session and don't take up this lock; The return process itself can be repeated, and getting to the front desk entrance first won't be affected.
        entry.desk.restore(restored)
        return entry
    }

    /**
     * Tasks remembered in the conversation and assigned by the front desk (in order of first appearance). Title is taken from the sub-session's title; if not, use the first sentence of the sub-session.
     * No more words from users in the order dispatch round; Original speech takes the first sentence of the session.
     */
    private fun restoredEntries(conversationId: String): List<DeskTaskEntry> {
        val firstSeen = LinkedHashMap<String, com.wangzan101.ultronpro.core.agent.Turn>()
        for (turn in conversations.turns(conversationId)) for (id in turn.deskTasks) firstSeen.putIfAbsent(id, turn)
        return firstSeen.map { (child, parentTurn) ->
            val first = conversations.turns(child).firstOrNull()
            val words = first?.userText.orEmpty()
            val title = conversations.title(child) ?: words.ifBlank { parentTurn.userText }
            DeskTaskEntry(child, title, words, first?.atMs ?: parentTurn.atMs ?: 0L)
        }
    }

}

/**
 * A quick note for tasks you are running: the local interjection: 'Accept the inbox (bring it next) or the next thing after the task is closed, it counts as accepted.'
 * The task has been stopped, the phrase is void, or not recorded at all to be considered confiscated. No remote append: that requires tasks to have an external MCP number; subtasks sent by the front desk do not.
 */
internal fun steerLocally(words: String, steer: (text: String, messageId: String) -> Unit, notes: () -> List<SteerNote>): Boolean {
    val id = UUID.randomUUID().toString()
    steer(words, id)
    return when (notes().firstOrNull { it.id == id }?.state) {
        null, SteerState.Cancelled, SteerState.Withdrawn -> false
        else -> true
    }
}

/** A task in the task service for frontend ports. */
private class TaskRunDesk(private val app: UltronProApp, private val run: TaskRun) : DeskRun {
    override val conversationId: String get() = run.conversationId
    override val key: String get() = run.key
    override val state: StateFlow<TaskState> get() = run.state
    override val activities get() = run.activities
    override val runId: String? get() = run.runId.value
    override fun steer(words: String): Boolean = steerLocally(words, run::steer) { run.steers.value }
    override fun answer(words: String) = TaskService.answer(app, words, run.key)
    override fun cancel() = TaskService.cancel(app, run.key)
}
