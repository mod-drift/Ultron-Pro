package com.wangzan101.ultronpro.task

import android.os.IBinder
import android.util.DisplayMetrics
import com.wangzan101.ultronpro.browser.PageLoans
import com.wangzan101.ultronpro.cap.phone.a11y.LazyPhoneScreen
import com.wangzan101.ultronpro.cap.web.WebStack
import com.wangzan101.ultronpro.cap.web.WebTab
import com.wangzan101.ultronpro.core.device.access.AppAccessDenied
import com.wangzan101.ultronpro.core.agent.SpeedFlags
import com.wangzan101.ultronpro.core.cap.phone.AppPacePlan
import com.wangzan101.ultronpro.core.model.decision.DecisionModel
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.core.learn.memory.ProfileEntry
import com.wangzan101.ultronpro.core.learn.memory.TaskMemoryStore
import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.run.ResourceScope
import com.wangzan101.ultronpro.core.run.trace.RunTrace
import com.wangzan101.ultronpro.core.model.usage.RunUsageTally
import com.wangzan101.ultronpro.core.model.usage.RunCost
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.screen.user.UserScreenSource
import com.wangzan101.ultronpro.record.DetailedTraces
import com.wangzan101.ultronpro.record.RunHandle
import com.wangzan101.ultronpro.record.RunRecordStore
import com.wangzan101.ultronpro.settings.MemorySwitches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A state that is shared by all stages of the assembly process and released at the end.
 * At each stage ([assembleModels], [assemblePhone]...), record what has been built here; without "recording it in the variable after it is built", it will not be missed if it is canceled in the middle.
 */
internal class RunAssembly(
    val traces: DetailedTraces,
    // Bypass coroutine during the task (assistant connection status, mute and removal monitoring, status release), canceled when the task ends
    val side: CoroutineScope,
) {
    // Virtual screens, web page displays, etc.: Return them immediately after they are built, and put them away together when finishing.
    val resources = ResourceScope()
    val traceTicket = traces.ticket()
    // The measured model requests (including bypass calls) in this run will be recorded in the running record at the end; the cost is always recorded, and when the price is calculated, it will be written in the task details.
    val tally = RunUsageTally(cost = RunCost())
    // The phone side (built-in assistant, accessibility, virtual screen) is only connected when launching_app for the first time: tasks that only use web pages and sandboxes do not require them
    var connection: com.wangzan101.ultronpro.cap.phone.shell.ShellBinding? = null
    var watcher: DeviceStateWatcher? = null
    // Inquiry / Autonomy: Take one copy when starting work, change it when changing to "autonomous mode"; return it when finishing
    var approval: com.wangzan101.ultronpro.settings.RunApproval? = null
    var mute: AudioMute? = null
    // When the task under the model is completed, the destination of each App (on the mobile phone port); at the end, hand it over to the built-in assistant
    var afterTask: com.wangzan101.ultronpro.core.screen.uistate.AfterTaskMarks? = null
    var shellDeath: IBinder.DeathRecipient? = null
    var shellBinder: IBinder? = null
    var record: RunHandle? = null
    var runRecords: RunRecordStore? = null
    // It will be created only when the URL is opened for the first time; if it has not been created before, there is no need to close it.
    var webStack: WebStack? = null
    // The current interface (mobile phone/web page) depends on the distributor; the source of the picture-in-picture picture is switched with it.
    var dispatcher: ToolDispatcher? = null
    var mcpEvents: AutoCloseable? = null
    var liveFeed: AutoCloseable? = null
    // Application access boundary: The tool and preview screen share one copy (built when connecting to the mobile port). When the window does not change, the verification result is directly used. The preview does not need to ask the window every frame.
    var accessGuard: com.wangzan101.ultronpro.core.screen.uistate.AppAccessScreenPort? = null

    suspend fun previewAllowed(): Boolean {
        val guard = accessGuard ?: return false
        return try {
            guard.checkAppAccess()
            true
        } catch (e: CancellationException) { throw e }
        catch (_: AppAccessDenied) { false }
    }
}

internal class RunModels(
    val model: ChatModel,
    // The user asked the page on the browser page: Which page is lent to this task as the current web page label?
    val pageLoan: PageLoans.Loan<WebTab>?,
    val light: ChatModel?,
    val decision: DecisionModel?,
    val routedLight: ChatModel?,
    val vision: ChatModel?,
    val visionFallbacks: List<ChatModel>,
    val lightFallbacks: List<ChatModel>,
    val mainFallbacks: List<ChatModel>,
    val knowledge: KnowledgeStore,
    val skills: GuideCatalog,
)

internal class RunPhone(
    val appAccess: com.wangzan101.ultronpro.settings.AppAccessStore,
    val metrics: DisplayMetrics,
    val pace: AppPacePlan,
    val shellUp: MutableStateFlow<Boolean>,
    val states: DeviceStateWatcher,
    val phoneScreen: LazyPhoneScreen,
    val accessedPhone: com.wangzan101.ultronpro.core.screen.uistate.AppAccessScreenPort,
)

internal class RunRecord(val sink: RunSink, val trace: RunTrace?)

internal class RunMemory(
    val apps: List<Pair<String, String>>,
    val speed: SpeedFlags,
    val switches: MemorySwitches,
    val memory: MemoryStore?,
    val taskMemory: TaskMemoryStore?,
    val profileSnapshot: List<ProfileEntry>,
    val utterances: UserUtterances,
    val catalog: GuideCatalog,
)

internal class RunPrompt(val userScreens: UserScreenSource, val basePrompt: String, val personaLabel: String?, val runSpec: RunSpec)

internal class RunTools(val runApproval: com.wangzan101.ultronpro.settings.RunApproval, val promptHook: com.wangzan101.ultronpro.plugin.PluginPromptHook, val tools: ToolDispatcher)
