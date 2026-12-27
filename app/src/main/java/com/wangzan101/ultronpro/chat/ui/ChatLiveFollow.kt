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

/** Follow the tasks of the dialogue on the screen: status, steps, files, and where the message will go. When switching, pause to one side, then switch back to pick up. */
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

    /** When auto-reading is enabled, read a completed answer; The same passage is read only once. Front desk path: After saying a word, you also walk here (see [DeskChatOps]). */
    internal fun maybeAutoRead(ex: Exchange) {
        if (!autoRead.value) return
        val status = ex.status as? ExchangeStatus.Done ?: return
        val key = ex.runId ?: "${ex.startedAt}-${status.answer.hashCode()}"
        if (key == autoReadKey) return
        autoReadKey = key
        vm.speak(status.answer)
    }

    /** Pause the Q&A that is currently following the conversation on the screen to one side (call it before switching to another conversation). */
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
     * The direction of the interjection is changed by number to the Q&A it is in (after the task ends, it may no longer be following the same one).
     * If you insert another (Floating Capsule) into the quest you're following, don't have one here; hang it under the Q&A you're following.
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
     * Only the status of the task in this dialogue is captured on the screen; When the interface starts and there is no dialogue, you connect to the running one (along with the saved turns of that dialogue).
     * When the service switches to a task that displays another conversation (another just started elsewhere), and the task is still running, let the service display back so it doesn't stop halfway.
     */
    fun onShown(conversationId: String, s: TaskState) {
        // The task of deleting conversations is stopped: not receiving the message on the screen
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
     * Continue the ongoing quest in the dialogue on the screen (no matter where it starts: here, the hover capsule, the timed quest). Before I was following along, I had already set up the Q&A beforehand
     * (When switching away, pause [p], or create a new entry according to the task's original message), then let the service display it and complete the corresponding external tasks according to the service's current output.
     */
    fun follow(conversationId: String, p: Parked? = null) {
        val fresh = liveIndex < 0
        if (fresh) {
            // First, arrange the Q&A of this conversation, then let the service display it: once the service switches the display, the status might be sent in immediately (onShown).
            // At that time, the Q&A must already be there, otherwise a new one will be written without the original words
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
        // The Q&A you're following doesn't end it with the service already finished (that might be from the previous task).
        if (!fresh && !shown.second.active()) return
        // These external service items are now part of this task: complete them (state flow only sent when changing; switching over doesn't necessarily mean sending again).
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
     * When the conversation page is visible again (back to the front end, returning from another page): save the conversation to the screen from another location and add the rotation;
     * This dialogue has a task running (starting with a hover capsule or timed task) but it doesn't follow here, or the service shows it switched to another task, so just pick it up.
     */
    fun refresh() {
        val id = _ui.value.conversationId ?: return
        syncSaved(id)
        if (id !in activeConversations.value) { actions.drainFollowUps(id); return }
        follow(id, unpark(id))
    }

    /**
     * The conversation in the memory changed (after running elsewhere, saving it once, modifying a certain round): the saved rearrangement on the screen. The rounds followed here are identified by their operation numbers
     * (If unnumbered, use the original wording), use the one here (with steps and time), no repetition; Unsaved text replies are inserted back by the time of the post, and tasks you are following are left at the end.
     */
    fun syncSaved(conversationId: String) = syncSaved(conversationId, session.saved(conversationId))

    /** [stored] is the entry saved in this dialogue (you can read it in the background first), merged with the one being followed on the screen. */
    fun syncSaved(conversationId: String, stored: List<Exchange>) {
        _ui.update { ui ->
            if (ui.conversationId != conversationId) return@update ui
            val live = ui.exchanges.getOrNull(liveIndex)
            val tracked = ui.exchanges.filterIndexed { i, ex -> ex.live && i != liveIndex }.toMutableList()
            // Starting from the most recent and moving forward: When the same sentence is said several times, the most recent one is used
            val merged = stored.asReversed().map { s ->
                val mine = tracked.lastOrNull { if (s.runId != null) it.runId == s.runId else it.runId == null && it.goal == s.goal }
                    ?: return@map s
                tracked.remove(mine)
                // Stop the explanation for the supplementary explanation and record it in the saved portion
                val m = if (mine.status is ExchangeStatus.Cancelled && s.status is ExchangeStatus.Cancelled && s.status.summary != null) mine.copy(status = s.status) else mine
                // The records of the pages (sites left and reasons for later closure) are only in the saved version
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
            // The task doesn't start here (for example, running before the interface is rebuilt): then it shows up, just without the user's message
            if (!s.active()) return
            screenSeen = screenOpen.value
            pipClosed = false
            _ui.update {
                liveIndex = it.exchanges.size
                // Original Speech and File by Dialogue: This status belongs to the task of the dialogue on the screen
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
                    // When running, you tag the task number of this dialogue, and the "Running Process" is available immediately; After that one, I continued to walk the lower branch
                    val live = if (it.status.active() && it.runId == null) ui.conversationId?.let(liveRunId) else null
                    if (live != null) it.copy(runId = live) else it
                }
                // At the end, the interruption not yet handed over to the task is that the service treats it as the next thing in the conversation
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
            // This round may have already been saved to the conversation and added to the screen: merging into a line by run number
            _ui.value.conversationId?.let(::syncSaved)
            if (s is TaskState.Succeeded) {
                lingerJob = scope.launch {
                    delay(ChatViewModel.DONE_LINGER_MS)
                    _ui.update { it.copy(pip = it.pip.copy(visible = false, expanded = false)) }
                }
            }
        }
    }

    /** The Q&A you're following hasn't been fully spoken (it wasn't registered when you picked up another task): follow the quest in the conversation on the screen to fill it in. */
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
        // If there is no dialogue number (a task running before the interface is rebuilt), only the one displayed can be used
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
                // Only the takeover opens automatically at the start (questions and pauses must keep input boxes and card buttons in sight); Closed at the end of takeover;
                // In the same takeover, the user will no longer open after closing the device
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
