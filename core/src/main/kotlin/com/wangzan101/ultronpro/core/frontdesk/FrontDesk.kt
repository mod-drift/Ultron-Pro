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

/** The stage in which a task is considered by the receptionist. */
enum class DeskTaskPhase { Running, Queued, NeedsYou, Done, Failed, Cancelled }

/** A step taken in a mission. Actions actually performed are carried in the current round [actionStep], and if they fail, there is a reason in [text]. */
data class DeskStep(val text: String, val atMs: Long, val failed: Boolean = false, val actionStep: Int? = null)

/**
 * A task is waiting for the user to do at this moment: [action] is asking a question when it is null ([[prompt], [[options] are optional when not null);
 * Otherwise, the user must take action (confirm, take over, ensure prerequisites are met), and [prompt] is the explanation given by the task (which may not be available). [prompt] is the original text, neither stripped nor cut out.
 */
data class DeskNeed(val prompt: String?, val options: List<String>? = null, val action: ActionKind? = null)

/**
 * A task listed at the front desk: [line] is the current sentence, [position] is the position in the queue (starting from 1).
 * [goal] is the original message passed to the backend; [startedAt] is the moment you start doing it (null when queuing); [steps] is every step taken up to this moment
 * (Don't miss a single step, the latest is at the end); [need] is something waiting for you to do while you are handling it; [updatedAt] is the most recent moment of change.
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
    /** The conversation occupying the phone while waiting for the seat: tap this line to jump over; Null when not waiting for a seat. */
    val jumpTo: String? = null,
    /** The cards only list actual actions; The task board's [steps] also contains the progress reported by the task itself and the questions it has asked. */
    val actions: List<DeskStep> = emptyList(),
)

/**
 * A session resident front end: subscribe to each task it sends by task number, and add changes worth mentioning (see [DeskEvents], [[ReportPolicy])
 * Line up in order of occurrence, handing each item one by one to the next entrance at this moment [DeskSurface]]; If no entry is online, hand it over to [DeskSink].
 * The front desk does not speak or hold models: how to say it is up to each entrance.
 *
 * Delivery rules: Only one item is sent at a time; only after the previous one is delivered (after the entrance has finished speaking) will the next one be delivered; When the entrance was interrupted halfway, this route was handed over to the entrance that was replaced later,
 * If there are no new entrances, hand them over to the sink, delivering only once per bar.
 */
class FrontDesk(
    private val conversationId: String,
    private val scope: CoroutineScope,
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val policy: ReportPolicy,
    private val sink: DeskSink,
    /** Clocks used to record every step; Replace the test with a fake one. */
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val reports = Channel<DeskReport>(Channel.UNLIMITED)
    private val tracked = HashSet<String>()
    private val views = MutableStateFlow<List<DeskTaskView>>(emptyList())

    private val current = MutableStateFlow<DeskSurface?>(null)
    private val surface: DeskSurface? get() = current.value

    /** The entrance that follows at this moment; The entry is null after disconnection. Other entry points can be connected when they become available without grabbing the ones currently in use (such as calls). */
    val attached: StateFlow<DeskSurface?> = current.asStateFlow()

    /** The tasks and stages assigned by the front desk in this dialogue are arranged in order of assignment; The ending remains in the list and marked as the corresponding final state. */
    val active: StateFlow<List<DeskTaskView>> = views.asStateFlow()

    init {
        scope.launch { for (report in reports) deliver(report) }
    }

    /** Connect to the previous entry (replacing the previous one); Closing the return handle disconnects the device, and the subsequent report is handed over to sink. */
    fun attach(surface: DeskSurface): AutoCloseable {
        current.value = surface
        return AutoCloseable { current.compareAndSet(surface, null) }
    }

    /** Start following a newly assigned task (the ledger is already recorded by the dispatcher when assigning the order); The same item is only marked once; unfamiliar numbers are ignored. */
    fun track(taskId: String, title: String) {
        follow(taskId, title, report = true)
    }

    /** This task is not in the follow-up at this frontline (it was handed over after dispatch or picked up when restarting the conversation). */
    fun tracks(taskId: String): Boolean = synchronized(tracked) { taskId in tracked }

    /**
     * Users directly answer the question this task is asking on the interface (by clicking an option on the question card); The front desk doesn't recognize the mission.
     * Have you accepted the return task?
     */
    fun answer(taskId: String, words: String): Boolean = tracks(taskId) && tasks.answer(taskId, words)

    /** The user clicked to stop this task on the interface; The front desk doesn't recognize the mission. Return and stop. */
    fun cancel(taskId: String): Boolean = tracks(taskId) && tasks.cancel(taskId)

    /**
     * When the session is reopened, it picks up previously assigned tasks: restoring the ledger, resubscribing to those still running, and only reporting subsequent changes;
     * For those already closed, only the final state is marked and no longer reported.
     */
    fun restore(entries: List<DeskTaskEntry>) {
        for (entry in entries) {
            if (ledger.get(entry.taskId) == null) ledger.add(entry)
            follow(entry.taskId, entry.title, report = false)
        }
    }

    /** When [report] is false, the current state is only used to mark the stage and is not treated as a change report (this was already mentioned when retained). */
    private fun follow(taskId: String, title: String, report: Boolean) {
        val states = tasks.state(taskId) ?: return
        synchronized(tracked) { if (!tracked.add(taskId)) return }
        val current = states.value
        updateView(taskId, title, current)
        // When the end is closed upon return, only the final state is marked; Those who were just dispatched and finished (quickly failed) reported this as usual.
        if (!report && current is TaskState.Terminal) return
        scope.launch {
            var previous: TaskState? = if (report) null else current
            // Only after queuing do they say "It's started": the order assignment starts immediately, and the result already tells the user it's processing. Repeating it again is redundant.
            var queued = phaseOf(taskId, current) == DeskTaskPhase.Queued
            // Even when registering or not doing any work, the status is still collected as usual. Once the final state is received, the two streams running this time stop.
            val activity = tasks.actions(taskId).onStart { emit(emptyList()) }.distinctUntilChanged()
            val updates = states.combine(activity) { state, steps -> state to steps }
            updates.transformWhile { emit(it); it.first !is TaskState.Terminal }.collect { (next, actions) ->
                val classified = DeskEvents.classify(taskId, previous, next)
                updateView(taskId, title, next, previous, actions)
                previous = next
                // Stop, Didn't Complete: Wait until the task is completed and bring back this chat together (the final state on the card has already been marked)
                val event = when (classified) {
                    is DeskEvent.Cancelled -> classified.copy(note = tasks.closingNote(taskId, TaskState.Cancelled)?.trim()?.ifBlank { null })
                    is DeskEvent.Failed -> classified.copy(progress = (next as? TaskState.Terminal)?.let { tasks.closingNote(taskId, it) }?.trim()?.ifBlank { null })
                    else -> classified
                }
                val wasQueued = queued
                if (phaseOf(taskId, next) == DeskTaskPhase.Queued) queued = true
                // Even the unsaid "start" still goes through the reporting rules, and the quiet period starts from the start, so the progress is not immediately reported immediately.
                val say = event != null && policy.shouldReport(event) && (event !is DeskEvent.Started || wasQueued)
                if (say) reports.trySend(DeskReport(event!!, title))
            }
        }
    }

    /** Newly dispatched and not yet taken over by task service (Idle): Not in the start queue means starting, not considered queue (otherwise, the card flashes "Queued," and the front desk will still queue). */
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
            // The two streams are indeterminate: the execution result is more specific than the tool name of the same round, but it cannot overshadow what is being done in the next round.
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
                // The current progress already written is still in the end, and belated actions are made up for it before it.
                report != null && report.text == line && line != last?.text -> history.dropLast(1) + added + report
                // Newly reported actions are recorded only once when actually completed, and several consecutive identical actions are retained separately.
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
            // At the start of a task, the person behind you will move forward, and the entire queue will be reclaimed each time.
            replaced.map { it.copy(position = if (it.state == DeskTaskPhase.Queued) tasks.queuePosition(it.taskId) else null) }
        }
    }

    /** The tasks waiting for you to handle when you need to handle them; Null when not waiting for you. The instructions are in the original text (read the entire question card; leave the options and names in quotation marks intact). */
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
                // The front desk exits as usual when it is taken away; Otherwise, the entry point is interrupted by the user, and this message will be sent elsewhere.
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
            // Only the failure to write the bottom line is to lose this item; the submission process must not stop and all subsequent reports are lost.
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

/** What kind of task does the front desk view at this moment (in progress, queued, requiring you to handle, finished, not completed, canceled); The taskboard and phone front desk share this set. */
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
