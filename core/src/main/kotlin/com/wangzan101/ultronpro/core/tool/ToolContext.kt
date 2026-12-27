package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.memory.Change
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.core.learn.memory.ProfileStore
import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import com.wangzan101.ultronpro.core.screen.vision.ImageOps
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import com.wangzan101.ultronpro.core.screen.visual.Shots
import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.learn.knowledge.BundledScripts
import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.trigger.Scheduled
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.core.trigger.ScheduleAdmin
import com.wangzan101.ultronpro.core.run.ChildRunHost
import com.wangzan101.ultronpro.core.run.RunSpec

/** Configuration of this task (model, skills, memory, switches); Each capability has its own port and switch within the capability. */
internal class ToolConfig(
    val visionEnabled: Boolean,
    val skills: GuideCatalog?,
    val recordFrames: Boolean,
    val vision: VisionService?,
    val inlineScreen: Boolean,
    /** Element priority: Readable pages do not send screenshots to the master model; if unreadable, images are automatically supplemented. */
    val adaptiveVision: Boolean,
    val memory: MemoryStore?,
    val profile: ProfileStore?,
    val utterances: UserUtterances?,
    val conversationId: String?,
    val imageOps: ImageOps?,
    /** Save a scheduled task and indicate whether it can be on time (see [Scheduled]). */
    val scheduleTrigger: ((TriggerDefinition) -> Scheduled)? = null,
    val scheduleAdmin: ScheduleAdmin? = null,
    val runSpec: RunSpec? = null,
    val childHost: ChildRunHost? = null,
    /** The screen sent by the user in this conversation; No time to provide view_user_screen. */
    val userScreens: com.wangzan101.ultronpro.core.screen.user.UserScreenSource? = null,
    /** Users' personal skills; Only after giving (with a skill directory and what the user said this time) does skill_save be provided. */
    val personalSkills: com.wangzan101.ultronpro.core.learn.skills.PersonalSkills? = null,
    /** Change the whitelist entry set by ULTRON-PRO itself; No settings_list or settings_set are provided for empty time. */
    val selfConfig: com.wangzan101.ultronpro.core.self.SelfConfig? = null,
    /** Saved operation records; Provided, and this conversation previously recorded a run of the history_read. */
    val runRecords: com.wangzan101.ultronpro.core.run.record.RunRecords? = null,
    /** Web search configured and enabled by users; No web_search is provided for empty time. */
    val webSearch: com.wangzan101.ultronpro.core.search.WebSearch? = null,
    /** Read the ULTRON-PRO itself; Only for main tasks on the phone where users have UI. */
    val self: com.wangzan101.ultronpro.core.self.SelfPort? = null,
    /** Operate ULTRON-PRO's own interface/files/notifications/clipboard; Like [self], it only applies to UI main tasks on the phone that have users. */
    val selfOperate: com.wangzan101.ultronpro.core.self.SelfPort? = null,
    /** Save a captured PNG in this task's workspace; screen tools do not depend on the sandbox capability. */
    val saveScreenshot: (suspend (String, ByteArray) -> String)? = null,
    /** Cross-session task summary; Provided with task_memory_search / task_memory_timeline / task_memory_step. */
    val taskMemory: com.wangzan101.ultronpro.core.learn.memory.TaskMemoryStore? = null,
    /** The original text of the notice from these two days and summaries of each day, week, and month (accumulated from proactive ability); Only after giving can notices_read be provided. */
    val notices: com.wangzan101.ultronpro.core.proactive.NoticeSource? = null,
    /** Download skills shared by others (web proxies with ULTRON-PRO); Only after giving can skill_import be provided. */
    val skillFetch: com.wangzan101.ultronpro.core.learn.skills.SkillFetch? = null,
    /** Turning a page into text without opening the browser; No web_fetch is provided when empty; pages can only be read through the browser. */
    val webFetch: com.wangzan101.ultronpro.core.search.WebFetch? = null,
)

/** Memories written in a task that are not accepted according to the rules are not counted as consecutive failures up to that many; Any more is counted as usual (see [ToolContext.noteMemoryRefusal]). */
internal const val MAX_QUIET_MEMORY_REFUSALS = 12

/**
 * Things shared during tool execution: configuration, verification materials, capability input ([get]), and a small number of states across tools (rejected payment claims, links allowed to open......).
 * The tool itself is stateless and takes from here. The screen reading state with interface capabilities is also a copy placed in and accessed by the interface state side.
 */
internal class ToolContext(
    val config: ToolConfig,
    val evidence: EvidenceLog,
    /** A statement of all tools that may be provided in this task (page scripts find tools by action). */
    val tools: ToolIndex,
    /** The ability to run skill scripts; Not null. */
    val scripts: BundledScripts?,
    val shots: Shots,
) {
    private val parts = HashMap<CapabilityKey<*>, Any>()

    /** Abilities placed at the start of the mission; Not set to null. */
    @Suppress("UNCHECKED_CAST")
    operator fun <T : Any> get(key: CapabilityKey<T>): T? = parts[key] as T?

    operator fun <T : Any> set(key: CapabilityKey<T>, value: T) { parts[key] = value }

    /** The most recent rejected payment declaration; When taking over payment, add the items and amounts not listed in the model. */
    var refusedPay: ConfirmationRequest? = null
    /** Did you successfully open the app in this task? When not, the checker knows there is no screen to compare with. */
    var appOpened = false
    /** The number of the current call; Actions in the page script are numbered accordingly. */
    var callId = ""
    /** This call leads to which external MCP connector (the name in the configuration); Only when the distribution enters the MCP operation is not empty and the run record is entered. */
    var mcpConnector: String? = null
    /** Notify once when the MCP call starts (the interface marks the task as "Calling X MCP"); The returned closure is reclaimed at the end of the call. */
    var onMcpCallStarted: ((String) -> (() -> Unit))? = null
    /** Actions in tools (page scripts) that do not move the interface are returned to the execution entry via it; Actions in read-only calls and tests that do not give are not performed. */
    var sub: SubActions? = null
    /** Consent to one's own tools at the moment; AgentLoop connects the path waiting for user answers and switches to a fake implementation in testing. */
    var ask: AskPort? = null
    /** Several self-notifications have already been sent for this mission (limited to 3 per task). */
    var selfNotifies = 0
    /** This task has already performed several user browser actions (open/search/login on behalf of others, limited to 5 times per task). */
    /** The round in which the current call is located (the "Nth step" of the loop). */
    var currentStep: Int
        get() = shots.step
        set(v) { shots.step = v }

    /** References provide links to models; open_link without action can only open these (URI and package name must match). */
    val allowedLinks = mutableSetOf<Pair<String, String?>>()

    /** References provide models (package name, domain name): https links on these domains can specify which app to open (see [LinkPolicy.onSite]). */
    val linkSites = mutableSetOf<Pair<String, String>>()

    /** Whether links without action are within the scope provided in the references: verbatim listings, or links to web pages on the app's own site that have been given. */
    fun linkListed(uri: String?, pkg: String?): Boolean =
        (uri to pkg) in allowedLinks || LinkPolicy.onSite(uri, pkg, linkSites)

    private val saved = mutableListOf<Change>()
    val savedChanges: List<Change> get() = synchronized(saved) { saved.toList() }
    fun noteSaved(c: Change) = synchronized(saved) { saved += c }

    /** The most recent stable number returned by memory_search; null means the task has not been searched yet; an empty list means it has not been found recently. */
    @Volatile private var memoryCandidates: List<String>? = null
    fun noteMemorySearch(ids: List<String>) { memoryCandidates = ids }
    fun memorySearchCandidates(): List<String>? = memoryCandidates

    private val memoryRefusals = mutableSetOf<String>()
    /**
     * Record once, as per the rules, write down memories that are not collected; Return to whether this time still counts as "just an answer and not counted as consecutive failures": This clause is not accepted in the first time,
     * Moreover, the number of items not accepted in this mission has not exceeded [MAX_QUIET_MEMORY_REFUSALS]. If the same item is brought up again as is (the reply says don't try again), or too many things are not accepted,
     * Fail as usual, and let the guards who fail in a row stop it—the phone defaults to no move limit, so you can't expect the step limit to be a backup.
     */
    fun noteMemoryRefusal(key: String): Boolean =
        synchronized(memoryRefusals) { memoryRefusals.add(key) && memoryRefusals.size <= MAX_QUIET_MEMORY_REFUSALS }

    /** The tool used this time will be reported by the distributor as the actual effect: "No change" from the effect perspective, no additional reminder here. */
    var reportsEffect = false

    /** In this call, the ability is the time when rhythm intentionally stops (see [ToolExecution.waitMs]); Ability increases when stopped, and the distributor resets the result each time it is called. */
    var pacedWaitMs = 0L

    /** This time, the page paused a few times while pausing (see [com.wangzan101.ultronpro.core.screen.uistate.IdleScroll]); Like [pacedWaitMs], each call to reset only goes to the run record. */
    var idleScrolls = 0
}

/** The declaration fields written by the model are truncated to display the interface as is. */
internal fun capField(s: String): String = s.trim().let { if (it.length <= CONFIRM_FIELD_MAX) it else it.takeWhole(CONFIRM_FIELD_MAX - 1) + "…" }
