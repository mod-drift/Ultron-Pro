package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.FAILURE_MESSAGES
import com.wangzan101.ultronpro.core.tool.HINT_NOT_SETTLED
import com.wangzan101.ultronpro.core.tool.HINT_TAP_UNCHANGED
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.fail
import com.wangzan101.ultronpro.core.tool.refExpired
import com.wangzan101.ultronpro.core.tool.okObj
import com.wangzan101.ultronpro.core.tool.switchHint
import com.wangzan101.ultronpro.core.screen.vision.LocateRegistry
import com.wangzan101.ultronpro.core.screen.vision.Locator
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * Interface state in the tool context: Start by placing [Interfaces.attach] into the game, and tools with interfaces (phone, web, general tools, roll call screens) can be obtained from here.
 * The tool engine (core/tool) does not recognize these and only uses it on the interface side of the interface through [com.wangzan101.ultronpro.core.tool.SurfaceLayer].
 */

/** Interface state keys in the tool context. */
internal val INTERFACES = CapabilityKey<Interfaces>("interfaces")

/** The interface state of this task (the copy placed at the start). */
internal val ToolContext.interfaces: Interfaces get() = this[INTERFACES] ?: error("interfaces not attached")

/** The interface state of the distributor task (used when the execution entry and playback are determined by screen read). */
internal val ToolDispatcher.interfaces: Interfaces get() = ctx.interfaces

/** The reading status of each screen is determined by the capability ID. */
internal val ToolContext.sessions: Map<String, ScreenSession> get() = interfaces.sessions

/** Which screen have you been working on recently? */
internal val ToolContext.focus: SurfaceFocus get() = interfaces.focus

/** At this moment, the screen reading status of the operating screen (the distributor records the tool's screen before each call, see [focus]). */
internal val ToolContext.session: ScreenSession get() = sessions.getValue(focus.current.id)
internal val ToolContext.screen: ScreenPort get() = session.screen

/** The screen being operated at this moment. */
internal val ToolContext.surface: Surface get() = focus.current
internal val ToolContext.lastSnapshot: ScreenSnapshot? get() = session.lastSnapshot

/** The point find_visually found on that screen now (@vN); Clear any write operations on that screen. */
internal val ToolContext.located: LocateRegistry get() = session.located
internal val ToolContext.locatedInfo: MutableMap<String, Located> get() = session.locatedInfo

/** After writing the operation last time, I looked at describe: during this period, coordinate clicks are treated as points obtained from the diagram. */
internal var ToolContext.described: Boolean
    get() = session.described
    set(v) { session.described = v }
internal val ToolContext.locator: Locator? get() = session.locator

internal fun ToolContext.clearLocated() = session.clearLocated()

/** Port action results converted into tool results: no changes, switched to another app, or pages that haven't quieted down are all written as prompts; Failure is explained by error code. */
internal fun ToolContext.action(r: ActionResult): ToolExecution = when (r) {
    is ActionResult.Ok -> {
        // Switching to another app (such as a payment page opened by the target app itself): Payment declaration voided
        if (r.appSwitched != null && !r.switchedByTarget) refusedPay = null
        val hints = listOfNotNull(
            HINT_TAP_UNCHANGED.takeIf { r.changed == false && !reportsEffect && r.opened == null },
            // If it opens on the user's home screen and then moves back, clarify it with the sentence below, no longer saying it was switched away
            r.appSwitched?.takeIf { r.opened == null }?.let { switchHint(it, r.switchedByTarget) },
            HINT_NOT_SETTLED.takeIf { r.settled == false },
            r.coveredBy?.let { Feedback.format("covered_by", "pkg" to it) },
            r.opened?.let { openedHint(it) },
            // The system asks questions on the user screen, leaving the choice for the user: if not specified, how to choose
            r.chooser?.takeIf { r.opened?.picker != true }?.let { Feedback.format("launch.chooser", "pkg" to it.packageName) },
            // What you want is to get another one without needing reminders; The offer wasn't the one I wanted, so honestly
            (r.opened?.inProfile ?: r.inProfile)?.takeIf { it == OpenedElsewhere.OTHER_PROFILE && r.requestedUser == null }?.let { Feedback["profile.other"] },
            r.requestedUser?.takeIf { r.profileUser != null && r.profileUser != it }?.let { wanted ->
                if (r.inProfile == OpenedElsewhere.MAIN_PROFILE) Feedback["profile.main_not_requested"]
                else Feedback.format("profile.copy_not_requested", "user" to "${r.profileUser}", "wanted" to "$wanted")
            },
            r.hint,
        )
        ToolExecution(okObj {
            r.changed?.let { put("changed", it) }
            r.appSwitched?.let { put("app_switched", it) }
            if (r.appSwitched != null && r.switchedByTarget) put("opened_by_target", true)
            if (r.relocated) put("relocated", true)
            r.relocatedTo?.takeIf { r.relocated }?.let { put("relocatedTo", it) }
            if (r.settled == false) put("settled", false)
            r.coveredBy?.let { put("coveredBy", it) }
            r.chooser?.let { put("chooser", it.toJson()) }
            r.opened?.let { put("opened", it.toJson()) }
            r.inProfile?.let { put("inProfile", it) }
            r.profileUser?.let { put("profileUser", it) }
            r.requestedUser?.let { wanted -> r.profileUser?.let { put("requestedCopy", it == wanted) } }
            if (hints.isNotEmpty()) put("hint", hints.joinToString(" "))
        }, changed = r.changed)
    }
    is ActionResult.Failed ->
        if (r.reason == "ref_expired") refExpired(Feedback["ref_expired"], "element_lost")
        else {
            val code = r.reason.takeIf { Regex("^[a-z][a-z0-9_]*$").matches(it) } ?: "action_failed"
            val message = FAILURE_MESSAGES[code] ?: Feedback.format("action_failed", "reason" to r.reason)
            fail(code, r.hint?.let { "$message $it" } ?: message)
        }
}

/**
 * When the action opens the app on the user's home screen, it tells the model: If you move it back, say continue on the ULTRON-PRO screen, don't tap again; The system asks which one to open on the user screen,
 * Say leave it to the user to choose, don't click again, don't choose for the user, and the next action will wait for the user to finish; If the user closed the issue or the user handled it themselves, then tell the truth;
 * Leave pop-ups (such as login verification) that require users to handle them manually on the user screen, telling them not to move them back and asking them to click there; The ones left untouched on the user screen (currently in use),
 * Say don't come again, ask the user to handle it.
 */
internal fun openedHint(o: OpenedElsewhere): String {
    val app = o.app ?: o.packageName
    return when {
        o.closed -> Feedback["spill.picker_closed"]
        o.byUser -> Feedback.format("spill.user_done", "app" to app)
        o.picker && o.onUserScreen -> Feedback.format("spill.user_picking", "app" to app)
        o.needsUser && o.onUserScreen -> Feedback.format("spill.user_popup", "app" to app)
        o.onUserScreen -> Feedback.format("spill.in_use", "app" to app)
        else -> Feedback.format("spill.pulled_back", "app" to app)
    }
}

/**
 * When the stable number is active, first translate the model number into the port number and then hand it over to [act]: the number has been retired and returned to ref_expired, not executed;
 * The numbering of the old screen continues to be executed as usual on the latest screen and is marked as relocated. Note the port number separately in the runtime log.
 */
internal suspend fun ToolContext.withPortRef(ref: Pair<String, String>?, act: suspend (Pair<String, String>?) -> ToolExecution): ToolExecution {
    val st = session.stabilizer
    if (st == null || ref == null) return act(ref)
    val r = when (val resolved = st.resolve(ref.first, ref.second)) {
        is Resolved.Current -> resolved
        is Resolved.Stale -> return refExpired(Feedback["ref_expired"], resolved.cause.wire)
    }
    val e = act(r.portRef to r.portSnapshotId)
    val content = if (r.relocated && e.content["ok"] == JsonPrimitive(true)) JsonObject(e.content + ("relocated" to JsonPrimitive(true))) else e.content
    return ToolExecution(content, changed = e.changed, outcome = e.outcome, frame = e.frame, images = e.images,
        record = JsonObject(e.record + buildJsonObject { put("portRef", r.portRef); put("portSnapshotId", r.portSnapshotId) }))
}

/** One screen used for coordinate conversion: the most recent screen read, read it before reading. */
internal suspend fun ToolContext.lastOrSnapshot(): ScreenSnapshot = session.lastSnapshot ?: session.snapshot()

/** Confirm that the app you are declaring should be validated according to the current screen format (package name on mobile, site host name on webpage). */
internal fun ToolContext.confirmTarget(app: String): String = surface.declaredTarget(app)
