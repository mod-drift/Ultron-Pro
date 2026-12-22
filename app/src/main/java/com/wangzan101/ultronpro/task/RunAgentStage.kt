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

// Run assembly: Agent loop and take over
/**
 * The checkpoints before each step of action (shared by the main task and its assigned subtasks): Assistant disconnection, removal, and lock screen cycle are only checked when a mobile phone is used in this step.
 * [surface] is the screen where this step is located (main tasks and subtasks each look at their own distributors).
 */
internal fun TaskRun.stepGate(ph: RunPhone, taskGate: TaskGate, surface: () -> String?): suspend ((com.wangzan101.ultronpro.core.agent.TaskState?) -> Unit) -> Unit = { w ->
    // Write down the job is moving screen: the job was opened only after the ULTRON-PRO screen appeared on App (see AndroidScreen.openedByUser)
    phone?.screen?.agentActAt = android.os.SystemClock.uptimeMillis()
    if (ph.phoneScreen.acquired && surface() != WEB) phone?.screen?.let { phoneRuntime.awaitUserPick(it, taskGate, w) }
    // There was a lock-in cycle during the rest of the level: the action was disabled by the action prepared on the old screen, the implementation entrance was replaced by a presentation of the feed model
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

    // The initial small application index (design §10.2): All source columns of the user, Run of the data source, are listed only for itself; the business card of the small application is attached to the back of the conversation.
    // Time, condition check not (recycling of sub-tasks built in RunToolStage or not); read not not available, not on task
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
        // The fact that the channel is selected: which Apps are installed, which websites are posted in ULTRON-PRO, and whether there is an internal browser (not the owner does not give it when he speaks)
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
        reviewFinalAnswer = true,
        inputTimeoutMs = TaskService.INPUT_TIMEOUT_MS,
        // Ask / autonomy: pay for the query, make a call, unload the first question (confirm the level and request_confirmation); do not ask for autonomy.
        // Ask for work, change for self-employment, and no further questions; if work is done, leave the question for the next task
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
        // Only effective when lightSteps opens, lightweight model adjusts tools and is not the same configuration or group as the main model
        modelFallbacks = chainModels,
        router = routedLight?.let { ModelRouter(model, it, fallbacks = lightFallbacks) },
        // Lightweight model for the planning mission (stage only for UI missions on mobile phones) without the master model
        stagePlanner = light,
        // The route is a test test: light model, no master model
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
        // The same website, App, connects, submits: "Fast" is no different than "fast" in a random period of time where users choose a slower operational rhythm
        outwardPacing = ph.pace.outwardPacing(),
        personaLabel = personaLabel,
    )
    loop = agent
    liveFeed = agent.events.subscribe(liveEvents)
    mcpExternalId?.let { mcpEvents = (service.application as UltronProApp).remoteTasks.attach(it, agent.events) }
    // Ending and learning are one-off calls outside the main cycle: take their respective support chains and retest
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
    // Access events to the main screen only during the take-over: no subscriptions, services do not copy events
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
            // If the target is App, it's the target's share; the other one's the original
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
            // Subscriptions Now: The first operation that follows cannot be missed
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

        // Web interface: take the current tab (the same page) to the main screen take-over interface; mobile phone interface returns to null and moves tasks
        override suspend fun showWeb(reason: String, key: Int): Boolean? {
            // It's not on the web interface without opening the page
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
                // Text increments are only refreshing chats; notification, taking over and equipment awakening do not require every token running again.
                synchronized(runState.publishLock) { if (!runState.ended) runState.setState(it) }
                return@collect
            }
            handover.onState(it)
            publish(it)
            env.evalHooks.answerFor(it)?.let { answer -> agent.answerInput(answer) }
            env.evalHooks.decisionFor(it)?.let { approved -> agent.answerConfirmation(approved) }
        }
    }
    // When other tasks are taken over, the notification of the taking over of this mission is changed (in the front or one more after)
    side.launch { service.takeoverQueue.changes.collect { service.refreshNotifications(this@assembleTakeover) } }
    side.launch {
        combine(handover.stage, handover.problem) { stage, _ -> stage }.collect {
            runState._takeoverStage.value = it
            service.refreshNotifications(this@assembleTakeover)
        }
    }
}

/**
 * Where to send questions to the owner (agree to dial up, reset and clear): channel tasks ask about the dialogue; scheduled tasks ask about the conversation about the plan, if not, ask the channel bound to the owner
 * (the one I used recently); none, or it is null when the task is on the mobile phone (asking on the mobile phone, scheduled tasks cannot ask anyone at this time).
 */
internal fun TaskRun.askPeer(): com.wangzan101.ultronpro.core.run.ChannelPeer? = channelPeer ?: if (provenance.origin == RunOrigin.Trigger) {
    val app = service.application as UltronProApp
    runCatching { app.channels.ownerTargets(com.wangzan101.ultronpro.channel.ChannelActivity.lastActive(app)).firstOrNull() }.getOrNull()
} else null

/** The button of the web page takeover interface → the task service action, with the waiting number and task number (when multiple tasks are running at the same time, it only affects this one). */
private fun webTakeoverActions(context: Context, waitKey: Int, runKey: String?): (WebHandover.Action) -> Unit = { action ->
    when (action) {
        WebHandover.Action.HandBack, WebHandover.Action.Done -> TaskService.handBack(context, waitKey, runKey)
        WebHandover.Action.FinishedMyself -> TaskService.finishedMyself(context, waitKey, runKey)
        WebHandover.Action.Cancel -> TaskService.cancel(context, runKey)
        WebHandover.Action.PutAside -> TaskService.putAside(context, waitKey, runKey)
    }
}
