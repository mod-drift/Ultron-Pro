package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.RetryingChatModel
import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.os.Build
import android.util.Log
import android.view.Display
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.channel.ownerTargets
import com.wangzan101.ultronpro.cap.web.LazyWebPort
import com.wangzan101.ultronpro.cap.web.WebHandover
import com.wangzan101.ultronpro.cap.web.WebSites
import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.ModelRouter
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.cap.web.WEB
import com.wangzan101.ultronpro.core.learn.knowledge.ChannelFacts
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.learn.replay.RouteMatcher
import com.wangzan101.ultronpro.core.run.RunInput
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.tool.HandBack
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.core.tool.HandoverActivity
import com.wangzan101.ultronpro.takeover.HandoverActivityCounter
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.takeover.TakeoverPort
import com.wangzan101.ultronpro.takeover.stoppedAt
import com.wangzan101.ultronpro.task.TaskRun.Companion.TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Running the assembly: Agent loop and takeover
/**
 * The checkpoints before each step of action (shared by the main task and its assigned subtasks): Assistant disconnection, removal, and lock screen cycle are only checked when a mobile phone is used in this step.
 * [surface] is the screen where this step is located (main tasks and subtasks each have their own distributors).
 */
internal fun TaskRun.stepGate(ph: RunPhone, taskGate: TaskGate, surface: () -> String?): suspend ((com.wangzan101.ultronpro.core.agent.TaskState?) -> Unit) -> Unit = { w ->
    // Note that the task needs to move the screen: only the App that pops up on the ULTRON-PRO screen will be considered as the task is opened (see AndroidScreen.openedByUser)
    phone?.screen?.agentActAt = android.os.SystemClock.uptimeMillis()
    if (ph.phoneScreen.acquired && surface() != WEB) phone?.screen?.let { phoneRuntime.awaitUserPick(it, taskGate, w) }
    // A lock screen cycle occurs during the level: the action prepared on the old screen is invalidated, and the execution entry is replaced with a description of the result and the result is fed back to the model.
    if (taskGate.pass({ ph.phoneScreen.acquired && surface() != WEB }, w))
        throw com.wangzan101.ultronpro.core.safety.gate.ScreenRecoveryRequired()
}

internal suspend fun TaskRun.assembleAgent(a: RunAssembly, m: RunModels, ph: RunPhone, taskGate: TaskGate, mem: RunMemory, rec: RunRecord, pr: RunPrompt, web: LazyWebPort?, t: RunTools, priorTurns: List<Turn>): AgentLoop {
    var runRecords by a::runRecords
    var dispatcher by a::dispatcher
    var mcpEvents by a::mcpEvents
    var liveFeed by a::liveFeed
    val model = m.model
    val light = m.light
    val decision = m.decision
    val routedLight = m.routedLight
    val lightFallbacks = m.lightFallbacks
    val knowledge = m.knowledge
    val phoneScreen = ph.phoneScreen
    val apps = mem.apps
    val speed = mem.speed
    val switches = mem.switches
    val memory = mem.memory
    val profileSnapshot = mem.profileSnapshot
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val trace = rec.trace
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    val promptHook = t.promptHook
    val tools = t.tools

    // The index of the small application at the beginning (design draft §10.2): All the sources where the user is present are listed, and the Run data source only lists its own one; the conversation to which the small application is bound is followed by its business card.
    // Timing and condition checks are not provided (the loop of the subtask is created separately in RunToolStage, and it is not provided); if it cannot be read out, it is treated as if there is none, and the task is not blocked.
    val miniAppIndex = if (com.wangzan101.ultronpro.miniapp.MiniApps.indexWanted(provenance.origin, runSpec.miniappScope, conditionCheck)) {
        withContext(Dispatchers.IO) {
            runCatching { com.wangzan101.ultronpro.miniapp.MiniApps.get(service).index(goal, conversationId, runSpec.miniappScope) }
                .onFailure { UltronProLog.w(TAG, "could not build the mini app index", it) }.getOrNull()
        }
    } else null

    // The backup of the main model comes from the snapshot taken at the start; changing the settings during operation will only affect the next task.
    val chainModels = m.mainFallbacks
    val agent = AgentLoop(
        model, tools,
        basePrompt,
        promptTransform = { promptHook.transform(it) },
        gate = stepGate(ph, taskGate) { dispatcher?.surface }, knowledge = knowledge, screenMaps = memoryRuntime.screenMaps(), sink = sink, trace = trace, installedApps = { apps },
        appKinds = com.wangzan101.ultronpro.cap.phone.SystemAppKinds(service),
        // Facts to use when choosing a channel: Which apps are installed, which websites have been logged into ULTRON-PRO, and whether there is a built-in browser (not that the owner did not give it when talking)
        channelFacts = if (guest) null else suspend {
            val registry = WebSites.registry(service)
            ChannelFacts(
                installed = apps.map { it.first }.toSet(),
                loggedInSites = withContext(Dispatchers.IO) { registry.list().filter { it.loggedInByUser }.map { it.host }.toSet() },
                webAvailable = web != null,
                challengedSites = withContext(Dispatchers.IO) { registry.challengedSites() },
            )
        },
        maxSteps = env.evalHooks.maxSteps ?: runSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
        reviewFinalAnswer = false,
        inputTimeoutMs = TaskService.INPUT_TIMEOUT_MS,
        // Inquiry / Autonomy: When asking about payment, making a phone call, uninstalling and clearing, ask first (confirmation level and request_confirmation); when asking about autonomy, these are not asked.
        // Ask when starting work, change to independent in the middle, and no longer ask from the next step; ask autonomously when starting, change to asking and leave it to the next task
        confirmations = t.runApproval.gate(),
        approvals = t.runApproval,
        autonomous = t.runApproval.startedAutonomous,
        deskNote = brief,
        deskWords = withContext(Dispatchers.IO) {
            val store = com.wangzan101.ultronpro.chat.ConversationStore.shared(service)
            store.deskParent(conversationId)?.let { parent ->
                store.turns(parent).filterNot(com.wangzan101.ultronpro.core.agent.NoticeTurn::isNotice).map { it.userText }
            }.orEmpty()
        },
        miniapps = miniAppIndex,
        confirmTimeoutMs = TaskService.CONFIRM_TIMEOUT_MS,
        selfPackage = service.packageName,
        flags = speed,
        // It only takes effect when lightSteps is turned on, the lightweight model adjustment tool is enabled, and it is not the same configuration or the same model group as the main model.
        modelFallbacks = chainModels,
        router = routedLight?.let { ModelRouter(model, it, fallbacks = lightFallbacks) },
        // The lightweight model is used in the planning task stage (this stage is only for UI tasks on the mobile phone), and the main model is not used.
        stagePlanner = light,
        // Route selection is an auxiliary judgment: use a lightweight model, not a main model
        routes = if (speed.replay) RouteMatcher(light ?: model, routeStore, knowledge, decision) { detail ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "jev_route", detail))
        } else null,
        skills = catalog,
        memory = memory,
        interaction = service.interaction(conversationId, askPeer().also { askThread = it?.threadId }, key),
        profileSnapshot = profileSnapshot,
        streamReplies = true,
        stages = chipStages.takeIf { Build.VERSION.SDK_INT >= 36 && provenance.origin == RunOrigin.Ui },
        userScreens = userScreens,
        // Contacting others and submitting in the same website or app: only after a random period of time where the user has chosen a slower operating rhythm, "fast" does not wait.
        outwardPacing = ph.pace.outwardPacing(),
        personaLabel = personaLabel,
    )
    loop = agent
    liveFeed = agent.events.subscribe(liveEvents)
    mcpExternalId?.let { mcpEvents = (service.application as UltronProApp).remoteTasks.attach(it, agent.events) }
    // Finishing and learning are both one-time calls outside the main loop: bring their own backup chains and retry
    kit = LearnKit(switches, memory, utterances, tools, agent, catalog, knowledge,
        RetryingChatModel(listOf(model) + m.mainFallbacks), light?.let { RetryingChatModel(listOf(it) + lightFallbacks) },
        runRecords, agent.flags.replay, priorTurns)
    return agent
}

internal suspend fun TaskRun.assembleTakeover(a: RunAssembly, agent: AgentLoop, ph: RunPhone, t: RunTools) {
    var webStack by a::webStack
    val side = a.side
    val tools = t.tools
    suspend fun <T> io(fallback: T, call: () -> T): T =
        withContext(Dispatchers.IO) { runCatching(call).getOrDefault(fallback) }
    // Only subscribe to the accessibility events of the home screen during the takeover period: no one subscribes to them normally, and the service does not copy the events.
    var counter: HandoverActivityCounter? = null
    var counting: Job? = null
    val handover = Takeover(object : TakeoverPort {
        override suspend fun agentTopTask() = phone?.let { p -> p.display.current?.let { d -> io(-1) { p.shell.topTaskId(d.displayId) } } } ?: -1
        override suspend fun targetTask() = phone?.screen?.target?.value?.taskId ?: -1
        override fun targetPackage() = phone?.screen?.target?.value?.packageName
        override suspend fun packageOf(taskId: Int) = phone?.let { p -> io(null) { p.shell.packageOfTask(taskId) } }
        override suspend fun displayOf(taskId: Int) = phone?.let { p -> io(-1) { p.shell.displayOfTask(taskId) } } ?: -1
        override suspend fun moveToMain(taskId: Int) = moveTask(taskId, Display.DEFAULT_DISPLAY)
        override suspend fun moveBack(taskId: Int) = moveBackToAgent(taskId)
        override suspend fun restoreTarget() = moveBackTarget(ph, fromMainOnly = true)
        override fun setSound(packageName: String, on: Boolean) {
            val p = phone ?: return
            // If the target App is handed over, it will be counted according to the target's share; otherwise, it will be calculated according to the original share.
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (on) {
                if (!p.audio.release(packageName, user)) UltronProLog.w(TAG, "could not restore sound of $packageName for takeover")
            } else {
                p.audio.opened(packageName, user)
            }
        }
        override fun unmute(packageName: String) {
            val p = phone ?: return
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (!p.audio.unmute(packageName, user)) UltronProLog.w(TAG, "could not restore sound of $packageName from pip takeover")
        }
        override fun muteAgain(packageName: String) {
            val p = phone ?: return
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (!p.audio.muteAgain(packageName, user)) UltronProLog.w(TAG, "could not mute again $packageName from pip takeover")
        }
        override fun watchInput(packageName: String) {
            counting?.cancel()
            val c = HandoverActivityCounter(packageName).also { counter = it }
            // Subscribe now: The first action that happens next cannot be missed
            val a11y = phone?.a11y ?: return
            counting = side.launch(start = CoroutineStart.UNDISPATCHED) {
                a11y.eventsFor(Display.DEFAULT_DISPLAY).collect { e ->
                    c.onEvent(Display.DEFAULT_DISPLAY, e.packageName, e.eventType, e.className, e.eventTime, e.windowId to e.source?.hashCode())
                }
            }
        }
        override suspend fun handoverActivity(): HandoverActivity? {
            val c = counter ?: return null
            val pm = service.packageManager
            val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(c.packageName, 0)).toString() }.getOrNull()
            return HandoverActivity(c.inputCount, stoppedAt(phone?.a11y?.let { phoneRuntime.mainWindowTitle(it, c.packageName) }, label, c.lastActivity))
        }
        override fun stopWatching() {
            counting?.cancel()
            counting = null
            counter = null
        }
        override suspend fun resume(result: HandBack) { inbox.send(RunInput.HandBack(result)) }
        override fun cancel() { inbox.cancel() }

        // Web interface: take the current tab (the same page) to the takeover interface of the home screen; the mobile interface returns null and moves the task
        override suspend fun showWeb(reason: String, key: Int): Boolean? {
            // If you have not opened the web page, you will not be on the web interface.
            val w = webStack ?: return null
            if (tools.surface != WEB) return null
            val message = takeoverMessage(runState._state.value)
            return withContext(Dispatchers.Main) {
                w.showForTakeover(reason, message, key, webTakeoverActions(service, key, this@assembleTakeover.key)) { takeover?.waitKey }
            }
        }

        override fun webBusy() = WebHandover.loginOpen

        override suspend fun returnWeb(loggedIn: Boolean): HandoverActivity? =
            webStack?.let { w -> withContext(Dispatchers.Main) { w.returnFromTakeover(loggedIn) } }
    }, side, queue = service.takeoverQueue, remind = { service.refreshNotifications(this@assembleTakeover) })
    takeover = handover
    handoverRef = handover

    side.launch {
        agent.state.collect {
            if (it == TaskState.Idle) return@collect
            if (it is TaskState.Running && it.preview != null && (gate?.movedAwayPending == true || gate?.userOnPagePending == true || manualControl.state.value != com.wangzan101.ultronpro.core.run.ManualControl.State.Automatic)) return@collect
            val previous = runState._state.value as? TaskState.Running
            if (it is TaskState.Running && previous != null && previous.preview != it.preview &&
                previous.copy(preview = it.preview) == it) {
                // Text increments only refresh the chat; notifications, takeovers, and device wakeups do not need to be rerun for every token.
                synchronized(runState.publishLock) { if (!runState.ended) runState.setState(it) }
                return@collect
            }
            handover.onState(it)
            publish(it)
            env.evalHooks.answerFor(it)?.let { answer -> agent.answerInput(answer) }
            env.evalHooks.decisionFor(it)?.let { approved -> agent.answerConfirmation(approved) }
        }
    }
    // When the acceptance of other tasks enters and exits the queue, the acceptance notification of this task must be changed accordingly (it will be queued to the front, or there will be one more at the end)
    side.launch { service.takeoverQueue.changes.collect { service.refreshNotifications(this@assembleTakeover) } }
    side.launch {
        combine(handover.stage, handover.problem) { stage, _ -> stage }.collect {
            runState._takeoverStage.value = it
            service.refreshNotifications(this@assembleTakeover)
        }
    }
}

/**
 * Where to send questions to the owner (agree to dial, reset and clear): channel tasks ask about the conversation; scheduled tasks ask about the conversation about the plan, if not, ask the owner about the channel bound to it.
 * (The one I used recently); none, or it is null when the task is on the mobile phone (asking on the mobile phone, scheduled tasks cannot ask anyone at this time).
 */
internal fun TaskRun.askPeer(): com.wangzan101.ultronpro.core.run.ChannelPeer? = channelPeer ?: if (provenance.origin == RunOrigin.Trigger) {
    val app = service.application as UltronProApp
    runCatching { app.channels.ownerTargets(com.wangzan101.ultronpro.channel.ChannelActivity.lastActive(app)).firstOrNull() }.getOrNull()
} else null

/** The button of the web page takeover interface → task service action carries the waiting number and task number (when multiple tasks are running at the same time, only this one will be affected). */
private fun webTakeoverActions(context: Context, waitKey: Int, runKey: String?): (WebHandover.Action) -> Unit = { action ->
    when (action) {
        WebHandover.Action.HandBack, WebHandover.Action.Done -> TaskService.handBack(context, waitKey, runKey)
        WebHandover.Action.FinishedMyself -> TaskService.finishedMyself(context, waitKey, runKey)
        WebHandover.Action.Cancel -> TaskService.cancel(context, runKey)
        WebHandover.Action.PutAside -> TaskService.putAside(context, waitKey, runKey)
    }
}
