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

/** The same conditions as the core TaskTools.phoneFiles: only the main task of the host can get the device file, not subtasks, group chats, MCP, and read-only runs. */
internal fun allowsDeviceFiles(runSpec: RunSpec): Boolean {
    val capabilities = runSpec.capabilities
    return runSpec.provenance.ownerTask && runSpec.provenance.origin != RunOrigin.Child &&
        !runSpec.readOnly &&
        (capabilities == null || DEVICE_FILES_CAPABILITY in capabilities)
}

internal fun allowsFolderGrants(status: SandboxStatus, runSpec: RunSpec) =
    status !is SandboxStatus.Unsupported && allowsDeviceFiles(runSpec)

// Run assembly: tool distribution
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
    // External MCP server only for main task; sub-task / condition check / evaluation not to match, avoid bypassing parent task approval, impact evaluation replicable
    if (!conditionCheck && !guest) {
        // The process and sandbox lease of stdio2KT was released when the company closed the field on the spot (including cancellation, failure, half-stopped)
        mcpConnections = (service.application as UltronProApp).mcpServers.connectionsFor(
            resources,
            com.wangzan101.ultronpro.mcp.ConversationMcpResultStore(SandboxDirs(service), workspaceKey),
            workspaceKey.wire,
        )
        // The link failed and the total time limit was not linked only to the task card, without interrupting the task; details are in the health status of the settings page
        mcpConnections?.failures?.takeIf { it.isNotEmpty() }?.let { failures ->
            val store = (service.application as UltronProApp).mcpServers
            val names = store.servers.value.associate { it.id to it.name }
            (runState._state.value as? TaskState.Running)?.let {
                publish(it.copy(note = tr(R.string.mcp_servers_run_failed, failures.joinToString(", ") { f -> names[f.first] ?: f.first })))
            }
        }
    }
    // The capabilities available to the various sources to check OriginCapabilities together; only the conditions for this operation are then superimposed below
    val allowed = OriginCapabilities.of(provenance)
    // Ask / for autonomy: the task of the computer, which is sent with a message (in writing) in the conversation, is to ask without switch;
    // The evaluation was confirmed by automatic answers, at the confirmation level, and ran as asked
    val evalAsks = env.evalHooks.autoDecideConfirmation != null
    val runApproval = (service.application as UltronProApp).approvalControl.start(alwaysAsk = allowed.alwaysAsk || noticeTainted || evalAsks)
        .also { a.approval = it }
    // Plugin: Environmental variables, tool specifications, introduction hooks shared with one script entry
    val pluginRunner = com.wangzan101.ultronpro.plugin.PluginScriptRunner(
        envProvider = { com.wangzan101.ultronpro.settings.EnvVarStore.get(service).all() })
    val pluginTools = (service.application as UltronProApp).plugins.toolSpecs()
    val promptHook = com.wangzan101.ultronpro.plugin.PluginPromptHook(
        (service.application as UltronProApp).plugins, pluginRunner, { model.name },
        { com.wangzan101.ultronpro.settings.EnvVarStore.get(service).all() })
    // Small applications (design § 10.1): Load it instead of condition check; save it and write it and draw a card (run::addMiniApp) after the conversation.
    // This is the same for the submission: its RunSpec, read only, only miniapp_open, miniapp_query, which follows the father's mission. It is not available
    val miniApps = runCatching {
        val apps = com.wangzan101.ultronpro.miniapp.MiniApps
        if (apps.toolsWanted(conditionCheck)) apps.get(service).taskPort(this::addMiniApp) else null
    }.onFailure { UltronProLog.w(TaskRun.TAG, "mini apps unavailable for this task", it) }.getOrNull()
    val searchSettings = com.wangzan101.ultronpro.settings.WebSearchSettings.get(service)
    // The main tasks and sub-agents of the model are shared: the sub-agents can also see the map, and the maps sent to the model are coded in the same way
    val visionService = vision?.let {
        VisionService(it, BitmapImageOps, fallbacks = visionFallbacks, onModelSwitch = { from, to, _ ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "vision_fallback", "${from.name} -> ${to.name}"))
        })
    }
    // Sub-agent (spawn_agent): The owner of the machine has his own tasks (cell phone, private chat channels, time) and those of the computer (MCP); the sub-mission and the main mission have the same set of confirmations, and the payments are made in the MCP.
    // Submissions are as easy, smooth, and fillable as the main task: a mobile screen (the main task is waiting for it) with one page of each page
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
                // Sub-agents can search and read without viewers: parallel searches do not have to turn back to browsers
                webSearch = searchSettings.service(), webFetch = searchSettings.fetch(),
                miniapps = miniApps)
            childTools.manualControl = manualControl
            AgentLoop(model, childTools, basePrompt, maxSteps = childSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
                // The submission follows up on /; it passes the level when asked, and it doesn't do a single step of spending money on the submission
                confirmations = runApproval.gate(), approvals = runApproval, autonomous = runApproval.startedAutonomous,
                promptTransform = { promptHook.transform(it) },
                // Subtask also handles cell phones (see SpawnAgent at one time): at each level with the main mission, without touching ULTRON-PRO's own interface
                gate = gate?.let { g -> stepGate(ph, g) { childTools.surface } } ?: {}, selfPackage = service.packageName,
                reviewFinalAnswer = true, flags = speed, outwardPacing = pace.outwardPacing(), personaLabel = personaLabel)
        },
        store = (service.application as UltronProApp).childRuns,
        ownerAlive = { job?.isActive == true },
    ).also { children = it } else null
    // Port: Only to the main UI task on the phone; no subtask, condition check, timing, channel, MCP.
    // Status read-only tools are always given; users such as operating type tools open "Application to ULTRON-PRO to operate their own interfaces".
    val selfPort = if (allowed.selfPort && !conditionCheck) {
        (service.application as? UltronProApp)?.let { app -> com.wangzan101.ultronpro.self.AndroidSelfPort(app, conversationId, key) }
    } else null
    val deviceImports = if (allowed.deviceImports && !runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val folders = if (allowsFolderGrants(sandbox.status(), runSpec)) sandbox.folderFiles as? GrantedFolderFiles else null
    // Copying the files found in the album into the working area: reading the same privileges as the media, and timing and channeling tasks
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
        // settings_list, settings_set are always given; the only ones that can be changed are several reversible preferences listed by SelfConfigImpl
        selfConfig = com.wangzan101.ultronpro.settings.SelfConfigImpl(FeatureFlags.get(service)),
        stableRefs = speed.inlineScreen, inlineScreen = speed.inlineScreen,
        adaptiveVision = speed.adaptiveVision,
        deepLinks = speed.deepLinks, memory = memory, profile = if (memory != null) memoryRuntime.profile() else null,
        taskMemory = taskMemory,
        utterances = utterances, conversationId = conversationId,
        web = web,
        // One page at the same site: replace the stop before the slot is changed at a slower pace; "Quick" only waits for the page to be loaded
        webPacing = { pace.pagePacing() },
        // When staying, gently scroll the page a few times like a human.
        webIdleScroll = { IdleScroll(Random.Default) },
        // Operation in App: Stop between actions, limit the speed of browsing App to longer, have maximum screen numbers
        // (Global gear + override by application in settings)
        appPacing = { pace.appPacing() },
        appTempo = { pace.of(it).tempo },
        appCapped = { pace.capped(it) },
        appIdleScroll = { IdleScroll(Random.Default) },
        // Only ordinary files in the current workspace will be uploaded (the same set of path rules as the sandbox); the skill directory and outside the workspace will all be out of bounds.
        workspacePath = web?.let { { p: String -> sandbox.uploadCheck(workspaceKey, p) } },
        // p:<projectId> with dialogue with project, remaining isolated
        sandbox = sandbox, workspace = { workspaceKey.wire },
        deviceFiles = deviceImports?.takeIf { allowsDeviceFiles(runSpec) }?.let { imports ->
            AndroidDeviceFiles(phoneServices.hub, com.wangzan101.ultronpro.settings.DeviceDirectoryStore.get(service), imports, folders)
        },
        audio = audioPort,
        image = imagePort,
        // Albums are maintained by users in conversations, without additional confirmation; the number of sheets is fixed internally
        imageSaveEnabled = true,
        imageAskBeforeSave = false,
        imageMaxPerTask = com.wangzan101.ultronpro.settings.ImageSettingsState.MAX_PER_TASK,
        video = videoPort,
        videoGeneration = videoGenerationPort,
        // Time, scale, clarity from the model to the user; this is just the bottom of the story
        videoMaxPerTask = com.wangzan101.ultronpro.settings.VideoSettingsState.MAX_PER_TASK,
        videoDurationSec = com.wangzan101.ultronpro.settings.VideoSettingsState.DEFAULT_DURATION_SEC,
        videoAspect = com.wangzan101.ultronpro.settings.VideoSettingsState.DEFAULT_ASPECT,
        videoResolution = com.wangzan101.ultronpro.settings.VideoSettingsState.DEFAULT_RESOLUTION,
        transcribeProvider = ::transcribePort,
        // Audio is the same as a picture: the user is saving in a conversation, and not confirming otherwise
        audioSaveEnabled = true,
        audioAskBeforeSave = false,
        audioSpeakTool = audioSettings.state.value.speakTool,
        onSandboxCommand = { phoneRuntime.sandboxNote(StatusCopy.sandboxCommand(it, phoneRuntime.sandboxOnline())) },
        onSandboxProgress = { phoneRuntime.sandboxNote(StatusCopy.sandboxProgress(it, phoneRuntime.sandboxOnline())) },
        onSandboxPreparing = { phoneRuntime.sandboxNote(StatusCopy.RUNTIME_PREPARING) },
        onSandboxScript = { phoneRuntime.sandboxNote(StatusCopy.sandboxScript(phoneRuntime.sandboxOnline())) },
        imageOps = BitmapImageOps, runSpec = runSpec,
        userScreens = userScreens,
        // Timeline: both on the phone and in the news channel; the channel that is built in the channel to send back the results
        scheduleTrigger = when {
            !allowed.schedule -> null
            provenance.origin != RunOrigin.Channel -> { trigger -> TriggerRuntime.schedule(service, trigger) }
            else -> channelPeer?.let { peer -> { trigger -> TriggerRuntime.schedule(service, trigger.copy(channelPeer = peer)) } }
        },
        scheduleAdmin = if (allowed.scheduleAdmin) LocalScheduleAdmin(service) else null,
        childHost = childRunner,
        // Write down or rewrite personal skills when requested by users (and put them in the same place as self-study collections, immediately visible in settings)
        personalSkills = memoryRuntime.skills(),
        // Users import skills of others when linking in conversations (up to confirmation)
        skillFetch = com.wangzan101.ultronpro.skills.SkillSources.fetch,
        // The logs of the rounds before this conversation (read-only; only the rounds of this conversation in runSpec)
        runRecords = (service.application as UltronProApp).runRecords.reader(),
        // The original two days of notification and the days, weeks and months of the notice (with the active capacity saved): give the pilot his own task; leave it when the active capacity is not taken
        notices = if (allowed.notices && !conditionCheck && FeatureFlags.get(service).proactive()) {
            (service.application as UltronProApp).proactive.noticeSource()
        } else null,
        // The owner's results were delivered: the owner tied the channels and gave the owner his own assignments, without being given a model, according to the user; the binding of snapshots, review and homogeneity were on the side of the sender
        channelOwner = if (allowed.channelOwner && !conditionCheck) {
            AndroidChannelOwnerPort(service.application as UltronProApp, key).takeIf { it.channels().isNotEmpty() }
        } else null,
        mcpServers = mcpEndpoints(),
        // Provide universal search only if explicitly configured and enabled by the user; otherwise continue searching with the browser.
        webSearch = searchSettings.service(),
        //Read the web page without opening the browser: keep giving (get it directly); when Ollama is selected for web search, get it through Ollama first
        webFetch = searchSettings.fetch(),
        // Already root The user on the phone opened the "Absolutely" UltronPro Implementation root "Orders" for registration. root Tools(Submission, condition check.)
        root = phoneServices.shellManager.root.takeIf { !conditionCheck && it.commandsAllowed() }
            ?.let { r -> RootCommands(RootShell::su, r::commandsAllowed) { a -> if (a == null) r.suGone() else r.commandsDenied(a) } },
        // See / operation ULTRON-PRO itself: with your own port (phone UI main mission)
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
