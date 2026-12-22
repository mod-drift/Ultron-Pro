package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.net.UrlHost
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.learn.replay.Anchors
import com.wangzan101.ultronpro.core.learn.replay.Selector
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.LOCATED_REF
import com.wangzan101.ultronpro.core.tool.SurfaceLayer
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.ToolConfig
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.Until
import com.wangzan101.ultronpro.core.tool.UntilOutcome
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.argStr
import com.wangzan101.ultronpro.core.tool.fail
import com.wangzan101.ultronpro.core.tool.failCode
import com.wangzan101.ultronpro.core.tool.writesScreen
import com.wangzan101.ultronpro.core.screen.visual.Shots
import com.wangzan101.ultronpro.core.screen.vision.LocateResult
import com.wangzan101.ultronpro.core.screen.vision.Locator
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Where an action falls is given by one side of the interface. The irreversible judgment and approval of the execution entrance can only read it:
 * [args] is the parameters used for judgment (when you click on the @vN found in the picture, replace it with its registered coordinates and what you see), [aimed] is the view of the model (the screen reading found by snapshotId,
 * When no number is given, it is the screen used for coordinate conversion), [bySight] means the point is the position obtained by looking at the picture, [seen] is the text seen after reviewing the visual model and confirming it.
 * [readAgeMs] is how long ago it was when the screen was read (null if not known). [now] Take another look at this moment (read only when it is determined to be irreversible; do not register the number).
 */
class ActionTarget internal constructor(
    val args: JsonObject,
    val aimed: ScreenSnapshot?,
    val bySight: Boolean,
    val seen: String?,
    val readAgeMs: Long?,
    private val look: suspend () -> ScreenSnapshot?,
) {
    suspend fun now(): ScreenSnapshot? = look()
}

/** Refers to the parameters of the target by description: the word, name or input box prompt displayed by the element; roles can be added. */
const val DESCRIBED_ELEMENT = "element"
const val DESCRIBED_ROLE = "role"
/** and description are given at the same time, so I don’t know which one to click. */
private val DESCRIBED_CONFLICTS = listOf("ref", "snapshotId", "x", "y")
/** The error code when the page pop-up box hangs (see DIALOG_OPEN in cap/web). */
private const val DIALOG_OPEN_CODE = "dialog_open"
/** If more than one match, list at most a few. */
private const val DESCRIBED_LISTED = 6
/** Reasons for looking for the picture, not finding it, or not confirming it (the rest is that the picture cannot be obtained or viewed). */
private val SIGHT_MISSED = setOf("not_found", "name_mismatch", "not_confirmed", "unverified_grounding", "vision_unavailable")

/** The result of finding the target according to the description: [Resolved] is the parameter changed to the number and the found element, [Failed] is the failure result given to the model. */
sealed interface Described {
    /**
     * [note]: Press the beginning or include a description of the action result attached to the match (what is described, who actually matched); the same is null.
     * [element] is null: there is no point in the tree, and it is found by looking at the picture (the parameter is changed to @vN).
     */
    class Resolved(val args: JsonObject, val element: UiElement?, val note: JsonObject? = null) : Described
    class Failed(val result: ToolExecution) : Described
}

/**
 * Interface status shared by interface capabilities (mobile phones, web pages) in a task: one copy of the screen reading status for each screen, which screen is being operated, the action target for the execution entrance, the target and anchor point of the route.
 * The distributor uses it to finish the interface before and after each call (take a look before the action, compare the actual effect, attach the interface after the action, clear the points obtained from the picture);
 * The distribution and core loops do not know it, only using [SurfaceLayer]. The opening is put by [attach] in the context of the tool, and the interface tool is taken from the context.
 */
internal class Interfaces(
    surfaces: List<Surface>,
    stableRefs: Boolean,
    private val config: ToolConfig,
    val shots: Shots,
    /** The last interface text read (shared by several screens); if it is the same as it is read after the action, it will not be remembered again. */
    lastRead: () -> String?,
) : SurfaceLayer {
    companion object {
        /**
         * The interface status of this task: [surfaces] is the screen connected to the port. When [stableRefs] is on, stable numbers are used for reading across screens (actions have their own screens and elements are always on when priority is given).
         * Put in [ctx], and tools with interfaces can be taken from there.
         */
        fun attach(ctx: ToolContext, surfaces: List<Surface>, stableRefs: Boolean): Interfaces =
            Interfaces(surfaces, stableRefs || ctx.config.inlineScreen || ctx.config.adaptiveVision, ctx.config, ctx.shots) {
                ctx.evidence.recentReads.lastOrNull()
            }.also { ctx[INTERFACES] = it }
    }

    val focus = SurfaceFocus(surfaces)
    val sessions: Map<String, ScreenSession> = focus.surfaces.associate { s ->
        s.id to ScreenSession(s, stableRefs, config.visionEnabled, config.recordFrames, lastRead, shots, config.vision, config.adaptiveVision)
    }
    private val gateView = GateView()

    suspend fun checkAppAccess(tool: AgentTool?, after: Boolean = false) {
        if (tool == null || tool.offScreen || tool.capability !in sessions || tool.verb == Verb.ListApps) return
        sessionFor(tool).checkAppAccess(current = after || tool.verb !in APP_TARGET_VERBS)
    }

    /** The screen reading status of the screen being operated at the moment. */
    val session: ScreenSession get() = sessions.getValue(focus.current.id)

    override val current: String get() = focus.current.id

    override fun enter(id: String?) = focus.enter(id)

    override fun leave(succeeded: Boolean) = focus.leave(succeeded)

    /** When it is on, the target element and anchor point are taken before the write operation is executed (set by the loop when the playback switch is on). */
    override var captureTargets: Boolean = false

    /** Tool [tool] The screen reading status of that screen; when it is not a screen tool, it is the most recently operated one. */
    private fun sessionFor(tool: AgentTool?): ScreenSession = tool?.capability?.let(sessions::get) ?: session

    /** Which screen this tool acts on; if it is not a screen tool, it is null. */
    override fun surfaceOf(tool: AgentTool?): String? = tool?.capability?.takeIf { it in sessions }

    /**
     * Use the number of another screen to operate the tool on this screen: the result is wrong_surface, indicating which screen the number belongs to and which tool should be used.
     * If you cannot recognize which screen the number belongs to (it has expired too long or was spelled incorrectly), it will be null, and it will be handed over to the tool as usual (processed as expired).
     */
    override fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution? {
        val own = tool.capability?.let(sessions::get) ?: return null
        val sid = args.argStr("snapshotId") ?: return null
        if (own.owns(sid)) return null
        val owner = sessions.values.firstOrNull { it.owns(sid) }
            ?: sessions.values.firstOrNull { s -> sid.startsWith(s.surface.family.snapshotPrefix) && sid.drop(s.surface.family.snapshotPrefix.length).firstOrNull()?.isDigit() == true }
            ?: return null
        if (owner === own) return null
        val ownerId = owner.surface.id
        return fail("wrong_surface", Feedback.format("wrong_surface",
            "id" to sid, "owner" to ownerId, "tool" to tool.name, "surface" to own.surface.id,
            "instead" to (tools.counterpart(tool.name, ownerId) ?: tools.nameOf(Verb.Observe, ownerId) ?: ownerId),
            "observe" to (tools.nameOf(Verb.Observe, own.surface.id) ?: tool.name)))
    }

    /** Made on the interface before a call: take a look at the target of the route and the action before changing the interface. Ended with [finish]. */
    private class Prep(
        val session: ScreenSession,
        val probe: ScreenSession.EffectProbe?,
        val aimed: Pair<UiElement?, List<Int>?>?,
        val playback: com.wangzan101.ultronpro.core.run.record.PlaybackCapture? = null,
    ) {
        /** This call reports the actual effect from the interface side. */
        val reportsEffect: Boolean get() = probe != null
    }

    override suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution): ToolExecution {
        if (tool.offScreen || tool.verb == Verb.ListApps) return body(false)
        // Starts with the target to leave the restricted application; no old pages are collected at this time, only to attach the allowed pages to the start.
        if (tool.verb in APP_TARGET_VERBS) {
            val raw = body(false)
            return finish(tool, args, Prep(session, null, null), raw, inlineScreen)
        }
        val prep = prepare(tool, args)
        return finish(tool, args, prep, body(prep.reportsEffect), inlineScreen)
    }

    private suspend fun prepare(tool: AgentTool, o: JsonObject): Prep {
        val session = this.session
        gateView.capture = if (captureTargets && tool.routable) gateView.captureTarget(session, tool.verb, o) else null
        // Change interface action: Take a look at the action (element table + image) and compare the action to the actual effect
        val probe = if (tool.reportsEffect) session.probe(o.argStr("snapshotId")) else null
        val aimed = probe?.let { effectTarget(session, tool.verb, o, it.before) }
        val playback = if (config.recordFrames && tool.writesScreen) {
            val frame = session.playbackFrame()
            val checked = gateView.gateArgs(session, tool.verb, o)
            val snap = gateView.snapshotFor(session, o) ?: probe?.before
            val element = aimed?.first ?: snap?.elements?.firstOrNull { it.ref == o.argStr("ref") }
            com.wangzan101.ultronpro.core.run.record.PlaybackCapture(frame, null,
                com.wangzan101.ultronpro.core.run.record.PlaybackMark.of(tool.verb, checked, element, snap))
        } else null
        return Prep(session, probe, aimed, playback)
    }

    /** The call is not on the interface (or does not go to [prepare]): the route target is not retained. */
    override fun skip() { gateView.capture = null }

    /**
     * After one call: the successful action is attached to the interface difference by [inlineScreen]; the screen is attached according to the observation strategy, and the actual effect is reported;
     * After moving this screen (failures are also counted, and incorrect parameters and failure to execute are not counted), the points on this screen that were obtained from the previous pictures are no longer credible.
     */
    private suspend fun finish(tool: AgentTool, o: JsonObject, prep: Prep, raw: ToolExecution, inlineScreen: Boolean): ToolExecution {
        val session = prep.session
        session.probeDone()
        val readsAtAction = session.reads
        var result = raw
        val ok = result.content["ok"] == JsonPrimitive(true)
        if (inlineScreen && tool.showsScreenAfter && ok) result = session.withScreen(result, tap = tool.verb == Verb.Tap)
        // The old mode's visual master model looks directly at the action; the hierarchical mode is only used to fill out the drawings when interface differences or next observe is needed.
        if (tool.showsScreenAfter && ok && !config.adaptiveVision && result.images.isEmpty() && "screen" !in result.content) result = session.withFrame(result)
        val probe = prep.probe
        val aimed = prep.aimed
        if (ok && probe != null && aimed != null) {
            val typed = if (tool.verb == Verb.TypeText) o.argStr("text") else null
            result = session.withEffect(result, probe, tool.verb, readsAtAction, aimed.first, aimed.second, typed)
        }
        // The pre-action locations are used for attribution, and the applications and web pages are opened to read their respective destinations.
        if (ok && tool.verb != Verb.LaunchApp && tool.verb != Verb.Navigate) {
            probe?.before?.let { before ->
                val location = if (before.web != null) UrlHost.of(before.web.url)?.let { "actionSite" to JsonPrimitive(it) }
                else (before.packageName ?: before.unreadableApp)?.let { "actionApp" to JsonPrimitive(it) }
                if (location != null) result = result.with(record = JsonObject(result.record + location))
            }
        }
        if (tool.writesScreen && result.content["error"] != JsonPrimitive("invalid_arguments")) session.clearLocated()
        if (config.recordFrames && tool.writesScreen && result.content["error"] != JsonPrimitive("invalid_arguments")) {
            // Rechecks the current page permissions and the screen status; only the screens on which the action is based are collected.
            result = result.with(playback = com.wangzan101.ultronpro.core.run.record.PlaybackCapture(
                prep.playback?.before, result.frame ?: result.image ?: session.playbackFrame(), if (ok) prep.playback?.mark else null))
        }
        return result
    }

    /**
     * The target used to judge the effect: the action according to the number is the element in the screen of the model. When input and cleared without a number, it is the input box with focus before the action;
     * The screen area is the range of the target, and the coordinate action (including the point found by looking at the picture) is a small area around the landing point. Neither is (null, null).
     */
    private fun effectTarget(session: ScreenSession, verb: Verb, o: JsonObject, before: ScreenSnapshot?): Pair<UiElement?, List<Int>?> {
        val ref = o.argStr("ref")?.takeIf { !LOCATED_REF.matches(it) }
        val el = when {
            ref != null -> gateView.snapshotFor(session, o)?.elements?.firstOrNull { it.ref == ref }
            verb == Verb.TypeText || verb == Verb.ClearText -> before?.elements?.firstOrNull { it.focused && it.editable }
            else -> null
        }
        fun num(a: JsonObject, k: String) = (a[k] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.toInt()
        val point = gateView.gateArgs(session, verb, o).let { a -> num(a, "x")?.let { x -> num(a, "y")?.let { y -> x to y } } }
        val region = el?.bounds?.takeIf { it.size == 4 } ?: point?.let { (x, y) ->
            val d = EffectTuning.POINT_REGION
            listOf((x - d).coerceAtLeast(0), (y - d).coerceAtLeast(0), (x + d).coerceAtMost(999), (y + d).coerceAtMost(999))
        }
        return el to region
    }

    /**
     * Click and type the target according to the description ([DESCRIBED_ELEMENT] parameter, no number and coordinates): Now reread the screen (registration number) and find the only matching element.
     * Replace the parameter with its ref + snapshotId, and the subsequent judgment, approval, execution, and verification will be the same as by number.
     * When typing, if a piece of the tree is missing or cannot be used, and there is no matching input box in it, just look at the picture to find it (see [bySight]).
     * If this type of call is not found, it will be null; if it cannot be found, there is more than one, or the parameters conflict, the failure result will be given to the model and will not be executed.
     */
    suspend fun described(tool: AgentTool?, args: JsonObject): Described? {
        val verb = tool?.verb
        if (verb != Verb.Tap && verb != Verb.TypeText) return null
        val session = tool.capability?.let(sessions::get) ?: return null
        val text = args.argStr(DESCRIBED_ELEMENT)
        if (text == null) {
            if (DESCRIBED_ROLE in args) return Described.Failed(fail("invalid_arguments", "$DESCRIBED_ROLE: only used together with $DESCRIBED_ELEMENT"))
            return null
        }
        DESCRIBED_CONFLICTS.firstOrNull { it in args }?.let {
            return Described.Failed(fail("invalid_arguments", "$DESCRIBED_ELEMENT: give either $DESCRIBED_ELEMENT or $it, not both"))
        }
        val role = args.argStr(DESCRIBED_ROLE)?.trim()?.ifEmpty { null }
        // Internal reading screen: The model is not visible, not counting it (unclearly "the screen in hand is out of date"); this screen is left to the following actions to be "before action"
        val snap = screenAttempt { session.snapshot(internal = true) }
            ?: return Described.Failed(fail("screen_unavailable", Feedback["screen_unavailable"]))
        // Page frame hanging: Page stopped, nothing was lighted
        if (snap.web?.dialog != null) {
            session.clearPrimed()
            return Described.Failed(failCode(DIALOG_OPEN_CODE))
        }
        val observe = session.surface.family.tool("observe")
        val shown = text.trim().take(80)
        val m = DescribedTarget.match(snap.elements, ElementQuery(text, role, field = verb == Verb.TypeText))
        if (m !is DescribedMatch.Found) session.clearPrimed()
        return when (m) {
            is DescribedMatch.Found -> Described.Resolved(
                JsonObject(args.filterKeys { it != DESCRIBED_ELEMENT && it != DESCRIBED_ROLE } +
                    mapOf("ref" to JsonPrimitive(m.element.ref), "snapshotId" to JsonPrimitive(snap.snapshotId))),
                m.element,
                // Not exactly the same name: tell the truth which one matches according to the description
                if (m.exact) null else JsonObject(mapOf("resolvedFrom" to JsonPrimitive(shown), "matched" to JsonPrimitive(m.element.name.take(80)),
                    "matchedRef" to JsonPrimitive(m.element.ref), "snapshotId" to JsonPrimitive(snap.snapshotId))),
            )
            is DescribedMatch.Ambiguous -> Described.Failed(fail("element_ambiguous", Feedback.format("described.ambiguous",
                "text" to shown, "count" to m.candidates.size, "snapshot" to snap.snapshotId,
                "candidates" to m.candidates.take(DESCRIBED_LISTED).joinToString("; ") { e ->
                    val near = DescribedTarget.neighbour(e, snap.elements)?.let { " near 「${it.take(30)}」" }.orEmpty()
                    val off = if (DescribedTarget.usable(e, verb == Verb.TypeText)) "" else " (not actionable)"
                    "${e.ref} ${e.role} 「${e.name.take(40)}」 at ${e.bounds}$near$off"
                })))
            DescribedMatch.None -> {
                // Type the tree on this screen missing or unable to use it: it doesn't match the one on the screen. Look at the picture
                val locator = session.locator
                val named = DescribedTarget.match(snap.elements, ElementQuery(text, role)) as? DescribedMatch.Found
                val unexposedField = named?.exact == true && !named.element.role.endsWith("Button", ignoreCase = true)
                if (verb == Verb.TypeText && locator != null && (session.treeBlind(snap) || unexposedField)) bySight(session, locator, args, shown)
                else Described.Failed(fail("element_not_found", Feedback.format("described.none",
                    "text" to shown, "role" to (role?.let { " with role $it" } ?: ""), "observe" to observe)))
            }
        }
    }

    /**
     * Look at the picture to find the input box pointed to by the description (the same set of checks as find_visually: re-read the red box and mark the unsubstantiated ones), and replace the parameters with the ones found @vN:
     * After that, it is the same as uploading the model to @vN. First, check that the screen has not changed and that the click has been irreversibly judged. After pasting, press the text on the screen to check whether the point is clicked.
     */
    private suspend fun bySight(session: ScreenSession, locator: Locator, args: JsonObject, shown: String): Described =
        when (val r = locator.locate(shown, null)) {
            // See if found (or there is a mistake in this image): change the story or give a point; cannot get a picture, cannot see (protected, not open) find_visually
            is LocateResult.NotFound -> Described.Failed(fail("element_not_found", Feedback.format("described.not_seen",
                "text" to shown, "reason" to r.reason,
                "next" to if (r.reason in SIGHT_MISSED) Feedback["described.not_seen.retry"] else r.message)))
            is LocateResult.Found -> {
                session.locatedInfo[r.ref] = Located(shown, null, r.seen, r.unverified)
                Described.Resolved(
                    JsonObject(args.filterKeys { it != DESCRIBED_ELEMENT && it != DESCRIBED_ROLE } +
                        mapOf("ref" to JsonPrimitive(r.ref), "snapshotId" to JsonPrimitive(r.snapshotId))),
                    null,
                    JsonObject(listOfNotNull("resolvedFrom" to JsonPrimitive(shown), "foundBySight" to JsonPrimitive(true),
                        r.seen?.let { "seen" to JsonPrimitive(it) }).toMap()),
                )
            }
        }

    /** The target of this step when executing the entry (see [ActionTarget]); read-only, no action will be performed. */
    fun actionTarget(tool: AgentTool?, args: JsonObject): ActionTarget {
        val session = sessionFor(tool)
        val verb = tool?.verb
        val checked = gateView.gateArgs(session, verb, args)
        return ActionTarget(checked, gateView.snapshotFor(session, checked), gateView.visionSourced(session, verb, args),
            gateView.confirmedSeen(session, verb, args), snapshotAgeMs(args.argStr("snapshotId")), ::peek)
    }

    /** The number of milliseconds since that screen reading; it is null if it is not the last few times on any screen. */
    private fun snapshotAgeMs(snapshotId: String?): Long? = sessions.values.firstNotNullOfOrNull { s ->
        s.recentSnapshots.firstOrNull { it.snapshotId == snapshotId }?.let { snap -> s.readAt[snap.snapshotId]?.let { System.currentTimeMillis() - it } }
    }

    /** The screen reading time (find the screen in the tool [tool] and the snapshotId in the parameters); if it is not the last few times, it is null. */
    fun snapshotFor(tool: AgentTool?, args: JsonObject): ScreenSnapshot? = gateView.snapshotFor(sessionFor(tool), args)

    /** The running record uses: the port number corresponding to the model number at the moment; it is empty when the stable number is turned off, there is no @eN, or the number has expired. */
    override fun portRecord(tool: AgentTool?, args: JsonObject): JsonObject = gateView.portRecord(sessionFor(tool), args)

    /** Its target element (no or recognized as null) and pre-action anchor were last called when it was written; otherwise, it was null. */
    fun lastActionTarget(): Pair<Selector?, Anchors>? = gateView.capture?.let { it.target to it.before }

    /** The screen before the last write operation is protected by the system against screenshots. */
    fun lastActionProtected(): Boolean = gateView.capture?.snapshot?.protected == true

    /** The text that appears after the last write operation is one screen after the action that the caller has read; if it is not a write operation, it is null. */
    fun anchorsAfter(after: ScreenSnapshot): Anchors? = gateView.anchorsAfter(after)

    /** Read the recently operated screen again without registration number or change the screen in the model; it cannot be read as null. */
    suspend fun peek(): ScreenSnapshot? = session.peek()

    /** Wait until the recently operated screen is stable, up to [timeoutMs]; if the status cannot be read, return as usual. */
    override suspend fun settle(timeoutMs: Long, stableRevision: Long?) {
        val screen = session.screen
        if (stableRevision != null && screenAttempt { screen.uiRevision() } == stableRevision) return
        screenAttempt { screen.waitStable(timeoutMs) }
    }

    /** The frame (original image) of the recently operated screen and its frame number are registered for review; protected pages and payment pages are not cut off, and null is used if they are not cut off. */
    override suspend fun visibleText(): List<String> = peek()?.elements?.map { it.name }.orEmpty()

    override suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome =
        UntilWait(session.screen, ::peek, clock, interrupted).run(until)

    override suspend fun imageNow(): Pair<ByteArray, Int>? = session.currentFrame()

    /** A screen sent after the action when the main model can view pictures: the screen and the element table are at the same time; it is null when there is no App on the screen. */
    override suspend fun viewNow(): ToolDispatcher.Glance? = session.currentView()

    /** What screen readings can the model still see at this time (after cropping and compression); if the different bases are not among them, the full amount will be emitted. */
    override fun setVisible(ids: Set<String>) { sessions.values.forEach { it.visible = ids } }

    /** The current version of this screen written in the running status (mobile version, computer version of the web page); if not available or cannot be read, it is null. */
    override suspend fun mode(): String? = focus.surfaces.firstNotNullOfOrNull { it.mode }?.invoke()
}

private val APP_TARGET_VERBS = setOf(Verb.LaunchApp, Verb.OpenLink, Verb.ShareText, Verb.SetAlarm, Verb.SetTimer, Verb.ShowAlarms, Verb.AddCalendarEvent)
