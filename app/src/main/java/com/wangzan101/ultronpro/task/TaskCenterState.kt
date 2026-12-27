package com.wangzan101.ultronpro.task

import android.graphics.Bitmap
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.remote.RemoteSteer
import com.wangzan101.ultronpro.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * What the user said in the same conversation while the task was in progress: [Pending] The task has just been sent and has not been sent yet, [Received] The task has been received in the inbox (processed in the next step),
 * [Joined] The model of the current task has been handed over, [Next] The task has ended, as the next thing, [Cancelled] Stopped or the remote interruption that was not used at the end of the current task, [Withdrawn] The user has withdrawn.
 */
enum class SteerState { Pending, Received, Joined, Next, Cancelled, Withdrawn }

/** Interjections that have not yet been handed over to the model (when the task ends here, it will be regarded as the next thing, and when it is stopped, it will be discarded). */
val SteerState.unconsumed: Boolean get() = this == SteerState.Pending || this == SteerState.Received

/**
 * [interrupted] are the words that the user has seen in the reply after the interruption was removed; [finished] are the words that were displayed before the interruption was handed over to the model.
 * Both are displayed above the inset; null when not present.
 */
data class SteerNote(
    val id: String, val text: String, val state: SteerState, val interrupted: String? = null, val finished: String? = null,
    val remote: Boolean = false,
)

/** The computer only sees the destination of the message it added, not the words or text inserted on the mobile phone; remote interruption cannot be undone (`RunInbox.withdrawSteer`), [SteerState.Withdrawn] is just for exhaustion, report it as useless. */
internal fun remoteSteers(notes: List<SteerNote>, finished: Boolean = false): List<RemoteSteer> = notes.filter { it.remote }.map {
    RemoteSteer(it.id, when (it.state) {
        SteerState.Pending, SteerState.Received -> if (finished) "not_applied" else "received"
        SteerState.Joined -> "joined"
        SteerState.Next, SteerState.Cancelled, SteerState.Withdrawn -> "not_applied"
    })
}

/**
 * The order in which interrupts are delivered to the model in the running event: `reply_interrupted`([interrupted]) or `reply_finished_before_steer`([finished]) comes first,
 * Immediately after this batch of interruptions, sentence by sentence `steer_received`, that paragraph only hangs on the first sentence ([joined]).
 */
class SteerJoin {
    @Volatile private var cut: String? = null
    @Volatile private var done: String? = null

    fun interrupted(text: String) { cut = text }

    fun finished(text: String) { done = text }

    /** [id] This sentence has been handed over to the model: mark it as [SteerState.Joined], and hang up the word you just wrote down (it will be clear after use). */
    fun joined(notes: List<SteerNote>, id: String): List<SteerNote> {
        val c = cut.also { cut = null }
        val d = done.also { done = null }
        return notes.map {
            if (it.id == id) it.copy(state = SteerState.Joined, interrupted = c ?: it.interrupted, finished = d ?: it.finished) else it
        }
    }
}

/** The display status of the TaskCenter in the process is held by the App container, and the Service just writes to its host. [lowRam] is a low-memory device, and the upper limit of the total number of tasks is determined by it. */
class TaskCenterState(lowRam: Boolean) {
    val shownLock = Any()
    @Volatile var shownRun: TaskRun? = null

    val _runs = MutableStateFlow<List<TaskRun>>(emptyList())
    val runs: StateFlow<List<TaskRun>> = _runs.asStateFlow()
    val _activeConversations = MutableStateFlow<List<String>>(emptyList())
    val activeConversations: StateFlow<List<String>> = _activeConversations.asStateFlow()
    val _shownTask = MutableStateFlow<Pair<String, TaskState>?>(null)
    val shownTask: StateFlow<Pair<String, TaskState>?> = _shownTask.asStateFlow()
    fun run(conversationId: String): TaskRun? = _runs.value.firstOrNull { it.conversationId == conversationId }
    /**
     * In the channel [threadId], who should I give it to if this conversation comes back? First find the task waiting for the owner's answer in this conversation (questions about scheduled tasks are sent to the owner's private chat,
     * It is not the same as its own dialogue), if not, just click on the dialogue to find it.
     */
    fun asking(threadId: String): TaskRun? =
        _runs.value.firstOrNull { it.askThread == threadId && it.activeAsk != null } ?: run(threadId)
    fun show(conversationId: String) { run(conversationId)?.show() }

    /**
     * The upper limit of the total number of tasks (not the number of mobile phone seats): once it is built, it is the upper limit of this device ([TaskCapacity]), and the task service will still write it every time it decides to start or queue;
     * Based on this, the front desk predicts whether the dispatched jobs will be queued at the beginning. This number is also used when the task service has not registered a task.
     */
    val _parallelLimit = MutableStateFlow(ParallelLimit(TaskCapacity.max(lowRam), null))
    val parallelLimit: StateFlow<ParallelLimit> = _parallelLimit.asStateFlow()

    val _state = MutableStateFlow<TaskState>(TaskState.Idle)
    val state: StateFlow<TaskState> = _state.asStateFlow()
    val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    val _takeoverStage = MutableStateFlow(Takeover.Stage.None)
    val takeoverStage: StateFlow<Takeover.Stage> = _takeoverStage.asStateFlow()
    val _conversationId = MutableStateFlow<String?>(null)
    val conversationId: StateFlow<String?> = _conversationId.asStateFlow()
    val _runId = MutableStateFlow<String?>(null)
    val _sharedFiles = MutableStateFlow<List<SharedFile>>(emptyList())
    val sharedFiles: StateFlow<List<SharedFile>> = _sharedFiles.asStateFlow()
    /** The audio generated by the current task up to this point is displayed; the dialogue is saved with the round when it ends. */
    val _audios = MutableStateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedAudio>>(emptyList())
    val audios: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedAudio>> = _audios.asStateFlow()
    /** The task currently being displayed is the graph generated at this point; at the end it is saved into the conversation along with the round. */
    val _photos = MutableStateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto>>(emptyList())
    val photos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto>> = _photos.asStateFlow()
    /** The task being displayed ends with the video generated at this point; the dialogue is saved with the round at the end. */
    val _videos = MutableStateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedVideo>>(emptyList())
    val videos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedVideo>> = _videos.asStateFlow()
    val _miniapps = MutableStateFlow<List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark>>(emptyList())
    val miniapps: StateFlow<List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark>> = _miniapps.asStateFlow()
    val _endedRunId = MutableStateFlow<String?>(null)
    val endedRunId: StateFlow<String?> = _endedRunId.asStateFlow()
    val _endedRunIds = MutableStateFlow<Map<String, String?>>(emptyMap())
    val endedRunIds: StateFlow<Map<String, String?>> = _endedRunIds.asStateFlow()
    /** Displays the activities of the task up to this moment (actually done, from running events). */
    val _activities = MutableStateFlow<List<RunEvent.Activity>>(emptyList())
    val activities: StateFlow<List<RunEvent.Activity>> = _activities.asStateFlow()
    /** Displays the interrupts received by the task in question and where they went. */
    val _steers = MutableStateFlow<List<SteerNote>>(emptyList())
    val steers: StateFlow<List<SteerNote>> = _steers.asStateFlow()
    /** The several runs (run numbers) in which instructions are being written after stopping; write them down in the dialog, or delete them if they cannot be written. */
    val _summarizing = MutableStateFlow<Set<String>>(emptySet())
    val summarizing: StateFlow<Set<String>> = _summarizing.asStateFlow()
    /**
     * After finishing the session, I am still making up for the explanation (the explanation that was stopped, the progress before completion). Register and write before finishing, or take it away if you can’t finish it.
     * The front desk will write the instructions accordingly and then bring them back to the corresponding chat ([com.wangzan101.ultronpro.frontdesk.AppDeskTaskPort.closingNote]).
     */
    val _closing = MutableStateFlow<Set<String>>(emptySet())
    val closing: StateFlow<Set<String>> = _closing.asStateFlow()
    val _frames = MutableStateFlow<Bitmap?>(null)
    val frames: StateFlow<Bitmap?> = _frames.asStateFlow()
    /** The small window input window for displaying the task in progress: It is only available when a virtual screen is built and the "direct operation" switch is turned on. It returns to null after the screen is released. */
    val _pipInput = MutableStateFlow<com.wangzan101.ultronpro.cap.phone.display.PipInput?>(null)
    val pipInput: StateFlow<com.wangzan101.ultronpro.cap.phone.display.PipInput?> = _pipInput.asStateFlow()
    /** The small window that displays the task's target sound has been restored by the user: the button displays "Restore Sound" or "Mute" accordingly. */
    val _pipSoundOn = MutableStateFlow(false)
    val pipSoundOn: StateFlow<Boolean> = _pipSoundOn.asStateFlow()
}

/** There is a session where the task is currently on a virtual screen (or a web page is open); it will not follow when no one is watching. The task card on the call page displays "View Screen" accordingly. */
@OptIn(ExperimentalCoroutinesApi::class)
fun TaskCenterState.screenConversations(scope: CoroutineScope): StateFlow<Set<String>> =
    runs.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptySet())
        else combine(list.map { run ->
            combine(run.displayId, run.webOpen) { display, web -> run.conversationId.takeIf { display >= 0 || web } }
        }) { ids -> ids.filterNotNull().toSet() }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())
