package com.wangzan101.ultronpro.chat.ui
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import com.wangzan101.ultronpro.task.unconsumed
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.chat.ui.ChatReduce.active
import com.wangzan101.ultronpro.chat.ui.ChatReduce.needsUser
import com.wangzan101.ultronpro.chat.ui.ChatReduce.reduce
import com.wangzan101.ultronpro.chat.ui.ChatReduce.rows
import com.wangzan101.ultronpro.chat.ui.ChatReduce.state
import com.wangzan101.ultronpro.settings.ui.models.refresh

/** Follow the tasks of this dialogue on the screen: status, steps, files, and the direction of the interruption. When switching, stop to one side and switch back to pick up. */
internal class ChatLiveFollow(private val vm: ChatViewModel, private val session: ChatSession) {
    private var autoReadKey by session::autoReadKey
    private val _ui = session._ui
    private val _deleted = session._deleted
    private val parked = session.parked
    private val parkedJobs = session.parkedJobs
    private var liveIndex by session::liveIndex
    private var lingerJob by session::lingerJob
    private var screenSeen by session::screenSeen
    private var pipClosed by session::pipClosed
    private val scope = vm.scope
    private val takeoverStage = vm.takeoverStage
    private val actions = vm.actions
    private val appLabel = vm.appLabel
    private val screenOpen = vm.screenOpen
    private val endedRunId = vm.endedRunId
    private val liveRunId = vm.liveRunId
    private val endedRunIds = vm.endedRunIds
    private val shownTask = vm.shownTask
    private val activeConversations = vm.activeConversations
    private val runGoal = vm.runGoal
    private val runState = vm.runState
    private val runNotes = vm.runNotes
    private val sharedFiles = vm.sharedFiles
    private val generatedAudios = vm.generatedAudios
    private val generatedPhotos = vm.generatedPhotos
    private val generatedVideos = vm.generatedVideos
    private val generatedMiniApps = vm.generatedMiniApps
    private val toolLabels = vm.toolLabels
    private val activities = vm.activities
    private val steers = vm.steers
    private val clock = vm.clock
    private val autoRead = vm.autoRead

    /** Read a completed answer when automatic reading is turned on; the same answer can only be read once. The front desk path goes here after finishing a sentence (see [DeskChatOps]). */
    internal fun maybeAutoRead(ex: Exchange) {
        if (!autoRead.value) return
        val status = ex.status as? ExchangeStatus.Done ?: return
        val key = ex.runId ?: "${ex.startedAt}-${status.answer.hashCode()}"
        if (key == autoReadKey) return
        autoReadKey = key
        vm.speak(status.answer)
    }

    /** Pause aside the question and answer currently being followed by this conversation on the screen (called before switching to another conversation). */
    fun parkLive() {
        val ui = _ui.value
        val id = ui.conversationId ?: return
        val live = ui.exchanges.getOrNull(liveIndex) ?: return
        if (!live.status.active() || id !in activeConversations.value) return
        parked[id] = Parked(live, screenSeen, pipClosed)
        parkedJobs.remove(id)?.cancel()
        val flow = runState(id) ?: return
        parkedJobs[id] = scope.launch {
            flow.collect { s ->
                if (!s.active()) {
                    if (s != TaskState.Idle) { parked.remove(id); parkedJobs.remove(id)?.cancel() }
                    return@collect
                }
                parked[id]?.let { p -> parked[id] = Parked(reduce(p.exchange, s, appLabel, toolLabels::label), p.screenSeen, p.pipClosed) }
            }
        }
    }

    fun unpark(id: String): Parked? {
        parkedJobs.remove(id)?.cancel()
        return parked.remove(id)
    }

    fun onActivities(list: List<RunEvent.Activity>) {
        if (liveIndex < 0) return
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) {
                val ex = exchanges[liveIndex].copy(activities = list)
                exchanges[liveIndex] = ex.copy(steps = rows(ex, toolLabels::label, appLabel))
            }
            ui.copy(exchanges = exchanges)
        }
    }

    /**
     * The direction of the interjection is changed according to the number to the question and answer where it is located (it may no longer be the one following the task after the task is completed).
     * If you insert the task elsewhere (suspended capsule) into the task you are following, if it is not here yet, hang it under the question and answer you are following.
     */
    fun onSteers(list: List<SteerNote>) {
        val byId = list.associateBy { it.id }
        _ui.update { ui ->
            val shown = ui.exchanges.flatMap { ex -> ex.steers.map { it.id } }.toSet()
            val added = list.filter { it.id !in shown }
            ui.copy(exchanges = ui.exchanges.mapIndexed { i, ex ->
                val updated = if (ex.steers.none { it.id in byId }) ex
                    else ex.copy(steers = ex.steers.map { n -> byId[n.id]?.let { n.copy(state = it.state, interrupted = it.interrupted ?: n.interrupted, finished = it.finished ?: n.finished) } ?: n })
                if (i == liveIndex && added.isNotEmpty() && ex.status.active()) updated.copy(steers = updated.steers + added) else updated
            })
        }
    }

    fun onAudios(audios: List<com.wangzan101.ultronpro.core.agent.GeneratedAudio>) {
        if (liveIndex < 0) return
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].copy(audios = audios)
            ui.copy(exchanges = exchanges)
        }
    }

    fun onSharedFiles(files: List<SharedFile>) {
        if (liveIndex < 0) return
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].copy(files = files)
            ui.copy(exchanges = exchanges)
        }
    }

    fun onPhotos(photos: List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto>) {
        if (liveIndex < 0) return
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].copy(photos = photos)
            ui.copy(exchanges = exchanges)
        }
    }

    fun onVideos(videos: List<com.wangzan101.ultronpro.core.agent.GeneratedVideo>) {
        if (liveIndex < 0) return
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].copy(videos = videos)
            ui.copy(exchanges = exchanges)
        }
    }

    fun onMiniApps(miniapps: List<com.wangzan101.ultronpro.core.miniapp.MiniAppMark>) {
        if (liveIndex < 0) return
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].copy(miniapps = miniapps)
            ui.copy(exchanges = exchanges)
        }
    }

    fun onScreenOpened() {
        if (liveIndex < 0 || screenSeen) return
        screenSeen = true
        _ui.update { ui ->
            val live = ui.exchanges.getOrNull(liveIndex)
            if (live != null && live.status.active()) ui.copy(pip = session.gated(ui.pip.copy(visible = true))) else ui
        }
    }

    /**
     * Only the status of the task of this dialogue on the screen is collected; when the interface just comes up and there is no dialogue, the running one (along with the saved rounds of that dialogue) is picked up.
     * When the service changes to display another conversation task (one that has just started elsewhere), let the service display come back while the task being followed here is still running, so as not to stop it in the middle.
     */
    fun onShown(conversationId: String, s: TaskState) {
        // The deleted conversation is stopping: not on the screen
        if (conversationId in _deleted.value) return
        val current = _ui.value.conversationId
        when {
            current == null -> {
                if (!s.active()) return
                _ui.update {
                    it.copy(
                        conversationId = conversationId,
                        exchanges = session.saved(conversationId),
                        projectId = session.projectFor(conversationId),
                    )
                }
            }
            current != conversationId -> {
                val live = _ui.value.exchanges.getOrNull(liveIndex)
                if (live != null && live.status.active() && current in activeConversations.value) actions.show(current)
                return
            }
        }
        onState(s)
    }

    /**
     * Connect to the task running in this dialogue on the screen (no matter where it starts: here, suspension capsule, timed task). I didn’t prepare the questions and answers first when I followed you.
     * (Cut the [p] that was parked when leaving, or start a new one according to the original word of the task), then let the service display it, and complete it according to the various external items of the service at the moment.
     */
    fun follow(conversationId: String, p: Parked? = null) {
        val fresh = liveIndex < 0
        if (fresh) {
            // So, first, put the question on the conversation and let the service show it: as soon as the service changes, the state may be sent in on the spot
            // That's when the answer must be there, or another one will be without words
            val live = p?.exchange ?: Exchange(runGoal(conversationId).orEmpty(), emptyList(), ExchangeStatus.Working, live = true, startedAt = clock())
            screenSeen = p?.screenSeen ?: false
            pipClosed = p?.pipClosed ?: false
            _ui.update {
                liveIndex = it.exchanges.size
                it.copy(exchanges = it.exchanges + live, composer = ComposerMode.Busy, pip = session.gated(PipUi(visible = true)),
                    queued = it.queued.filterNot { q -> q.text == live.goal })
            }
        }
        actions.show(conversationId)
        val shown = shownTask.value?.takeIf { it.first == conversationId } ?: return
        // The question that I'm asking you is not to take the service's finished status to end it
        if (!fresh && !shown.second.active()) return
        // This is the task of service providers at this point: to complete them
        if (!screenSeen && screenOpen.value) screenSeen = true
        _ui.update { it.copy(takeoverStage = takeoverStage.value) }
        onSharedFiles(sharedFiles.value)
        onAudios(generatedAudios.value)
        onPhotos(generatedPhotos.value)
        onVideos(generatedVideos.value)
        onMiniApps(generatedMiniApps.value)
        onActivities(activities.value)
        onSteers(steers.value)
        onState(shown.second)
    }

    /**
     * When the conversation page is visible again (returning to the front desk, coming back from another page): the turn of the conversation stored elsewhere on the screen is filled in;
     * There is a task running in this dialogue (starting from the suspended capsule, timed task) but it is not being followed here, or the service display is replaced by another task, just pick it up.
     */
    fun refresh() {
        val id = _ui.value.conversationId ?: return
        syncSaved(id)
        if (id !in activeConversations.value) { actions.drainFollowUps(id); return }
        follow(id, unpark(id))
    }

    /**
     * The dialogue in the storage has changed (a round was saved after running elsewhere, and a certain round was changed): Press the saved one on the screen to rearrange. The rounds we have followed here are identified by their running numbers.
     * (If there is no number, use the original words), use the one here (with steps and time), do not repeat; insert the text reply that is not saved according to the time of the speech, and leave the task you are following at the end.
     */
    fun syncSaved(conversationId: String) = syncSaved(conversationId, session.saved(conversationId))

    /** [stored] is the saved entry of this conversation (you can read it in the background first), merged with what is being followed on the screen. */
    fun syncSaved(conversationId: String, stored: List<Exchange>) {
        _ui.update { ui ->
            if (ui.conversationId != conversationId) return@update ui
            val live = ui.exchanges.getOrNull(liveIndex)
            val tracked = ui.exchanges.filterIndexed { i, ex -> ex.live && i != liveIndex }.toMutableList()
            // Match from the most recent one forward: when the same original sentence has been spoken several times, the most recent one is matched.
            val merged = stored.asReversed().map { s ->
                val mine = tracked.lastOrNull { if (s.runId != null) it.runId == s.runId else it.runId == null && it.goal == s.goal }
                    ?: return@map s
                tracked.remove(mine)
                // Accounts added after stopping are recorded in the saved portion.
                val m = if (mine.status is ExchangeStatus.Cancelled && s.status is ExchangeStatus.Cancelled && s.status.summary != null) mine.copy(status = s.status) else mine
                // The only one left is the one left behind
                val k = if (s.keptPage != null) m.copy(keptPage = s.keptPage, keptPageClosed = s.keptPageClosed) else m
                if (k.goal.isEmpty()) k.copy(goal = s.goal) else k
            }.asReversed()
            val exchanges = (vm.desking?.withPendingReplies(conversationId, merged, tracked) ?: (merged + tracked)) + listOfNotNull(live)
            if (exchanges == ui.exchanges) return@update ui
            liveIndex = if (live != null) exchanges.lastIndex else -1
            ui.copy(exchanges = exchanges)
        }
    }

    fun onState(s: TaskState) {
        if (liveIndex < 0) {
            // The mission did not start here (e.g. before the interface was rebuilt): then it was shown that there was no user saying
            if (!s.active()) return
            screenSeen = screenOpen.value
            pipClosed = false
            _ui.update {
                liveIndex = it.exchanges.size
                // Words, documents, by dialogue: this state is the task of this dialogue on screen
                val goal = it.conversationId?.let(runGoal).orEmpty()
                val files = if (session.ownTask()) sharedFiles.value else emptyList()
                val audios = if (session.ownTask()) generatedAudios.value else emptyList()
                val photos = if (session.ownTask()) generatedPhotos.value else emptyList()
                val videos = if (session.ownTask()) generatedVideos.value else emptyList()
                val miniapps = if (session.ownTask()) generatedMiniApps.value else emptyList()
                val ex = Exchange(goal, emptyList(), ExchangeStatus.Working, live = true, files = files, audios = audios, photos = photos, videos = videos,
                    miniapps = miniapps, startedAt = clock())
                it.copy(exchanges = it.exchanges + ex,
                    queued = it.queued.filterNot { q -> q.text == goal })
            }
        }
        _ui.update { ui ->
            val old = ui.exchanges[liveIndex]
            val ex = reduce(withGoal(old, ui.conversationId), s, appLabel, toolLabels::label).let {
                if (it.status.active() || !old.status.active()) {
                    // When you run, put the number on the dialogue, "run" is available on the spot; and then you finish the one below
                    val live = if (it.status.active() && it.runId == null) ui.conversationId?.let(liveRunId) else null
                    if (live != null) it.copy(runId = live) else it
                }
                // The interposition that was not in the mission's hands at the end: service will see it as the next thing in this conversation
                else session.withSummarizing(session.withNotes(it.copy(runId = endedRunFor(ui.conversationId), elapsedMs = elapsedOf(old),
                    steers = it.steers.map { n -> if (n.state.unconsumed) n.copy(state = SteerState.Next) else n }), runNotes.value))
            }
            val exchanges = ui.exchanges.toMutableList().also { it[liveIndex] = ex }
            ui.copy(
                exchanges = exchanges,
                pip = session.gated(pipFor(ui.pip, old.status, ex)),
                composer = when {
                    ex.status is ExchangeStatus.NeedsInput -> ComposerMode.Answer
                    ex.status.active() -> ComposerMode.Busy
                    else -> ComposerMode.Idle
                },
            )
        }
        _ui.value.exchanges.getOrNull(liveIndex)?.let(::maybeAutoRead)
        if (!s.active() && s != TaskState.Idle) {
            liveIndex = -1
            // This round may have been stored first in dialogue and added to the screen: by running number and one article
            _ui.value.conversationId?.let(::syncSaved)
            if (s is TaskState.Succeeded) {
                lingerJob = scope.launch {
                    delay(ChatViewModel.DONE_LINGER_MS)
                    _ui.update { it.copy(pip = it.pip.copy(visible = false, expanded = false)) }
                }
            }
        }
    }

    /** The question and answer you are following does not have the original words (it has not been registered when taking over the task started elsewhere): press the task of this dialogue on the screen to fill it up. */
    fun fillGoal() = _ui.update { ui ->
        val ex = ui.exchanges.getOrNull(liveIndex) ?: return@update ui
        val filled = withGoal(ex, ui.conversationId)
        if (filled === ex) ui else ui.copy(exchanges = ui.exchanges.toMutableList().also { it[liveIndex] = filled })
    }

    private fun withGoal(ex: Exchange, conversationId: String?): Exchange {
        if (ex.goal.isNotEmpty() || !ex.status.active()) return ex
        return conversationId?.let(runGoal)?.takeIf(String::isNotEmpty)?.let { ex.copy(goal = it) } ?: ex
    }

    private fun elapsedOf(ex: Exchange): Long? = ex.startedAt.takeIf { it > 0 }?.let { (clock() - it).coerceAtLeast(0) }

    private fun endedRunFor(conversationId: String?): String? {
        // No dialogue number (on a mission running before interface reconstruction) only use the one shown
        val byConversation = endedRunIds ?: return endedRunId.value
        return if (conversationId == null) endedRunId.value else byConversation.value[conversationId]
    }

    private fun pipFor(old: PipUi, before: ExchangeStatus, ex: Exchange): PipUi {
        val st = ex.status
        return when (st) {
            is ExchangeStatus.Done -> PipUi(true, PipMode.Done, false)
            is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> PipUi()
            else -> {
                val needs = st.needsUser()
                // Only the start of the takeover is automatically carried out (questions, suspension of input boxes and card buttons); when the takeover is completed, it is closed;
                // The same takeover took place and the users stopped
                val takeover = st is ExchangeStatus.NeedsTakeover
                val wasTakeover = before is ExchangeStatus.NeedsTakeover
                val expanded = when {
                    takeover && !wasTakeover -> true
                    !takeover && wasTakeover -> false
                    else -> old.expanded
                }
                PipUi(true, if (needs) PipMode.NeedsYou else PipMode.Running, expanded)
            }
        }
    }
}
