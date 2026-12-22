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
 * A state that is shared by all stages of the assembly process in one run and needs to be released at the end.
 * The stages ([assembleModels], [assemblePhone]...) are written here; the cancellation will not be missed without "recognizing the variables" .
 */
internal class RunAssembly(
    val traces: DetailedTraces,
    // Bypass coroutine during the task (assistant connection status, mute and removal monitoring, status release), canceled when the task ends
    val side: CoroutineScope,
) {
    // Virtual screen, web display, etc.: build it right here and put it away at the end
    val resources = ResourceScope()
    val traceTicket = traces.ticket()
    // Model requests (including call by side) measured in this operation are recorded in the log; costs are always recorded and the details of the assignment are written in the calculation of the price
    val tally = RunUsageTally(cost = RunCost())
    // The cell phone side (inline assistant, barrier-free, virtual screen) was only connected to the first launch_app: they were not needed for the task of using web pages and sandboxes only
    var connection: com.wangzan101.ultronpro.cap.phone.shell.ShellBinding? = null
    var watcher: DeviceStateWatcher? = null
    // Ask / for autonomy: take one at work and change when changing the "autonomy mode"; return at end
    var approval: com.wangzan101.ultronpro.settings.RunApproval? = null
    var mute: AudioMute? = null
    // Leave App at the end of the task (on the mobile phone port); leave it to the built-in assistant when the end of the task is completed
    var afterTask: com.wangzan101.ultronpro.core.screen.uistate.AfterTaskMarks? = null
    var shellDeath: IBinder.DeathRecipient? = null
    var shellBinder: IBinder? = null
    var record: RunHandle? = null
    var runRecords: RunRecordStore? = null
    // It's only built when it's first opened; it doesn't have to be closed if it's not built
    var webStack: WebStack? = null
    // The current interface (phone / page) is based on the distribution; the source of the picture is changed by it
    var dispatcher: ToolDispatcher? = null
    var mcpEvents: AutoCloseable? = null
    var liveFeed: AutoCloseable? = null
    // Apply access borders: tools and preview images are shared (build when you connect your mobile phone) and the results of the check are followed when the window is not changed, and previews do not have to ask the window for each frame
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
    // User asks one page on the browser page: the page is lent to the task as the current web tab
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
