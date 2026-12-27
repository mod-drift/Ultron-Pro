package com.wangzan101.ultronpro.core.learn.replay

import com.wangzan101.ultronpro.core.net.jsonObjectOrNull
import com.wangzan101.ultronpro.core.action.ActionExecutor
import com.wangzan101.ultronpro.core.action.ActionOutcome
import com.wangzan101.ultronpro.core.action.Origin
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.run.ManualControl
import com.wangzan101.ultronpro.core.run.SKIPPED_FOR_NEW_MESSAGE
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.safety.gate.TargetAppRestoreFailed
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.screen.uistate.interfaces
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.screen.map.ScreenGraph
import com.wangzan101.ultronpro.core.screen.map.ScreenMapRender
import com.wangzan101.ultronpro.core.screen.map.ScreenRecognizer
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.hypot
import com.wangzan101.ultronpro.core.tool.Verb

sealed interface ReplayOutcome {
    /** The number of steps completed (or checked through). */
    val done: Int

    data class Completed(override val done: Int) : ReplayOutcome
    /**
     * [executed]: Step done+1 actually executed (the interface may have already changed); If the object is rejected before execution (parameters, links, numbers expired, app occupied, etc.), it is false.
     * [error] is the error code for the tool result of that step, and is communicated to the model when returned.
     */
    data class Diverged(
        override val done: Int, val expected: String, val seen: String, val executed: Boolean = false, val error: String? = null,
        /** Which screen it lands on, where can you go from that screen (if there is a screen image; Return the document for use). */
        val screenMap: String? = null,
        /** This step was not executed or judged due to environmental reasons (user is using this app, other tasks occupied, screen reading, page before the action still loading......): does not mean the route itself is mismatched. */
        val blocked: Boolean = false,
    ) : ReplayOutcome
    /** The next step is an irreversible operation (or unclear judgment), stopping before it is returned to the model for normal confirmation. */
    data class StoppedForConfirmation(override val done: Int) : ReplayOutcome
}

/**
 * Follow the route step by step without adjusting the model. Each step: lock screen level → screen reading → light verification (front desk package name, anchor point before action, selector unique hit) →
 * Executed by [ActionExecutor] (Guard stops at the first prompt; Stops if irreversible or unclear; playback is never considered as user consent) → Changes after verifying actions.
 * If anything doesn't match, stop and return the model. The input words only come from fixed text in the route and the slot value in the original speech of this time.
 */
class Replayer(
    private val tools: ToolDispatcher,
    private val executor: ActionExecutor,
    private val gate: suspend () -> Unit,
    private val sink: RunSink,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The app's screen image (if available, verify the image; No return to the status quo). */
    private val graph: ScreenGraph? = null,
) {
    private var seq = 0

    suspend fun run(choice: RouteChoice): ReplayOutcome {
        val steps = choice.route.steps
        val total = steps.size
        fun event(i: Int, matched: Boolean, detail: String) =
            emit(RunEvent.Replay(clock(), choice.route.id, i + 1, total, matched, Redactor.text(detail)))

        for ((i, step) in steps.withIndex()) {
            fun diverged(why: String, seen: String, executed: Boolean = false, error: String? = null, screenMap: String? = null, blocked: Boolean = false): ReplayOutcome {
                event(i, false, why)
                return ReplayOutcome.Diverged(i, describe(step, choice.slots) + " ($why)", seen, executed, error, screenMap, blocked)
            }
            val verb = tools.index[step.tool]?.takeIf { it.routable }?.verb ?: return diverged("not a replayable action", "")
            // Lock screen or wait when taken away; Wait for the final screen to read; both verification and execution will be done on the next screen (no second wait for the execution entry point).
            try { gate() } catch (_: com.wangzan101.ultronpro.core.safety.gate.ScreenRecoveryRequired) {
                return diverged("screen changed during lock; read the current state before continuing", "", blocked = true)
            } catch (e: TargetAppRestoreFailed) {
                return diverged("could not restore the target app", e.message.orEmpty(), error = TargetAppRestoreFailed.CODE, blocked = true)
            }
            var snap = read() ?: return diverged("the screen could not be read", "", blocked = true)
            // When reading, the page is still changing, and the verification doesn't match: the anchor or target might just not appear yet. Once it stabilizes, reread and check again
            if (snap.changedDuringRead && !fits(snap, step, choice.slots)) {
                tools.settle(SETTLE_MS)
                snap = read() ?: return diverged("the screen could not be read", "", blocked = true)
            }
            if (snap.protected) return diverged("the page is protected", PROTECTED_SEEN)
            val seen = summary(snap)
            // After waiting, this screen still changes (animation, marquee, live stream, etc.): If it can't be verified, it means the route doesn't match, calculated according to the environment (too many times in a row also disables, see RouteReplay).
            val loading = snap.changedDuringRead
            step.before.packageName?.let { if (snap.packageName != it) return diverged("the foreground app is not $it", seen) }
            if (!anchored(snap, step)) return diverged("the page before the action does not match", seen, blocked = loading)

            val args = build(step, choice.slots) ?: return diverged("the slots in the arguments cannot be filled", seen)
            val target = step.target?.let { sel ->
                find(snap, sel, choice.slots) ?: return diverged("the target element is not unique or not found", seen, blocked = loading)
            }
            if (verb == Verb.Tap && target == null) return diverged("the tap has no target to check", seen)
            // Only open links that are still in the reference materials at this moment: if the information has been changed, the links recorded in the route will no longer be released
            if (verb == Verb.OpenLink) {
                fun arg(k: String) = (args[k] as? JsonPrimitive)?.contentOrNull
                if (!tools.linkAllowed(arg("action"), arg("uri"), arg("package"))) return diverged("the link is no longer in the reference material", seen)
            }
            val call = target?.let { JsonObject(args + mapOf("ref" to JsonPrimitive(it.ref), "snapshotId" to JsonPrimitive(snap.snapshotId))) } ?: args

            val id = "replay-${++seq}"
            val out = when (val o = executor.run(Part.ToolCall(id, step.tool, call.toString()), Origin.Replay)) {
                is ActionOutcome.Ran -> o
                is ActionOutcome.Refused -> when (o.code) {
                    "guard_stopped" -> return diverged("the action guard stopped the task", seen)
                    "confirmation_required", "confirmation_mismatch" -> {
                        event(i, false, "irreversible action, handed back to the model for confirmation")
                        return ReplayOutcome.StoppedForConfirmation(i)
                    }
                    "target_unresolved" -> return diverged("cannot tell which element the tap would hit", seen)
                    "own_app" -> return diverged("it acts on ULTRON-PRO itself", seen)
                    // #217: Non-UI/unattended source replays to payment step, approval policy automatically rejects—this round is always waiting
                    // Not agreeing is not "waiting for confirmation"; return the model to the user and then mark it as incomplete ending.
                    "approval_unavailable" -> return diverged(
                        "this run cannot get approval for a payment step", seen,
                        error = "approval_unavailable",
                    )
                    // User takes over midway or moves the screen: If this step isn't done, it doesn't prove the route is correct
                    ManualControl.CHANGED -> return diverged("the user took over the screen", seen, error = o.code, blocked = true)
                    // App access settings that do not allow this app to be touched (or cannot recognize the frontend) and other denials: this step is not done, and the error code is returned to the model
                    else -> return diverged("the action was refused", seen, error = o.code)
                }
                is ActionOutcome.Cancelled -> return diverged("cancelled", seen, blocked = true)
            }
            val exec = out.exec
            // After the action, only one screen is read: use it for route anchors and whether expected text appears
            val fresh = out.seen ?: tools.interfaces.peek()
            val effective = effectiveWrite(verb, exec.content)
            val now = fresh?.let { if (it.protected) PROTECTED_SEEN else summary(it) } ?: seen
            if (exec.outcome != null || exec.content["ok"] != JsonPrimitive(true)) {
                val error = (exec.content["error"] as? JsonPrimitive)?.contentOrNull
                // Rejected before execution (app is classified as a category): If this step is not done, it doesn't prove the route is correct
                val executed = exec.outcome != null || error !in NOT_EXECUTED
                return diverged("the action failed" + error?.let { ": $it" }.orEmpty(), now, executed = executed, error = error,
                    blocked = !executed && error in BLOCKED_BEFORE)
            }
            val shown = fresh?.elements?.map { it.name.trim() }?.toSet().orEmpty()
            val landed = exec.content["changed"] == JsonPrimitive(true) || exec.content["verification"] == JsonPrimitive("match") ||
                (effective && verb in OPENS) ||
                step.after.texts.any { it in shown }
            if (!landed) return diverged("no expected change after the action", now, executed = true)
            // Screen image verification: changed=true may also result in the wrong screen; recognize the fallen screen and compare it with the expected screen; Re-read the wrong screen once (during the transition period, the screen might not keep up with navigation), and only return it if the error persists
            val g = graph
            if (g != null && step.after.texts.isNotEmpty()) {
                val expected = ScreenRecognizer.identify(step.after.texts.toSet(), g.nodes())
                if (expected != null) {
                    var landedId = fresh?.let { ScreenRecognizer.identify(RouteAnchors.texts(it).toSet(), g.nodes())?.id }
                    if (landedId != expected.id) {
                        val retry = tools.interfaces.peek()
                        landedId = retry?.let { ScreenRecognizer.identify(RouteAnchors.texts(it).toSet(), g.nodes())?.id }
                        if (landedId != expected.id) {
                            val pos = ScreenMapRender.renderPosition(g, landedId)
                            return diverged("landed on a different screen", pos.ifEmpty { now }, executed = true, screenMap = ScreenMapRender.renderMap(g, landedId))
                        }
                    }
                }
            }
            event(i, true, describe(step, choice.slots))
        }
        return ReplayOutcome.Completed(total)
    }

    /** Anchor before action: At least two paragraphs of text from the recording period remain (if less than two, the whole text) remains. */
    private fun anchored(s: ScreenSnapshot, step: RouteStep): Boolean {
        val names = s.elements.map { it.name.trim() }.toSet()
        return step.before.texts.count { it in names } >= minOf(2, step.before.texts.size)
    }

    /** This screen corresponds to this step: the frontend app, pre-action anchor points, and target elements (if any) all match. */
    private fun fits(s: ScreenSnapshot, step: RouteStep, slots: List<String>): Boolean =
        (step.before.packageName == null || s.packageName == step.before.packageName) && anchored(s, step) &&
            (step.target == null || find(s, step.target, slots) != null)

    private suspend fun read(): ScreenSnapshot? = try {
        // Read the screen where the route is currently (the one with the most recent move)
        val dump = tools.index.nameOf(Verb.ListElements, tools.surface)!!
        val r = tools.executeRead(Part.ToolCall("replay-read-${++seq}", dump, "{}"), 0)
        (r.content["snapshotId"] as? JsonPrimitive)?.contentOrNull?.let { tools.interfaces.snapshotFor(tools.declared(dump), JsonObject(mapOf("snapshotId" to JsonPrimitive(it)))) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Remove the number; The `{n}` in each string parameter is replaced with a slot value. If the slot number exceeds the range or contains a slot in a non-string parameter, it is null. */
    private fun build(step: RouteStep, slots: List<String>): JsonObject? {
        val o = Json.jsonObjectOrNull(step.argsJson) ?: return null
        val out = mutableMapOf<String, JsonElement>()
        for ((k, v) in o) {
            if (k == "ref" || k == "snapshotId" || k == "target") continue
            out[k] = when {
                v is JsonPrimitive && v.isString -> JsonPrimitive(fill(v.content, slots) ?: return null)
                SLOT.containsMatchIn(v.toString()) -> return null
                else -> v
            }
        }
        return JsonObject(out)
    }

    /**
     * Press the selector on the current screen to find the unique target. The name is emptiness and does not compare to the name; `{n}` Replace it with the slot value first.
     * Only one at the time of recording, but now there is more than one: The page no longer looks like it was (e.g., if there is an entry with the same name in the list), it is not recognized.
     * When recording, it is not unique: select the one with the same serial number, and only if it is no more than 15% of the screen width at the time of recording will it be recognized.
     */
    private fun find(s: ScreenSnapshot, sel: Selector, slots: List<String>): UiElement? {
        val name = fill(sel.name, slots) ?: return null
        val same = s.elements.filter { it.role == sel.role && it.resourceId == sel.resourceId && (name.isEmpty() || it.name.trim() == name) }
        if (same.size == 1) return same.single()
        if (same.isEmpty() || sel.uniqueAtRecord || sel.bounds.size != 4) return null
        fun near(e: UiElement) = e.bounds.size == 4 && hypot(cx(e.bounds) - cx(sel.bounds), cy(e.bounds) - cy(sel.bounds)) <= NEAR
        val pick = same.getOrNull(sel.ordinal)?.takeIf(::near) ?: return null
        return pick.takeIf { same.count(::near) == 1 }
    }

    private fun cx(b: List<Int>) = (b[0] + b[2]) / 2.0
    private fun cy(b: List<Int>) = (b[1] + b[3]) / 2.0

    private fun summary(s: ScreenSnapshot): String =
        "${s.packageName ?: "unknown app"}: " + s.elements.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct().take(8).joinToString(", ")

    private fun emit(e: RunEvent) {
        try { sink.event(e) } catch (x: CancellationException) { throw x } catch (x: Exception) { /* Recording failure does not affect playback */ }
    }

    companion object {
        /** These errors were rejected before the action was executed, and the interface was never passively modified. */
        private val NOT_EXECUTED = setOf(
            "invalid_arguments", "unknown_tool", "invalid_link", "link_unresolved", "ref_expired", "app_in_use_by_other_task",
            "app_wait_would_deadlock", "app_wait_timed_out",
            "app_in_use_by_user", "app_not_found", "no_app_open", "confirmation_required", "batch_stopped",
            SKIPPED_FOR_NEW_MESSAGE,
        )

        /**
         * Some cases are environmental reasons, unable to explain the route itself not aligning: the user is using the app on their own screen, other tasks occupying it (waiting but never getting it),
         * The user interrupted before the action. Unlike "app not installed" or "link won't open," after a while or a new request, it usually works out.
         * The user takes over mid-route (manual_control_changed) to refuse to return, acknowledging it separately at the execution site.
         */
        private val BLOCKED_BEFORE = setOf(
            "app_in_use_by_user", "app_in_use_by_other_task", "app_wait_would_deadlock", "app_wait_timed_out",
            SKIPPED_FOR_NEW_MESSAGE,
        )

        /** When reading the screen, the page keeps changing: at most, wait this long for it to stabilize before reloading. */
        private const val SETTLE_MS = 1_500L

        /** Screen width 15% (coordinates 0–999). */
        private const val NEAR = 150.0
        private const val PROTECTED_SEEN = "a protected page"
        private val SLOT = Regex("\\{(\\d+)\\}")

        /** Replace `{n}` with the nth slot value; Slot number does not exist and is null. */
        internal fun fill(s: String, slots: List<String>): String? {
            var bad = false
            val out = SLOT.replace(s) { m -> slots.getOrNull(m.groupValues[1].toInt() - 1) ?: run { bad = true; "" } }
            return out.takeUnless { bad }
        }

        /** A step-by-step demonstration for the model. */
        fun describe(step: RouteStep, slots: List<String>): String {
            val o = Json.jsonObjectOrNull(step.argsJson)
            val what = listOfNotNull(
                step.target?.name?.let { fill(it, slots) }?.takeIf { it.isNotEmpty() }?.let { "「$it」" },
                (o?.get("text") as? JsonPrimitive)?.contentOrNull?.let { fill(it, slots) }?.let { "type 「$it」" },
                (o?.get("package") as? JsonPrimitive)?.contentOrNull,
                (o?.get("direction") as? JsonPrimitive)?.contentOrNull,
                (o?.get("key") as? JsonPrimitive)?.contentOrNull,
            ).joinToString(" ")
            return if (what.isEmpty()) step.tool else "${step.tool} $what"
        }
    }
}
