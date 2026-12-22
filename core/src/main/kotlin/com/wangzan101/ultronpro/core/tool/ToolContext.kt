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

/** The configuration of this task (model, skills, memory, switches); the respective ports and switches of the abilities are in the abilities. */
internal class ToolConfig(
    val visionEnabled: Boolean,
    val skills: GuideCatalog?,
    val recordFrames: Boolean,
    val vision: VisionService?,
    val inlineScreen: Boolean,
    /** Element priority: Readable pages do not send screenshots to the main model, and automatically add pictures when they cannot be read. */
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
    /** The screen sent by the user in this conversation; view_user_screen is not provided if there is none. */
    val userScreens: com.wangzan101.ultronpro.core.screen.user.UserScreenSource? = null,
    /** Personal skills of users; skill_save is available only (and with skill catalogues, this time the user says). */
    val personalSkills: com.wangzan101.ultronpro.core.learn.skills.PersonalSkills? = null,
    /** Change the whitelist entry set by ULTRON-PRO itself; settings_list and settings_set will not be provided when empty. */
    val selfConfig: com.wangzan101.ultronpro.core.self.SelfConfig? = null,
    /** The saved running record; history_read is provided when this conversation has previously recorded a running round. */
    val runRecords: com.wangzan101.ultronpro.core.run.record.RunRecords? = null,
    /** Web search configured and enabled by the user; web_search is not provided when empty. */
    val webSearch: com.wangzan101.ultronpro.core.search.WebSearch? = null,
    /** Reads the status of ULTRON-PRO; only the main mission of a user UI on a mobile phone. */
    val self: com.wangzan101.ultronpro.core.self.SelfPort? = null,
    /** Operate ULTRON-PRO's own interface / file / to notify / clipboard; like [self], only a user-owned UI main job is given to a mobile phone. */
    val selfOperate: com.wangzan101.ultronpro.core.self.SelfPort? = null,
    /** Save a captured PNG in this task's workspace; screen tools do not depend on the sandbox capability. */
    val saveScreenshot: (suspend (String, ByteArray) -> String)? = null,
    /** Cross-session task summary; task_memory_search / task_memory_timeline / task_memory_step is provided only if given. */
    val taskMemory: com.wangzan101.ultronpro.core.learn.memory.TaskMemoryStore? = null,
    /** The original text of the notices of these two days and the saved summary of each day, week, and month (saved by the initiative); notices_read will be provided only after it is given. */
    val notices: com.wangzan101.ultronpro.core.proactive.NoticeSource? = null,
    /** Download skills shared by others (network proxy with ULTRON-PRO); skill_import is provided only after giving. */
    val skillFetch: com.wangzan101.ultronpro.core.learn.skills.SkillFetch? = null,
    /** Fetch a page into text without opening the browser; when it is empty, web_fetch is not provided and the page can only be read with the browser. */
    val webFetch: com.wangzan101.ultronpro.core.search.WebFetch? = null,
)

/** Memory writes that are not accepted according to the rules in a task will not be counted as consecutive failures until this many; any more will be counted as usual (see [ToolContext.noteMemoryRefusal]). */
internal const val MAX_QUIET_MEMORY_REFUSALS = 12

/**
 * Things shared when the tool is executed: configuration, verification materials, things put in by capabilities ([get]), and a small amount of status across tools (rejected payment declarations, allowed links to be opened...).
 * The tool itself is stateless, and everything is taken from here. The screen reading status with the interface capability is also put in and is accessed from the interface status side.
 */
internal class ToolContext(
    val config: ToolConfig,
    val evidence: EvidenceLog,
    /** Statement of all tools that may be provided by this task (the page script looks for tools by action). */
    val tools: ToolIndex,
    /** The ability to run skill scripts; null if not. */
    val scripts: BundledScripts?,
    val shots: Shots,
) {
    private val parts = HashMap<CapabilityKey<*>, Any>()

    /** The ability is what is put in at the beginning of the task; if not put in, it is null. */
    @Suppress("UNCHECKED_CAST")
    operator fun <T : Any> get(key: CapabilityKey<T>): T? = parts[key] as T?

    operator fun <T : Any> set(key: CapabilityKey<T>, value: T) { parts[key] = value }

    /** The latest rejected payment declaration; when taking over the payment, add the goods and amounts not written in the model. */
    var refusedPay: ConfirmationRequest? = null
    /** Whether the app has been successfully opened in this task; if not, the checker knows that there is no screen to compare. */
    var appOpened = false
    /** The number of this call; the actions in the page script are numbered according to this number. */
    var callId = ""
    /** Which external MCP connector this call went to (the name in the configuration); it is only non-empty during the distribution into the MCP operation and is entered into the running record. */
    var mcpConnector: String? = null
    /** MCP calls once notified (the interface labels the task as "X MCP is calling"); returned closed packages are recovered when the call is over. */
    var onMcpCallStarted: ((String) -> (() -> Unit))? = null
    /** The actions in the tool (page script) that does not move the interface will be returned to the execution entrance through it; if it is not provided in the read-only call or test, the actions in it will not be executed. */
    var sub: SubActions? = null
    /** The current agreement of the self-tool; AgentLoop connects the route to the user's answer and is replaced by a false test. */
    var ask: AskPort? = null
    /** This task has sent several self-notifications (limited to 3 per task). */
    var selfNotifies = 0
    /** This task has been performed several times by user browser actions (open/search/log in, each task is limited to 5 times). */
    /** This call is made by the rotation ( "N step" of the cycle). */
    var currentStep: Int
        get() = shots.step
        set(v) { shots.step = v }

    /** The links to the models are given in the reference materials; open_link without action can only open these (uri and package name must be consistent). */
    val allowedLinks = mutableSetOf<Pair<String, String?>>()

    /** The model (package name, domain name) given in the reference material: https links on these domain names can be specified to be opened by which App (see [LinkPolicy.onSite]). */
    val linkSites = mutableSetOf<Pair<String, String>>()

    /** Whether the link without action is in the range given by reference: listed verbatim, or the web link given to the KK1KT home site. */
    fun linkListed(uri: String?, pkg: String?): Boolean =
        (uri to pkg) in allowedLinks || LinkPolicy.onSite(uri, pkg, linkSites)

    private val saved = mutableListOf<Change>()
    val savedChanges: List<Change> get() = synchronized(saved) { saved.toList() }
    fun noteSaved(c: Change) = synchronized(saved) { saved += c }

    /** The most recent stable number returned by memory_search; null means that this task has not been searched yet, and an empty list means that it cannot be searched recently. */
    @Volatile private var memoryCandidates: List<String>? = null
    fun noteMemorySearch(ids: List<String>) { memoryCandidates = ids }
    fun memorySearchCandidates(): List<String>? = memoryCandidates

    private val memoryRefusals = mutableSetOf<String>()
    /**
     * The first time I wrote about the routine, the last time I wrote about it, the return was not "just an answer, not a consecutive failure": the first time I didn't take this, I was not able to get it
     * And this task does not accept more than [MAX_QUIET_MEMORY_REFUSALS] items. The same item is mentioned again as it is (I said in the reply not to try again), or the person who did not accept it saved too much,
     * The usual failure is to be left to the successive failed guards — the default no-step on the mobile phone, the upper limit of the step.
     */
    fun noteMemoryRefusal(key: String): Boolean =
        synchronized(memoryRefusals) { memoryRefusals.add(key) && memoryRefusals.size <= MAX_QUIET_MEMORY_REFUSALS }

    /** The caller will be given a distributioner's "no change" and no hints to the effect. */
    var reportsEffect = false

    /** The ability in this call is the time when the rhythm is intentionally stopped (see [ToolExecution.waitMs]); the ability is increased when it stops, and the result is handed in after the dispatcher clears it every time it is called. */
    var pacedWaitMs = 0L

    /** When staying in this call, the page was slightly scrolled a few times (see [com.wangzan101.ultronpro.core.screen.uistate.IdleScroll]); like [pacedWaitMs], it is cleared every time it is called, and only the running record is entered. */
    var idleScrolls = 0
}

/** The declaration fields written by the model are truncated so that they can be displayed on the interface as they are. */
internal fun capField(s: String): String = s.trim().let { if (it.length <= CONFIRM_FIELD_MAX) it else it.takeWhole(CONFIRM_FIELD_MAX - 1) + "…" }
