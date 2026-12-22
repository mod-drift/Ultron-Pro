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
    /** The number of steps completed (or checked). */
    val done: Int

    data class Completed(override val done: Int) : ReplayOutcome
    /**
     * [executed]: Step done+1 is really executed (the interface may have been moved); those that were rejected before execution (parameters, links, expired numbers, App occupied, etc.) are false.
     * [error] is the error code of the tool result at that step, which will be told to the model when it is returned.
     */
    data class Diverged(
        override val done: Int, val expected: String, val seen: String, val executed: Boolean = false, val error: String? = null,
        /** Which screen does it fall on, and where can you go from this screen (given when there is a screen picture; return it to the copywriter for use). */
        val screenMap: String? = null,
        /** This step was not executed or could not be judged due to environmental reasons (the user is using this app, other tasks are occupied, the screen cannot be read, the page before the action is still loading...): It does not mean that the route itself is not correct. */
        val blocked: Boolean = false,
    ) : ReplayOutcome
    /** The next step is an irreversible operation (or it is unclear), stop before it and return the model to go through the normal confirmation process. */
    data class StoppedForConfirmation(override val done: Int) : ReplayOutcome
}

/**
 * Follow the route step by step without adjusting the model. Each step: lock screen level → screen reading → light verification (front package name, anchor point before action, selector unique hit) →
 * Executed by [ActionExecutor] (stop as soon as the guard prompts; stop if it is irreversible or unclear, playback never considers the user to have agreed) → Check the changes after the action.
 * If any part does not match, stop and return the model. The words entered only come from the fixed text in the route and the slot value in the original story.
 */
class Replayer(
    private val tools: ToolDispatcher,
    private val executor: ActionExecutor,
    private val gate: suspend () -> Unit,
    private val sink: RunSink,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The screen image of this App (if there is any, check it with the image; if there is no return to the status quo). */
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
            // Lock screens, wait when removed; read screens after completion, check and execute the screen after completion (implement entrance no longer waiting for second time)
            try { gate() } catch (_: com.wangzan101.ultronpro.core.safety.gate.ScreenRecoveryRequired) {
                return diverged("screen changed during lock; read the current state before continuing", "", blocked = true)
            } catch (e: TargetAppRestoreFailed) {
                return diverged("could not restore the target app", e.message.orEmpty(), error = TargetAppRestoreFailed.CODE, blocked = true)
            }
            var snap = read() ?: return diverged("the screen could not be read", "", blocked = true)
            // The page was still changing, checking it out, and it wasn't right: anchor, target might just be out, and then it was stable and reread and checked
            if (snap.changedDuringRead && !fits(snap, step, choice.slots)) {
                tools.settle(SETTLE_MS)
                snap = read() ?: return diverged("the screen could not be read", "", blocked = true)
            }
            if (snap.protected) return diverged("the page is protected", PROTECTED_SEEN)
            val seen = summary(snap)
            // This screen is still changing (animation, running horselight, live): it cannot be checked for route, depending on environmental reasons (see RouteReplay for too many consecutive times)
            val loading = snap.changedDuringRead
            step.before.packageName?.let { if (snap.packageName != it) return diverged("the foreground app is not $it", seen) }
            if (!anchored(snap, step)) return diverged("the page before the action does not match", seen, blocked = loading)

            val args = build(step, choice.slots) ?: return diverged("the slots in the arguments cannot be filled", seen)
            val target = step.target?.let { sel ->
                find(snap, sel, choice.slots) ?: return diverged("the target element is not unique or not found", seen, blocked = loading)
            }
            if (verb == Verb.Tap && target == null) return diverged("the tap has no target to check", seen)
            // The link is only in the reference: the information is changed, the link on the route is not released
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
                    // #217: Non-UI/unattended source plays back to the payment step, and the approval policy automatically rejects - this round will wait forever
                    // Not "waiting confirmation" and then returning the model to the user and then closing it by the uncompleted.
                    "approval_unavailable" -> return diverged(
                        "this run cannot get approval for a payment step", seen,
                        error = "approval_unavailable",
                    )
                    // Users took over and moved the screen: this step was not done, it didn't indicate the route, right?
                    ManualControl.CHANGED -> return diverged("the user took over the screen", seen, error = o.code, blocked = true)
                    // Apply access settings to prevent this App (or fail to recognize the front desk), and other rejections: this step is not done, handing over the wrong code to the model
                    else -> return diverged("the action was refused", seen, error = o.code)
                }
                is ActionOutcome.Cancelled -> return diverged("cancelled", seen, blocked = true)
            }
            val exec = out.exec
            // Read only one screen after the action: both the route anchor and the "if there's any expected text" use it
            val fresh = out.seen ?: tools.interfaces.peek()
            val effective = effectiveWrite(verb, exec.content)
            val now = fresh?.let { if (it.protected) PROTECTED_SEEN else summary(it) } ?: seen
            if (exec.outcome != null || exec.content["ok"] != JsonPrimitive(true)) {
                val error = (exec.content["error"] as? JsonPrimitive)?.contentOrNull
                // They were rejected before they were executed.(App It's a category of occupation.):This is not a step.,It doesn't show the route, does it?
                val executed = exec.outcome != null || error !in NOT_EXECUTED
                return diverged("the action failed" + error?.let { ": $it" }.orEmpty(), now, executed = executed, error = error,
                    blocked = !executed && error in BLOCKED_BEFORE)
            }
            val shown = fresh?.elements?.map { it.name.trim() }?.toSet().orEmpty()
            val landed = exec.content["changed"] == JsonPrimitive(true) || exec.content["verification"] == JsonPrimitive("match") ||
                (effective && verb in OPENS) ||
                step.after.texts.any { it in shown }
            if (!landed) return diverged("no expected change after the action", now, executed = true)
            // Screen check: changed=true may also be down to the wrong screen, recognizing the drop screen and the expected match; the drop screen is reread once (the transition screen may not be up to the navigation), and the return is still wrong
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

    /** Pre-action anchor point: At least two paragraphs of the text when recording (all if less than two paragraphs) are still there. */
    private fun anchored(s: ScreenSnapshot, step: RouteStep): Boolean {
        val names = s.elements.map { it.name.trim() }.toSet()
        return step.before.texts.count { it in names } >= minOf(2, step.before.texts.size)
    }

    /** This screen is suitable for this step: the front-end App, the anchor point before the action, and the target element (if any) are all aligned. */
    private fun fits(s: ScreenSnapshot, step: RouteStep, slots: List<String>): Boolean =
        (step.before.packageName == null || s.packageName == step.before.packageName) && anchored(s, step) &&
            (step.target == null || find(s, step.target, slots) != null)

    private suspend fun read(): ScreenSnapshot? = try {
        // The screen where the reading route is
        val dump = tools.index.nameOf(Verb.ListElements, tools.surface)!!
        val r = tools.executeRead(Part.ToolCall("replay-read-${++seq}", dump, "{}"), 0)
        (r.content["snapshotId"] as? JsonPrimitive)?.contentOrNull?.let { tools.interfaces.snapshotFor(tools.declared(dump), JsonObject(mapOf("snapshotId" to JsonPrimitive(it)))) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Remove the number; `{n}` in each string parameter is replaced with the slot value. The slot number is out of range, or the non-string parameter contains a slot, so it is null. */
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
     * Press the selector to find the only target in the current screen. If the name is empty, it is not the same as the name; `{n}` is first replaced with the slot value.
     * There was only one when it was recorded, but there are more than one now: the page is no longer what it was then (for example, there are more entries with the same name in the list), so it is not recognized.
     * It is not unique when recording: the one with the same serial number will be recognized only if its position from the time of recording does not exceed 15% of the screen width.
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
        try { sink.event(e) } catch (x: CancellationException) { throw x } catch (x: Exception) { /* The record failure does not affect the playback */ }
    }

    companion object {
        /** These errors are rejected before the action is executed, and the interface is not touched. */
        private val NOT_EXECUTED = setOf(
            "invalid_arguments", "unknown_tool", "invalid_link", "link_unresolved", "ref_expired", "app_in_use_by_other_task",
            "app_wait_would_deadlock", "app_wait_timed_out",
            "app_in_use_by_user", "app_not_found", "no_app_open", "confirmation_required", "batch_stopped",
            SKIPPED_FOR_NEW_MESSAGE,
        )

        /**
         * Among them, there are environmental reasons that cannot explain the incompatibility of the route itself: the user is using the app on his own screen, other tasks occupy it (even if he waits),
         * The user plugged in before the action. Unlike "App is not installed" "links cannot be opened", it will be better to ask for more than half a month or another time.
         * The user takes over (manual_control_changed) midway to refuse to return, and confirm there separately during execution.
         */
        private val BLOCKED_BEFORE = setOf(
            "app_in_use_by_user", "app_in_use_by_other_task", "app_wait_would_deadlock", "app_wait_timed_out",
            SKIPPED_FOR_NEW_MESSAGE,
        )

        /** The page is still changing when reading the screen: wait this long at most for it to stabilize before reading again. */
        private const val SETTLE_MS = 1_500L

        /** Screen width 15% (0–999 coordinates). */
        private const val NEAR = 150.0
        private const val PROTECTED_SEEN = "a protected page"
        private val SLOT = Regex("\\{(\\d+)\\}")

        /** Replace `{n}` with the nth slot value; if the slot number does not exist, it is null. */
        internal fun fill(s: String, slots: List<String>): String? {
            var bad = false
            val out = SLOT.replace(s) { m -> slots.getOrNull(m.groupValues[1].toInt() - 1) ?: run { bad = true; "" } }
            return out.takeUnless { bad }
        }

        /** One-step instructions for the model. */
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
