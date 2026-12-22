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
 * If the user inserts in the same conversation while the task is in progress: [Pending] has just been sent and the task has not been sent yet, [Received] the task has been received in the inbox (processed in the next step),
 * [Joined] The model has been handed over to the current task, [Next] The task has ended, as the next thing, [Cancelled] Stopped or the remote interruption that was not used at the end of the current task, [Withdrawn] The user has withdrawn.
 */
enum class SteerState { Pending, Received, Joined, Next, Cancelled, Withdrawn }

/** Interruption that has not yet been handed over to the model (it will be used as the next thing when the task ends, and will be invalidated when it stops). */
val SteerState.unconsumed: Boolean get() = this == SteerState.Pending || this == SteerState.Received

/**
 * [interrupted] is the word that the user has seen in the reply where the interruption was removed; [finished] is the reply that has been finished and displayed before the interruption is handed over to the model.
 * Both are displayed above the inset; null when not present.
 */
data class SteerNote(
    val id: String, val text: String, val state: SteerState, val interrupted: String? = null, val finished: String? = null,
    val remote: Boolean = false,
)

/** The computer only sees the destination of the message it added, without the words or text inserted on the mobile phone; the remote interrupt cannot be withdrawn (`RunInbox.withdrawSteer`), [SteerState.Withdrawn] is only for exhaustion, click useless to report. */
internal fun remoteSteers(notes: List<SteerNote>, finished: Boolean = false): List<RemoteSteer> = notes.filter { it.remote }.map {
    RemoteSteer(it.id, when (it.state) {
        SteerState.Pending, SteerState.Received -> if (finished) "not_applied" else "received"
        SteerState.Joined -> "joined"
        SteerState.Next, SteerState.Cancelled, SteerState.Withdrawn -> "not_applied"
    })
}

/**
 * The order in which interrupts are handed over to the model in the running event: `reply_interrupted`([interrupted]) or `reply_finished_before_steer`([finished]) comes first,
 * Immediately after this batch of interjections, `steer_received` is sentence by sentence, and that paragraph is only linked to the first sentence ([joined]).
 */
class SteerJoin {
    @Volatile private var cut: String? = null
    @Volatile private var done: String? = null

    fun interrupted(text: String) { cut = text }

    fun finished(text: String) { done = text }

    /** [id] This sentence has been given to the model: mark it as [SteerState.Joined], and hang it if you have the words you just wrote down (cleared after use). */
    fun joined(notes: List<SteerNote>, id: String): List<SteerNote> {
        val c = cut.also { cut = null }
        val d = done.also { done = null }
        return notes.map {
            if (it.id == id) it.copy(state = SteerState.Joined, interrupted = c ?: it.interrupted, finished = d ?: it.finished) else it
        }
    }
}

/** The display status of TaskCenter in the process is held by the App container, and the Service only writes to its host. [lowRam] is a low-memory device, and the upper limit of the total number of tasks is determined by it. */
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
     * In the channel [threadId], who should I hand it over to when this conversation comes back: First find the tasks waiting for the owner’s answer in this conversation (questions about scheduled tasks are sent to the owner’s private chat,
     * It is not the same as its own dialogue), if not, just click on the dialogue to find it.
     */
    fun asking(threadId: String): TaskRun? =
        _runs.value.firstOrNull { it.askThread == threadId && it.activeAsk != null } ?: run(threadId)
    fun show(conversationId: String) { run(conversationId)?.show() }

    /**
     * The upper limit of the total number of tasks (not the number of mobile phone seats): Once built, it is the upper limit of this device ([TaskCapacity]), and the task service will still write it every time it decides to start or queue;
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
    /** The audio generated by the task being displayed up to this moment; when it ends, it will be saved into the dialogue with this round. */
    val _audios = MutableStateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedAudio>>(emptyList())
    val audios: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedAudio>> = _audios.asStateFlow()
    /** The picture generated by the task being displayed up to this moment; when it ends, it will be saved into the dialogue with this round. */
    val _photos = MutableStateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto>>(emptyList())
    val photos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto>> = _photos.asStateFlow()
    /** The task being displayed up to the video generated at this moment; when it ends, the conversation will be saved with this round. */
    val _videos = MutableStateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedVideo>>(emptyList())
    val videos: StateFlow<List<com.wangzan101.ultronpro.core.agent.GeneratedVideo>> = _videos.asStateFlow()
    val _miniapps = MutableStateFlow<List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark>>(emptyList())
    val miniapps: StateFlow<List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark>> = _miniapps.asStateFlow()
    val _endedRunId = MutableStateFlow<String?>(null)
    val endedRunId: StateFlow<String?> = _endedRunId.asStateFlow()
    val _endedRunIds = MutableStateFlow<Map<String, String?>>(emptyMap())
    val endedRunIds: StateFlow<Map<String, String?>> = _endedRunIds.asStateFlow()
    /** Display the activities of the task up to this moment (actually done, from running events). */
    val _activities = MutableStateFlow<List<RunEvent.Activity>>(emptyList())
    val activities: StateFlow<List<RunEvent.Activity>> = _activities.asStateFlow()
    /** Displays the interrupts received by the task in question and where they went. */
    val _steers = MutableStateFlow<List<SteerNote>>(emptyList())
    val steers: StateFlow<List<SteerNote>> = _steers.asStateFlow()
    /** The number of runs (run numbers) that the instructions are being written after stopping; record them in the conversation after writing them, or remove them if they cannot be written. */
    val _summarizing = MutableStateFlow<Set<String>>(emptySet())
    val summarizing: StateFlow<Set<String>> = _summarizing.asStateFlow()
    /**
     * After finishing the session, I am still making up for the explanation (the explanation that was stopped, the progress before completion). Register and write before finishing, or take it away if you can’t finish it.
     * The front desk writes the instructions accordingly and brings them back to the corresponding chat ([com.wangzan101.ultronpro.frontdesk.AppDeskTaskPort.closingNote]).
     */
    val _closing = MutableStateFlow<Set<String>>(emptySet())
    val closing: StateFlow<Set<String>> = _closing.asStateFlow()
    val _frames = MutableStateFlow<Bitmap?>(null)
    val frames: StateFlow<Bitmap?> = _frames.asStateFlow()
    /** Shows the small window entry for the active task: only if a virtual screen is installed, the "direct operation" switch is on, and the screen is released and returned to null. */
    val _pipInput = MutableStateFlow<com.wangzan101.ultronpro.cap.phone.display.PipInput?>(null)
    val pipInput: StateFlow<com.wangzan101.ultronpro.cap.phone.display.PipInput?> = _pipInput.asStateFlow()
    /** Shows whether the small window of the active task has been restored by the user: the button shows the "recovering sound" or "silent sound" accordingly. */
    val _pipSoundOn = MutableStateFlow(false)
    val pipSoundOn: StateFlow<Boolean> = _pipSoundOn.asStateFlow()
}

/** There are virtual screens (or web pages) for the session at this point; nobody looks at them and doesn’t. The page's taskcard shows "see the picture." */
@OptIn(ExperimentalCoroutinesApi::class)
fun TaskCenterState.screenConversations(scope: CoroutineScope): StateFlow<Set<String>> =
    runs.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptySet())
        else combine(list.map { run ->
            combine(run.displayId, run.webOpen) { display, web -> run.conversationId.takeIf { display >= 0 || web } }
        }) { ids -> ids.filterNotNull().toSet() }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())
