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

// Operation assembly: model, running record, memory and knowledge, web page, hint
internal suspend fun TaskRun.assembleModels(snapshot: TaskModelSnapshot): RunModels? {
    val model = snapshot.main ?: return null
    // Users ask one page on the browser page: the page that was lent to the task as the current web tab (see PageLoans); the page was still open when running
    val pageLoan = if (provenance.origin == RunOrigin.Ui) withContext(Dispatchers.Main) { UserBrowser.existing()?.claim(conversationId, key) } else null
    val light = snapshot.light
    val decision = env.decisionModel(service)
    // The division of the same model into two examples would not be cheaper or faster; a ban on the bulk / closing tool would simply increase reassignment and step-by-step operations.
    // This is only a step-by-step shift, and light roles can still be used for ancillary calls such as intent judgement, title and closing.
    val routedLight = light?.takeIf { snapshot.routeLightSeparately }
    val vision = snapshot.vision
    val visionFallbacks = snapshot.visionFallbacks
    val lightFallbacks = snapshot.lightFallbacks

    val (knowledge, skills) = withContext(Dispatchers.IO) {
        // It’s not the owner who is talking: only the knowledge brought with the app is used, and the notes learned are not given.
        if (guest) return@withContext KnowledgeStore(KnowledgeStore.loadBundled()) to GuideCatalog.loadBundled()
        // Self-learning App, the name of the tool that was written before changing it, is now the name of the tool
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
    // If you can't get it on, you won't remember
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
    // What does a App: read once for every job?
    val apps = try { phoneScreen.listApps() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    val speed = FeatureFlags.get(service).speedFlags()
    // Memory and personal skills: same in process; memory is used, only evaluation and visitors are treated in a secondary level
    val switches = MemorySwitches().let { sw ->
        sw.copy(learnSkills = env.evalHooks.learnSkills ?: sw.learnSkills, autoRemember = env.evalHooks.rememberMemory ?: sw.autoRemember)
    }.let { sw ->
        // Not the owner is talking: it's the same thing as the memory switch (no search, no injection, no extraction, no memory tool), no skills, no task summary
        if (guest) sw.copy(useMemory = false, autoRemember = false, learnSkills = false, rememberTasks = false) else sw
    }
    val memory = if (switches.useMemory) withContext(Dispatchers.IO) { memoryRuntime.store() } else null
    val taskMemory = if (switches.taskMemoryEnabled) withContext(Dispatchers.IO) { memoryRuntime.taskMemory() } else null
    val profileSnapshot = if (switches.useMemory) withContext(Dispatchers.IO) {
        runCatching { memoryRuntime.profile().snapshot() }.onFailure { UltronProLog.w(TAG, "profile unavailable", it) }.getOrDefault(emptyList())
    } else emptyList()
    // Users' words: quotes from memory, quotes from skills written as required by users are checked accordingly (in memory only, the task begins to be emptied)
    val utterances = UserUtterances()
    // Personal skills before renaming: the old tool name inside is now on the list
    // Plugin skills for snapshots at start of mission: stop plugin for mission start-up effective next mission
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
    // Internal browser: display of the web page, label pool and script engine for each mission ' s own backstage, to be built only when the site is opened for the first time (no task with a cell phone only);
    // Do not provide web-based tools without WebView in the system
    val webInstalled = runCatching { WebViewCompat.getCurrentWebViewPackage(service) != null }.getOrDefault(false)
    val web = if (!webInstalled) null else LazyWebPort {
        val stack = resources.acquire(Dispatchers.Main, WebStack::close) { WebStack.create(
                service, key, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
                assetLoaders = env.evalHooks.webAssetLoaders,
                // Download and upload the workspace parsed by the current task: just the folder in the App private directory, and does not require the sandbox to be installed.
                workspace = SandboxDirs(service).let { d -> WebStack.Workspace(d.workspace(workspaceKey), d.gate, d.tree) },
            ) }
        webStack = stack
        // The model is marked with a page marked by web_keep_open, and the mission ends with a backstage and is recorded in this round
        stack.keepOrigin = { KeptOrigin(conversationId, runState._runId.value, goal) }
        side.launch {
            // Draws images of web pages in the web interface; clears the images on the top side when changing interfaces; how to show WebPreview
            var last: String? = null
            while (true) {
                delay(WEB_FRAME_MS)
                val surface = dispatcher?.surface
                if (surface == WEB) runState._phoneFrames.value = null
                if (surface != last) {
                    runState._frames.value = null
                    last = surface
                }
                // The label is the page that was borrowed when it was in front of the user, and it was not on the screen as it was in the takeover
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
    // Borrowed page: Build the web page at the beginning and borrow it as the current label; it will be paused when the user touches it (not counting when operating on the mobile phone screen at the moment)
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
    // The screens from the users of this conversation
    val userScreens = (service.application as UltronProApp).userScreens.source(conversationId)
    // The personality is the one selected in the settings and is the same for all conversations; the condition check is an internal read-only JSON check and does not inherit the personality.
    // The model was changed without the same (as the RSP): the selection of any personality on this device should not change the results.
    // The previously attached binds in the dialogue side document are not read.
    val persona = if (conditionCheck || !FeatureFlags.get(service).persona() ||
        env.modelFactory !== TaskEnvironment.defaultModelFactory) null
    else (service.application as UltronProApp).personas.active()
    // The name is the assistant's self-proclaimed (default ULTRON-PRO): both the identity sentence and the fixed head of the personality layer.
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    //Personality is spelled after identity, principles, and general rules; use the same copy for subtasks and main tasks.
    // Option All is default, and the text is empty without a strung layer.
    val personaLayer = persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) }
    val appLang = AppLanguage.current(service)
    val promptWithPersona = SystemPrompt.withPersona(SystemPrompt.identity(assistant), personaLayer)
    // The round in the group: Tell the model that this is the group that talks, that it's the user himself
    val groupPeer = channelPeer?.takeIf { it.group != null }
    val withGroup = groupPeer?.let { peer ->
        val owner = (service.application as UltronProApp).channels.runtimeFor(peer.channelId)?.isOwnerSender(peer) == true
        SystemPrompt.inGroup(promptWithPersona, owner, peer.peerId)
    } ?: promptWithPersona
    val basePrompt = SystemPrompt.withLanguage(withGroup, appLang.tag)
    // This round uses personality: it's a spelled personality layer or a name change; neither is forgotten
    val personaLabel = if (persona != null && (personaLayer != null || assistant != PersonaPrompt.DEFAULT_NICKNAME)) {
        Redactor.text("${persona.name} · v${persona.revision}")
    } else null
    val runSpec = RunSpec(RunId(key), goal, conversationId,
        priorTurns,
        provenance, if (conditionCheck) setOf("web", "sandbox") else null, readOnly = conditionCheck,
        preauthorizedCallNumber = preauthorizedCallNumber,
        // Check only for read-only, no small applications, limited to the one time you write
        miniappScope = miniappScope.takeIf { !conditionCheck }, miniappFeed = miniappFeed.takeIf { !conditionCheck },
        guest = guest, replay = !env.evalHooks.skipReplay)
    return RunPrompt(userScreens, basePrompt, personaLabel, runSpec)
}
