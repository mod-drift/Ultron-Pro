package com.wangzan101.ultronpro.core.assembly

import com.wangzan101.ultronpro.core.agent.CoreSections
import com.wangzan101.ultronpro.core.agent.DO_STEPS_TOOL
import com.wangzan101.ultronpro.core.cap.phone.AppPacing
import com.wangzan101.ultronpro.core.cap.phone.AppTempo
import com.wangzan101.ultronpro.core.cap.phone.PHONE
import com.wangzan101.ultronpro.core.cap.phone.PhoneCapability
import com.wangzan101.ultronpro.core.cap.root.RootCapability
import com.wangzan101.ultronpro.core.cap.root.RootGroup
import com.wangzan101.ultronpro.core.cap.root.RootPort
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxCapability
import com.wangzan101.ultronpro.core.cap.sandbox.SANDBOX
import com.wangzan101.ultronpro.core.cap.sandbox.SANDBOX_BUDGET_MS
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxGroup
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxPort
import com.wangzan101.ultronpro.core.cap.devicefiles.DEVICE_FILES
import com.wangzan101.ultronpro.core.cap.devicefiles.DeviceFilesCapability
import com.wangzan101.ultronpro.core.cap.devicefiles.DeviceFilesGroup
import com.wangzan101.ultronpro.core.cap.web.WEB
import com.wangzan101.ultronpro.core.cap.web.WebCapability
import com.wangzan101.ultronpro.core.cap.web.WebGroup
import com.wangzan101.ultronpro.core.cap.web.WebPort
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll
import com.wangzan101.ultronpro.core.cap.web.PagePacing
import com.wangzan101.ultronpro.core.screen.uistate.PlacePace
import com.wangzan101.ultronpro.core.cap.mcp.McpConnection
import com.wangzan101.ultronpro.core.tool.PluginCapability
import com.wangzan101.ultronpro.core.tool.PluginScriptTool
import com.wangzan101.ultronpro.core.tool.PluginToolSpec
import com.wangzan101.ultronpro.core.tool.ScriptRunner
import com.wangzan101.ultronpro.core.general.GeneralGroup
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.core.run.record.RunRecords
import com.wangzan101.ultronpro.core.learn.memory.ProfileStore
import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkills
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.LegacyNames
import com.wangzan101.ultronpro.core.tool.ToolConfig
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.screen.vision.ImageOps
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import com.wangzan101.ultronpro.core.workspace.WorkspacePathCheck
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.trigger.Scheduled
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.core.trigger.ScheduleAdmin
import com.wangzan101.ultronpro.core.run.ChildRunHost
import com.wangzan101.ultronpro.core.screen.user.UserScreenSource
import java.io.File

/**
 * Tools for one task: equipped with three capabilities and core tools: mobile phone, web page, and sandbox. This is the only place where several abilities are recognized simultaneously.
 * Capabilities that are not provided with ports are still installed (no tools are provided), and their tools can also be found when searching for declarations by name. Exception for the root command: If the port is not given, it will not be installed at all.
 */
fun toolDispatcher(
    screen: ScreenPort,
    visionEnabled: Boolean = false,
    /** Read-only knowledge and skills directory; knowledge_search / knowledge_read / skill_search / skill_read is not provided when empty. */
    skills: GuideCatalog? = null,
    /** When reading the screen, capture another screen for running records (the screen will also be saved for models that cannot see the picture). */
    recordFrames: Boolean = false,
    /** Picture viewing model; when it is empty (there is no model that can view pictures in the settings), no visual tools are provided. */
    vision: VisionService? = null,
    /** Built-in browser; when empty, no web tools are provided, only the mobile interface. */
    web: WebPort? = null,
    /** Check the workspace path for web page upload (normalization and symbolic link resolution are done by the app side). */
    workspacePath: ((String) -> WorkspacePathCheck)? = null,
    /** The rhythm of reading the web page page by page (complement the pause before page change, see [PagePacing]); the default is not equal. */
    webPacing: () -> PagePacing = { PagePacing.Off },
    /** Website browsing speed requirements (based on host name); default is based on the pace of site knowledge in [skills]. */
    webPlacePace: (String) -> PlacePace = { host -> PlacePace.of(skills?.sitePace(host)) },
    /** When the webpage stays, gently scroll the page a few times (see [IdleScroll]); the default is not to scroll. */
    webIdleScroll: () -> IdleScroll? = { null },
    /** The rhythm of step-by-step operations in the App (complementary pause before changing the screen action, see [AppPacing]); the default is not equal. */
    appPacing: () -> AppPacing = { AppPacing.Off },
    /** The actual operating rhythm of the App (by package name, see [AppTempo]); by default, it is based on the pace of App knowledge in [skills]. */
    appTempo: (String) -> AppTempo = { pkg -> AppTempo.of(skills?.appPace(pkg)) },
    /** Which apps limit browsing speed (by package name, screen count, upper limit); the default is the same as [appTempo]. Take the App knowledge with the label careful. */
    appCapped: (String) -> Boolean = { pkg -> PlacePace.of(skills?.appPace(pkg)) == PlacePace.CAREFUL },
    /** When staying on a new screen in the App, gently scroll a few times (see [IdleScroll]); do not scroll by default. */
    appIdleScroll: () -> IdleScroll? = { null },
    /** Stable numbering across reading screens: reading the screen gives the model number and s<N>, and translates it back to the port number before action. */
    stableRefs: Boolean = false,
    /** After the write operation is successful, wait for the interface to stabilize before reading another screen, and put the difference with the previous screen into the screen field of the result; implicit [stableRefs]. */
    inlineScreen: Boolean = false,
    /** Give the model element table first; only automatically attach pictures when the element information is obviously insufficient. Action still brings back elemental changes. */
    adaptiveVision: Boolean = false,
    /** Speed-up switch deepLinks: Provides tools for opening links. */
    deepLinks: Boolean = false,
    /** memory_search / memory_save / memory_edit are provided only when memory; and [utterances] are given. */
    memory: MemoryStore? = null,
    profile: ProfileStore? = null,
    /** What the user said this time, the quotations of memory_save / memory_edit are checked accordingly; AgentLoop adds them. */
    utterances: UserUtterances? = null,
    /** The dialogue where this task is located; the source of recording it into memory. */
    conversationId: String? = null,
    /** Linux sandbox; sandbox tool is provided when the device supports it (the tool call will wait for it when it is not ready). */
    sandbox: SandboxPort? = null,
    /** The workspace (conversation ID) of this task. */
    workspace: () -> String = { "default" },
    /** When the sandbox starts running a command or script (mission card shows "sandbox:..."). */
    onSandboxCommand: (String) -> Unit = {},
    /** The progress reported by `ultronpro progress` in the sandbox. */
    onSandboxProgress: (String) -> Unit = {},
    /** Sandbox tools are waiting for the operational environment to be ready (mission cards show "in preparation"). */
    onSandboxPreparing: () -> Unit = {},
    /** When starting to run the skill script; press [onSandboxCommand] to report if not given. */
    onSandboxScript: ((String) -> Unit)? = null,
    /** The maximum cumulative running time of sandbox commands in this task; default [SANDBOX_BUDGET_MS]. */
    sandboxBudgetMs: Long = SANDBOX_BUDGET_MS,
    /** The images sent to the main model are uniformly encoded; when empty, they are sent as they are. */
    imageOps: ImageOps? = vision?.ops,
    /** The ability to limit the opening of the game is allowed; the old caller is still given the tools of today when he does not pass on. */
    runSpec: RunSpec = RunSpec(RunId("legacy"), "legacy", "legacy"),
    /** All external MCP endpoints connected to this task (regardless of source, the caller puts them together in one place); each becomes a capability, distinguished by serverId. */
    mcpServers: List<McpConnection> = emptyList(),
    /** Save a scheduled task and indicate whether it can be on time (see [Scheduled]). */
    scheduleTrigger: ((TriggerDefinition) -> Scheduled)? = null,
    scheduleAdmin: ScheduleAdmin? = null,
    childHost: ChildRunHost? = null,
    /** The screen sent by the user in this conversation; provided view_user_screen this time or when the screen was brought in previous rounds. */
    userScreens: UserScreenSource? = null,
    /** Personal skills of the user; and [skills], [utterances] have been given to provide a skill_save (writing or changing a personal skill when requested by the user). */
    personalSkills: PersonalSkills? = null,
    /** Change the whitelist entry set by ULTRON-PRO itself; settings_list and settings_set will not be provided when empty (see [SelfConfig]). */
    selfConfig: com.wangzan101.ultronpro.core.self.SelfConfig? = null,
    /** Saved running records; provide history_read (check what was read in previous rounds) when this conversation has previously recorded running rounds. */
    runRecords: RunRecords? = null,
    /** Sound generation/save; when empty, the audio capability is not installed (the sound model is not configured or the user does not open it). */
    audio: com.wangzan101.ultronpro.core.cap.audio.AudioPort? = null,
    /** User is allowed to save audio into the music library; default is off. */
    audioSaveEnabled: Boolean = false,
    /** Whether to ask the user before each save; asked by default. */
    audioAskBeforeSave: Boolean = true,
    /** The user allows the model to actively speak; the default is off. */
    audioSpeakTool: Boolean = false,
    /** Video viewing/save; does not install video capabilities when empty. */
    video: com.wangzan101.ultronpro.core.cap.video.VideoPort? = null,
    /** Video generation; video_generate is not provided when empty. */
    videoGeneration: com.wangzan101.ultronpro.core.cap.video.VideoGenerationPort? = null,
    /** Generate up to a few videos per task. */
    videoMaxPerTask: Int = 1,
    /** Default duration/frame/definition when video generation is not specified (from user settings). */
    videoDurationSec: Int = 5,
    videoAspect: String = "16:9",
    videoResolution: String = "720p",
    /** Fixed audio transcription port; when it is empty and [transcribeProvider] is not given, the transcription capability will not be installed. */
    transcribe: com.wangzan101.ultronpro.core.cap.transcribe.TranscribePort? = null,
    /** Dynamically parses the transliteration port with the current STT selection; both directory and execution are rechecked, and other states within the task are not reconstructed. */
    transcribeProvider: (() -> com.wangzan101.ultronpro.core.cap.transcribe.TranscribePort?)? = null,
    /** Picture generation/modification/save in album; when empty, the picture capability is not installed (the picture model is not configured or the user does not open it). */
    image: com.wangzan101.ultronpro.core.cap.image.ImagePort? = null,
    /** User is allowed to save pictures to the album; default is off. */
    imageSaveEnabled: Boolean = false,
    /** Whether to ask the user before each save; asked by default. */
    imageAskBeforeSave: Boolean = true,
    /** Each task can generate a maximum number of pictures; after exceeding the number, the tool will reject it and will not spend the service provider’s money. */
    imageMaxPerTask: Int = 8,
    /** Give it to root running command (the root phone user has opened "Apperable ULTRON-PRO to execute root command"); the root tool is not registered for free time. */
    root: RootPort? = null,
    /** Universal web search configured and enabled by the user; when empty, the original browser search path is maintained. */
    webSearch: com.wangzan101.ultronpro.core.search.WebSearch? = null,
    /** Do not open the browser to read the web page (fetch directly, go through Ollama first when Ollama is selected for web search); when it is empty, web_fetch is not provided, and the page can only be read with the browser. */
    webFetch: com.wangzan101.ultronpro.core.search.WebFetch? = null,
    /** Reads the status of ULTRON-PRO; only the main mission of a user UI on a mobile phone. */
    self: com.wangzan101.ultronpro.core.self.SelfPort? = null,
    /** Operate ULTRON-PRO's own interface / file / to notify / clipboard; like [self], only a user-owned UI main job is given to a mobile phone. */
    selfOperate: com.wangzan101.ultronpro.core.self.SelfPort? = null,
    phoneCalls: com.wangzan101.ultronpro.core.calls.PhoneCallPort? = null,
    /** Directly read and write mobile phone data (text messages, call history, contacts, calendar, health, settings...); do not register when empty. */
    phoneData: com.wangzan101.ultronpro.core.cap.phonedata.PhoneDataPort? = null,
    /** Copy the files found in the album into the workspace; copy_media_to_workspace is not provided when empty. */
    mediaImporter: com.wangzan101.ultronpro.core.cap.phonedata.MediaImporter? = null,
    /** Cross-session task summary; task_memory_search / task_memory_timeline / task_memory_step is provided only if given. */
    taskMemory: com.wangzan101.ultronpro.core.learn.memory.TaskMemoryStore? = null,
    /** The original text of the notices of these two days and the stored summary of each day, week, and month (those saved by active ability and qualified to be brought into the task); notices_read will be provided only after it is given. */
    notices: com.wangzan101.ultronpro.core.proactive.NoticeSource? = null,
    /** Mobile phone folders accessible by the host task. */
    deviceFiles: com.wangzan101.ultronpro.core.cap.devicefiles.DeviceFilesPort? = null,
    /** Deliver the task results to the outlet of the channel bound to the owner; when it is empty (the task is not explicitly sent to the channel), channel_send_owner is not provided. When not bound, the exit is still available, and sending true reports is unavailable. */
    channelOwner: com.wangzan101.ultronpro.core.cap.channel.ChannelOwnerPort? = null,
    /** The enabled plug-in tool (the name has been spelled plugin_<id>_<name>); it is put into the task after being given to [pluginScriptRunner]. */
    pluginTools: List<PluginToolSpec> = emptyList(),
    /** The entry point for running plug-in scripts in the App process; when it is empty, the plug-in tool will not be registered. */
    pluginScriptRunner: ScriptRunner? = null,
    /** Where to put the temporary files of plug-in script parameters; App uses cacheDir, JVM test uses java.io.tmpdir. */
    pluginArgsDir: File = File(System.getProperty("java.io.tmpdir"), "ultronpro-plugin-args"),
    /** Mini app; when it is empty (Run condition check, port cannot be obtained), the miniapp capability is not installed. */
    miniapps: com.wangzan101.ultronpro.core.miniapp.MiniAppPort? = null,
    /** Download skills shared by others; skill_import is provided only after giving. */
    skillFetch: com.wangzan101.ultronpro.core.learn.skills.SkillFetch? = null,
): ToolDispatcher {
    // Device file, authorized folder: the owner can use his own mission (on his cell phone, private chat channels, time)
    val phoneFiles = deviceFiles?.takeIf {
        runSpec.provenance.ownerTask && runSpec.provenance.origin != com.wangzan101.ultronpro.core.run.RunOrigin.Child &&
            !runSpec.readOnly && (runSpec.capabilities == null || DEVICE_FILES in runSpec.capabilities)
    }
    val screenshotStore = sandbox?.takeIf {
        it.status() !is com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus.Unsupported &&
            !runSpec.readOnly && runSpec.provenance.origin != com.wangzan101.ultronpro.core.run.RunOrigin.Child &&
            (runSpec.capabilities == null || "sandbox" in runSpec.capabilities)
    }?.let { com.wangzan101.ultronpro.core.cap.sandbox.WorkspaceScreenshots(it, workspace) }
    val config = ToolConfig(visionEnabled, skills, recordFrames, vision, inlineScreen, adaptiveVision, memory, profile, utterances, conversationId,
        imageOps, scheduleTrigger, scheduleAdmin, runSpec, childHost, userScreens, personalSkills, selfConfig, runRecords, webSearch, self, selfOperate,
        screenshotStore?.let { store -> { path, png -> store.save(path, png) } }, taskMemory = taskMemory, notices = notices, skillFetch = skillFetch, webFetch = webFetch)
    val providers: List<CapabilityProvider> = listOf(
        object : CapabilityProvider {
            override val id = PHONE
            override fun open(spec: RunSpec) = PhoneCapability(screen, deepLinks, appPacing(), appTempo, appCapped, appIdleScroll())
        },
        object : CapabilityProvider {
            override val id = WEB
            override fun open(spec: RunSpec) = WebCapability(web, workspacePath, webPacing(), webPlacePace, webIdleScroll())
        },
        object : CapabilityProvider {
            override val id = SANDBOX
            override fun open(spec: RunSpec) = SandboxCapability(sandbox, workspace, visionEnabled,
                onSandboxCommand, onSandboxProgress, onSandboxPreparing, onSandboxScript,
                folderAccess = phoneFiles != null,
                budgetMs = sandboxBudgetMs)
        },
        // Port is empty and full capacity is not assembled (missions are not explicitly sent to channels)
        object : CapabilityProvider {
            override val id = com.wangzan101.ultronpro.core.cap.channel.ChannelOwnerCapability.CHANNEL_OWNER
            override fun open(spec: RunSpec) =
                channelOwner?.let { com.wangzan101.ultronpro.core.cap.channel.ChannelOwnerCapability(it) }
        },
    ) + listOfNotNull(video?.let { port ->
        object : CapabilityProvider {
            override val id = com.wangzan101.ultronpro.core.cap.video.VIDEO
            override fun open(spec: RunSpec) = com.wangzan101.ultronpro.core.cap.video.VideoCapability(port, videoGeneration, videoMaxPerTask, videoDurationSec, videoAspect, videoResolution)
        }
    }) + listOfNotNull(if (transcribe != null || transcribeProvider != null) {
        object : CapabilityProvider {
            override val id = com.wangzan101.ultronpro.core.cap.transcribe.TRANSCRIBE
            override fun open(spec: RunSpec) = com.wangzan101.ultronpro.core.cap.transcribe.TranscribeCapability(transcribe, transcribeProvider)
        }
    } else null) + listOfNotNull(audio?.let { port ->
        object : CapabilityProvider {
            override val id = com.wangzan101.ultronpro.core.cap.audio.AUDIO
            override fun open(spec: RunSpec) = com.wangzan101.ultronpro.core.cap.audio.AudioCapability(port, audioSaveEnabled, audioAskBeforeSave, audioSpeakTool)
        }
    }) + listOfNotNull(image?.let { port ->
        object : CapabilityProvider {
            override val id = com.wangzan101.ultronpro.core.cap.image.IMAGE
            override fun open(spec: RunSpec) = com.wangzan101.ultronpro.core.cap.image.ImageCapability(
                port, imageSaveEnabled, imageAskBeforeSave, imageMaxPerTask,
            )
        }
    }) + listOfNotNull(root?.let { port ->
        object : CapabilityProvider {
            override val id = RootCapability.KEY.name
            override fun open(spec: RunSpec) = RootCapability(port)
        }
    }, phoneCalls?.let { port ->
        object : CapabilityProvider {
            override val id = "calls"
            override fun open(spec: RunSpec) = com.wangzan101.ultronpro.core.calls.PhoneCallsCapability(port, spec.threadId, spec.preauthorizedCallNumber)
        }
    }, phoneData?.let { port ->
        object : CapabilityProvider {
            override val id = com.wangzan101.ultronpro.core.cap.phonedata.PHONE_DATA
            override fun open(spec: RunSpec) = com.wangzan101.ultronpro.core.cap.phonedata.PhoneDataCapability(port, mediaImporter,
                if (mediaImporter != null) listOf(CopyMediaToWorkspace) else emptyList())
        }
    }, phoneFiles?.let { port ->
        object : CapabilityProvider {
            override val id = DEVICE_FILES
            override fun open(spec: RunSpec) = DeviceFilesCapability(port, workspace)
        }
    }, miniapps?.let { port ->
        object : CapabilityProvider {
            override val id = com.wangzan101.ultronpro.core.miniapp.MINIAPP
            override fun open(spec: RunSpec) = com.wangzan101.ultronpro.core.miniapp.MiniAppCapability(port, spec) { name -> name in spec.goal }
        }
    }, pluginScriptRunner?.takeIf { pluginTools.isNotEmpty() }?.let { runner ->
        object : CapabilityProvider {
            override val id = "plugin"
            override fun open(spec: RunSpec) = PluginCapability(pluginTools.map { PluginScriptTool(it, runner, pluginArgsDir) })
        }
    }) + mcpServers.map(::McpClientProvider)
    return RunAssembler(providers).assemble(runSpec, config, stableRefs, FORMER_PREFIX, RENAMED, RETIRED, MOVED)
}

/** The prefix of each capability tool name before renaming: there is no prefix for mobile phones, and it is browser_ for web pages. */
private val FORMER_PREFIX = mapOf(PHONE to "", WEB to "browser_")
/** The change in the verb part when the screen tool is renamed for the second time (previous → now) is the same for mobile phones and web pages. */
private val SCREEN_VERBS_MOVED = mapOf(
    "dump_elements" to "list_elements", "locate_on_screen" to "find_visually",
    "screen_description" to "describe", "check_screen" to "diagnose",
)

/** In addition to the prefix, the rest has also been changed (current name → earliest name; the screen tool that was renamed for the second time was the first name shared by several screens). */
private val RENAMED = mapOf("web_wait_for" to "browser_wait") +
    SCREEN_VERBS_MOVED.flatMap { (old, now) -> listOf(PHONE, WEB).map { "${it}_$now" to old } }

/**
 * The entire name has been changed (previous name → current name). One column is divided into two columns: knowledge and skills: when the model adjusts the old name, select it according to the parameters (see [LegacyNames.replacements]),
 * Write both the old names in the text.
 */
private val MOVED: Map<String, List<String>> = mapOf(
    "find_skills" to listOf("knowledge_search", "skill_search"),
    "skill_view" to listOf("knowledge_read", "skill_read"),
    "run_script" to listOf("run_bundled_script"),
    "report_barrier" to listOf("handle_obstacle"),
    "report_failure" to listOf("end_not_done"),
    "request_input" to listOf("ask_user"),
    "user_takeover" to listOf("hand_to_user"),
    "recall_screenshot" to listOf("view_past_screens"),
    "wechat_send_owner" to listOf("channel_send_owner"),
    "list_folder_files" to listOf("list_device_files"),
    "list_device_directory_hints" to listOf("list_device_files"),
) + SCREEN_VERBS_MOVED.flatMap { (old, now) -> listOf(PHONE, WEB).map { "${it}_$old" to listOf("${it}_$now") } }

/** Removed and no replacement tool (previous name → how to do it now): In the past, the tool was used to deliver the results, but now the reply without the call is the answer. */
private val RETIRED = mapOf(
    "finish" to "reply to the user with your answer as text, without calling any tool",
    "phone_ask_app_ai" to "read the app's own screens yourself (asking an app's built-in AI assistant is no longer available)",
)

/** The tool name before the name change → the current name (used when reading old routes, running records, and personal skills). */
fun legacyNames(): LegacyNames =
    LegacyNames(knownTools(), FORMER_PREFIX, RENAMED, retired = RETIRED, moved = MOVED)

/** Statement of the tool used to read the running record: the old name written down before the name change is also recognized as the current tool (the actions and abilities are the same), and the old record and the new score are the same. */
fun recordedTools(): ToolIndex = legacyNames().let { legacy -> ToolIndex(allTools()) { legacy.resolve(it) } }

/** All possible tools provided by ULTRON-PRO, in the order shipped to the model. */
internal fun allTools(): List<AgentTool> =
    GeneralGroup.tools + PhoneCapability.tools() + WebGroup.tools + SandboxGroup.tools + com.wangzan101.ultronpro.core.cap.audio.AudioGroup.tools + com.wangzan101.ultronpro.core.cap.transcribe.TranscribeGroup.tools + com.wangzan101.ultronpro.core.cap.image.ImageGroup.tools + com.wangzan101.ultronpro.core.cap.video.VideoGroup.tools + com.wangzan101.ultronpro.core.miniapp.MiniAppGroup.tools + RootGroup.tools + com.wangzan101.ultronpro.core.calls.callAgentTools + com.wangzan101.ultronpro.core.cap.phonedata.PhoneDataGroup.tools + CopyMediaToWorkspace + DeviceFilesGroup.tools + com.wangzan101.ultronpro.core.cap.channel.channelOwnerAgentTools

/** Declaration of all tools that may be provided by ULTRON-PRO. */
fun knownTools(): ToolIndex = ToolIndex(allTools())

/** All possible tool names provided by ULTRON-PRO (the tool names mentioned in the skill document are verified against this). */
fun knownToolNames(): Set<String> = knownTools().names + DO_STEPS_TOOL

/** Page one page of the page is used to watch the stop: the operation is "fast" in the whole rhythm (only waiting for the page to be loaded); slower slots are used to make up the stop. The site is not covered by the application. */
fun com.wangzan101.ultronpro.core.cap.phone.AppPacePlan.pagePacing(random: kotlin.random.Random = kotlin.random.Random.Default): PagePacing =
    if (global == com.wangzan101.ultronpro.core.cap.phone.OperatingPace.FAST) PagePacing.Off else PagePacing.human(random)
