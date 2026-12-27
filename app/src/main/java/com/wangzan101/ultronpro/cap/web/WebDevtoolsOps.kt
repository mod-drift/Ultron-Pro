package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpGeometry
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpSession
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpTimeoutException
import com.wangzan101.ultronpro.core.cap.web.cdp.InputOutcome
import com.wangzan101.ultronpro.core.cap.web.cdp.InputTrack
import com.wangzan101.ultronpro.core.cap.web.cdp.input
import com.wangzan101.ultronpro.core.cap.web.cdp.mouseClick
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.Relocation
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.screen.uistate.relocate
import com.wangzan101.ultronpro.core.cap.web.DEVTOOLS_UNAVAILABLE
import com.wangzan101.ultronpro.core.cap.web.ElementProbe
import com.wangzan101.ultronpro.core.cap.web.WebPoint
import com.wangzan101.ultronpro.core.cap.web.WebTabCrashed
import com.wangzan101.ultronpro.core.cap.web.WebTabHandedOver
import com.wangzan101.ultronpro.cap.web.cdp.NetworkTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt
import com.wangzan101.ultronpro.cap.web.WebScreen.InputUncertain
import com.wangzan101.ultronpro.cap.web.WebScreen.PageState
import com.wangzan101.ultronpro.cap.web.WebScreen.Reach
import com.wangzan101.ultronpro.cap.web.WebScreen.Snap
import com.wangzan101.ultronpro.cap.web.WebScreen.Spot
import com.wangzan101.ultronpro.cap.web.WebScreen.Target
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.TAG
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.INPUT_TIMEOUT_MS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.POLL_MS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.UPLOAD_NOT_OPENED
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.OBSCURED
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.OFFSCREEN
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.DEVTOOLS_REF
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.STALE

// Web screen: protocol debugging connection, network silent waiting, click and coordinate conversion
/** Current tags for network and waiting: crash and takeover during read-from-view page rules; No tag is null. */
internal fun WebScreen.netTab(): WebTab? {
    crashedTab()?.takeIf { currentTab() == null }?.let { throw WebTabCrashed(it) }
    val tab = currentTab() ?: return null
    if (tab.crashed) throw WebTabCrashed(tab.id)
    if (pool?.isLocked(tab.id) == true) throw WebTabHandedOver(tab.id)
    return tab
}

internal fun WebScreen.crashedTab(): String? = taskId?.let { pool?.crashedTab(it) }

internal fun WebScreen.uploadResult(r: ActionResult, handed: Boolean, prepared: WebFiles.Upload.Ok): ActionResult {
    if (r !is ActionResult.Ok) return r
    return if (handed) {
        r.copy(changed = true, hint = listOfNotNull(r.hint, "Gave ${prepared.names.size} file(s) to the page: ${prepared.names.joinToString()}.").joinToString(" "))
    } else {
        ActionResult.Failed(UPLOAD_NOT_OPENED)
    }
}

/**
 * Number → Elements still present on the page. Elements in snapshots are linked to the document and used directly (page elements have real identities, so no fear of list reuse);
 * When no longer (re-rendered, page changed), reload a screen, find a unique corresponding according to M1's rules, and find no null (ref_expired).
 * Both paths roll elements into the center of the viewport.
 */
internal suspend fun WebScreen.resolve(tab: WebTab, ref: String, snapshotId: String): Target? {
    val snap = synchronized(history) { history.firstOrNull { it.id == snapshotId } } ?: return null
    if (snap.tab !== tab || snap.key == null) return null
    val index = ref.removePrefix("@e").toIntOrNull()?.minus(1) ?: return null
    val element = snap.snapshot.elements.getOrNull(index) ?: return null
    val s = script(tab)
    val pageRef = snap.pageRef(ref)
    if (pageRef != null) {
        if (s.centerOf(pageRef, snap.key) != null) return Target(snap.key, pageRef, element, null, snap.scale)
    } else {
        devtoolsTarget(tab, snap, ref, snap.key, element, null)?.let { return it }
    }
    val key = "w${tab.id}-r${++internalReads}"
    val fresh = read(tab, key, key, fuse = true)
    val shortSide = min(fresh.snapshot.width, fresh.snapshot.height)
    val found = relocate(snap.locators[index], snap.locators, fresh.locators, shortSide) as? Relocation.Found ?: return null
    val ref = "@e${found.index + 1}"
    val now = fresh.snapshot.elements[found.index]
    val freshRef = fresh.pageRef(ref) ?: return devtoolsTarget(tab, fresh, ref, key, now, now.name)
    if (s.centerOf(freshRef, key) == null) return null
    return Target(key, freshRef, now, now.name, fresh.scale)
}

/** Elements known only to the accessibility tree: DevTools rolls into the viewport and reframes; Null when the session is lost or the element is no longer present. */
internal suspend fun WebScreen.devtoolsTarget(tab: WebTab, snap: Snap, ref: String, key: String, element: UiElement, relocatedTo: String?): Target? {
    val anchor = snap.anchors[ref] ?: return null
    val session = tab.devtools.session(tab) ?: return null
    val placed = ElementProbe(session).locate(anchor) ?: return null
    val (w, h) = viewSize(tab)
    val x = (placed.x * snap.scale).roundToInt()
    val y = (placed.y * snap.scale).roundToInt()
    val point = (x to y).takeIf { x in 0 until w && y in 0 until h }
    return Target(key, "$DEVTOOLS_REF${anchor.backendId}", element, relocatedTo, snap.scale, devtools = true, point = point, covered = placed.onTop == false,
        cssPoint = placed.x.roundToInt() to placed.y.roundToInt())
}

// The target center is truly the target itself (or its descendants); When covered, say what is covering it
internal suspend fun WebScreen.reachable(tab: WebTab, t: Target): Reach = if (t.devtools) {
    when {
        t.point == null || t.cssPoint == null -> Reach.Blocked(ActionResult.Failed(OFFSCREEN))
        t.covered -> Reach.Blocked(ActionResult.Failed(OBSCURED))
        else -> Reach.Point(t.point.first, t.point.second, t.cssPoint.first, t.cssPoint.second)
    }
} else when (val hit = script(tab).hitTest(t.ref, t.key)) {
    is HitResult.Hit -> Reach.Point(px(hit.x, t.scale), px(hit.y, t.scale), hit.x, hit.y)
    is HitResult.Obscured -> Reach.Blocked(
        ActionResult.Failed(OBSCURED, hint = hit.byName.takeIf { it.isNotBlank() }?.let { "Covered by 「$it」." }),
    )
    HitResult.Offscreen -> Reach.Blocked(ActionResult.Failed(OFFSCREEN))
    HitResult.Gone -> Reach.Blocked(STALE)
}

// Fingerprints are not considered focal points for non-input boxes: tapping a button to get focus is not "interface changes"
internal suspend fun WebScreen.state(tab: WebTab): PageState {
    val snap = read(tab, null, "w${tab.id}-state").snapshot
    val fingerprint = snap.elements.map { e -> listOf(e.role, e.name, e.bounds, e.editable && e.focused) }.hashCode()
    // When the popup is hanging, the page script stops and the change count cannot be read
    val mutations = if (snap.web?.dialog != null) -1L else script(tab).mutationCount()
    return PageState(snap.web?.url, mutations, fingerprint)
}

/** Move start premonitor: When you have DevTools, get (open if necessary) the network record of this tag and note "This action starts here." */
internal suspend fun WebScreen.network(tab: WebTab): NetworkTracker? = NetworkTracker.of(tab, clock)?.also { it.markAction() }

/** Continuous [quietMs] is silent when there are no page changes, no address changes, and the main document is not loading; Returns false when [capMs] is still restless. */
internal suspend fun WebScreen.awaitQuiet(tab: WebTab, quietMs: Long, capMs: Long): Boolean {
    // Page pop-up hanging: The page is frozen, doesn't change, and can't be read
    if (tab.dialogs.current != null) return true
    val s = script(tab)
    val deadline = clock() + capMs
    var lastMut = s.mutationCount()
    var lastUrl = url(tab)
    var since = clock()
    while (true) {
        delay(POLL_MS)
        if (tab.crashed) return false
        // The action popped up a page pop-up: the page is frozen, won't change again, and won't be read
        if (tab.dialogs.current != null) return true
        val m = s.mutationCount()
        val u = url(tab)
        val now = clock()
        if (m != lastMut || u != lastUrl) {
            lastMut = m
            lastUrl = u
            since = now
        }
        if (!tab.loading && now - since >= quietMs) return true
        if (now >= deadline) return false
    }
}

/** This tag can be used for the current input session; None, broken, or stuck in Input is null. */
internal fun WebScreen.devtools(tab: WebTab): CdpSession? {
    val s = runCatching { tab.devtools.session(tab) }.getOrNull()?.takeIf { !it.closed.value } ?: return null
    return s.takeIf { synchronized(inputStuck) { inputStuck[tab] } !== s }
}

/**
 * Input [block] with DevTools: Returns true; If no event is sent (no session, session disconnected, first call rejected), false,
 * The caller can switch to native input; After sending an event, it failed (including timeout) and threw [InputUncertain], and the key held has been raised.
 */
internal suspend fun WebScreen.cdp(tab: WebTab, what: String, block: suspend InputTrack.() -> Unit): Boolean {
    val s = devtools(tab) ?: return false
    return when (val o = s.input(INPUT_TIMEOUT_MS, pacing, block)) {
        is InputOutcome.Done -> true
        is InputOutcome.NotSent -> {
            stuckIfTimedOut(tab, s, o.error)
            UltronProLog.w(TAG, "devtools $what not sent, using native input", o.error)
            false
        }
        is InputOutcome.Uncertain -> {
            stuckIfTimedOut(tab, s, o.error)
            UltronProLog.w(TAG, "devtools $what failed after sending input; not retrying", o.error)
            throw InputUncertain()
        }
    }
}

/** The scroll wheel is only used for desktop tabs that are hanging on the window: on backend (not drawing) pages, the scroll wheel will get stuck on Input. */
internal suspend fun WebScreen.wheelable(tab: WebTab): Boolean = !tab.devtools.isMobile(tab) && withContext(Dispatchers.Main) {
    val v = tab.view
    v.isAttachedToWindow && v.isShown && v.windowVisibility == android.view.View.VISIBLE
}

internal fun WebScreen.stuckIfTimedOut(tab: WebTab, s: CdpSession, e: Throwable) {
    if (e is CdpTimeoutException) synchronized(inputStuck) { inputStuck[tab] = s }
}

internal suspend fun WebScreen.click(tab: WebTab, p: Reach.Point) {
    if (!cdp(tab, "click") { mouseClick(p.cssX.toDouble(), p.cssY.toDouble()) }) input(tab).tap(p.x, p.y)
}

/** Change the landing point to CSS pixels: the number is parsed and checked for occlusion according to the click rules; The coordinates are the view pixels, converted according to the current viewport width. */
internal suspend fun WebScreen.cssPoint(tab: WebTab, at: WebPoint): Spot = when (at) {
    is WebPoint.Ref -> {
        val t = resolve(tab, at.ref, at.snapshotId)
        if (t == null) Spot.Fail(STALE) else when (val hit = reachable(tab, t)) {
            is Reach.Point -> Spot.At(hit.cssX.toDouble(), hit.cssY.toDouble(), t.relocatedTo)
            is Reach.Blocked -> Spot.Fail(hit.result)
        }
    }
    is WebPoint.Xy -> {
        val k = (devtools(tab)?.input(INPUT_TIMEOUT_MS) { cssScale(tab) } as? InputOutcome.Done)?.value
        if (k == null) Spot.Fail(ActionResult.Failed(DEVTOOLS_UNAVAILABLE)) else Spot.At(CdpGeometry.toCss(at.x, k), CdpGeometry.toCss(at.y, k), null)
    }
}

internal suspend fun WebScreen.viewSize(tab: WebTab): Pair<Int, Int> = withContext(Dispatchers.Main) {
    val v = tab.view
    if (v.width > 0 && v.height > 0) v.width to v.height else host.width to host.height
}

internal fun WebScreen.px(css: Int, scale: Double) = (css * scale).roundToInt()
