package com.wangzan101.ultronpro.task

import android.graphics.Bitmap
import com.wangzan101.ultronpro.cap.phone.display.PipInput
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.GeneratedAudio
import com.wangzan101.ultronpro.core.agent.GeneratedPhoto
import com.wangzan101.ultronpro.core.cap.image.SavedImage
import com.wangzan101.ultronpro.core.agent.GeneratedVideo
import com.wangzan101.ultronpro.core.miniapp.MiniAppMark
import com.wangzan101.ultronpro.core.model.SavedAudio
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.takeover.Takeover
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The interface visible status of a task: 14 [Mirrored] status streams + release lock + end flag.
 * The entire state machine in the original TaskRun is moved here; [shownRef] replaces the judgment of the original `service.taskState.shownRun === this@TaskRun`.
 * The fields are exposed using [internal] to TaskRun of the same module and its detached sub-objects for direct reading and writing (this is a pure move, no new encapsulation is introduced).
 */
internal class TaskRunState(
    private val service: TaskService,
    private val conversationId: String,
    private val env: TaskEnvironment,
    private val shownRef: () -> Boolean,
) {
    internal inner class Mirrored<T>(initial: T, private val shown: MutableStateFlow<T>) {
        private val own = MutableStateFlow(initial)
        val flow: StateFlow<T> = own.asStateFlow()
        var value: T
            get() = own.value
            set(v) {
                synchronized(service.taskState.shownLock) {
                    own.value = v
                    if (shownRef()) shown.value = v
                }
            }
        fun copyOut() { shown.value = own.value }
    }

    internal val _runId = Mirrored<String?>(null, service.taskState._runId)
    internal val _sharedFiles = Mirrored<List<SharedFile>>(emptyList(), service.taskState._sharedFiles)
    internal val _audios = Mirrored<List<GeneratedAudio>>(emptyList(), service.taskState._audios)
    internal val _photos = Mirrored<List<GeneratedPhoto>>(emptyList(), service.taskState._photos)
    internal val _videos = Mirrored<List<GeneratedVideo>>(emptyList(), service.taskState._videos)
    internal val _miniapps = Mirrored<List<MiniAppMark>>(emptyList(), service.taskState._miniapps)
    internal val _state = Mirrored<TaskState>(TaskState.Running(0, TaskService.PREPARING), service.taskState._state)
    /** The same state carries the conversation number, written together with [_state]: the interface will only collect the state of the conversation on the screen accordingly. */
    internal val _tagged = Mirrored<Pair<String, TaskState>?>(conversationId to _state.value, service.taskState._shownTask)
    internal val _takeoverStage = Mirrored(Takeover.Stage.None, service.taskState._takeoverStage)
    internal val _frames = Mirrored<Bitmap?>(null, service.taskState._frames)
    /** The thumbnails of the personal assistant only include mobile phone screens that are allowed to be displayed in this task. */
    internal val _phoneFrames = MutableStateFlow<Bitmap?>(null)
    internal val _activities = Mirrored<List<RunEvent.Activity>>(emptyList(), service.taskState._activities)
    /** The activity only appends; the read-only view of the first n items is published, and the existing ones are not copied for each new item. */
    internal val activityLog = ArrayList<RunEvent.Activity>()
    internal val _steers = Mirrored<List<SteerNote>>(emptyList(), service.taskState._steers)
    internal val _displayId = Mirrored(-1, env.agentDisplayId)
    /** The opening for direct operation of the small window: it is only available after the screen is built, and is cleared when released. */
    internal val _pipInput = Mirrored<PipInput?>(null, service.taskState._pipInput)
    /** The voice of the small window target App was restored by the user (button turned to "quiet"); following the actual audio record, the cell phone was removed back to false when it was removed. */
    internal val _pipSoundOn = Mirrored(false, service.taskState._pipSoundOn)
    /** The app has been opened on the virtual screen: picture-in-picture will appear accordingly (only a blank screen is created, and there is no screen when the app has not been opened). */
    internal val _appShown = Mirrored(false, env.agentAppShown)
    /** Using the built-in browser: picture-in-picture changes to display the web page. */
    internal val _webOpen = Mirrored(false, env.webScreenOpen)

    val state: StateFlow<TaskState> = _state.flow
    val runId: StateFlow<String?> = _runId.flow
    /** The file exported by this task; when it ends, it will be saved into the conversation with this round. */
    val sharedFiles: StateFlow<List<SharedFile>> = _sharedFiles.flow
    /** The audio generated by this task and left in the workspace; when it ends, it is saved into the conversation with this round. */
    val audios: StateFlow<List<GeneratedAudio>> = _audios.flow
    /** The graph generated by this task and left in the workspace; when it ends, it is saved into the conversation with this round. */
    val photos: StateFlow<List<GeneratedPhoto>> = _photos.flow
    /** The video generated by this task and left in the workspace; when it ends, it is saved into the conversation with this round. */
    val videos: StateFlow<List<GeneratedVideo>> = _videos.flow
    /** This task saves several batches of small applications and writes them into the small applications; at the end, the dialogue is saved with this round. */
    val miniapps: StateFlow<List<MiniAppMark>> = _miniapps.flow
    val takeoverStage: StateFlow<Takeover.Stage> = _takeoverStage.flow
    val frames: StateFlow<Bitmap?> = _frames.flow
    val phoneFrames: StateFlow<Bitmap?> = _phoneFrames.asStateFlow()
    /** The activities of this task up to this moment (actually done things); the cards of the suspended capsule are taken according to the task, not just the one on the display. */
    val activities: StateFlow<List<RunEvent.Activity>> = _activities.flow
    /** The virtual screen number of this task; the screen is created when system commands, event tools, or the first time the app is opened. It is -1 before and after it is released. */
    val displayId: StateFlow<Int> = _displayId.flow
    val pipInput: StateFlow<PipInput?> = _pipInput.flow
    val pipSoundOn: StateFlow<Boolean> = _pipSoundOn.flow
    val webOpen: StateFlow<Boolean> = _webOpen.flow
    /** The words inserted during this task and their whereabouts; the dialogue cards of the suspended capsule are obtained according to the task. */
    val steers: StateFlow<List<SteerNote>> = _steers.flow

    /** Write the one with the conversation number first: the number read when receiving the state without a number is already for this task. */
    private val mirrored = listOf(_runId, _sharedFiles, _audios, _photos, _videos, _miniapps, _tagged, _state, _takeoverStage, _frames, _displayId, _pipInput, _pipSoundOn, _appShown, _webOpen, _activities, _steers)

    /** Release and closing are mutually exclusive; no state will be written after [ended], and late release cannot overwrite the final state or retake the lock. */
    internal val publishLock = Any()
    internal var ended = false

    internal fun setState(s: TaskState) = synchronized(service.taskState.shownLock) {
        _tagged.value = conversationId to s
        _state.value = s
    }

    /** When it becomes a displayed task, copy its own items to the external flow of the service. */
    internal fun copyOut() = synchronized(service.taskState.shownLock) {
        mirrored.forEach { it.copyOut() }
    }

    /** The status to be displayed at this moment; empty when it has ended, and the notification will not be redrawn. */
    internal fun shownState(): TaskState? = synchronized(publishLock) { if (ended) null else _state.value }

    internal fun logView(n: Int): List<RunEvent.Activity> = object : AbstractList<RunEvent.Activity>() {
        override val size = n
        override fun get(index: Int): RunEvent.Activity = synchronized(activityLog) { activityLog[index] }
    }

    /** The sandbox exported a file (share_file or `ultronpro share`). */
    fun addShared(f: SharedFile) = synchronized(service.taskState.shownLock) { _sharedFiles.value = _sharedFiles.value + f }

    /** The audio capability generates a piece of audio (called back by the port when written into the workspace). */
    fun addAudio(a: GeneratedAudio) = synchronized(service.taskState.shownLock) {
        _audios.value = _audios.value + a
    }

    /** The video capability generates a video (called back by the port when written into the workspace). */
    fun addVideo(v: GeneratedVideo) = synchronized(service.taskState.shownLock) {
        _videos.value = _videos.value + v
    }

    /** The mini application is saved and a batch is written into it (the mini application port calls back after the call is successful, see MiniApps.taskPort). */
    fun addMiniApp(m: MiniAppMark) = synchronized(service.taskState.shownLock) {
        _miniapps.value = _miniapps.value + m
    }

    /** The audio capability saves a piece of audio into the music library: as a file exported in this round, a card appears in the chat. */
    fun addSavedAudio(s: SavedAudio) {
        addShared(SharedFile(s.savedAs.substringAfterLast('/'), s.bytes, s.savedAs, s.uri))
    }

    /** The picture capability generates a picture (called back by the port when written into the workspace). */
    fun addPhoto(p: GeneratedPhoto) = synchronized(service.taskState.shownLock) {
        _photos.value = _photos.value + p
    }

    /** Photo capabilities put a picture in the album: as a file exported from this wheel, a "saved album" card appears in the chat. */
    fun addSaved(s: SavedImage) {
        addShared(SharedFile(s.savedAs.substringAfterLast('/'), s.bytes, s.savedAs, s.uri))
    }

    fun clearTakeoverStage() { _takeoverStage.value = Takeover.Stage.None }

    fun draftText(): String? = (_state.value as? TaskState.Running)?.preview?.takeIf(String::isNotBlank)

    fun hasStopMaterial(draft: String?): Boolean = synchronized(activityLog) { activityLog.isNotEmpty() } || !draft.isNullOrBlank()
}
