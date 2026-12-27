package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.learn.knowledge.Link
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeEntry
import com.wangzan101.ultronpro.core.screen.observation.CORE_SOURCE
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.memory.Change
import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.safety.gate.GateTarget
import com.wangzan101.ultronpro.core.run.SKIPPED_FOR_NEW_MESSAGE
import com.wangzan101.ultronpro.core.run.waitOrSteer
import com.wangzan101.ultronpro.core.safety.verify.Evidence
import com.wangzan101.ultronpro.core.screen.vision.ImageOps
import com.wangzan101.ultronpro.core.screen.vision.ModelImage
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.wangzan101.ultronpro.core.screen.visual.Shots
import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.Paced
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.capability.PromptSections
import com.wangzan101.ultronpro.core.safety.guard.OffScreenGuard

/**
 * Tool call entry: parse parameters, find the tool by name in [ToolRegistry], then finish the tool shared by all tools
 * (After the action, attach a screen, clear the points obtained from the image, a list of actions, and verify materials.) The specific tools are all within their own capabilities, but I don't recognize them here.
 * Created by the assembly layer according to the task's capabilities: [tools] are all tools (in the order they were sent to the model), [sections] are the system prompt groups of paragraphs (in the order they are joined).
 *
 * The interface state of interface capabilities (mobile phones, web pages) is not here: the assembly layer gives a [SurfaceLayer], and the distributor only does interface tasks before and after each call.
 * Before each call, note which screen ([aim]) the tool belongs to. If you use the wrong screen number, don't assign it to the port; just specify which tool to use.
 */
class ToolDispatcher internal constructor(
    private val capabilities: List<Capability>,
    tools: List<AgentTool>,
    private val sections: List<PromptSections>,
    config: ToolConfig,
    /** The floor shared by interfaces; Create tools according to the context of the task (put the interface state into the context, and the tool for the ability is taken from there). */
    surfaceLayer: (ToolContext) -> SurfaceLayer,
    /** How to recognize the tool name before the change (see [LegacyNames]). */
    formerPrefix: Map<String, String> = emptyMap(),
    renamed: Map<String, String> = emptyMap(),
    /** What to do now with the removed old name → without alternative tools (see [LegacyNames]). */
    retired: Map<String, String> = emptyMap(),
    /** The entire old name → the current name (see [LegacyNames]). */
    moved: Map<String, List<String>> = emptyMap(),
    /** External options that can change availability; Only these tools are rechecked before the directory and execution. */
    dynamicCapabilities: Set<String> = emptySet(),
) {
    private val evidenceLog = EvidenceLog()
    private val shots = Shots()
    internal val ctx = ToolContext(
        config, evidenceLog, ToolIndex(tools), capabilities.firstNotNullOfOrNull { it.scripts }, shots,
    )
    /** The layer shared by interface capabilities (mobile phones, web pages); Everything on the interface passes through it. */
    private val surfaces = surfaceLayer(ctx)

    init {
        capabilities.forEach { it.onTaskStart(ctx) }
    }

    /** Groups that only expand after use: one set of collectible abilities, one set of universal tools shared by abilities with screens ([ToolGroups.SCREENS]]; They are always present when the screen is not stored). */
    private val folding: List<String> = capabilities.filter { it.folds }.map { it.id }
    private val screenGroups: Set<String> = capabilities.filter { it.folds && it.family != null }.map { it.id }.toSet()

    private fun groupOf(t: AgentTool): String? = when {
        t.capability in folding -> t.capability
        t.withScreens && screenGroups.isNotEmpty() -> ToolGroups.SCREENS
        else -> null
    }

    private val registry = ToolRegistry(ctx, tools, ::groupOf, dynamicCapabilities)

    /** Ability groups that have been deployed for this mission (in order of deployment). */
    private val opened = linkedSetOf<String>()
    /** Ability groups that have actually used this task (have adjusted tools within the group; Entrances that are sufficient for use alone are not counted): The next round starts in advance based on this. */
    private val usedGroups = linkedSetOf<String>()

    /** This task gives a tool but no entry point for the group (in read-only tasks, running commands is not given): No acceptance, start from the start to avoid the whole group being invisible. */
    private val entryless: Set<String> by lazy { folding.filter { registry.members(it).isNotEmpty() && !registry.hasEntry(it) }.toSet() }

    /** Expanded ability sets (excluding [ToolGroups.SCREENS]). */
    val expanded: Set<String> get() = entryless + opened

    /** This mission really used the ability set. */
    val used: Set<String> get() = usedGroups.toSet()

    /** Expand [group] (This task provides its tools before expanding); Returns true for newly expanded items. */
    fun expand(group: String): Boolean = group in folding && group !in entryless && registry.members(group).isNotEmpty() && opened.add(group)

    /**
     * Opening pre-expansion: groups used in the previous round ([previous]), and abilities that are considered essential this time (sandbox when carrying files in the workspace, see [Capability.preload]).
     * Returns the expanded group.
     */
    fun preload(task: String, previous: Collection<String>): List<String> {
        val words = PageValues.plain(task)
        return capabilities.filter { it.folds && (it.id in previous || it.preload(words)) }.map { it.id }.filter(::expand)
    }

    /** User's sentence removes the explanations for each ability (see [Capability.userWords]); This time, he also removed the citation and attachment lines for his typing, see [com.wangzan101.ultronpro.core.agent.UserWords.typed]. */
    fun userWords(text: String): String = capabilities.fold(text) { t, c -> c.userWords(t) }

    private fun openSet(): Set<String> = expanded.let { e -> if (e.any { it in screenGroups }) e + ToolGroups.SCREENS else e }

    /**
     * Tools given to the model at this moment: always present, expanded groups (full text), collected groups only for entry (brief explanation), fixed order (see [ToolGroups]).
     * [screenExtra] is a definition that loops with a set of screens (multiple steps at once). [all] when each group is expanded.
     */
    fun offeredNow(screenExtra: List<ToolSpec> = emptyList(), all: Boolean = false): List<ToolSpec> =
        registry.layered(if (all) folding.toSet() + ToolGroups.SCREENS else openSet(), if (screenGroups.isEmpty()) emptyMap() else mapOf(ToolGroups.SCREENS to screenExtra)).let {
            if (screenGroups.isEmpty()) it + screenExtra else it
        }

    /** Previous tool name → current name; Used when reading old personal skills or methods; when calling old names, prompt new names. */
    val legacy = LegacyNames(ctx.tools, formerPrefix, renamed, retired, moved)

    /** Viewing the model; When empty (no model available for viewing in the settings), no visual tools are provided. */
    val vision: VisionService? get() = ctx.config.vision
    /** The main model can see the diagram itself. */
    val seesImages: Boolean get() = ctx.config.visionEnabled
    /** After the write operation succeeds, wait for the interface to stabilize before reading another screen, and insert the difference from the previous screen into the screen field of the result. */
    val inlineScreen: Boolean get() = ctx.config.inlineScreen
    /** The user's words this time are verified by the memory_save/memory_edit citations; AgentLoop to add it. */
    val utterances: UserUtterances? get() = ctx.config.utterances
    private val imageOps: ImageOps? get() = ctx.config.imageOps

    /** Loop the 'available channels' for practical purposes (see if the skill has webpage methods). */
    internal val skillCatalog: GuideCatalog? get() = ctx.config.skills
    /** The one I've been using recently with interface capabilities; The first (phone) at the start of the mission. */
    val surface: String get() = surfaces.current

    /** The version of the current location written in the running status (mobile or desktop version of the webpage); No or unreadable is null. */
    suspend fun placeMode(): String? = surfaces.mode()

    /** This task provides tools for running skill scripts (see the notes in the references). */
    fun scriptsOffered(): Boolean = ctx.scripts?.offered() == true

    /**
     * In the system prompt, the paragraphs of each capability and core are checked according to the same tool list sent to the model [specs]] to determine if they exist; The collected ability group only has its own segment after it is unfolded.
     * [all] When each group is expanded (the prompt version counts as the full version).
     */
    fun promptSections(specs: List<ToolSpec>, all: Boolean = false): List<String> {
        val offered = specs.map { it.name }.toSet()
        val screens = capabilities.filter { it.family != null }.count { c -> offered.any { n -> ctx.tools[n]?.capability == c.id } }
        val open = if (all) null else capabilities.filter { !it.folds || it.id in expanded }.map { it.id }.toSet()
        val openScreens = capabilities.filter { it.family != null && (open == null || it.id in open) }
            .count { c -> offered.any { n -> ctx.tools[n]?.capability == c.id } }
        val env = PromptEnv(offered, inlineScreen, screens, open, openScreens)
        return sections.flatMap { it.sections(env) }
    }

    /** Guarding tools that don't move the screen (one copy for this task); Not null. */
    fun offScreenGuard(): OffScreenGuard? = capabilities.firstNotNullOfOrNull { it.guard() }

    fun definitions(): List<ToolSpec> = registry.definitions()

    /** Changes screen and page states (to pass lock screen/pause levels): Triggered by the risk declared by the tool. */
    fun writesScreen(name: String): Boolean = registry.declared(name)?.writesScreen == true

    /** Tools that do not move the screen (sandbox type): Do not enter the screen guards; each guard manages them separately; The image in the result is a file. */
    fun offScreen(name: String): Boolean = registry.declared(name)?.offScreen == true

    /** The purpose of the model writing for this call (additional reason parameter); The tool itself has a field called 'reason', which is null if left blank or empty. */
    fun callReason(name: String, args: JsonObject): String? {
        if (registry.declared(name)?.def?.ownReason == true) return null
        return (args["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null }
    }

    /** Look up the tool's declaration by name (actions, batch capability, ...... on the interface). */
    val index: ToolIndex get() = ctx.tools

    /** Names of tools that can be placed in do_steps, in the order listed in the definition. */
    fun batchable(): List<String> = registry.batchable()

    /** The actions this tool performs; Unrecognized names are null. */
    fun verb(name: String?): Verb? = ctx.tools.verb(name)

    /** Which screen does this tool operate on (screen tool capability ID); Screen tools are not null. */
    fun surfaceOf(name: String): String? = surfaces.surfaceOf(registry.declared(name))

    /** The interface and actions inside are returned one by one through the execution portal (page script). */
    fun composite(name: String): Boolean = registry.declared(name)?.composite == true

    /** See [AgentTool.boundedInside]. */
    fun boundedInside(name: String): Boolean = registry.declared(name)?.boundedInside == true

    /** Irreversibility determination by what to view the target of this tool; Only tools declared as External have this. */
    fun gateTarget(name: String): GateTarget? = registry.declared(name)?.takeIf { it.risk == Risk.External }?.gateTarget

    /** After each cycle of cropping and compressing history, it tells the distributor model which reads are still visible (by number); Send the full amount when the base of the difference is not in it. */
    fun setVisibleObservations(readIds: Set<String>) = surfaces.setVisible(readIds)

    /**
     * Start a single call: note which screen it is operating on (screen tools are its own, while general tools with surface parameters are by parameters; The rest are still used as the current piece),
     * Until the corresponding [release]. The execution entry point is entered once before judgment and once again during distribution.
     */
    fun aim(name: String, args: JsonObject) {
        surfaces.enter(registry.declared(name)?.aimAt(args))
    }

    /** That call ended; Only when it succeeds does that screen count as the most recent operation (failed calls do not change the default value). */
    fun release(succeeded: Boolean) = surfaces.leave(succeeded)

    /**
     * Tools for operating this screen using the number of another screen: do not hand over to the port, and the result is wrong_surface, indicating which screen the number belongs to and which tool to use.
     * If you can't identify which screen the number is (expired too long, misspelled), it is null and handed it over to the tool as usual (treated as expired).
     */
    fun misaimed(name: String, args: JsonObject): ToolExecution? = registry.declared(name)?.let { surfaces.misaimed(it, args, ctx.tools) }

    /** Read-only calls (screen read, failure reports, etc.): Tool declarations that change screens, pages, or sandboxes are all rejected; these can only be done through the execution entry point. */
    suspend fun executeRead(call: Part.ToolCall, step: Int? = null): ToolExecution {
        val tool = registry.declared(call.name)
        if (tool != null && (!tool.readOnly || !tool.readOnly(parseArgs(call.argsJson)))) {
            return fail("not_a_read", Feedback.format("not_a_read", "tool" to call.name), recoverable = false)
        }
        return dispatch(call, step, null)
    }

    /**
     * [pass] Only the execution entry can be obtained (guards, checkpoints, irreversibility checks, and records are all there).
     * [step]: The number of the loop's rounds, matching the "Nth step" of the collapsed summary; If not given, count as the number of calls executed.
     * [sub]: Actions in web_script return to the loop through it (guarding, level, and recording remain normal); If you don't give it, don't perform any actions in the script.
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun execute(call: Part.ToolCall, pass: ActionPass, step: Int? = null, sub: SubActions? = null): ToolExecution = dispatch(call, step, sub)

    private var executed = 0

    /** The host can provide operational level manual control; The core does not rely on interface or device input implementation. */
    var manualControl: com.wangzan101.ultronpro.core.run.ManualControl? = null
    private val manualObserver = com.wangzan101.ultronpro.core.run.ManualControl.Observer()

    private suspend fun dispatch(call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        return try { withScreenControl(call.name, successful = { it: ToolExecution -> it.content["ok"] != JsonPrimitive(false) }) {
            dispatchAutomatic(call, step, sub)
        } } catch (e: com.wangzan101.ultronpro.core.run.ManualControl.Interrupted) {
            fail(com.wangzan101.ultronpro.core.run.ManualControl.CHANGED, e.message.orEmpty(), recoverable = true)
        }
    }

    /** Operate on a single screen only; Each substep of a combination script passes through this entrance, and non-screen tools do not occupy touch rights. */
    internal suspend fun <T> withScreenControl(name: String, successful: (T) -> Boolean, block: suspend () -> T): T {
        val control = manualControl ?: return block()
        if (offScreen(name) || composite(name)) return block()
        val verb = verb(name)
        val observation = verb in setOf(Verb.Observe, Verb.ListElements, Verb.Screenshot, Verb.ReadPage)
        // The backend webpage body cannot prove that the current screen has been viewed; Each distributor records its own observation generation.
        return control.automatic(observation, refresh = observation && verb != Verb.ReadPage,
            refreshed = successful, observer = manualObserver, block = block)
    }

    private suspend fun dispatchAutomatic(call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        surfaces.skip()
        val tool = registry[call.name] ?: return unknown(call.name, parseArgs(call.argsJson))
        // Tools in the group (entries, or models that have been adjusted from memory but not shown to them) run as usual; That group is then expanded, and the result says, the next call will reveal the whole group
        val group = groupOf(tool)
        if (group != null && group != ToolGroups.SCREENS && tool.entry != Entry.Alone) usedGroups += group
        val opening = when {
            group == null || tool.entry == Entry.Alone -> null
            group == ToolGroups.SCREENS -> surfaces.current.takeIf { it in screenGroups }
            else -> group
        }?.takeIf(::expand)
        val result = dispatchTool(tool, call, step, sub)
        val nextGroups = result.followUpTools.mapNotNull { verb ->
            ctx.tools.nameOf(verb)?.let { registry[it] }?.let(::groupOf)
        }.distinct().filter(::expand)
        val openings = listOfNotNull(opening) + nextGroups
        return if (openings.isEmpty()) result else result.with(content = JsonObject(result.content + (MORE_TOOLS to JsonPrimitive(openings.joinToString("\n") { opened ->
            Feedback.format("group_opened", "group" to opened,
                "examples" to registry.members(opened).filter { registry[it]?.entry == null }.take(4).joinToString())
        }))))
    }

    private suspend fun dispatchTool(tool: AgentTool, call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        val args = try {
            val el = if (call.argsJson.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(call.argsJson)
            Args(tool.def(ctx), el as? JsonObject ?: throw ArgError("arguments", "must be a JSON object"))
        } catch (e: ArgError) {
            return invalid(e)
        } catch (e: kotlinx.serialization.SerializationException) {
            return invalid(ArgError("arguments", "not valid JSON"))
        }
        shots.idAsSnapshot(args.o)?.let { return it }
        misaimed(call.name, args.o)?.let { return it }
        aim(call.name, args.o)
        var ok = false
        try {
            return run(tool, args, call, step, sub).also { ok = it.content["ok"] == JsonPrimitive(true) }
        } finally {
            release(ok)
        }
    }

    private suspend fun run(tool: AgentTool, args: Args, call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        executed++
        ctx.currentStep = step ?: executed
        evidenceLog.step = ctx.currentStep
        ctx.callId = call.id
        ctx.sub = sub
        // The actions in the page script also go through this: each person records their own pause, and the outer layer still holds the inner one
        val outerWait = ctx.pacedWaitMs
        val outerIdle = ctx.idleScrolls
        ctx.pacedWaitMs = 0
        ctx.idleScrolls = 0
        var mcpConnector: String? = null
        // Preparation on the interface (route goals, a quick look before changing screen actions) and finishing are all on one side of the interface
        val result = surfaces.around(tool, args.o, inlineScreen) { reportsEffect ->
            // Nested call (action in the page script): connectors passed by the inner layer are called by the inner layer this time, while the outer layer restores its own version
            val outerMcpConnector = ctx.mcpConnector
            ctx.mcpConnector = null
            ctx.reportsEffect = reportsEffect
            try {
                if (!tool.yieldsToSteer) tool.execute(args, ctx)
                else waitOrSteer { tool.execute(args, ctx) } ?: failCode(SKIPPED_FOR_NEW_MESSAGE)
            } catch (e: com.wangzan101.ultronpro.core.device.access.AppAccessDenied) {
                throw e
            } catch (e: ArgError) {
                invalid(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail("operation_failed", Feedback.format("operation_failed", "tool" to tool.name, "error" to (e.message ?: e::class.simpleName)))
            } finally {
                ctx.reportsEffect = false
                mcpConnector = ctx.mcpConnector
                ctx.mcpConnector = outerMcpConnector
            }
        }
        val waited = ctx.pacedWaitMs
        ctx.pacedWaitMs = outerWait + waited
        val idled = ctx.idleScrolls
        ctx.idleScrolls = outerIdle + idled
        val ok = result.content["ok"] == JsonPrimitive(true)
        if (tool.logged) evidenceLog.logAction(stepLabel(), tool.name, tool.logTarget(args.o, result, ctx), tool.logTyped(args.o, result), result, tool.wideTarget)
        // What you read (those given by the ability in the results, and tools given separately according to the results) are recorded in the ledger, and the results are replaced with the entries in the ledger
        val seen = remember(result.observations + tool.observations(args.o, result, evidenceLog), tool.capability)
        // Enter the text in the input box (port clearly states it's not the password box): then the input box in the screen will not respond as proof
        if (tool.verb == Verb.TypeText && ok && result.content["secret"] == JsonPrimitive(false)) args.o.argStr("text")?.let(evidenceLog::noteTyped)
        // Scroll lightly through the page while staying: only record the runtime, no model input; Passing MCP connectors are also recorded only in the same way
        val record = if (idled == 0 && mcpConnector == null) result.record else JsonObject(buildMap {
            putAll(result.record)
            if (idled > 0) put("idleScrolls", JsonPrimitive(idled))
            mcpConnector?.let { put("mcpConnector", JsonPrimitive(it)) }
        })
        return result.with(observations = seen, place = placeAfter(tool.verb, result.content), waitMs = waited, record = record)
    }

    /** Record in the ledger; If the source is not written, press [capability] (the core tool is core). Return to the ledger and record the few entries, each one handed over to [observer]. */
    private fun remember(observations: List<Observation>, capability: String?): List<Observation> =
        observations.mapNotNull { o -> evidenceLog.observe(if (o.source != null) o else o.copy(source = capability ?: CORE_SOURCE))?.also { observer?.invoke(it) } }

    /** Each entry is recorded in the evidence ledger (operation records are recorded as is, and evaluations can be rebuilt as planned); Set by loop. */
    var observer: ((Observation) -> Unit)? = null

    /** MCP calls notifications for start/end (looping to mark the task status as which connector is being called). */
    fun observeMcpCalls(onStarted: (String) -> (() -> Unit)) {
        ctx.onMcpCallStarted = onStarted
    }

    /** Unfamiliar tools; When using the name before the change, clearly state what the current name is (do not replace the model with a new name). */
    private fun unknown(name: String, args: JsonObject) = ToolExecution(buildJsonObject {
        put("ok", false); put("error", "unknown_tool"); put("tool", name)
        val now = legacy.replacements(name, args).filter { registry[it] != null }
        val instead = legacy.retiredAs(name)
        put("message", if (instead != null) Feedback.format("unknown_tool_retired", "name" to name, "instead" to instead)
            else if (now.isNotEmpty()) Feedback.format("unknown_tool_renamed", "name" to name, "tools" to now.joinToString(" or "))
            else Feedback.format("unknown_tool", "name" to name, "tools" to (registry.listedNames().joinToString())))
        put("recoverable", true)
    })

    /** The current location of the evidence ledger (see [EvidenceLedger.lastId]); Record the action before it, then use [readSince] to see if the action has been reread afterward. */
    fun ledgerMark(): Int = evidenceLog.ledger.lastId

    fun readSince(mark: Int): Boolean = evidenceLog.ledger.readSince(mark)

    /** Find the tool registered for this task by name; Not recognized as null. */
    internal fun declared(name: String): AgentTool? = registry.declared(name)

    /** Risks declared by tools; Unrecognized names are null. */
    fun declaredRisk(name: String): Risk? = registry.declared(name)?.risk
    /** Tools declare approval risks according to this parameter (only tools not on the screen have this); Not declared as null. */
    fun approvalRisk(name: String, args: JsonObject = JsonObject(emptyMap())): com.wangzan101.ultronpro.core.action.Risk? =
        registry.declared(name)?.approvalRisk(args)

    /** ask_user Received user responses; The checker corresponds to the facts provided by the user. */
    /** The screen (the text on the screen) sent by the user is also based on this: the content mentioned in the answer comes from here. */
    fun noteUserScreen(screen: com.wangzan101.ultronpro.core.screen.user.UserScreen) {
        if (screen.blocked || screen.lines.isEmpty()) return
        evidenceLog.observe(Observation(ObsKind.Read, screen.lines.joinToString("\n") { it.text }, source = CORE_SOURCE,
            place = screen.packageName?.let(com.wangzan101.ultronpro.core.screen.observation.Place::app),
            trust = com.wangzan101.ultronpro.core.screen.observation.Trust.Untrusted))
    }

    /** Quest End: Each ability releases items obtained during the mission. */
    fun taskEnded() = capabilities.forEach { it.onTaskEnd(ctx) }

    fun noteUserAnswer(prompt: String, answer: String) {
        evidenceLog.observe(Observation(ObsKind.UserSaid, "Asked the user \"${prompt.take(200)}\", the user answered: $answer", source = CORE_SOURCE))
        capabilities.forEach { it.onUserAnswered(ctx) }
    }

    /**
     * Evidence for the checker: Take another look at the ability you have recently been using ([Capability.freshLook], which does not affect what the model is holding), plus the evidence ledger and action list for this mission.
     * [withImage] is displayed along with the same frame; Do not screenshot the anti-screenshot page. [fresh] is false and will not be read (only when the ledger is checked literally).
     */
    suspend fun evidence(withImage: Boolean = false, fresh: Boolean = true): Evidence {
        val e = evidenceLog
        // If you can't see the current state, you still hand over what you've read before, and the checker will judge it
        val look = if (fresh) capabilities.firstOrNull { it.id == surface }?.freshLook(ctx, withImage) else null
        return Evidence(look?.observations.orEmpty(), look?.image, e.ledger.copy(), e.actionLog.toList(), look?.protected == true, ctx.appOpened,
            e.takeovers.toList(), userFacts = e.userFacts.toList())
    }

    /** When enabled, retrieve the target element and anchor point before executing the write operation (when the playback switch is on, set by loop). */
    var captureTargets: Boolean
        get() = surfaces.captureTargets
        set(v) { surfaces.captureTargets = v }

    /** For operation logs: the model number corresponds to the port number at this moment (provided on one side of the interface; None is empty). */
    fun portRecord(tool: String, args: JsonObject): JsonObject = surfaces.portRecord(registry.declared(tool), args)

    /** Wait until the place where you are using it stabilizes, at most [timeoutMs]; The unread status also returns as usual. */
    suspend fun settle(timeoutMs: Long, stableRevision: Long? = null) = surfaces.settle(timeoutMs, stableRevision)

    /** The words visible in the current usage area (one per element, no numbering, no alterations to the model's hand); If unreadable, it is null. */
    suspend fun visibleText(): List<String> = surfaces.visibleText()

    /** At that moment, wait in the place where [until] is established (or notice an unexpected event, or when the deadline is reached, [interrupted]); See [SurfaceLayer.waitUntil]. */
    suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome = surfaces.waitUntil(until, clock, interrupted)

    /** At this moment, this screen needs to perform an external action (send, submit): the ability to be handed over to this screen ([Capability.onOutwardStart]), and after finishing, it must continue with [[outwardEnd]. */
    fun outwardStart(site: String) {
        capabilities.firstOrNull { it.id == surface }?.onOutwardStart(ctx, site)
    }

    /** External action completed ([done]: completed). */
    fun outwardEnd(site: String, done: Boolean) {
        capabilities.firstOrNull { it.id == surface }?.onOutwardEnd(ctx, site, done)
    }

    /** At this moment, this screen needs to perform a modification action: pause for a moment according to the speed of this screen's ability ([Capability.beforeWrite]). */
    internal suspend fun beforeWrite(tool: String, outward: Boolean): Paced {
        suspend fun prepare() = capabilities.firstOrNull { it.id == surface }?.beforeWrite(ctx, verb(tool), outward) ?: Paced.NONE
        return manualControl?.automatic(observer = manualObserver) { prepare() } ?: prepare()
    }

    /** That action is done: the ability to be handed over to this screen ([Capability.afterWrite]). */
    internal fun afterWrite(tool: String, result: JsonObject) {
        capabilities.firstOrNull { it.id == surface }?.afterWrite(ctx, verb(tool), result)
    }

    /** Only after the takeover outcome is returned do you know, and the action list is recorded in a loop (the checker can determine whether the takeover actually occurred). */
    fun noteTakeover(reason: String, back: HandBack) {
        val effect = when (back.outcome) {
            HandBackOutcome.complete -> if (back.userFinished) "User says they have completed it themselves (unverified)" else "User returned (unverified)"
            HandBackOutcome.skipped -> "Takeover is skipped"
            HandBackOutcome.timeout -> "Takeover timeout, no one handled it"
            HandBackOutcome.aborted -> "The task was canceled"
        }
        evidenceLog.noteTakeover("${stepLabel()} ${ctx.tools.nameOf(Verb.HandToUser)}($reason) $effect")
        if (back.outcome == HandBackOutcome.complete) capabilities.forEach { it.onUserAnswered(ctx) }
    }

    /** The "Nth step" in the exercise list matches the rotation number (the steps in the batch belong to the same round); There are no rounds for playback. */
    private fun stepLabel() = if (ctx.currentStep > 0) "Step ${ctx.currentStep}." else "Replay"

    /** A drawing sent to the master model, unified with [ModelImage]; [screenshotId] is the replay number of the screen image. */
    fun modelImage(img: ByteArray, screenshotId: Int?): Part = ModelImage.part(img, imageOps, screenshotId)

    /**
     * The main model can view a frame of the current location and its number (can be viewed back); If protected pages or payment pages are not provided, and nothing is opened or unavailable, it is null.
     * Use it when returning it during playback.
     */
    suspend fun imageNow(): Pair<ByteArray, Int>? = surfaces.imageNow()

    /** Current appearance: Assign the model's content ([content], registered and numbered as if reading it) along with the image at the same moment ([image], not null). */
    class Glance(val content: JsonObject, val image: ByteArray?, val imageId: Int, val observations: List<Observation> = emptyList())

    /** When the main model can view the image, it moves and then looks again: the content and image are at the same moment; Null when nothing is open. What you read is recorded in the ledger. */
    suspend fun lookNow(): Glance? = surfaces.viewNow()?.let { v -> Glance(v.content, v.image, v.imageId, remember(v.observations, surface)) }

    /** Will the tool that opens the link allow this set of parameters at this moment (only checking the link rules and references, not executing). */
    fun linkAllowed(action: String?, uri: String?, pkg: String?): Boolean =
        LinkPolicy.check(action, uri, pkg) == null && (action != null || ctx.linkListed(uri, pkg))

    /** Loop registers these links when handing linked references to the model. */
    fun allowLinks(links: List<Link>) {
        links.forEach { ctx.allowedLinks += it.uri to it.packageName }
    }

    /** Same as above, a full reference material: verbatim links, plus links from the app's own site (opened by its package). */
    fun allowLinks(e: KnowledgeEntry) {
        allowLinks(e.links)
        e.packages.forEach { p -> e.webDomains.forEach { d -> ctx.linkSites += p to d } }
    }

    /** In this task, memory_save / memory_edit wrote (the result card shows changes and can be undone). */
    val savedChanges: List<Change> get() = ctx.savedChanges

    private companion object {
        /** The field described in the results when expanded into a set. */
        const val MORE_TOOLS = "moreTools"
    }

    /** For testing: Check if any images are still in the records. */
    internal fun keepsRecallImages(): Boolean = shots.recalls.any { it.png != null }
}
