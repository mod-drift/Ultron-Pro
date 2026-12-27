package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.safety.gate.GateTarget
import com.wangzan101.ultronpro.core.action.Risk as ApprovalRisk
import kotlinx.serialization.json.JsonObject

/**
 * The tool itself declares what it will do to the outside world.
 * Read: read-only (screen read, web page reading, memory check, failure report, etc.), read-only calls can be performed directly;
 * Write: Change the screen, page, or sandbox, and can only be accessed through the execution portal;
 * External: In addition to changing the interface, it may also send, pay, or submit according to the target element (irreversible determination depends on its target).
 */
enum class Risk { Read, Write, External }

/** Entry Tool: [Opens] Expand the set after calling; [Alone] Alone is enough (list the app, read the main text of a URL), do not expand the call. */
enum class Entry { Opens, Alone }

/** Can it be done simultaneously with other calls; By default, one at a time. */
enum class Concurrency { Serial, ParallelSafe }

/**
 * What actions does the tool do? Areas where judgment is made by action (guarding, cropping, route, batch, model division of labor......) Look at it all, not the tool name;
 * Actions on the screen and screen reading each have tools with the same verb in several interfaces.
 */
enum class Verb {
    Observe, ListElements, Query, Collect, PhoneRun, DoEach, PhoneFind, PhoneExtract, PhoneDialog, PhoneEvent, PhoneGesture, PhoneCommand, Screenshot, ViewPastScreens, ViewUserScreen, Describe, FindVisually, Diagnose,
    Tap, TypeText, ClearText, Scroll, Swipe, Back, PressKey,
    ListApps, LaunchApp, OpenLink, ShareText, ShareAudio, ShareImage, ShareVideo, AppAfterTask, TakeUserApp, PresentToUser,
    SetAlarm, SetTimer, ShowAlarms, AddCalendarEvent, BulkAddCalendarEvents, SetWheel,
    Navigate, ReadPage, EvaluateJs, SiteCommand, Tabs, Downloads, Upload, SiteMode, Script, Interact, Capture, WaitFor, KeepOpen,
    RunCommand, RunBundledScript, PluginScript, ReadFile, WriteFile, SearchFiles, ShareFile, ViewImage,
    EditFile, ListFiles, JobStatus, JobOutput, JobStop,
    ListDeviceFiles, CopyDeviceFile, CopyMediaToWorkspace, SearchDeviceFiles, UpdateDeviceDirectoryDescription,
    AudioGenerate, AudioSave, AudioTranscribe, Speak,
    ImageGenerate, ImageEdit, ImageSave,
    VideoFrames, VideoInfo, VideoSave, VideoGenerate,
    MiniAppOpen, MiniAppQuery, MiniAppRun, MiniAppUndo, MiniAppSave,
    RootCommand,
    CallState, CallDial, CallAnswer, CallHangup, CallTakeover,
    Wait, AskUser, RequestConfirmation, HandToUser, HandleObstacle, EndNotDone,
    KnowledgeSearch, KnowledgeRead, SkillSearch, SkillRead, SkillSave, SkillImport, MemorySearch, MemorySave, MemoryEdit, ProfileEdit, HistoryRead, NoticesRead, WebSearch, WebFetch, ChannelSendOwner,
    TaskMemorySearch, TaskMemoryTimeline, TaskMemoryStep,
    ScheduleTask,
    PhoneDataRead, PhoneDataWrite, SmsSend,
    SpawnAgent, SettingsList, SettingsSet,
    SelfStatus, SelfOpenScreen, SelfOpenFile, SelfNotify, SelfCopy,
    SelfOpenBrowser, SelfSearch, SelfSites, SelfLogin, SelfConfirmLogin, SelfFavorites, SelfUserPage,
}

/** Tool declarations found by name. */
interface ToolInfo {
    val name: String
    val verb: Verb
    /** Id of the assigned capability; The core's own tool is null. */
    val capability: String?
    /** Can be placed in multiple steps at once (do_steps). */
    val batchable: Boolean
    /** Remember the experience route and replay it. */
    val routable: Boolean
    /** Interface terms; Display the tool name if not available. */
    val label: String?
    /** The 'ultronpro phone <Operation>' in the sandbox can adjust it (phone capability, result is text); All others are rejected. */
    val sandboxCallable: Boolean get() = false
}

/**
 * Search tool declarations by name; Unrecognized names are null. [former] Recognize the name before the rename as the current one (used when reading old runtimes, see LegacyNames);
 * [names] Only the currently registered name is available.
 */
class ToolIndex(tools: Collection<ToolInfo>, private val former: (String) -> String? = { null }) {
    private val byName: Map<String, ToolInfo> = tools.associateBy { it.name }

    val names: Set<String> get() = byName.keys

    operator fun get(name: String?): ToolInfo? = name?.let { byName[it] ?: former(it)?.let(byName::get) }

    fun verb(name: String?): Verb? = get(name)?.verb

    /** The tool name for this action: [capability] Only looks for the ability when given (the core tool is null); if not given, register first. */
    fun nameOf(verb: Verb, capability: String? = null): String? =
        byName.values.firstOrNull { it.verb == verb && (capability == null || it.capability == capability) }?.name

    /** Screen ability: What is the name of the tool that performs the same action in the [[from] set; Not null. */
    fun counterpart(name: String, to: String): String? = get(name)?.let { nameOf(it.verb, to) }
}

/**
 * A tool: define (name, description, parameters) + declare risk + execute. New tool = Add an implementation and register it in the capability; the distributor does not recognize the specific tool.
 * The state is all in [ToolContext], and the tool itself is stateless.
 */
internal interface AgentTool : ToolInfo {
    val def: ToolDef
    override val capability: String? get() = null
    override val batchable: Boolean get() = false
    override val routable: Boolean get() = false
    override val label: String? get() = null
    /** Unmoving screen (sandbox type): However, in locking the screen level and not entering the screen guard, the resulting image is a file, not the screen image. */
    val offScreen: Boolean get() = false
    val risk: Risk
    /** A read tool may have an optional write mode; that invocation must use the execution entry point. */
    fun readOnly(args: JsonObject): Boolean = readOnly
    /** Non-interface capabilities can directly declare approval risks; Interface tools still judge by target and current observation. */
    val approvalRisk: ApprovalRisk? get() = null
    /** Declare approval risks based on the parameters used this time (some require the same tool to be called, others not to use, such as the root command); Default is the same as [approvalRisk]. */
    fun approvalRisk(args: JsonObject): ApprovalRisk? = approvalRisk
    val concurrency: Concurrency get() = Concurrency.Serial
    /** Irreversibility determination: What to use to view the target of this call; External tools must be provided; the rest are null (no penalty). */
    val gateTarget: GateTarget? get() = null
    /** If you don't move the interface, the actions inside are returned one by one through the execution entry (page script); however, lock-screen levels cannot be called as read-only. */
    val composite: Boolean get() = false
    /**
     * Actions inside each go through execution entry points, time limits (page scripts, do_each, sandbox commands), or inside another complete task loop (sub-agent):
     * The outer layer no longer has a total time limit for single-step action ([com.wangzan101.ultronpro.core.action.OriginPolicy.actionCapMs]), otherwise the normal long container will be broken.
     */
    val boundedInside: Boolean get() = composite
    /**
     * The entry point provided when the ability group is stored (see [ToolGroups]): When retracted, use a short description (prompts/entries/<Tool name>.md), then expand and switch back to the full text.
     * Not an entry is null.
     */
    val entry: Entry? get() = null
    /** It does not belong to any ability, and is only available as a general tool when deploying the groups with screens (taking over, reporting obstacles, reviewing screens). */
    val withScreens: Boolean get() = false
    /**
     * Calls that remove and leave nothing (just waiting, or only ask about the image model or the interface): withdraw as soon as the user interjects,
     * The result is [com.wangzan101.ultronpro.core.run.SKIPPED_FOR_NEW_MESSAGE], the model reads this sentence first, and adjusts it again if needed.
     */
    val yieldsToSteer: Boolean get() = false

    override val name: String get() = def.name
    /** Definition sent to the model; For this task, several screens and additional parameters are used to overwrite it. */
    fun def(ctx: ToolContext): ToolDef = def
    /** Specify which file it comes from (prompts/tools/<file>.md); By default, the same name is used; when multiple tools share a template, it is written separately. */
    val promptFile: String get() = name
    val description: String get() = def.description
    /** The JSON schema of the parameter (the one sent to the model). */
    val params: String get() = def.spec().parametersJsonSchema

    /**
     * This call targets which screen (screen capability ID): Screen Tools are on your own; It refers to which screen is determined by parameters using a general tool to view parameters; The rest are null (unchanged).
     * The distributor then notes which screen it is operating on before calling.
     */
    fun aimAt(o: JsonObject): String? = capability

    /** Can this task be called (check configuration: whether there is a graph model, skill directory, web portal, ......). */
    fun available(ctx: ToolContext): Boolean = true

    /** Whether to include the list of tools sent to the model at this moment; Default is the same as [available]. */
    fun offered(ctx: ToolContext): Boolean = available(ctx)

    suspend fun execute(a: Args, ctx: ToolContext): ToolExecution

    /** After success, the result shows the screen after the action (when the action screen is on), and the main model that can view the image is attached to an additional frame. */
    val showsScreenAfter: Boolean get() = false

    /**
     * Change interface actions (click, input, clear, key, back, swipe......): The distributor glances at the screen before and after each action (element table + screen),
     * Write the actual effect into the effect field of the result (see ActionEffect on the interface state side). Read-only screen, no additional actions performed.
     */
    val reportsEffect: Boolean get() = false

    /** Entering the action list (actions that change or go to in mobile, web, sandbox); [wideTarget] The object is kept longer. */
    val logged: Boolean get() = false
    val wideTarget: Boolean get() = false
    /** Objects listed in the action list; To write the name of an element by number, retrieve the most recent screen read from [ctx]. */
    fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = null
    /** Input text written in the action list (only when confirmed it is not a password box). */
    fun logTyped(o: JsonObject, r: ToolExecution): String? = null

    /**
     * In the results, the model may reference or execute without additional observations (which webpage was opened, command output, ......); The distributor puts them into the results
     * [ToolExecution.observations] Record it together in the verification materials. [log] shows a small number of cross-tool statuses (listed app names, written files).
     */
    fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> = emptyList()
}

/** Tools that change screen or page states: to pass lock screens or pause levels. Released by the risk of a statement, the screen is not moving with the page script included. */
internal val AgentTool.writesScreen: Boolean get() = risk != Risk.Read && !offScreen && !composite

/** Can read-only calls be used: read-only, screen movement (if screen is not moved, there are guards), not page scripts. */
internal val AgentTool.readOnly: Boolean get() = risk == Risk.Read && !offScreen && !composite
