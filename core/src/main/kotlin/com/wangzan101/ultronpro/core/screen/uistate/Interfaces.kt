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
 * Where an action is executed is provided by one side of the interface, and the irreversibility determination and approval of the execution entry point are read only by reading it:
 * [args] is the parameter used for judgment (when clicking on the @vN diagram, replace it with the registered coordinates and what is seen), [aimed] is the look of the model (the screen read found by clicking snapshotId,
 * When no number is assigned, it is the screen used for coordinate conversion), [bySight] indicates the position obtained from viewing the image, [seen] is the text confirmed by the visual model re-examination,
 * [readAgeMs] is how long ago was the screen read (not sure if it's null). [now] Take another look at this moment (only read when ruling it is irreversible; No registration number).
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

/** Parameters of the target indicated by description: the element's displayed word, name, or input box prompt; Additional characters can be added. */
const val DESCRIBED_ELEMENT = "element"
const val DESCRIBED_ROLE = "role"
/** If you give it to the description at the same time, you won't know which to press. */
private val DESCRIBED_CONFLICTS = listOf("ref", "snapshotId", "x", "y")
/** Error codes when page pop-ups hang (see cap/web DIALOG_OPEN). */
private const val DIALOG_OPEN_CODE = "dialog_open"
/** If more than one match, list at most a few. */
private const val DESCRIBED_LISTED = 6
/** Reasons for searching by looking at the picture, not finding it, or not confirming (other reasons are not being able to get or view the screen). */
private val SIGHT_MISSED = setOf("not_found", "name_mismatch", "not_confirmed", "unverified_grounding", "vision_unavailable")

/** The result of finding the target by description: [Resolved] is the numbered parameter and the found element, and [Failed] is the failure result for the model. */
sealed interface Described {
    /**
     * [note]: Explanation of the action result is attached when paired with the beginning or included (what is described, who is actually matched); Exactly the same is null.
     * [element] means null: point found in the tree (parameter changed to @vN).
     */
    class Resolved(val args: JsonObject, val element: UiElement?, val note: JsonObject? = null) : Described
    class Failed(val result: ToolExecution) : Described
}

/**
 * A task has an interface capability (mobile phone, webpage) shared interface states: one screen reads for each screen, which screen is being operated, the action target shown to the execution entrance, the target and anchor point for the route.
 * The distributor performs interface finishing before and after each call (a glance before the action, showing the actual effect, attaching the interface after the action, clearing points obtained from the image);
 * The distributor and core loops do not recognize it and only use it through [SurfaceLayer]. At the start, [attach] is placed into the tool context, and tools with interfaces are taken from the context.
 */
internal class Interfaces(
    surfaces: List<Surface>,
    stableRefs: Boolean,
    private val config: ToolConfig,
    val shots: Shots,
    /** The most recent interface text read (shared across multiple screens); If you read after the action, it's the same as it and won't be memorized again. */
    lastRead: () -> String?,
) : SurfaceLayer {
    companion object {
        /**
         * The interface status of this task: [surfaces] is the screen connected to the port; when [stableRefs] is on, the screen is stably numbered (when the action has its own screen or element priority is on, it is always on).
         * Put [ctx], and tools with interfaces can be retrieved from there.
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

    /** At this moment, the screen is being operated on. */
    val session: ScreenSession get() = sessions.getValue(focus.current.id)

    override val current: String get() = focus.current.id

    override fun enter(id: String?) = focus.enter(id)

    override fun leave(succeeded: Boolean) = focus.leave(succeeded)

    /** When enabled, retrieve the target element and anchor point before executing the write operation (when the playback switch is on, set by loop). */
    override var captureTargets: Boolean = false

    /** Tool [tool] The screen reading status of that screen; When it's not a screen tool, it's the most recently operated part. */
    private fun sessionFor(tool: AgentTool?): ScreenSession = tool?.capability?.let(sessions::get) ?: session

    /** Which screen does this tool work on? Screen tools are not null. */
    override fun surfaceOf(tool: AgentTool?): String? = tool?.capability?.takeIf { it in sessions }

    /**
     * Tools for operating this screen using the number of the other screen: The result is wrong_surface, indicating which screen the number belongs to and which tool to use.
     * If you can't identify which screen the number is (expired too long, misspelled), it is null and handed it over to the tool as usual (treated as expired).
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

    /** Before a single call, you do things on the interface: the target for the route, a quick look before changing the action on the interface. End with [finish]. */
    private class Prep(
        val session: ScreenSession,
        val probe: ScreenSession.EffectProbe?,
        val aimed: Pair<UiElement?, List<Int>?>?,
        val playback: com.wangzan101.ultronpro.core.run.record.PlaybackCapture? = null,
    ) {
        /** This call is reported by the interface side as the actual effect. */
        val reportsEffect: Boolean get() = probe != null
    }

    override suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution): ToolExecution {
        if (tool.offScreen || tool.verb == Verb.ListApps) return body(false)
        // Boot from the target to exit the restricted application; At this time, no old pages are collected; only allowed pages are attached after startup.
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
        // Actions to change the interface: before the action, take a look (element table + screen), then compare the actual effect after the action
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

    /** Calls not on the interface (or did not reach [prepare]): route targets are not left. */
    override fun skip() { gateView.capture = null }

    /**
     * After one call: successful actions are marked by [inlineScreen] with interface differences; Images are attached according to observation strategies and reported on the actual effect;
     * After tampering with this screen (failures count, incorrect parameters and unexecuted ones do not), the points previously obtained from the image on this screen are no longer trustworthy.
     */
    private suspend fun finish(tool: AgentTool, o: JsonObject, prep: Prep, raw: ToolExecution, inlineScreen: Boolean): ToolExecution {
        val session = prep.session
        session.probeDone()
        val readsAtAction = session.reads
        var result = raw
        val ok = result.content["ok"] == JsonPrimitive(true)
        if (inlineScreen && tool.showsScreenAfter && ok) result = session.withScreen(result, tap = tool.verb == Verb.Tap)
        // In the old mode, the visual master model directly viewed the scene after the action; Hierarchical mode only fills in images when there are interface differences or when needed for the next observe session.
        if (tool.showsScreenAfter && ok && !config.adaptiveVision && result.images.isEmpty() && "screen" !in result.content) result = session.withFrame(result)
        val probe = prep.probe
        val aimed = prep.aimed
        if (ok && probe != null && aimed != null) {
            val typed = if (tool.verb == Verb.TypeText) o.argStr("text") else null
            result = session.withEffect(result, probe, tool.verb, readsAtAction, aimed.first, aimed.second, typed)
        }
        // The location before the action is used for attribution, and when you open an app or webpage, you read the destination they each returned to.
        if (ok && tool.verb != Verb.LaunchApp && tool.verb != Verb.Navigate) {
            probe?.before?.let { before ->
                val location = if (before.web != null) UrlHost.of(before.web.url)?.let { "actionSite" to JsonPrimitive(it) }
                else (before.packageName ?: before.unreadableApp)?.let { "actionApp" to JsonPrimitive(it) }
                if (location != null) result = result.with(record = JsonObject(result.record + location))
            }
        }
        if (tool.writesScreen && result.content["error"] != JsonPrimitive("invalid_arguments")) session.clearLocated()
        if (config.recordFrames && tool.writesScreen && result.content["error"] != JsonPrimitive("invalid_arguments")) {
            // Re-check the current page's permissions and anti-screenshot status; Only capture the screen where the action occurred.
            result = result.with(playback = com.wangzan101.ultronpro.core.run.record.PlaybackCapture(
                prep.playback?.before, result.frame ?: result.image ?: session.playbackFrame(), if (ok) prep.playback?.mark else null))
        }
        return result
    }

    /**
     * Objectives for effect evaluation: Actions numbered are elements on the model screen; input or clearing without numbering is the input box with focus before the action;
     * The screen area is the target area, and coordinate actions (including points found in the image) are a small area around the landing point. None of them are (null, null).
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
     * Click or type the target as described ([DESCRIBED_ELEMENT] parameter, no number or coordinate): now reread a screen (register the number), find the unique matching element,
     * Replace the parameter with its ref + snapshotId, and subsequent judgment, approval, execution, and verification will all be the same as by number.
     * If a section of the tree is missing or unusable while typing, or there is no matching input box inside, look at the image to find it (see [bySight]).
     * This type of call is not null; If not found, more than one, or if there is a parameter conflict, it is a failure result given to the model and not executed.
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
        // A screen read internally: if the model is not visible, it does not count as having read it (unless "the screen in hand is outdated"); This screen is reserved for the next action as "before the action."
        val snap = screenAttempt { session.snapshot(internal = true) }
            ?: return Described.Failed(fail("screen_unavailable", Feedback["screen_unavailable"]))
        // Page pop-up hanging: The page is paused, and nothing can be clicked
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
                // Not exactly the same name: Honestly state which one matches as described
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
                // Typing and the tree on this screen is missing or unusable: If the tree doesn't match up, it doesn't mean there's no one on the screen. Look for this box instead of the image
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
     * Look at the image and find the input box indicated by the description (check the same set as find_visually: check again in the red box, mark any unsupported ones), and replace the parameters with the found @vN:
     * Then, just like the model transfers @vN, first check that the screen hasn't changed. Then click 'Irreversible' to check, paste it, and check the text on the screen to check if the point isn't right.
     */
    private suspend fun bySight(session: ScreenSession, locator: Locator, args: JsonObject, shown: String): Described =
        when (val r = locator.locate(shown, null)) {
            // Didn't find it (or made a mistake looking at the picture): Put it another way or give a point; The screen cannot be reached, cannot be viewed (protected, app not yet opened), and the instructions for find_visually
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

    /** Objectives of the entry point (see [ActionTarget]); Read-only, no action is performed. */
    fun actionTarget(tool: AgentTool?, args: JsonObject): ActionTarget {
        val session = sessionFor(tool)
        val verb = tool?.verb
        val checked = gateView.gateArgs(session, verb, args)
        return ActionTarget(checked, gateView.snapshotFor(session, checked), gateView.visionSourced(session, verb, args),
            gateView.confirmedSeen(session, verb, args), snapshotAgeMs(args.argStr("snapshotId")), ::peek)
    }

    /** How many milliseconds ago was the screen read? Not null on any screen in the last few times. */
    private fun snapshotAgeMs(snapshotId: String?): Long? = sessions.values.firstNotNullOfOrNull { s ->
        s.recentSnapshots.firstOrNull { it.snapshotId == snapshotId }?.let { snap -> s.readAt[snap.snapshotId]?.let { System.currentTimeMillis() - it } }
    }

    /** That screen read (find the snapshotId in the tool [tool] screen and parameters); Not null in the most recent times. */
    fun snapshotFor(tool: AgentTool?, args: JsonObject): ScreenSnapshot? = gateView.snapshotFor(sessionFor(tool), args)

    /** For runtime records: the model number corresponds to the port number corresponding to the current moment; Stable number is empty when on, without @eN, or when the number has expired. */
    override fun portRecord(tool: AgentTool?, args: JsonObject): JsonObject = gateView.portRecord(sessionFor(tool), args)

    /** The last call was when writing an operation, and its target element (missing or not recognized as null) was connected to the pre-action anchor; Otherwise, it is null. */
    fun lastActionTarget(): Pair<Selector?, Anchors>? = gateView.capture?.let { it.target to it.before }

    /** The screen before the last write operation is protected by the system against screenshots. */
    fun lastActionProtected(): Boolean = gateView.capture?.snapshot?.protected == true

    /** Newly generated text after the last written operation is displayed on the screen after the caller's already read action; Not write operation is null. */
    fun anchorsAfter(after: ScreenSnapshot): Anchors? = gateView.anchorsAfter(after)

    /** At this moment, reread the most recent screen without registering the number or altering the screen in the model's hand; Cannot read as null. */
    suspend fun peek(): ScreenSnapshot? = session.peek()

    /** Wait until the most recently operated screen stabilizes, at most [timeoutMs]; The unread status also returns as usual. */
    override suspend fun settle(timeoutMs: Long, stableRevision: Long?) {
        val screen = session.screen
        if (stableRevision != null && screenAttempt { screen.uiRevision() } == stableRevision) return
        screenAttempt { screen.waitStable(timeoutMs) }
    }

    /** The most recently operated screen now shows a frame (original image) and its frame number, and you can record and review it; Protected pages and payment pages are not captured; if not, they are null. */
    override suspend fun visibleText(): List<String> = peek()?.elements?.map { it.name }.orEmpty()

    override suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome =
        UntilWait(session.screen, ::peek, clock, interrupted).run(until)

    override suspend fun imageNow(): Pair<ByteArray, Int>? = session.currentFrame()

    /** The main model can view the image and the screen after the action: the screen and element list are at the same time; Null when there are no apps on the screen. */
    override suspend fun viewNow(): ToolDispatcher.Glance? = session.currentView()

    /** What other screen reads can the model see at this moment (after cropping and compression); Send the full amount when the base of the difference is not in it. */
    override fun setVisible(ids: Set<String>) { sessions.values.forEach { it.visible = ids } }

    /** The current version of this screen written in the running status (mobile and desktop versions of the webpage); No or unreadable is null. */
    override suspend fun mode(): String? = focus.surfaces.firstNotNullOfOrNull { it.mode }?.invoke()
}

private val APP_TARGET_VERBS = setOf(Verb.LaunchApp, Verb.OpenLink, Verb.ShareText, Verb.SetAlarm, Verb.SetTimer, Verb.ShowAlarms, Verb.AddCalendarEvent)
