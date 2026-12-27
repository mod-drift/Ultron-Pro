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
 * A task tool: Install three abilities and core tools: phone, web, sandbox. This is the only place where several abilities are recognized simultaneously.
 * If you don't have the ability to install ports (no tools are provided), and when you search declarations by name, their tools can also find them. root command exception: if no port is given, the entire installation is left uninstalled.
 */
fun toolDispatcher(
    screen: ScreenPort,
    visionEnabled: Boolean = false,
    /** Read-only knowledge and skills catalog; No knowledge_search / knowledge_read / skill_search / skill_read are provided for empty time. */
    skills: GuideCatalog? = null,
    /** When reading the screen, take a screenshot to record the operation (models that cannot be viewed are also saved). */
    recordFrames: Boolean = false,
    /** Viewing the model; When empty (no model available for viewing in the settings), no visual tools are provided. */
    vision: VisionService? = null,
    /** Built-in browser; When empty, no web tools are provided, only a mobile interface. */
    web: WebPort? = null,
    /** Workspace path inspection for webpage uploads (normalization and symbolic link resolution handled by the app). */
    workspacePath: ((String) -> WorkspacePathCheck)? = null,
    /** The pace of reading the webpage page by page (make up for the rest before page break, see [PagePacing]); Default is not equal. */
    webPacing: () -> PagePacing = { PagePacing.Off },
    /** Website requirements for browsing speed (by hostname); By default, the pace of site knowledge in [skills] is used. */
    webPlacePace: (String) -> PlacePace = { host -> PlacePace.of(skills?.sitePace(host)) },
    /** Scroll the page gently a few times while hovering (see [IdleScroll]); By default, it does not roll. */
    webIdleScroll: () -> IdleScroll? = { null },
    /** The rhythm of step-by-step operations in the app (pause before changing screen actions, see [AppPacing]); Default is not equal. */
    appPacing: () -> AppPacing = { AppPacing.Off },
    /** Actual app operation rhythm (by package name, see [AppTempo]); By default, the pace of App knowledge in [skills] is pressed. */
    appTempo: (String) -> AppTempo = { pkg -> AppTempo.of(skills?.appPace(pkg)) },
    /** Which apps limit browsing speed (by package name, screen count, and limit); By default, the app knowledge is marked as careful as [appTempo]. */
    appCapped: (String) -> Boolean = { pkg -> PlacePace.of(skills?.appPace(pkg)) == PlacePace.CAREFUL },
    /** A few gentle scrolls when hovering on a new screen in the app (see [IdleScroll]); By default, it does not roll. */
    appIdleScroll: () -> IdleScroll? = { null },
    /** Stable number for cross-screen reading: The screen reads the model numbers and s<N>, and before the action, it translates back to the port number. */
    stableRefs: Boolean = false,
    /** After the write operation succeeds, wait for the interface to stabilize before reading another screen, and place the differences from the previous screen into the screen field of the result; implicitly [stableRefs]. */
    inlineScreen: Boolean = false,
    /** First, provide a table of model elements; Automatically attaching drawings only when element information is clearly insufficient. The action still brings back elemental changes. */
    adaptiveVision: Boolean = false,
    /** Speed Boost Switch deepLinks: Provides tools to open links. */
    deepLinks: Boolean = false,
    /** Memory; and [utterances] both provide memory_search / memory_save / memory_edit. */
    memory: MemoryStore? = null,
    profile: ProfileStore? = null,
    /** The user's words this time are verified by the memory_save/memory_edit citations; AgentLoop to add it. */
    utterances: UserUtterances? = null,
    /** The dialogue where this mission is located; Record the source of your memory. */
    conversationId: String? = null,
    /** Linux sandbox; Sandbox tools are provided when the device is supported (tool calls will wait when not ready). */
    sandbox: SandboxPort? = null,
    /** The workspace (dialogue ID) of this task. */
    workspace: () -> String = { "default" },
    /** When the sandbox starts running a command or script (task card shows "Sandbox:..."). */
    onSandboxCommand: (String) -> Unit = {},
    /** Progress reported by `ultronpro progress` in the sandbox. */
    onSandboxProgress: (String) -> Unit = {},
    /** Sandbox tools are waiting for the runtime environment to be ready (task cards show "Preparing"). */
    onSandboxPreparing: () -> Unit = {},
    /** When starting to run skill scripts; If not, then report [onSandboxCommand]. */
    onSandboxScript: ((String) -> Unit)? = null,
    /** In this task, what is the maximum cumulative duration of sandbox commands? Default [SANDBOX_BUDGET_MS]. */
    sandboxBudgetMs: Long = SANDBOX_BUDGET_MS,
    /** For unified encoding of drawings sent to the master model; Issue as is when empty. */
    imageOps: ImageOps? = vision?.ops,
    /** Opening constraints allow abilities; When the old caller is not passed on, they still get today's tools. */
    runSpec: RunSpec = RunSpec(RunId("legacy"), "legacy", "legacy"),
    /** All external MCP endpoints connected to this task (regardless of origin, the caller assembles them in one place); Each becomes a capability, distinguished by serverId. */
    mcpServers: List<McpConnection> = emptyList(),
    /** Save a scheduled task and indicate whether it can be on time (see [Scheduled]). */
    scheduleTrigger: ((TriggerDefinition) -> Scheduled)? = null,
    scheduleAdmin: ScheduleAdmin? = null,
    childHost: ChildRunHost? = null,
    /** The screen sent by the user in this conversation; This time, or in previous rounds, when wearing a screen, it provided view_user_screen. */
    userScreens: UserScreenSource? = null,
    /** Users' personal skills; and [skills], [[utterances] are all provided, and only then can skill_save be provided (write down or modify a personal skill when requested by the user). */
    personalSkills: PersonalSkills? = null,
    /** Change the whitelist entry set by ULTRON-PRO itself; No settings_list or settings_set are provided when empty (see [SelfConfig]). */
    selfConfig: com.wangzan101.ultronpro.core.self.SelfConfig? = null,
    /** Saved operation records; Provided, and when this conversation previously recorded the run of the round, history_read was provided (check what was read in previous rounds). */
    runRecords: RunRecords? = null,
    /** Sound generation/storage; Audio capability is not installed when disabled (if no sound model is configured or the user is not enabled). */
    audio: com.wangzan101.ultronpro.core.cap.audio.AudioPort? = null,
    /** Users are allowed to save audio to the music library; Default off. */
    audioSaveEnabled: Boolean = false,
    /** Whether to ask the user before each save; Default question. */
    audioAskBeforeSave: Boolean = true,
    /** Users allow the model to speak proactively; Default off. */
    audioSpeakTool: Boolean = false,
    /** Video viewing/saving; Video capability is not installed when empty. */
    video: com.wangzan101.ultronpro.core.cap.video.VideoPort? = null,
    /** Video generation; No video_generate is provided for empty time. */
    videoGeneration: com.wangzan101.ultronpro.core.cap.video.VideoGenerationPort? = null,
    /** Generate up to a few videos per task. */
    videoMaxPerTask: Int = 1,
    /** Default duration/frame/clarity when video generation is not specified (set by user). */
    videoDurationSec: Int = 5,
    videoAspect: String = "16:9",
    videoResolution: String = "720p",
    /** Fixed audio transcription port; No transcription capability is installed when empty and [transcribeProvider] is provided. */
    transcribe: com.wangzan101.ultronpro.core.cap.transcribe.TranscribePort? = null,
    /** Select dynamic parsing and transcription ports according to the current STT; Both the directory and execution are rechecked, without rebuilding other states within the task. */
    transcribeProvider: (() -> com.wangzan101.ultronpro.core.cap.transcribe.TranscribePort?)? = null,
    /** Image generation/editing/album storage; No image installation capability when empty (image model not configured or user not enabled). */
    image: com.wangzan101.ultronpro.core.cap.image.ImagePort? = null,
    /** Users can save images to albums; Default off. */
    imageSaveEnabled: Boolean = false,
    /** Whether to ask the user before each save; Default question. */
    imageAskBeforeSave: Boolean = true,
    /** Each task can generate up to a few cards; After exceeding that, the tool refuses to spend money on the service provider. */
    imageMaxPerTask: Int = 8,
    /** Run commands as root (on rooted phones, users only receive "Allow ULTRON-PRO to execute root commands" enabled); The root tool does not register when empty. */
    root: RootPort? = null,
    /** User-configured and enabled universal web search; Retain the original browser search path when empty. */
    webSearch: com.wangzan101.ultronpro.core.search.WebSearch? = null,
    /** Reads web pages without opening the browser (direct download; when selecting Ollama for web search, first go through Ollama); No web_fetch is provided when empty; pages can only be read through the browser. */
    webFetch: com.wangzan101.ultronpro.core.search.WebFetch? = null,
    /** Read the ULTRON-PRO itself; Only for main tasks on the phone where users have UI. */
    self: com.wangzan101.ultronpro.core.self.SelfPort? = null,
    /** Operate ULTRON-PRO's own interface/files/notifications/clipboard; Like [self], it only applies to UI main tasks on the phone that have users. */
    selfOperate: com.wangzan101.ultronpro.core.self.SelfPort? = null,
    phoneCalls: com.wangzan101.ultronpro.core.calls.PhoneCallPort? = null,
    /** Directly read and write mobile data (SMS, call logs, contacts, calendar, health, settings, ......); Do not register when available. */
    phoneData: com.wangzan101.ultronpro.core.cap.phonedata.PhoneDataPort? = null,
    /** Copy files found in the album into the workspace; No copy_media_to_workspace is provided when empty. */
    mediaImporter: com.wangzan101.ultronpro.core.cap.phonedata.MediaImporter? = null,
    /** Cross-session task summary; Provided with task_memory_search / task_memory_timeline / task_memory_step. */
    taskMemory: com.wangzan101.ultronpro.core.learn.memory.TaskMemoryStore? = null,
    /** The original text of the notice from these two days and summaries of each day, week, and month (those accumulated proactively and qualified to carry into the task); Only after giving can notices_read be provided. */
    notices: com.wangzan101.ultronpro.core.proactive.NoticeSource? = null,
    /** Mobile folders accessible to the main task. */
    deviceFiles: com.wangzan101.ultronpro.core.cap.devicefiles.DeviceFilesPort? = null,
    /** Deliver the task results to the exit of the host binding channel; No channel_send_owner is provided when the task is empty (the task is not clearly intended to be sent to the channel). If not bound, the exit will still be there, but sending the actual report will not be available. */
    channelOwner: com.wangzan101.ultronpro.core.cap.channel.ChannelOwnerPort? = null,
    /** Enabled plugin tools (named plugin_<id>_<name>); Put [pluginScriptRunner] into the task. */
    pluginTools: List<PluginToolSpec> = emptyList(),
    /** Entry point to run plugin scripts within the App process; Do not register for the empty plugin tool. */
    pluginScriptRunner: ScriptRunner? = null,
    /** Where to store the temporary file for plugin script parameters; Use cacheDir for the app and java.io.tmpdir for JVM testing. */
    pluginArgsDir: File = File(System.getProperty("java.io.tmpdir"), "ultronpro-plugin-args"),
    /** Small applications; Do not install miniapp capability when empty (Run for conditional check, port not found). */
    miniapps: com.wangzan101.ultronpro.core.miniapp.MiniAppPort? = null,
    /** Download skills shared by others; Only after giving can skill_import be provided. */
    skillFetch: com.wangzan101.ultronpro.core.learn.skills.SkillFetch? = null,
): ToolDispatcher {
    // Device files and authorized folders: all of the user's own tasks (on the phone, private chat channels, scheduled) can be used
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
        // If the port is empty, the entire capability will not be assembled (tasks are not clearly required to be sent to the channel).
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

/** Prefixes for each ability tool before redesign: Mobile phones have no prefixes, web versions have browser_. */
private val FORMER_PREFIX = mapOf(PHONE to "", WEB to "browser_")
/** The second renaming of screen tools changed the verb part (formerly → present), and both mobile and web versions were the same. */
private val SCREEN_VERBS_MOVED = mapOf(
    "dump_elements" to "list_elements", "locate_on_screen" to "find_visually",
    "screen_description" to "describe", "check_screen" to "diagnose",
)

/** Except for the prefix, the rest have also been changed (current name → the earliest name; The second renamed screen tool was originally the one shared by several screens). */
private val RENAMED = mapOf("web_wait_for" to "browser_wait") +
    SCREEN_VERBS_MOVED.flatMap { (old, now) -> listOf(PHONE, WEB).map { "${it}_$now" to old } }

/**
 * The entire company has changed its name (former name → current name). One is split into two columns: knowledge and skills: when renaming the model, select parameters (see [LegacyNames.replacements]),
 * Both of the old names in the text were written down.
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

/** Removed and without alternative tools (previous name → now how to do it): Previously, I used to submit results using tools; now replies without calling are answers. */
private val RETIRED = mapOf(
    "finish" to "reply to the user with your answer as text, without calling any tool",
    "phone_ask_app_ai" to "read the app's own screens yourself (asking an app's built-in AI assistant is no longer available)",
)

/** Tool name before rename→ Current name (used when reading old routes, run records, or personal skills). */
fun legacyNames(): LegacyNames =
    LegacyNames(knownTools(), FORMER_PREFIX, RENAMED, retired = RETIRED, moved = MOVED)

/** Tool for reading run logs: The old name recorded before the change is also recognized as the current tool (actions and abilities are the same). The old record matches the new rating. */
fun recordedTools(): ToolIndex = legacyNames().let { legacy -> ToolIndex(allTools()) { legacy.resolve(it) } }

/** All tools ULTRON-PRO can provide, in the order they are sent to the model. */
internal fun allTools(): List<AgentTool> =
    GeneralGroup.tools + PhoneCapability.tools() + WebGroup.tools + SandboxGroup.tools + com.wangzan101.ultronpro.core.cap.audio.AudioGroup.tools + com.wangzan101.ultronpro.core.cap.transcribe.TranscribeGroup.tools + com.wangzan101.ultronpro.core.cap.image.ImageGroup.tools + com.wangzan101.ultronpro.core.cap.video.VideoGroup.tools + com.wangzan101.ultronpro.core.miniapp.MiniAppGroup.tools + RootGroup.tools + com.wangzan101.ultronpro.core.calls.callAgentTools + com.wangzan101.ultronpro.core.cap.phonedata.PhoneDataGroup.tools + CopyMediaToWorkspace + DeviceFilesGroup.tools + com.wangzan101.ultronpro.core.cap.channel.channelOwnerAgentTools

/** A statement of all tools ULTRON-PRO may offer. */
fun knownTools(): ToolIndex = ToolIndex(allTools())

/** All possible tool names for ULTRON-PRO (validated based on the tool names mentioned in the skill documentation). */
fun knownToolNames(): Set<String> = knownTools().names + DO_STEPS_TOOL

/** Pausing to browse page by page: when the operation rhythm is global "fast," do not pause (just wait for the page to load); The slower gear still makes up for the stops as usual. The website is not covered by app. */
fun com.wangzan101.ultronpro.core.cap.phone.AppPacePlan.pagePacing(random: kotlin.random.Random = kotlin.random.Random.Default): PagePacing =
    if (global == com.wangzan101.ultronpro.core.cap.phone.OperatingPace.FAST) PagePacing.Off else PagePacing.human(random)
