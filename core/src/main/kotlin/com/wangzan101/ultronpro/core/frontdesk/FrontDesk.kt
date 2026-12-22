package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.RunProgress
import com.wangzan101.ultronpro.core.agent.TaskState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The stage of a task in the eyes of the front desk. */
enum class DeskTaskPhase { Running, Queued, NeedsYou, Done, Failed, Cancelled }

/** The step taken by a task. The actual action taken is recorded in the current round [actionStep], and when it fails, there is a reason in [text]. */
data class DeskStep(val text: String, val atMs: Long, val failed: Boolean = false, val actionStep: Int? = null)

/**
 * A task is waiting for the user to do something at the moment: [action] is asking a question when it is null ([prompt], [options] when it is not empty, it is several optional items);
 * Otherwise, the user is required to take action (confirm, take over, and satisfy the preconditions). [prompt] is the instructions given by the task (maybe none). [prompt] is the original text, neither stripped nor cut.
 */
data class DeskNeed(val prompt: String?, val options: List<String>? = null, val action: ActionKind? = null)

/**
 * A task listed at the front desk: [line] is the current sentence, [position] is the position in the queue (starting from 1).
 * [goal] is the original words given to the backend; [startedAt] is the time when it started (null when queuing); [steps] is every step taken up to this moment
 * (Don’t lose a step, the latest one is at the end); [need] is what is waiting for you to do when you want to deal with it; [updatedAt] is the latest time when there was a change.
 */
data class DeskTaskView(
    val taskId: String,
    val title: String,
    val state: DeskTaskPhase,
    val line: String?,
    val position: Int?,
    val goal: String? = null,
    val startedAt: Long? = null,
    val steps: List<DeskStep> = emptyList(),
    val need: DeskNeed? = null,
    val updatedAt: Long = 0L,
    /** The conversation occupying the mobile phone while waiting for a seat: click this line to skip; it is null when not waiting for a seat. */
    val jumpTo: String? = null,
    /** The card only lists what has actually been done; [steps] on the task board also includes the progress and questions reported by the task itself. */
    val actions: List<DeskStep> = emptyList(),
)

/**
 * A permanent desk for a session: subscribe to the missions it sends by task number, making a change worth telling (see [DeskEvents], [ReportPolicy])
 * Arrange them in a queue according to the order of occurrence, and hand them over to the next entrance [DeskSurface] one by one; when there is no entrance online, hand it over to [DeskSink].
 * The front desk does not speak or hold models: it is up to each entrance to decide.
 *
 * Delivery rules: Only one delivery is sent at the same time, and the next one is not delivered until the previous one is delivered (the entry is finished); when the entry is interrupted in the middle of the entry, this delivery will be handed over to the next entry.
 * If there is no new entry, it will be handed over to the sink, and each entry will only be delivered once.
 */
class FrontDesk(
    private val conversationId: String,
    private val scope: CoroutineScope,
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val policy: ReportPolicy,
    private val sink: DeskSink,
    /** The clock used to record the time of each step; replace it with a fake one for testing. */
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val reports = Channel<DeskReport>(Channel.UNLIMITED)
    private val tracked = HashSet<String>()
    private val views = MutableStateFlow<List<DeskTaskView>>(emptyList())

    private val current = MutableStateFlow<DeskSurface?>(null)
    private val surface: DeskSurface? get() = current.value

    /** The entry that is connected at this moment; it will be null after the entry is disconnected. Other entrances can be connected accordingly when they become available, so as not to grab the ones that are in use (such as calls). */
    val attached: StateFlow<DeskSurface?> = current.asStateFlow()

    /** The tasks assigned by the front desk of this dialogue and their respective stages are arranged in order of dispatch; the completed tasks are left in the list and marked as the corresponding final state. */
    val active: StateFlow<List<DeskTaskView>> = views.asStateFlow()

    init {
        scope.launch { for (report in reports) deliver(report) }
    }

    /** Connect an entry (replace the one connected before); close the returned handle to disconnect, and subsequent reports will be handed over to the sink. */
    fun attach(surface: DeskSurface): AutoCloseable {
        current.value = surface
        return AutoCloseable { current.compareAndSet(surface, null) }
    }

    /** Start following a task that has just been dispatched (the account book has been recorded by the dispatching party when dispatching the order); only follow the same task once, and ignore numbers that are not recognized. */
    fun track(taskId: String, title: String) {
        follow(taskId, title, report = true)
    }

    /** This task is not in the follow-up of this front desk (it was handed over to it after being sent, or it was picked up when the session was reopened). */
    fun tracks(taskId: String): Boolean = synchronized(tracked) { taskId in tracked }

    /**
     * The user directly answers the question asked by this task on the interface (clicks an option on the question card); the task that is not returned to the front desk will not be recognized.
     * Return to whether the task has been accepted.
     */
    fun answer(taskId: String, words: String): Boolean = tracks(taskId) && tasks.answer(taskId, words)

    /** The user clicks to stop this task on the interface; the task does not return to the front desk and is not recognized. Did the return stop? */
    fun cancel(taskId: String): Boolean = tracks(taskId) && tasks.cancel(taskId)

    /**
     * When the session is reopened, take back the previously assigned tasks: make up the ledger, re-subscribe if it is still running, and only report subsequent changes;
     * For those that have been completed, only the final state will be marked and will not be reported again.
     */
    fun restore(entries: List<DeskTaskEntry>) {
        for (entry in entries) {
            if (ledger.get(entry.taskId) == null) ledger.add(entry)
            follow(entry.taskId, entry.title, report = false)
        }
    }

    /** When [report] is false, the current status is only used to mark the stage and is not regarded as a change report (this has already been said when picking up). */
    private fun follow(taskId: String, title: String, report: Boolean) {
        val states = tasks.state(taskId) ?: return
        synchronized(tracked) { if (!tracked.add(taskId)) return }
        val current = states.value
        updateView(taskId, title, current)
        // Only the final mark, which was closed at the time of the return, was reported as usual in the case of the last (which soon failed).
        if (!report && current is TaskState.Terminal) return
        scope.launch {
            var previous: TaskState? = if (report) null else current
            // The line says "start": the pie starts on the spot, the results of the pie sheet already tell the user that it's working, and repeat it again.
            var queued = phaseOf(taskId, current) == DeskTaskPhase.Queued
            // When you register, you do not do anything. You stop running with two streams.
            val activity = tasks.actions(taskId).onStart { emit(emptyList()) }.distinctUntilChanged()
            val updates = states.combine(activity) { state, steps -> state to steps }
            updates.transformWhile { emit(it); it.first !is TaskState.Terminal }.collect { (next, actions) ->
                val classified = DeskEvents.classify(taskId, previous, next)
                updateView(taskId, title, next, previous, actions)
                previous = next
                // Stop, failed: wait for the task to be completed and bring it back to this chat (the final state on the card has been marked first)
                val event = when (classified) {
                    is DeskEvent.Cancelled -> classified.copy(note = tasks.closingNote(taskId, TaskState.Cancelled)?.trim()?.ifBlank { null })
                    is DeskEvent.Failed -> classified.copy(progress = (next as? TaskState.Terminal)?.let { tasks.closingNote(taskId, it) }?.trim()?.ifBlank { null })
                    else -> classified
                }
                val wasQueued = queued
                if (phaseOf(taskId, next) == DeskTaskPhase.Queued) queued = true
                // The "start" of the story goes through the reporting rules, and the quiet period of progress begins at the beginning and does not follow the first line.
                val say = event != null && policy.shouldReport(event) && (event !is DeskEvent.Started || wasQueued)
                if (say) reports.trySend(DeskReport(event!!, title))
            }
        }
    }

    /** The first mission was not taken over by the Idle: it is not starting in the line of departure, but rather not as a line of departure (or the card is being "queued" and the front desk is still waiting). */
    private fun phaseOf(taskId: String, state: TaskState): DeskTaskPhase =
        if (state == TaskState.Idle && tasks.queuePosition(taskId) == null) DeskTaskPhase.Running else deskPhaseOf(state)

    private fun updateView(
        taskId: String, title: String, state: TaskState, previous: TaskState? = null, actions: List<DeskStep> = emptyList(),
    ) {
        val now = clock()
        val current = lineOf(state)
        val need = needOf(state)
        views.update { list ->
            val phase = phaseOf(taskId, state)
            val old = list.firstOrNull { it.taskId == taskId }
            val moving = phase == DeskTaskPhase.Running || phase == DeskTaskPhase.NeedsYou
            // The order of the two streams is uncertain: the execution result is more specific than the tool name in the same round, but cannot overshadow what is being done in the next round.
            val added = actions.drop(old?.actions?.size ?: 0)
            val last = actions.lastOrNull()
            val line = when {
                state !is TaskState.Running -> current
                state.mcpConnector != null || state.progress is RunProgress.WaitingForApp -> current
                state.tool != null && last?.actionStep == state.step -> last.text
                current != null -> current
                added.isNotEmpty() -> added.last().text
                previous is TaskState.Running -> old?.line
                else -> null
            }
            val history = old?.steps.orEmpty()
            val report = history.lastOrNull()?.takeIf { it.actionStep == null }
            val recorded = when {
                added.isEmpty() -> history
                // The current progress that has been written is still final, and the late action is before it.
                report != null && report.text == line && line != last?.text -> history.dropLast(1) + added + report
                // The reported actions are recorded only once when they are actually completed, and several of the same actions are kept in each case.
                report?.text == added.first().text -> history.dropLast(1) + added
                else -> history + added
            }
            val steps = if (moving && line != null && recorded.lastOrNull()?.text != line) recorded + DeskStep(line, now) else recorded
            val startedAt = old?.startedAt ?: now.takeIf { phase != DeskTaskPhase.Queued }
            val changed = old == null || old.state != phase || old.line != line || old.need != need || added.isNotEmpty()
            val view = DeskTaskView(
                taskId, title, phase, line, null,
                goal = old?.goal ?: ledger.get(taskId)?.words?.ifBlank { null },
                startedAt = startedAt, steps = steps, need = need,
                updatedAt = if (changed) now else old!!.updatedAt,
                jumpTo = (state as? TaskState.Held)?.reason?.takeIf { it.waitingSeat }?.ref,
                actions = actions,
            )
            val replaced = if (old != null) list.map { if (it.taskId == taskId) view else it } else list + view
            // When a task starts, the queue behind it will be moved forward, and the queue position will be retaken as a whole every time.
            replaced.map { it.copy(position = if (it.state == DeskTaskPhase.Queued) tasks.queuePosition(it.taskId) else null) }
        }
    }

    /** What is waiting for you to do when you want to handle it; null when not waiting for you. The instructions are from the original text (read the entire question card, and leave all the options and names in quotation marks). */
    private fun needOf(state: TaskState): DeskNeed? = when (state) {
        is TaskState.WaitingInput -> DeskNeed(state.prompt.trim().ifBlank { null }, state.options?.takeIf { it.isNotEmpty() })
        is TaskState.WaitingConfirmation -> DeskNeed(deskLine(tasks.confirmationPrompt(state.request)), action = ActionKind.Confirm)
        is TaskState.WaitingTakeover -> DeskNeed(state.message.trim().ifBlank { null }, action = ActionKind.Takeover)
        is TaskState.Held -> if (state.reason.needsYou) DeskNeed(state.reason.why.trim().ifBlank { null }, action = ActionKind.Prerequisite) else null
        else -> null
    }

    private suspend fun deliver(report: DeskReport) {
        var interrupted: DeskSurface? = null
        while (true) {
            val target = surface?.takeIf { it !== interrupted }
            if (target == null) {
                record(report)
                return
            }
            try {
                if (!target.deliver(report)) record(report)
                return
            } catch (e: CancellationException) {
                // The front desk exits when it is taken away; otherwise the entrance is interrupted by the user and this is sent back to another location.
                currentCoroutineContext().ensureActive()
                interrupted = target
            } catch (e: Exception) {
                record(report)
                return
            }
        }
    }

    private suspend fun record(report: DeskReport) {
        try {
            sink.record(conversationId, report)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // If the write-down fails, only this one will be lost. The delivery coroutine cannot be stopped and all subsequent reports will be lost.
        }
    }

    private fun lineOf(state: TaskState): String? = when (state) {
        is TaskState.Running -> deskLine(tasks.runningLine(state))
        is TaskState.Held -> if (state.reason.queued) null else deskLine(state.reason.why)
        is TaskState.WaitingInput -> deskLine(state.prompt)
        is TaskState.WaitingTakeover -> deskLine(state.message)
        is TaskState.Succeeded -> deskLine(state.answer)
        is TaskState.Failed -> deskLine(state.reason)
        else -> null
    }
}

/** What kind of task is the front desk seeing at the moment (doing, queued, asking you to handle, completed, not completed, canceled); the task board and the phone front desk share this set. */
fun deskPhaseOf(state: TaskState): DeskTaskPhase = when (state) {
    TaskState.Idle -> DeskTaskPhase.Queued
    is TaskState.Running -> DeskTaskPhase.Running
    is TaskState.Held -> when {
        state.reason.queued -> DeskTaskPhase.Queued
        state.reason.needsYou -> DeskTaskPhase.NeedsYou
        else -> DeskTaskPhase.Running
    }
    is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> DeskTaskPhase.NeedsYou
    is TaskState.Succeeded -> DeskTaskPhase.Done
    is TaskState.Failed -> DeskTaskPhase.Failed
    TaskState.Cancelled -> DeskTaskPhase.Cancelled
}
