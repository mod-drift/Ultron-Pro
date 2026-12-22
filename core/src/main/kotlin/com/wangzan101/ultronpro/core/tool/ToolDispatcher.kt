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
 * The entrance to tool calling: parse the parameters, find the tool execution in [ToolRegistry] by name, and then do the finishing touches common to all tools
 * (Attach a screen after the action, clear the points obtained from looking at the picture, action list, and verification materials). The specific tools are all in their respective abilities, so I don’t know them here.
 * Created by the assembly layer according to the capabilities of this task: [tools] is all the tools (in the order sent to the model), [sections] is the system prompt words for each group of paragraphs (in the splicing order).
 *
 * The interface status of interface capabilities (mobile phones, web pages) is not here: the assembly layer gives a [SurfaceLayer], and the dispatcher only does interface things through it before and after each call.
 * Before each call, press the screen to which the tool belongs and note which screen ([aim]) you are operating. If you use the wrong screen number, do not hand it over to the port and directly indicate which set of tools to use.
 */
class ToolDispatcher internal constructor(
    private val capabilities: List<Capability>,
    tools: List<AgentTool>,
    private val sections: List<PromptSections>,
    config: ToolConfig,
    /** The layer shared by interface capabilities; built according to the tool context of this task (the interface state is put into the context, and the capability tools are taken from there). */
    surfaceLayer: (ToolContext) -> SurfaceLayer,
    /** How to recognize the tool name before it was renamed (see [LegacyNames]). */
    formerPrefix: Map<String, String> = emptyMap(),
    renamed: Map<String, String> = emptyMap(),
    /** Old names removed without replacement → what to do now (see [LegacyNames]). */
    retired: Map<String, String> = emptyMap(),
    /** The entire renamed old name → the current name (see [LegacyNames]). */
    moved: Map<String, List<String>> = emptyMap(),
    /** External selectors have the ability to change availability; only these tools are in the directory and rechecked before execution. */
    dynamicCapabilities: Set<String> = emptySet(),
) {
    private val evidenceLog = EvidenceLog()
    private val shots = Shots()
    internal val ctx = ToolContext(
        config, evidenceLog, ToolIndex(tools), capabilities.firstNotNullOfOrNull { it.scripts }, shots,
    )
    /** There is a layer shared by interface capabilities (mobile phones, web pages); everything on the interface goes through it. */
    private val surfaces = surfaceLayer(ctx)

    init {
        capabilities.forEach { it.onTaskStart(ctx) }
    }

    /** Groups that are expanded only when used: one group for each collapsed ability, and one group for common tools shared by screen abilities ([ToolGroups.SCREENS]; they are always there when there is no collapsed screen). */
    private val folding: List<String> = capabilities.filter { it.folds }.map { it.id }
    private val screenGroups: Set<String> = capabilities.filter { it.folds && it.family != null }.map { it.id }.toSet()

    private fun groupOf(t: AgentTool): String? = when {
        t.capability in folding -> t.capability
        t.withScreens && screenGroups.isNotEmpty() -> ToolGroups.SCREENS
        else -> null
    }

    private val registry = ToolRegistry(ctx, tools, ::groupOf, dynamicCapabilities)

    /** The ability groups that have been expanded for this task (in the order of expansion). */
    private val opened = linkedSetOf<String>()
    /** Ability groups that have actually been used in this mission (tools in the group have been adjusted; entrances that are sufficient for single use are not counted): The next round will be started accordingly. */
    private val usedGroups = linkedSetOf<String>()

    /** This task gives tools to the group, but does not give any entrance (no command is given in the read-only task): Do not accept it, expand it from the beginning, so that the entire group cannot be seen. */
    private val entryless: Set<String> by lazy { folding.filter { registry.members(it).isNotEmpty() && !registry.hasEntry(it) }.toSet() }

    /** Expanded capability groups (excluding [ToolGroups.SCREENS]). */
    val expanded: Set<String> get() = entryless + opened

    /** The ability group that was really used in this task. */
    val used: Set<String> get() = usedGroups.toSet()

    /** Expand [group] (expanded only after this task provides its tools); newly expanded returns true. */
    fun expand(group: String): Boolean = group in folding && group !in entryless && registry.members(group).isNotEmpty() && opened.add(group)

    /**
     * Pre-expand at the start: the groups used in the last round ([previous]), and the abilities that are considered to be useful this time (for the sandbox when bringing files in the workspace, see [Capability.preload]).
     * Returns the expanded group.
     */
    fun preload(task: String, previous: Collection<String>): List<String> {
        val words = PageValues.plain(task)
        return capabilities.filter { it.folds && (it.id in previous || it.preload(words)) }.map { it.id }.filter(::expand)
    }

    /** In this sentence, the user removes the description of each capability (see [Capability.userWords]); in his typing this time, he also needs to remove the reference and attachment lines, see [com.wangzan101.ultronpro.core.agent.UserWords.typed]. */
    fun userWords(text: String): String = capabilities.fold(text) { t, c -> c.userWords(t) }

    private fun openSet(): Set<String> = expanded.let { e -> if (e.any { it in screenGroups }) e + ToolGroups.SCREENS else e }

    /**
     * The tools sent to the model at this moment: the always-present, expanded group (full text), the closed group only for entry (short description), and the order is fixed (see [ToolGroups]).
     * [screenExtra] is a separate definition given by the loop itself that appears with groups with screens (multiple steps at a time). [all] When each group is expanded.
     */
    fun offeredNow(screenExtra: List<ToolSpec> = emptyList(), all: Boolean = false): List<ToolSpec> =
        registry.layered(if (all) folding.toSet() + ToolGroups.SCREENS else openSet(), if (screenGroups.isEmpty()) emptyMap() else mapOf(ToolGroups.SCREENS to screenExtra)).let {
            if (screenGroups.isEmpty()) it + screenExtra else it
        }

    /** The tool name before the name change → the current name; used when reading old personal skills and practices. When calling the old name, the new name will be prompted. */
    val legacy = LegacyNames(ctx.tools, formerPrefix, renamed, retired, moved)

    /** Picture viewing model; when it is empty (there is no model that can view pictures in the settings), no visual tools are provided. */
    val vision: VisionService? get() = ctx.config.vision
    /** The main model can see the picture by itself. */
    val seesImages: Boolean get() = ctx.config.visionEnabled
    /** After the write operation is successful, wait until the interface is stable before reading another screen, and put the difference with the previous screen into the screen field of the result. */
    val inlineScreen: Boolean get() = ctx.config.inlineScreen
    /** What the user said this time, the quotations of memory_save / memory_edit are checked accordingly; AgentLoop adds them. */
    val utterances: UserUtterances? get() = ctx.config.utterances
    private val imageOps: ImageOps? get() = ctx.config.imageOps

    /** The idea is to use the "available channels" for replaying (see if skills are available on the web). */
    internal val skillCatalog: GuideCatalog? get() = ctx.config.skills
    /** The ID of the recently used interface capability; it was the first one (mobile phone) when the task started. */
    val surface: String get() = surfaces.current

    /** The version of the current place written in the running status (mobile version, computer version of the web page); if it is not available or cannot be read, it is null. */
    suspend fun placeMode(): String? = surfaces.mode()

    /** This task provides tools for running skill scripts (notes for reference materials are written according to it). */
    fun scriptsOffered(): Boolean = ctx.scripts?.offered() == true

    /**
     * The ability and core paragraphs in the system prompt word are judged according to the same tool list [specs] sent to the model; the closed ability group will only have its own paragraph after being expanded.
     * When [all] is used, each group is expanded (the prompt word version is calculated as all of them).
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

    /** The guard of the tool that does not move the screen (one copy of this task); if not, it is null. */
    fun offScreenGuard(): OffScreenGuard? = capabilities.firstNotNullOfOrNull { it.guard() }

    fun definitions(): List<ToolSpec> = registry.definitions()

    /** Will change the screen and page status (to pass the lock screen/pause level): launched by the risk declared by the tool. */
    fun writesScreen(name: String): Boolean = registry.declared(name)?.writesScreen == true

    /** Tools that do not move the screen (sandbox type): do not enter the screen guard, and are managed by their respective guards; the pictures in the results are files. */
    fun offScreen(name: String): Boolean = registry.declared(name)?.offScreen == true

    /** The purpose written by the model for this call (additional reason parameter); the tool itself has a field called reason, and it is null when it is not written or empty. */
    fun callReason(name: String, args: JsonObject): String? {
        if (registry.declared(name)?.def?.ownReason == true) return null
        return (args["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null }
    }

    /** Check the statement of the tool by name (action, whether it can be batched, the statement on the interface...). */
    val index: ToolIndex get() = ctx.tools

    /** Tool names that can be put into do_steps, in the order listed in the definition. */
    fun batchable(): List<String> = registry.batchable()

    /** The action performed by this tool; unknown names are null. */
    fun verb(name: String?): Verb? = ctx.tools.verb(name)

    /** On which screen this tool acts (the ability id of the screen tool); if it is not a screen tool, it is null. */
    fun surfaceOf(name: String): String? = surfaces.surfaceOf(registry.declared(name))

    /** Don’t move on the interface, and the actions inside will be returned one by one through the execution entrance (page script). */
    fun composite(name: String): Boolean = registry.declared(name)?.composite == true

    /** See [AgentTool.boundedInside]. */
    fun boundedInside(name: String): Boolean = registry.declared(name)?.boundedInside == true

    /** Irreversible determination of how to view the target of this tool; only tools declared as External have it. */
    fun gateTarget(name: String): GateTarget? = registry.declared(name)?.takeIf { it.risk == Risk.External }?.gateTarget

    /** After each trimming and compressing history of the loop, tell the distributor model which reads (by number) can still be seen; if the base of the difference is not among them, the full amount will be sent. */
    fun setVisibleObservations(readIds: Set<String>) = surfaces.setVisible(readIds)

    /**
     * Start with a call: note which screen it is operating (the screen tool is its own screen, general tools with surface parameters are based on parameters; the rest use the current screen),
     * Until the corresponding [release]. The execution entry is entered once before judgment and again during distribution.
     */
    fun aim(name: String, args: JsonObject) {
        surfaces.enter(registry.declared(name)?.aimAt(args))
    }

    /** The call ends; the screen that succeeds is considered the most recently operated screen (failed calls do not change the default value). */
    fun release(succeeded: Boolean) = surfaces.leave(succeeded)

    /**
     * Use the number of another screen to operate the tool on this screen: If it is not handed over to the port, the result is wrong_surface, indicating which screen the number belongs to and which tool should be used.
     * If you cannot recognize which screen the number belongs to (it has expired too long or was spelled incorrectly), it will be null, and it will be handed over to the tool as usual (processed as expired).
     */
    fun misaimed(name: String, args: JsonObject): ToolExecution? = registry.declared(name)?.let { surfaces.misaimed(it, args, ctx.tools) }

    /** Read-only calls (screen reading, failure reporting, etc.): Tool statements that will change the screen, page or sandbox are all rejected, and those can only be done through the execution entrance. */
    suspend fun executeRead(call: Part.ToolCall, step: Int? = null): ToolExecution {
        val tool = registry.declared(call.name)
        if (tool != null && (!tool.readOnly || !tool.readOnly(parseArgs(call.argsJson)))) {
            return fail("not_a_read", Feedback.format("not_a_read", "tool" to call.name), recoverable = false)
        }
        return dispatch(call, step, null)
    }

    /**
     * [pass] is only available from the execution entrance (guards, levels, irreversible determinations, and records are all there).
     * [step]: Cycle numbering of the rotation, consistent with the "N step" of the folding summary; no call is given by the number of times it has been performed.
     * [sub]: The actions in web_script return to the loop through it (guards, levels, and records are as usual); if not given, the actions in the script will not be performed.
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun execute(call: Part.ToolCall, pass: ActionPass, step: Int? = null, sub: SubActions? = null): ToolExecution = dispatch(call, step, sub)

    private var executed = 0

    /** The host provides run-level manual control; the core does not rely on interface or device input implementation. */
    var manualControl: com.wangzan101.ultronpro.core.run.ManualControl? = null
    private val manualObserver = com.wangzan101.ultronpro.core.run.ManualControl.Observer()

    private suspend fun dispatch(call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        return try { withScreenControl(call.name, successful = { it: ToolExecution -> it.content["ok"] != JsonPrimitive(false) }) {
            dispatchAutomatic(call, step, sub)
        } } catch (e: com.wangzan101.ultronpro.core.run.ManualControl.Interrupted) {
            fail(com.wangzan101.ultronpro.core.run.ManualControl.CHANGED, e.message.orEmpty(), recoverable = true)
        }
    }

    /** Only locks a single screen operation; the sub-steps of the combined script pass through this entrance respectively, and non-screen tools do not occupy touch rights. */
    internal suspend fun <T> withScreenControl(name: String, successful: (T) -> Boolean, block: suspend () -> T): T {
        val control = manualControl ?: return block()
        if (offScreen(name) || composite(name)) return block()
        val verb = verb(name)
        val observation = verb in setOf(Verb.Observe, Verb.ListElements, Verb.Screenshot, Verb.ReadPage)
        // The main text of the back-office page does not prove that the current image has been seen; each dispenser records its own observational sequence.
        return control.automatic(observation, refresh = observation && verb != Verb.ReadPage,
            refreshed = successful, observer = manualObserver, block = block)
    }

    private suspend fun dispatchAutomatic(call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        surfaces.skip()
        val tool = registry[call.name] ?: return unknown(call.name, parseArgs(call.argsJson))
        // The tools in the group that are kept (the portal, or the model that was not shown to it by memory) are implemented as usual; its group is then developed, and the result is that the next call will see the whole group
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
        // The actions in the page script go through here: each remembers his or her own stay, and the outer layers are contained in it
        val outerWait = ctx.pacedWaitMs
        val outerIdle = ctx.idleScrolls
        ctx.pacedWaitMs = 0
        ctx.idleScrolls = 0
        var mcpConnector: String? = null
        // The preparation on the interface (targeting for route, action to change interface) and the closing are on the side of the interface
        val result = surfaces.around(tool, args.o, inlineScreen) { reportsEffect ->
            // Embedded Call (actions in page script): This call from the inner connector to the inner layer restores its own part to the outer layer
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
        // Read (results of capacity, tools, results) entered in the books, and changed to the books
        val seen = remember(result.observations + tool.observations(args.o, result, evidenceLog), tool.capability)
        // Words that enter the input box (port expressly not a password box): the input box in the screen is not shown to testify to the answer
        if (tool.verb == Verb.TypeText && ok && result.content["secret"] == JsonPrimitive(false)) args.o.argStr("text")?.let(evidenceLog::noteTyped)
        // Gently scroll through the page while staying: only the running record will be recorded, not the model; the MCP connector passed by will also be recorded.
        val record = if (idled == 0 && mcpConnector == null) result.record else JsonObject(buildMap {
            putAll(result.record)
            if (idled > 0) put("idleScrolls", JsonPrimitive(idled))
            mcpConnector?.let { put("mcpConnector", JsonPrimitive(it)) }
        })
        return result.with(observations = seen, place = placeAfter(tool.verb, result.content), waitMs = waited, record = record)
    }

    /** Record it in the ledger; if there is no source, press [capability] (the core tool is core). Return the items recorded in the ledger and give each item to [observer]. */
    private fun remember(observations: List<Observation>, capability: String?): List<Observation> =
        observations.mapNotNull { o -> evidenceLog.observe(if (o.source != null) o else o.copy(source = capability ?: CORE_SOURCE))?.also { observer?.invoke(it) } }

    /** Each observation recorded in the evidence ledger (the running record is recorded accordingly, and the evaluation can still reconstruct the ledger); set by the loop. */
    var observer: ((Observation) -> Unit)? = null

    /** Notification of MCP call start/end (the loop marks the task status as which connector is being called). */
    fun observeMcpCalls(onStarted: (String) -> (() -> Unit)) {
        ctx.onMcpCallStarted = onStarted
    }

    /** Unknown tool; if it is the name before the name change, please indicate what it is called now (the model will not be replaced with a new name). */
    private fun unknown(name: String, args: JsonObject) = ToolExecution(buildJsonObject {
        put("ok", false); put("error", "unknown_tool"); put("tool", name)
        val now = legacy.replacements(name, args).filter { registry[it] != null }
        val instead = legacy.retiredAs(name)
        put("message", if (instead != null) Feedback.format("unknown_tool_retired", "name" to name, "instead" to instead)
            else if (now.isNotEmpty()) Feedback.format("unknown_tool_renamed", "name" to name, "tools" to now.joinToString(" or "))
            else Feedback.format("unknown_tool", "name" to name, "tools" to (registry.listedNames().joinToString())))
        put("recoverable", true)
    })

    /** The current position of the evidence ledger (see [EvidenceLedger.lastId]); note it before the action, and then use [readSince] to see if it has been re-read after the action. */
    fun ledgerMark(): Int = evidenceLog.ledger.lastId

    fun readSince(mark: Int): Boolean = evidenceLog.ledger.readSince(mark)

    /** Find the tool registered for this task by name; if not recognized, it will be null. */
    internal fun declared(name: String): AgentTool? = registry.declared(name)

    /** Risk of tool declaration; null for unrecognized names. */
    fun declaredRisk(name: String): Risk? = registry.declared(name)?.risk
    /** The approval risk declared by the tool according to this parameter (only for tools that are not on the screen); if not declared, it is null. */
    fun approvalRisk(name: String, args: JsonObject = JsonObject(emptyMap())): com.wangzan101.ultronpro.core.action.Risk? =
        registry.declared(name)?.approvalRisk(args)

    /** The user answer obtained by ask_user; the checker compares it with the facts given by the user. */
    /** The screen (words on the screen) sent by the user is also based on: the content on the screen mentioned in the answer comes from here. */
    fun noteUserScreen(screen: com.wangzan101.ultronpro.core.screen.user.UserScreen) {
        if (screen.blocked || screen.lines.isEmpty()) return
        evidenceLog.observe(Observation(ObsKind.Read, screen.lines.joinToString("\n") { it.text }, source = CORE_SOURCE,
            place = screen.packageName?.let(com.wangzan101.ultronpro.core.screen.observation.Place::app),
            trust = com.wangzan101.ultronpro.core.screen.observation.Trust.Untrusted))
    }

    /** End of the mission: Each ability will let go of things that started during the mission. */
    fun taskEnded() = capabilities.forEach { it.onTaskEnd(ctx) }

    fun noteUserAnswer(prompt: String, answer: String) {
        evidenceLog.observe(Observation(ObsKind.UserSaid, "Ask user \"${prompt.take(200)}\" to answer: $answer", source = CORE_SOURCE))
        capabilities.forEach { it.onUserAnswered(ctx) }
    }

    /**
     * Evidence for the verifier: Take another look at the recently used ability ([Capability.freshLook], which does not affect what the model has in hand), plus the evidence ledger and action list of this task.
     * [withImage] is used together with one frame; the anti-screenshot page will not be captured. When [fresh] is false, it will no longer be viewed (as long as the ledger is being verified literally).
     */
    suspend fun evidence(withImage: Boolean = false, fresh: Boolean = true): Evidence {
        val e = evidenceLog
        // I can't see what's happening right now, and I'll give it what I read before. It's up to the examiner
        val look = if (fresh) capabilities.firstOrNull { it.id == surface }?.freshLook(ctx, withImage) else null
        return Evidence(look?.observations.orEmpty(), look?.image, e.ledger.copy(), e.actionLog.toList(), look?.protected == true, ctx.appOpened,
            e.takeovers.toList(), userFacts = e.userFacts.toList())
    }

    /** When it is on, the target element and anchor point are taken before the write operation is executed (set by the loop when the playback switch is on). */
    var captureTargets: Boolean
        get() = surfaces.captureTargets
        set(v) { surfaces.captureTargets = v }

    /** For running records: the port number corresponding to the model number at the moment (given on the interface side; if not, it is empty). */
    fun portRecord(tool: String, args: JsonObject): JsonObject = surfaces.portRecord(registry.declared(tool), args)

    /** Wait for the place being used at the moment to stabilize, up to [timeoutMs]; if the status cannot be read, return as usual. */
    suspend fun settle(timeoutMs: Long, stableRevision: Long? = null) = surfaces.settle(timeoutMs, stableRevision)

    /** The words that are seen in the place where they are used at this point (one in each element, not registering the number, not changing the model's hand); they cannot be read in blank. */
    suspend fun visibleText(): List<String> = surfaces.visibleText()

    /** Wait until [until] is established (or see an accident, time limit, [interrupted]) in the place being used at the moment; see [SurfaceLayer.waitUntil]. */
    suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome = surfaces.waitUntil(until, clock, interrupted)

    /** At this moment, an external action (send, submit) is to be done on this screen: give it to the ability of this screen ([Capability.onOutwardStart]), and it must be followed by [outwardEnd] after it is completed. */
    fun outwardStart(site: String) {
        capabilities.firstOrNull { it.id == surface }?.onOutwardStart(ctx, site)
    }

    /** The external action is completed ([done]: completed). */
    fun outwardEnd(site: String, done: Boolean) {
        capabilities.firstOrNull { it.id == surface }?.onOutwardEnd(ctx, site, done)
    }

    /** At this moment, there is an action to change the screen on this screen: stop for a while according to the ability of this screen ([Capability.beforeWrite]). */
    internal suspend fun beforeWrite(tool: String, outward: Boolean): Paced {
        suspend fun prepare() = capabilities.firstOrNull { it.id == surface }?.beforeWrite(ctx, verb(tool), outward) ?: Paced.NONE
        return manualControl?.automatic(observer = manualObserver) { prepare() } ?: prepare()
    }

    /** That action is completed: give it to the ability of this screen ([Capability.afterWrite]). */
    internal fun afterWrite(tool: String, result: JsonObject) {
        capabilities.firstOrNull { it.id == surface }?.afterWrite(ctx, verb(tool), result)
    }

    /** The outcome of the takeover will be known after the handover, and will be added to the action list through the loop (the verifier will know whether the takeover really happened based on this). */
    fun noteTakeover(reason: String, back: HandBack) {
        val effect = when (back.outcome) {
            HandBackOutcome.complete -> if (back.userFinished) "User says it's done by itself (not verified)" else "User returned (not verified)"
            HandBackOutcome.skipped -> "Take over and skip"
            HandBackOutcome.timeout -> "Take over time, no one handles it"
            HandBackOutcome.aborted -> "Mission cancelled"
        }
        evidenceLog.noteTakeover("${stepLabel()} ${ctx.tools.nameOf(Verb.HandToUser)}($reason) $effect")
        if (back.outcome == HandBackOutcome.complete) capabilities.forEach { it.onUserAnswered(ctx) }
    }

    /** The action list is "N step" and cycle cycled in the same order (a few steps in the batch are the same cycle); there are no rotations. */
    private fun stepLabel() = if (ctx.currentStep > 0) "${ctx.currentStep} step" else "Playback"

    /** A picture sent to the main model, unified encoding according to [ModelImage]; [screenshotId] is the review number of the screen image. */
    fun modelImage(img: ByteArray, screenshotId: Int?): Part = ModelImage.part(img, imageOps, screenshotId)

    /**
     * The main model can view a frame and its number (can be viewed back) in the place where the picture is being used at the moment; it is not given for protected pages and payment pages, and it is null when nothing is opened or cannot be obtained.
     * Use this when replaying a handover.
     */
    suspend fun imageNow(): Pair<ByteArray, Int>? = surfaces.imageNow()

    /** What it looks like at this moment: the content of the model ([content], the same registration number as read) together with the image at the same time ([image], if not null). */
    class Glance(val content: JsonObject, val image: ByteArray?, val imageId: Int, val observations: List<Observation> = emptyList())

    /** When the main model can view the picture, take a look after the action: the content and the picture are at the same time; it is null when nothing is opened. What is read is recorded in the ledger. */
    suspend fun lookNow(): Glance? = surfaces.viewNow()?.let { v -> Glance(v.content, v.image, v.imageId, remember(v.observations, surface)) }

    /** Whether the tool that opens the link will release this set of parameters at this moment (only look at the link rules and reference materials, not executed). */
    fun linkAllowed(action: String?, uri: String?, pkg: String?): Boolean =
        LinkPolicy.check(action, uri, pkg) == null && (action != null || ctx.linkListed(uri, pkg))

    /** Registers linked references when looping over them to the model. */
    fun allowLinks(links: List<Link>) {
        links.forEach { ctx.allowedLinks += it.uri to it.packageName }
    }

    /** Ibid., full reference: a verbatim link, plus a web link (opened by its package) to this App home site. */
    fun allowLinks(e: KnowledgeEntry) {
        allowLinks(e.links)
        e.packages.forEach { p -> e.webDomains.forEach { d -> ctx.linkSites += p to d } }
    }

    /** Written by memory_save / memory_edit in this task (the result card shows the changes and can be undone). */
    val savedChanges: List<Change> get() = ctx.savedChanges

    private companion object {
        /** The field specified in the result when a group is expanded. */
        const val MORE_TOOLS = "moreTools"
    }

    /** For testing: Look back to see if there are any pictures left in the record. */
    internal fun keepsRecallImages(): Boolean = shots.recalls.any { it.png != null }
}
