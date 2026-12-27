package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll
import com.wangzan101.ultronpro.core.screen.uistate.PlacePace
import kotlin.random.Random
import com.wangzan101.ultronpro.settings.ui.StatusCopy
import com.wangzan101.ultronpro.cap.sandbox.GrantedFolderFiles
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.phone.setup.RootShell
import com.wangzan101.ultronpro.cap.root.RootCommands
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.channel.AndroidChannelOwnerPort
import com.wangzan101.ultronpro.core.run.ChildAgentRunner
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.media.BitmapImageOps
import com.wangzan101.ultronpro.cap.web.LazyWebPort
import com.wangzan101.ultronpro.cap.web.WebStack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.assembly.pagePacing
import com.wangzan101.ultronpro.core.cap.web.WEB

private const val DEVICE_FILES_CAPABILITY = "device_files"

/** The same conditions as the core TaskTools.phoneFiles: only the main task of the host can get the device files, not subtasks, group chats, MCP, and read-only runs. */
internal fun allowsDeviceFiles(runSpec: RunSpec): Boolean {
    val capabilities = runSpec.capabilities
    return runSpec.provenance.ownerTask && runSpec.provenance.origin != RunOrigin.Child &&
        !runSpec.readOnly &&
        (capabilities == null || DEVICE_FILES_CAPABILITY in capabilities)
}

internal fun allowsFolderGrants(status: SandboxStatus, runSpec: RunSpec) =
    status !is SandboxStatus.Unsupported && allowsDeviceFiles(runSpec)

// Run Assembly: Tool Distributor
internal suspend fun TaskRun.assembleTools(a: RunAssembly, m: RunModels, ph: RunPhone, mem: RunMemory, rec: RunRecord, pr: RunPrompt, web: LazyWebPort?): RunTools {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    val model = m.model
    val vision = m.vision
    val visionFallbacks = m.visionFallbacks
    val appAccess = ph.appAccess
    val metrics = ph.metrics
    val pace = ph.pace
    val accessedPhone = ph.accessedPhone
    val speed = mem.speed
    val memory = mem.memory
    val taskMemory = mem.taskMemory
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    // The external MCP server is only connected to the main task; subtasks/condition checks/evaluations are not connected to avoid bypassing the parent task approval and affecting the reproducibility of the evaluation.
    if (!conditionCheck && !guest) {
        // The connected resources are returned on the spot. When the scope is closed at the end (including cancellation, failure, and the connection is stopped halfway), the scope is closed together, and the stdio server's process and sandbox lease are released accordingly.
        mcpConnections = (service.application as UltronProApp).mcpServers.connectionsFor(
            resources,
            com.wangzan101.ultronpro.mcp.ConversationMcpResultStore(SandboxDirs(service), workspaceKey),
            workspaceKey.wire,
        )
        // If the connection fails or fails to connect after the total time limit is exceeded, there will only be a prompt on the task card and the task will not be interrupted; the details are in the health status of the settings page.
        mcpConnections?.failures?.takeIf { it.isNotEmpty() }?.let { failures ->
            val store = (service.application as UltronProApp).mcpServers
            val names = store.servers.value.associate { it.id to it.name }
            (runState._state.value as? TaskState.Running)?.let {
                publish(it.copy(note = tr(R.string.mcp_servers_run_failed, failures.joinToString(", ") { f -> names[f.first] ?: f.first })))
            }
        }
    }
    // What capabilities can be obtained from each source are checked in OriginCapabilities; only the conditions for this run are superimposed below.
    val allowed = OriginCapabilities.of(provenance)
    // Ask/Autonomous: For tasks handed over by the computer and with notification reminders (words written by others) in the conversation, regardless of whether the task is turned on or off, the task will still be asked first;
    // The reviewer gave me an automatic answer to confirm, and I was testing the confirmation level, and I also ran it according to the query.
    val evalAsks = env.evalHooks.autoDecideConfirmation != null
    val runApproval = (service.application as UltronProApp).approvalControl.start(alwaysAsk = allowed.alwaysAsk || noticeTainted || evalAsks)
        .also { a.approval = it }
    // Plug-in: environment variables, tool specifications, and prompt word hooks share the same script entry
    val pluginRunner = com.wangzan101.ultronpro.plugin.PluginScriptRunner(
        envProvider = { com.wangzan101.ultronpro.settings.EnvVarStore.get(service).all() })
    val pluginTools = (service.application as UltronProApp).plugins.toolSpecs()
    val promptHook = com.wangzan101.ultronpro.plugin.PluginPromptHook(
        (service.application as UltronProApp).plugins, pluginRunner, { model.name },
        { com.wangzan101.ultronpro.settings.EnvVarStore.get(service).all() })
    // Mini application (Design Draft §10.1): Install it without checking the conditions; save it, write it in and draw a card in the dialog (run::addMiniApp).
    // The subtask also takes this share: its RunSpec is read-only, leaving only miniapp_open and miniapp_query, and the scope follows the parent task. If you can't get it, just pretend it's not there and don't block the mission.
    val miniApps = runCatching {
        val apps = com.wangzan101.ultronpro.miniapp.MiniApps
        if (apps.toolsWanted(conditionCheck)) apps.get(service).taskPort(this::addMiniApp) else null
    }.onFailure { UltronProLog.w(TaskRun.TAG, "mini apps unavailable for this task", it) }.getOrNull()
    val searchSettings = com.wangzan101.ultronpro.settings.WebSearchSettings.get(service)
    // The main task of viewing the picture model is shared with the sub-agent: the sub-agent can also view pictures, and the pictures sent to the model also use the same code.
    val visionService = vision?.let {
        VisionService(it, BitmapImageOps, fallbacks = visionFallbacks, onModelSwitch = { from, to, _ ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "vision_fallback", "${from.name} -> ${to.name}"))
        })
    }
    // Sub-agent (spawn_agent): Both the owner's own tasks (mobile phone, private chat channel, scheduled) and tasks handed in by the computer (MCP) are given; sub-tasks and main tasks have the same set of confirmations, and payment in MCP is still asked first.
    // Subtasks can be clicked, swiped, and filled in the same way as the main task: when dispatched one at a time, they share the phone screen of the main task (the main task is waiting for it at this time), and when dispatched side by side, each opens a web tab.
    val childRunner = if (allowed.childAgents && web != null) ChildAgentRunner(
        create = { childSpec, childResources ->
            val childWeb = if (childSpec.parallelChild) {
                WebStack.childPort(service, childSpec.id.value, metrics.widthPixels, metrics.heightPixels,
                    metrics.densityDpi, childResources, env.evalHooks.webAssetLoaders)
            } else web
            val childTools = toolDispatcher(accessedPhone, model.capabilities.vision,
                web = childWeb, webPacing = { pace.pagePacing() }, webPlacePace = { PlacePace.of(catalog.sitePace(it)) },
                webIdleScroll = { IdleScroll(Random.Default) },
                appPacing = { pace.appPacing() }, appTempo = { pace.of(it).tempo }, appCapped = { pace.capped(it) }, appIdleScroll = { IdleScroll(Random.Default) },
                vision = visionService, imageOps = BitmapImageOps,
                sandbox = sandbox, workspace = { workspaceKey.wire }, runSpec = childSpec,
                conversationId = conversationId, inlineScreen = speed.inlineScreen,
                stableRefs = speed.inlineScreen, deepLinks = speed.deepLinks,
                adaptiveVision = speed.adaptiveVision,
                // Subagents can also search and read web pages without opening a browser: no need to return to the browser when searching for information in parallel.
                webSearch = searchSettings.service(), webFetch = searchSettings.fetch(),
                miniapps = miniApps)
            childTools.manualControl = manualControl
            AgentLoop(model, childTools, basePrompt, maxSteps = childSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
                // The subtask follows the inquiry/autonomous; it also passes the level when asked, and the step in the subtask that costs money will not be done.
                confirmations = runApproval.gate(), approvals = runApproval, autonomous = runApproval.startedAutonomous,
                promptTransform = { promptHook.transform(it) },
                // The sub-task also operates the mobile phone (when only dispatching one at a time, see SpawnAgent): the same level as the main task, and does not touch ULTRON-PRO's own interface
                gate = gate?.let { g -> stepGate(ph, g) { childTools.surface } } ?: {}, selfPackage = service.packageName,
                reviewFinalAnswer = false, flags = speed, outwardPacing = pace.outwardPacing(), personaLabel = personaLabel)
        },
        store = (service.application as UltronProApp).childRuns,
        ownerAlive = { job?.isActive == true },
    ).also { children = it } else null
    // Self port: only for the main UI task on the mobile phone; subtasks, condition checks, timing, channels, and MCP are not available.
    // Status read-only tools always open "Allow ULTRON-PRO to operate its own interface" for users such as operating tools.
    val selfPort = if (allowed.selfPort && !conditionCheck) {
        (service.application as? UltronProApp)?.let { app -> com.wangzan101.ultronpro.self.AndroidSelfPort(app, conversationId, key) }
    } else null
    val deviceImports = if (allowed.deviceImports && !runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val folders = if (allowsFolderGrants(sandbox.status(), runSpec)) sandbox.folderFiles as? GrantedFolderFiles else null
    // Copy the files found in the photo album into the workspace: the same permission as reading media can also be used for scheduled and channel tasks
    val mediaImports = deviceImports ?: if (!runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val tools = toolDispatcher(accessedPhone, model.capabilities.vision, catalog, recordFrames = true,
        vision = visionService,
        phoneData = (service.application as UltronProApp).phoneData.takeIf { !conditionCheck },
        mediaImporter = mediaImports?.takeIf { !conditionCheck }?.let { imports ->
            val phoneData = (service.application as UltronProApp).phoneData
            com.wangzan101.ultronpro.core.cap.phonedata.MediaImporter { id, workspace ->
                val (uri, name) = phoneData.mediaSource(id)
                imports.fromMedia(uri.toString(), name, workspace) {
                    service.contentResolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(id)
                }
            }
        },
        phoneCalls = (service.application as UltronProApp).callPort.takeIf {
            !conditionCheck && (service.application as UltronProApp).calls.settings.state.value.enabled
        },
        // settings_list and settings_set are always given; the only ones that can be changed are several reversible preferences listed by SelfConfigImpl
        selfConfig = com.wangzan101.ultronpro.settings.SelfConfigImpl(FeatureFlags.get(service)),
        stableRefs = speed.inlineScreen, inlineScreen = speed.inlineScreen,
        adaptiveVision = speed.adaptiveVision,
        deepLinks = speed.deepLinks, memory = memory, profile = if (memory != null) memoryRuntime.profile() else null,
        taskMemory = taskMemory,
        utterances = utterances, conversationId = conversationId,
        web = web,
        // Viewing the same website page by page: If you choose a slower mode, make up for the pause before changing the page; "Fast" only waits for the page to load.
        webPacing = { pace.pagePacing() },
        // When staying, gently scroll the page a few times like a human would
        webIdleScroll = { IdleScroll(Random.Default) },
        // Step by step operation in the app: pause for a while between actions. Apps that limit browsing speed will pause longer and have an upper limit on the number of screens.
        // (Global gear + override by app in settings)
        appPacing = { pace.appPacing() },
        appTempo = { pace.of(it).tempo },
        appCapped = { pace.capped(it) },
        appIdleScroll = { IdleScroll(Random.Default) },
        // Upload only recognizes ordinary files in the current workspace (the same set of path rules as the sandbox); the skill directory and outside the workspace are all out of bounds
        workspacePath = web?.let { { p: String -> sandbox.uploadCheck(workspaceKey, p) } },
        // p:<projectId> is shared with project conversations, and the rest are isolated by conversation
        sandbox = sandbox, workspace = { workspaceKey.wire },
        deviceFiles = deviceImports?.takeIf { allowsDeviceFiles(runSpec) }?.let { imports ->
            AndroidDeviceFiles(phoneServices.hub, com.wangzan101.ultronpro.settings.DeviceDirectoryStore.get(service), imports, folders)
        },
        audio = audioPort,
        image = imagePort,
        // The user can tell the user to save the photo album in the conversation without further confirmation; the number of photos is internally fixed.
        imageSaveEnabled = true,
        imageAskBeforeSave = false,
        imageMaxPerTask = com.wangzan101.ultronpro.settings.ImageSettingsState.MAX_PER_TASK,
        video = videoPort,
        videoGeneration = videoGenerationPort,
        // The duration, proportion, and clarity are transmitted by the model each time according to the user's words; here is just a hint without saying it.
        videoMaxPerTask = com.wangzan101.ultronpro.settings.VideoSettingsState.MAX_PER_TASK,
        videoDurationSec = com.wangzan101.ultronpro.settings.VideoSettingsState.DEFAULT_DURATION_SEC,
        videoAspect = com.wangzan101.ultronpro.settings.VideoSettingsState.DEFAULT_ASPECT,
        videoResolution = com.wangzan101.ultronpro.settings.VideoSettingsState.DEFAULT_RESOLUTION,
        transcribeProvider = ::transcribePort,
        // Saving audio is the same as saving pictures: the user just asks to save in the conversation without further confirmation.
        audioSaveEnabled = true,
        audioAskBeforeSave = false,
        audioSpeakTool = audioSettings.state.value.speakTool,
        onSandboxCommand = { phoneRuntime.sandboxNote(StatusCopy.sandboxCommand(it, phoneRuntime.sandboxOnline())) },
        onSandboxProgress = { phoneRuntime.sandboxNote(StatusCopy.sandboxProgress(it, phoneRuntime.sandboxOnline())) },
        onSandboxPreparing = { phoneRuntime.sandboxNote(StatusCopy.RUNTIME_PREPARING) },
        onSandboxScript = { phoneRuntime.sandboxNote(StatusCopy.sandboxScript(phoneRuntime.sandboxOnline())) },
        imageOps = BitmapImageOps, runSpec = runSpec,
        userScreens = userScreens,
        // Scheduled plan: can be set up on the mobile phone or in the message channel; note the channel created in the channel, and the results will be sent back there when the time comes.
        scheduleTrigger = when {
            !allowed.schedule -> null
            provenance.origin != RunOrigin.Channel -> { trigger -> TriggerRuntime.schedule(service, trigger) }
            else -> channelPeer?.let { peer -> { trigger -> TriggerRuntime.schedule(service, trigger.copy(channelPeer = peer)) } }
        },
        scheduleAdmin = if (allowed.scheduleAdmin) LocalScheduleAdmin(service) else null,
        childHost = childRunner,
        // Write or rewrite personal skills when requested by the user (put them in the same place as those collected by self-study, and you can see them immediately in the settings)
        personalSkills = memoryRuntime.skills(),
        // Users import other people's skills when giving links in conversations (to be confirmed)
        skillFetch = com.wangzan101.ultronpro.skills.SkillSources.fetch,
        // The running records of previous rounds of this conversation (read-only; history_read only recognizes the rounds of this conversation in runSpec)
        runRecords = (service.application as UltronProApp).runRecords.reader(),
        // The original text of these two days' notifications and the saved summary of each day, week, and month (saved by the active ability): Give the owner his own tasks; do not touch it when the active ability is not activated.
        notices = if (allowed.notices && !conditionCheck && FeatureFlags.get(service).proactive()) {
            (service.application as UltronProApp).proactive.noticeSource()
        } else null,
        // Result push to the host: After the host binds the channel, the host will be given his or her own tasks, and whether or not to send them is determined by the model according to the user's words; binding snapshots, review, and text exponentiation are all on the sender side.
        channelOwner = if (allowed.channelOwner && !conditionCheck) {
            AndroidChannelOwnerPort(service.application as UltronProApp, key).takeIf { it.channels().isNotEmpty() }
        } else null,
        mcpServers = mcpEndpoints(),
        // Universal search is only provided when explicitly configured and enabled by the user; otherwise search with the browser continues.
        webSearch = searchSettings.service(),
        // Read the web page without opening the browser: always give (get it directly); when Ollama is selected for web search, go to Ollama first.
        webFetch = searchSettings.fetch(),
        // On a rooted phone, the user has turned on "Allow ULTRON-PRO to execute root commands" before registering the root tool (subtasks and condition checks are not allowed)
        root = phoneServices.shellManager.root.takeIf { !conditionCheck && it.commandsAllowed() }
            ?.let { r -> RootCommands(RootShell::su, r::commandsAllowed) { a -> if (a == null) r.suGone() else r.commandsDenied(a) } },
        // View/operate ULTRON-PRO itself: If it has its own port (mobile UI main task), just give it
        self = selfPort,
        selfOperate = selfPort,
        pluginTools = pluginTools, pluginScriptRunner = pluginRunner,
        pluginArgsDir = java.io.File(service.cacheDir, "plugin-args"),
        miniapps = miniApps)
    dispatcher = tools
    tools.manualControl = manualControl
    manualTargetNow = target@{
        if (stopPressed || job?.isActive != true || takeover?.handedOver == true) return@target null
        val frame = runState._frames.value ?: return@target null
        if (dispatcher?.surface == WEB) {
            val stack = webStack ?: return@target null
            val tab = stack.pool.current(key) ?: return@target null
            if (!runState._webOpen.value || stack.handedOver || stack.onBorrowedTab) return@target null
            TaskRun.ManualTarget(stack.screen, "web:${tab.id}", frame.width, frame.height, stack.host.width, stack.host.height)
        } else {
            val p = phone ?: return@target null
            val display = p.display.current ?: return@target null
            if (runState._webOpen.value || !a.previewAllowed()) return@target null
            TaskRun.ManualTarget(accessedPhone, "phone:${display.displayId}", frame.width, frame.height, display.width, display.height)
        }
    }
    side.launch { manualControl.state.collect { loop?.state?.value?.let(::publish) } }
    return RunTools(runApproval, promptHook, tools)
}
