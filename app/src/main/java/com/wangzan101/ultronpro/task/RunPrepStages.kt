package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.core.agent.SystemPrompt
import com.wangzan101.ultronpro.core.prompt.PersonaPrompt
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.MemorySwitches
import kotlinx.coroutines.CancellationException
import androidx.webkit.WebViewCompat
import com.wangzan101.ultronpro.cap.web.LazyWebPort
import com.wangzan101.ultronpro.cap.web.WebStack
import com.wangzan101.ultronpro.cap.web.KeptOrigin
import com.wangzan101.ultronpro.cap.web.WebTab
import com.wangzan101.ultronpro.browser.PageLoans
import com.wangzan101.ultronpro.browser.UserBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.core.assembly.legacyNames
import com.wangzan101.ultronpro.core.cap.web.WEB
import com.wangzan101.ultronpro.task.TaskRun.Companion.WEB_FRAME_MS
import com.wangzan101.ultronpro.task.TaskRun.Companion.TAG

// Running assembly: model, running records, memory and knowledge, web pages, prompt words
internal suspend fun TaskRun.assembleModels(snapshot: TaskModelSnapshot): RunModels? {
    val model = snapshot.main ?: return null
    // The user asks a page on the browser page: Which page is lent to this task as the current web page label (see PageLoans); it can only be borrowed when the page is still open when running.
    val pageLoan = if (provenance.origin == RunOrigin.Ui) withContext(Dispatchers.Main) { UserBrowser.existing()?.claim(conversationId, key) } else null
    val light = snapshot.light
    val decision = env.decisionModel(service)
    // Splitting the same model into two instances is not cheaper or faster; disabling it for bulk/finishing tools will only increase rerouting and step-by-step operations.
    // This only skips the step-by-step division of labor, and lightweight roles can still be used for auxiliary calls such as intention judgment, titles, and closings.
    val routedLight = light?.takeIf { snapshot.routeLightSeparately }
    val vision = snapshot.vision
    val visionFallbacks = snapshot.visionFallbacks
    val lightFallbacks = snapshot.lightFallbacks

    val (knowledge, skills) = withContext(Dispatchers.IO) {
        // It’s not the owner who is talking: only the knowledge brought with the app is used, and the notes learned are not given.
        if (guest) return@withContext KnowledgeStore(KnowledgeStore.loadBundled()) to GuideCatalog.loadBundled()
        // In the self-study app knowledge, the tool name written before the name was changed to the current one
        val learnedNotes = legacyNames().let { legacy -> memoryRuntime.appKnowledge().notes().mapValues { it.value.copy(text = legacy.rewrite(it.value.text)) } }
        KnowledgeStore(KnowledgeStore.loadBundled(), learnedNotes) to GuideCatalog.loadBundled()
    }
    return RunModels(model, pageLoan, light, decision, routedLight, vision, visionFallbacks, lightFallbacks,
        snapshot.mainFallbacks, knowledge, skills)
}

internal suspend fun TaskRun.assembleRecord(a: RunAssembly): RunRecord {
    var record by a::record
    var runRecords by a::runRecords
    val resources = a.resources
    val traces = a.traces
    val traceTicket = a.traceTicket
    // If the record cannot be opened, it will not be recorded and the task will continue to run.
    val sink: RunSink = withContext(Dispatchers.IO) {
        runCatching {
            val runs = (service.application as com.wangzan101.ultronpro.UltronProApp).runRecords.also { runRecords = it }
            runs.open(goal).also { opened ->
                record = opened
                runState._runId.value = opened.runId
                service.rememberRecord(this@assembleRecord, opened.runId)
                mcpExternalId?.let { ext ->
                    (service.application as? com.wangzan101.ultronpro.UltronProApp)?.remoteTasks?.rememberRun(ext, opened.runId)
                }
            }
        }.onFailure { UltronProLog.w(TAG, "run record unavailable, running without it", it) }.getOrNull()
    } ?: RunSink.NONE
    val trace = record?.takeIf { traceTicket != null }?.let { run ->
        resources.acquire(Dispatchers.IO, traces.store::finish) { traces.start(traceTicket, run.runId) }
    }
    return RunRecord(sink, trace)
}

internal suspend fun TaskRun.assembleMemory(m: RunModels, ph: RunPhone): RunMemory {
    val skills = m.skills
    val phoneScreen = ph.phoneScreen
    // Which apps are installed: Read each task once, if you can’t read it, just ignore it; use it as reference material.
    val apps = try { phoneScreen.listApps() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    val speed = FeatureFlags.get(service).speedFlags()
    // Memory and personal skills: the same copy in the process; memory is always used, only evaluation and visitor turn off
    val switches = MemorySwitches().let { sw ->
        sw.copy(learnSkills = env.evalHooks.learnSkills ?: sw.learnSkills, autoRemember = env.evalHooks.rememberMemory ?: sw.autoRemember)
    }.let { sw ->
        // It’s not the master talking: it’s the same as turning off the memory master switch (no retrieval, no injection, no retrieval, no memory tools), no skills learned, no task summary
        if (guest) sw.copy(useMemory = false, autoRemember = false, learnSkills = false, rememberTasks = false) else sw
    }
    val memory = if (switches.useMemory) withContext(Dispatchers.IO) { memoryRuntime.store() } else null
    val taskMemory = if (switches.taskMemoryEnabled) withContext(Dispatchers.IO) { memoryRuntime.taskMemory() } else null
    val profileSnapshot = if (switches.useMemory) withContext(Dispatchers.IO) {
        runCatching { memoryRuntime.profile().snapshot() }.onFailure { UltronProLog.w(TAG, "profile unavailable", it) }.getOrDefault(emptyList())
    } else emptyList()
    // What the user said this time: memorized quotations and quotations of skills written according to user requirements are all checked accordingly (only in memory, the task starts to be cleared)
    val utterances = UserUtterances()
    // Personal skills accumulated before the name change: the old tool names inside are replaced with the current ones when loading
    // Plug-in skills take a snapshot at the beginning of the task: start and stop the plug-in in the middle of the task, and it will not take effect until the next task.
    val catalog = if (guest) skills else GuideCatalog.withPersonal(
        skills, memoryRuntime.skills(), legacyNames()::rewrite,
        plugins = (service.application as UltronProApp).plugins.skillsSnapshot(),
    )
    return RunMemory(apps, speed, switches, memory, taskMemory, profileSnapshot, utterances, catalog)
}

internal suspend fun TaskRun.assembleWeb(a: RunAssembly, ph: RunPhone): LazyWebPort? {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    val metrics = ph.metrics
    // Built-in browser: Each task has its own background web page display, tag pool and script engine, which are built when the URL is opened for the first time (not built for tasks that only use mobile phones);
    // When there is no WebView in the system, web tools are not provided.
    val webInstalled = runCatching { WebViewCompat.getCurrentWebViewPackage(service) != null }.getOrDefault(false)
    val web = if (!webInstalled) null else LazyWebPort {
        val stack = resources.acquire(Dispatchers.Main, WebStack::close) { WebStack.create(
                service, key, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
                assetLoaders = env.evalHooks.webAssetLoaders,
                // Download and upload the workspace parsed by the current task: just the folder in the App private directory, and does not require the sandbox to be installed.
                workspace = SandboxDirs(service).let { d -> WebStack.Workspace(d.workspace(workspaceKey), d.gate, d.tree) },
            ) }
        webStack = stack
        // The page marked by the model with web_keep_open will be left in the background when the task is completed, and will be recorded under the name of this round (the round will be displayed below in the dialogue, and a sentence will be added if it is closed)
        stack.keepOrigin = { KeptOrigin(conversationId, runState._runId.value, goal) }
        side.launch {
            // In the web interface, picture-in-picture displays the screen displayed on the web page; when changing the interface, first clear the previous screen; how to display it, see WebPreview
            var last: String? = null
            while (true) {
                delay(WEB_FRAME_MS)
                val surface = dispatcher?.surface
                if (surface == WEB) runState._phoneFrames.value = null
                if (surface != last) {
                    runState._frames.value = null
                    last = surface
                }
                // When the current tab is the borrowed page, it is right in front of the user, and the screen is not displayed just like during takeover.
                val show = WebPreview.of(onWeb = surface == WEB, hasTab = stack.hasVisibleTab, handedOver = stack.handedOver || stack.onBorrowedTab)
                when (show) {
                    WebPreview.Frames -> withContext(Dispatchers.IO) { stack.host.latestFrame() }?.let { runState._frames.value = it }
                    WebPreview.Hidden, WebPreview.NoPage -> runState._frames.value = null
                    WebPreview.Off -> Unit
                }
                runState._webOpen.value = show.open
            }
        }
        stack.screen
    }
    return web
}

internal suspend fun TaskRun.lendPage(a: RunAssembly, m: RunModels, ph: RunPhone, web: LazyWebPort?) {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val pageLoan = m.pageLoan
    val phoneScreen = ph.phoneScreen
    // Borrowed page: Create a web page at the beginning and borrow it as the current label; it will be paused when the user touches it (it does not count when operating on the mobile phone screen at the moment)
    if (pageLoan != null && web != null && web.prepare()) webStack?.let { stack ->
        withContext(Dispatchers.Main) {
            stack.borrowedTouches = { pageLoan.touches }
            UserBrowser.existing()?.loans?.bind(pageLoan, object : PageLoans.Borrower<WebTab> {
                override fun take(tab: WebTab) = stack.borrow(tab)
                override fun giveBack(tab: WebTab) = stack.giveBack(tab)
                override fun swap(prev: WebTab, next: WebTab) = stack.swapBorrowed(prev, next)
                override fun adopt(tab: WebTab) = stack.adopt(tab)
                override fun touched() {
                    if (stack.onBorrowedTab && !(phoneScreen.acquired && dispatcher?.surface != WEB)) phoneRuntime.userOnPage()
                }
            })
        }
    }
}

internal suspend fun TaskRun.assemblePrompt(a: RunAssembly, priorTurns: List<Turn>): RunPrompt {
    // The screen sent by the user in this conversation (saved in the workspace along with the conversation)
    val userScreens = (service.application as UltronProApp).userScreens.source(conversationId)
    // The personality is the one selected in the settings and is the same for all conversations; the condition check is an internal read-only JSON check and does not inherit the personality.
    // It will not be included when the model source is changed during the evaluation (same as the backup chain): which personality is selected on this device should not change the evaluation results.
    // Bindings previously saved in the file next to the conversation are no longer read.
    val persona = if (conditionCheck || !FeatureFlags.get(service).persona() ||
        env.modelFactory !== TaskEnvironment.defaultModelFactory) null
    else (service.application as UltronProApp).personas.active()
    // The title is the assistant's self-proclaimed name (default ULTRON-PRO): it is used in identity sentences and fixed headers at the personality level.
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    // Personality is spelled after identity, principles, and general rules; use the same copy for subtasks and main tasks.
    // When the options are all default and the text is empty, there are no layers to build.
    val personaLayer = persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) }
    val appLang = AppLanguage.current(service)
    val promptWithPersona = SystemPrompt.withPersona(SystemPrompt.identity(assistant), personaLayer)
    // Group round: tell the model this is a group chat and whether the person speaking is the user himself
    val groupPeer = channelPeer?.takeIf { it.group != null }
    val withGroup = groupPeer?.let { peer ->
        val owner = (service.application as UltronProApp).channels.runtimeFor(peer.channelId)?.isOwnerSender(peer) == true
        SystemPrompt.inGroup(promptWithPersona, owner, peer.peerId)
    } ?: promptWithPersona
    val basePrompt = SystemPrompt.withLanguage(withGroup, appLang.tag)
    // Personality was used in this round: the personality layer was spelled out, or just the title was changed; if neither was done, it will not be remembered.
    val personaLabel = if (persona != null && (personaLayer != null || assistant != PersonaPrompt.DEFAULT_NICKNAME)) {
        Redactor.text("${persona.name} · v${persona.revision}")
    } else null
    val runSpec = RunSpec(RunId(key), goal, conversationId,
        priorTurns,
        provenance, if (conditionCheck) setOf("web", "sandbox") else null, readOnly = conditionCheck,
        preauthorizedCallNumber = preauthorizedCallNumber,
        // The condition check is read-only, does not install small applications, and is limited to the writing time only.
        miniappScope = miniappScope.takeIf { !conditionCheck }, miniappFeed = miniappFeed.takeIf { !conditionCheck },
        guest = guest, replay = !env.evalHooks.skipReplay)
    return RunPrompt(userScreens, basePrompt, personaLabel, runSpec)
}
