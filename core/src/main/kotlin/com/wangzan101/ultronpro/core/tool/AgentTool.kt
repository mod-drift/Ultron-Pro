package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.safety.gate.GateTarget
import com.wangzan101.ultronpro.core.action.Risk as ApprovalRisk
import kotlinx.serialization.json.JsonObject

/**
 * The tool itself declares what it will do to the outside world.
 * Read: read-only (reading the screen, reading web pages, checking memory, reporting failure), read-only calls can be made directly;
 * Write: Change the screen, page or sandbox, only through the execution entry;
 * External: In addition to changing the interface, it is also possible to issue, pay, and submit according to the target element (the determination of irreversibility depends on its target).
 */
enum class Risk { Read, Write, External }

/** Entry tool: [Opens] is called to expand its group; [Alone] is sufficient for single use (listing Apps, reading the text of a URL), and the call does not expand. */
enum class Entry { Opens, Alone }

/** Can it be done at the same time as other calls? Default is one at a time. */
enum class Concurrency { Serial, ParallelSafe }

/**
 * What action the tool does. Where judgments are made based on actions (guarding, cropping, routes, batches, model division of labor...) all look at it, not the tool name;
 * On-screen actions and screen reading each have a tool with the same verb on several interfaces.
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

/** Tool declarations retrieved by name. */
interface ToolInfo {
    val name: String
    val verb: Verb
    /** The ability to id; the core's own tool is null. */
    val capability: String?
    /** Can enter multiple steps (do_steps) at once. */
    val batchable: Boolean
    /** Remember and play back the experience route. */
    val routable: Boolean
    /** The statement on the interface; the tool name is displayed when it is not available. */
    val label: String?
    /** In the sandbox. `ultronpro phone <Operation>` It's a good thing.(Cellular ability, text.);The rest were rejected. */
    val sandboxCallable: Boolean get() = false
}

/**
 * Search tool declarations by name; unknown names are null. [former] Recognize the name before the name change as the current name (used when reading old running records, see LegacyNames);
 * [names] Only the currently registered names.
 */
class ToolIndex(tools: Collection<ToolInfo>, private val former: (String) -> String? = { null }) {
    private val byName: Map<String, ToolInfo> = tools.associateBy { it.name }

    val names: Set<String> get() = byName.keys

    operator fun get(name: String?): ToolInfo? = name?.let { byName[it] ?: former(it)?.let(byName::get) }

    fun verb(name: String?): Verb? = get(name)?.verb

    /** The name of the tool that performs this action: [capability]. If it is given, only the one with that capability (the group whose core tool is null) will be found. If it is not given, the first registered one will be taken. */
    fun nameOf(verb: Verb, capability: String? = null): String? =
        byName.values.firstOrNull { it.verb == verb && (capability == null || it.capability == capability) }?.name

    /** Screen capability What is the name of the tool that performs the same action in [from] that set [to]; if not, it is null. */
    fun counterpart(name: String, to: String): String? = get(name)?.let { nameOf(it.verb, to) }
}

/**
 * A tool: definition (name, description, parameters) + declared risk + execution. New tool = Add an implementation and register it in the corresponding capability. The distributor does not know the specific tool.
 * The states are all in [ToolContext], and the tool itself is stateless.
 */
internal interface AgentTool : ToolInfo {
    val def: ToolDef
    override val capability: String? get() = null
    override val batchable: Boolean get() = false
    override val routable: Boolean get() = false
    override val label: String? get() = null
    /** (b) Unmoved screen (sandbox category): but lock the level and do not go into the screen guard, the result is that the file is not a screen image. */
    val offScreen: Boolean get() = false
    val risk: Risk
    /** A read tool may have an optional write mode; that invocation must use the execution entry point. */
    fun readOnly(args: JsonObject): Boolean = readOnly
    /** Non-interface capabilities can directly declare approval risks; interface tools are still judged based on the target and current observation. */
    val approvalRisk: ApprovalRisk? get() = null
    /** The approval risk declared according to the parameters of this call (some calls of the same tool require it, and some do not, such as the root command); the default is the same as [approvalRisk]. */
    fun approvalRisk(args: JsonObject): ApprovalRisk? = approvalRisk
    val concurrency: Concurrency get() = Concurrency.Serial
    /** Irreversible judgment depends on what to look at the target of this call; the tool of External must be given, and the rest is null (no judgment). */
    val gateTarget: GateTarget? get() = null
    /** If you don’t move the interface, the actions inside it will be returned one by one through the execution entrance (page script): However, the lock screen level cannot be called as a read-only call. */
    val composite: Boolean get() = false
    /**
     * The actions inside each have their own execution entry and time limit (page script, do_each, sandbox command), or there is another complete task cycle (subagent):
     * The outer layer no longer covers the total time limit of single-step actions ([com.wangzan101.ultronpro.core.action.OriginPolicy.actionCapMs]), otherwise the normal long container will be cut off.
     */
    val boundedInside: Boolean get() = composite
    /**
     * The power group offers the entrance when it's in the room.(See [ToolGroups]):Short notes for the collection.(prompts/entries/<Toolname>.md),expand and then replace the full text.
     * Not the entry is null.
     */
    val entry: Entry? get() = null
    /** A general tool that does not belong to any ability and is only provided when the groups with screens are expanded (takeover, reporting obstacles, and reviewing the screen). */
    val withScreens: Boolean get() = false
    /**
     * If you cancel the call, nothing will be lost (just wait, or just ask to see the diagram model, without moving the interface): cancel as soon as the user interrupts,
     * The result is reported as [com.wangzan101.ultronpro.core.run.SKIPPED_FOR_NEW_MESSAGE], the model reads this sentence first, and adjusts it again if needed.
     */
    val yieldsToSteer: Boolean get() = false

    override val name: String get() = def.name
    /** The definition sent to the model; according to this task, there are several screens and additional parameter tools (surface) to cover it. */
    fun def(ctx: ToolContext): ToolDef = def
    /** Indicate which file it comes from (prompts/tools/<file>.md); the default name is the same, if several tools share a template, write it separately. */
    val promptFile: String get() = name
    val description: String get() = def.description
    /** The JSON schema of the parameters (the one sent to the model). */
    val params: String get() = def.spec().parametersJsonSchema

    /**
     * Which screen this call works on (the id of the screen capability): the screen tool is your own; it refers to which screen is determined by the parameters of the general tool to see the parameters; the rest are null (unchanged).
     * Based on this, the distributor remembers which screen it is operating on before calling.
     */
    fun aimAt(o: JsonObject): String? = capability

    /** Whether this task can be called (depends on the configuration: whether there is a graph model, skill catalog, web port...). */
    fun available(ctx: ToolContext): Boolean = true

    /** Whether to enter the tool list sent to the model at this time; the default is the same as [available]. */
    fun offered(ctx: ToolContext): Boolean = available(ctx)

    suspend fun execute(a: Args, ctx: ToolContext): ToolExecution

    /** The screen after the action is included in the result after success (when the screen with the action is on), the main model that can view the picture is attached with an additional frame. */
    val showsScreenAfter: Boolean get() = false

    /**
     * Actions that change the interface (click, enter, clear, key, return, slide...): The distributor looks at the screen (element table + picture) before and after the action,
     * Write the actual effect into the effect field of the result (see ActionEffect on the interface status side). Only reads the screen, no other actions are taken.
     */
    val reportsEffect: Boolean get() = false

    /** Enter the action list (actions that will change or go to in mobile phones, web pages, and sandboxes); when [wideTarget] is used, the object will be longer. */
    val logged: Boolean get() = false
    val wideTarget: Boolean get() = false
    /** The object written in the action list; when writing the name of the element by number, get the latest screen read of this screen from [ctx]. */
    fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = null
    /** The input text written in the action list (only when it is confirmed that it is not a password box). */
    fun logTyped(o: JsonObject, r: ToolExecution): String? = null

    /**
     * The model in the result may be referenced in the final answer, and no other observations are given when executing (which web page is opened, the output of the command...); the distributor combines them with the results in the result
     * [ToolExecution.observations] are recorded together with the verification materials. [log] contains a small amount of status across tools (listed App names, written files).
     */
    fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> = emptyList()
}

/** Tools that will change the status of the screen and page: to pass the lock screen/pause level. Following the stated risks, non-moving screen and page scripts are not among them. */
internal val AgentTool.writesScreen: Boolean get() = risk != Risk.Read && !offScreen && !composite

/** Can read-only calls be made: read-only, move the screen (there are guards for those that don’t move the screen), and not page scripts. */
internal val AgentTool.readOnly: Boolean get() = risk == Risk.Read && !offScreen && !composite
