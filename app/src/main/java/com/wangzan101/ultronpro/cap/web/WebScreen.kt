package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.core.tool.StepTimer
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpGeometry
import com.wangzan101.ultronpro.core.screen.uistate.CdpKeys
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpSession
import com.wangzan101.ultronpro.core.screen.uistate.KeyCombo
import com.wangzan101.ultronpro.core.cap.web.cdp.InputTrack
import com.wangzan101.ultronpro.core.cap.web.cdp.SelectOutcome
import com.wangzan101.ultronpro.core.cap.web.cdp.input
import com.wangzan101.ultronpro.core.cap.web.cdp.InputPacing
import com.wangzan101.ultronpro.core.cap.web.cdp.mouseWheel
import com.wangzan101.ultronpro.core.cap.web.cdp.wheelInPlace
import com.wangzan101.ultronpro.core.cap.web.cdp.typeText
import com.wangzan101.ultronpro.core.cap.web.cdp.mouseClick
import com.wangzan101.ultronpro.core.cap.web.cdp.mouseDoubleClick
import com.wangzan101.ultronpro.core.cap.web.cdp.mouseDrag
import com.wangzan101.ultronpro.core.cap.web.cdp.mouseMove
import com.wangzan101.ultronpro.core.cap.web.cdp.pressCombo
import com.wangzan101.ultronpro.core.cap.web.cdp.selectOptionAt
import com.wangzan101.ultronpro.core.cap.web.cdp.viewportCssWidth
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.visual.FrameGrid
import com.wangzan101.ultronpro.core.screen.uistate.ElementLocator
import com.wangzan101.ultronpro.core.screen.uistate.ScreenCheck
import com.wangzan101.ultronpro.core.screen.uistate.ScreenDiagnosis
import com.wangzan101.ultronpro.core.screen.uistate.ScreenFacts
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.screen.uistate.Verification
import com.wangzan101.ultronpro.core.cap.web.DEVTOOLS_UNAVAILABLE
import com.wangzan101.ultronpro.core.cap.web.CapturedResponse
import com.wangzan101.ultronpro.core.cap.web.DevtoolsUnavailable
import com.wangzan101.ultronpro.core.cap.web.DownloadInfo
import com.wangzan101.ultronpro.core.cap.web.ElementProbe
import com.wangzan101.ultronpro.core.cap.web.EvalJs
import com.wangzan101.ultronpro.core.cap.web.NavResult
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpConnectionClosedException
import com.wangzan101.ultronpro.core.cap.web.PageText
import com.wangzan101.ultronpro.core.cap.web.PageRead
import com.wangzan101.ultronpro.core.cap.web.ScriptBridge
import com.wangzan101.ultronpro.core.cap.web.ScriptRun
import com.wangzan101.ultronpro.cap.web.cdp.PageScriptRunner
import com.wangzan101.ultronpro.core.cap.web.cdp.ReadScriptRunner
import com.wangzan101.ultronpro.core.cap.web.SiteModeResult
import com.wangzan101.ultronpro.core.cap.web.KEEP_OPEN_HOURS
import com.wangzan101.ultronpro.core.cap.web.KeepOpenResult
import com.wangzan101.ultronpro.core.cap.web.WebTabIsUsers
import com.wangzan101.ultronpro.core.cap.web.TabInfo
import com.wangzan101.ultronpro.core.cap.web.WebBarrier
import com.wangzan101.ultronpro.core.cap.web.WebFacts
import com.wangzan101.ultronpro.core.cap.web.DialogAnswer
import com.wangzan101.ultronpro.core.cap.web.NO_DIALOG
import com.wangzan101.ultronpro.core.cap.web.WebDialogOpen
import com.wangzan101.ultronpro.core.cap.web.WebPoint
import com.wangzan101.ultronpro.core.cap.web.WebPort
import com.wangzan101.ultronpro.core.cap.web.WebTabCrashed
import com.wangzan101.ultronpro.core.cap.web.WebTabHandedOver
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import com.wangzan101.ultronpro.core.cap.web.SettlePolicy
import com.wangzan101.ultronpro.core.cap.web.WaitKind
import com.wangzan101.ultronpro.core.cap.web.WaitOutcome
import com.wangzan101.ultronpro.cap.web.cdp.NetworkTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.util.WeakHashMap
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Web port: Enables the same screen reading and actions on the current tab as on the phone.
 * Clicking, swiping, typing, and keystrokes are all done with real input, with honest verification afterward. Tags include DevTools during sessions, clicking, keypressing, inserting text, and using mouse and keyboard (desktop web pages require real mouse semantics).
 * Native touch and keys to move [WebInput] when no or if call fails; Scroll ([scroll]) uses the scroll wheel when labels are displayed on the desktop version; otherwise, use native sliding. Verification:
 * "Has it changed" compare addresses, page change counts, and element tree fingerprints; wait until the page is quiet (500 milliseconds without change and the main document is not loading), up to 3 seconds;
 * When the tag has DevTools sessions, if the request sent by this action is still in progress, wait for them for a maximum of 5 seconds ([[settle]), and if you can't wait, record settled=false in the results;
 * Change the hostname and record it in appSwitched; Read back after typing, fold blanks and compare entire paragraphs; do not read values in the password box (UNKNOWN).
 * Number: snapshotId is shaped like w<Label>-<n>, page scripts retain the numbering table according to the snapshot number; When the element is no longer present, find a unique corresponding person in the new tree by character, name, and position.
 * Tags are provided by [currentTab] (after the tag pool takes over, it becomes the current tag for the current task).
 * If the current tag is borrowed (the one the user is viewing on the browser page, see [WebTabPool.attachExternal]): it is not displayed on the webpage; screenshots directly illustrate this view;
 * Before reading the screen, the user's two fingers can zoom in and out to the entire page (the coordinates of the numbering count as the entire page); Do not roll lightly while pausing while staying; Open the website and create a new tag, but don't replace the user's page.
 * Read scripts (web_evaluate_js, site commands) run read-only in the current tag reading world, with one [ReadScriptRunner] per tag.
 */
class WebScreen(
    internal val currentTab: () -> WebTab?,
    internal val host: WebHost,
    internal val clock: () -> Long,
    internal val pool: WebTabPool? = null,
    internal val taskId: String? = null,
    /** Download and upload workspaces; When empty, download reports are unavailable, and upload reports are unavailable. */
    internal val files: WebFiles? = null,
    /** The page left in the background at this moment (see [PageKeeper]); If empty, pages cannot be retained; web_keep_open report is unavailable. */
    internal val keptNow: (() -> KeptPage?)? = null,
) : WebPort {
    /** Web port of a task: The current tag is taken from the current tag of this task in the tag pool. */
    constructor(pool: WebTabPool, taskId: String, host: WebHost, clock: () -> Long, files: WebFiles? = null, keptNow: (() -> KeptPage?)? = null) :
        this({ pool.current(taskId) }, host, clock, pool, taskId, files, keptNow)

    /** The page (web_keep_open) the model should leave after the task ends: [tabId] which label it is; Retrieved by [WebStack.close] at the end of the task. */
    data class KeepMark(val tabId: String, val reason: String)

    @Volatile var keepMark: KeepMark? = null
        internal set

    internal val scripts = WeakHashMap<WebTab, PageScript>()
    internal val readers = WeakHashMap<WebTab, ReadScriptRunner>()
    internal val inputs = WeakHashMap<WebTab, WebInput>()
    /** Input calls timed out sessions: The Input on the backend page may be completely stuck, and the same session is no longer used for input, preventing every action from waiting for a timeout. */
    internal val inputStuck = WeakHashMap<WebTab, CdpSession>()
    /** DevTools mouse and keyboard rhythm: trajectory, hold duration, key spacing, scroll wheel breaks (see [InputPacing]). */
    internal val pacing = InputPacing.human()
    internal val history = ArrayDeque<Snap>()
    internal var counter = 0
    internal var internalReads = 0

    /**
     * One-time screen read: elements handed to the model, features used for element recognition, CSS pixels multiplied from view pixels. [key] is the name of the numbering table on the page.
     * Renumbering during element fusion: [pageRefs] is the snapshot number → the number in the page script number table (null means both are the same),
     * If only accessible trees have elements that are not inside, use [anchors] to find them via DevTools; [backendIds] is the DOM node number that can be matched.
     */
    internal class Snap(
        val id: String,
        val tab: WebTab,
        val key: String?,
        val snapshot: ScreenSnapshot,
        val locators: List<ElementLocator>,
        val scale: Double,
        val mutations: Long,
        val pageRefs: Map<String, String>? = null,
        val backendIds: Map<String, Int> = emptyMap(),
        val anchors: Map<String, ElementProbe.Anchor> = emptyMap(),
    ) {
        fun pageRef(ref: String): String? = if (pageRefs == null) ref else pageRefs[ref]
    }

    /**
     * Result of numbering parsing: numbering table [key] and numbering [ref]] on the page; After relocation, [relocatedTo] is the current name of the recovered element.
     * [devtools] means that only the barrier-free tree knows the true element (such as in cross-source frameworks), [ref] is not in the page script table,
     * The point position is [point] (view pixel, null if not in the viewport), and [covered] is true indicating the hit detection landed on another element.
     */
    internal class Target(
        val key: String,
        val ref: String,
        val element: UiElement,
        val relocatedTo: String?,
        val scale: Double,
        val devtools: Boolean = false,
        val point: Pair<Int, Int>? = null,
        val covered: Boolean = false,
        /** [point] The corresponding top-level viewport CSS pixel (for DevTools input). */
        val cssPoint: Pair<Int, Int>? = null,
    )

    internal data class PageState(val url: String?, val mutations: Long, val fingerprint: Int)

    internal sealed interface Ready {
        class Tab(val tab: WebTab) : Ready
        class Fail(val result: ActionResult) : Ready
    }

    @Synchronized
    internal fun script(tab: WebTab) = scripts.getOrPut(tab) { PageScript(tab) }

    @Synchronized
    internal fun input(tab: WebTab) = inputs.getOrPut(tab) { WebInput(tab) }

    /** When the page popup is hanging, the page script stops: every call to read the page is immediately dialog_open, no timeout. */
    internal fun dialogGuard(tab: WebTab) {
        if (tab.dialogs.current != null) throw WebDialogOpen(tab.id)
    }

    override suspend fun snapshot(): ScreenSnapshot {
        val tab = currentTab()?.takeIf { !it.crashed } ?: return emptySnapshot(currentTab())
        attachFirst(tab)
        if (borrowed(tab)) unzoom(tab)
        val id = "w${tab.id}-${nextId()}"
        val snap = read(tab, id, id, fuse = true)
        synchronized(history) {
            history.addFirst(snap)
            while (history.size > KEEP_SNAPSHOTS) history.removeLast()
        }
        return snap.snapshot
    }

    /** Read one screen without registering the number: The number in the model's hand is not affected. */
    override suspend fun peek(): ScreenSnapshot {
        val tab = currentTab()?.takeIf { !it.crashed } ?: return emptySnapshot(currentTab())
        return read(tab, null, "w${tab.id}-peek", fuse = true).snapshot
    }

    /** The DOM node number (backendNodeId) corresponding to [ref] on this screen; If not registered, mismatched, or not accessed via DevTools, it is null. */
    internal fun backendNodeId(ref: String, snapshotId: String): Int? =
        synchronized(history) { history.firstOrNull { it.id == snapshotId } }?.backendIds?.get(ref)

    override suspend fun screenshotPng(): ByteArray? {
        val tab = currentTab()?.takeIf { !it.crashed && borrowed(it) } ?: return withContext(Dispatchers.IO) { host.latestFramePng() }
        val bmp = viewFrame(tab) ?: return null
        return withContext(Dispatchers.IO) {
            // Bitmaps should also be recovered when compression throws exceptions
            try {
                java.io.ByteArrayOutputStream().use { out ->
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
            } finally {
                bmp.recycle()
            }
        }
    }

    override suspend fun frameGrid(): FrameGrid? {
        val tab = currentTab()?.takeIf { !it.crashed && borrowed(it) }
        val bmp = (if (tab != null) viewFrame(tab) else withContext(Dispatchers.IO) { host.latestFrame() }) ?: return null
        return withContext(Dispatchers.IO) { try { FrameGrid.sample(bmp.width, bmp.height, bmp::getPixel) } finally { bmp.recycle() } }
    }

    override suspend fun checkScreen(): ScreenCheck {
        val tab = currentTab()?.takeIf { !it.crashed } ?: return ScreenDiagnosis.classify(
            ScreenFacts(currentApp = null, hasWindow = false, readableElements = 0, changing = false, blackFrames = emptyList(), texts = emptyList(), passwordField = false),
        )
        val quiet = awaitQuiet(tab, QUIET_MS, CAP_MS)
        val snap = read(tab, null, "w${tab.id}-check").snapshot
        // If the page script can't be read while the pop-up is hanging, just press the screen read button (which contains the pop-up box) to check
        val facts = if (tab.dialogs.current != null) PageFacts(false, emptyList()) else script(tab).facts()
        val site = snap.packageName
        return WebBarrier.classify(
            WebFacts(
                base = ScreenFacts(
                    currentApp = site,
                    hasWindow = true,
                    readableElements = snap.elements.count { it.meaningful },
                    changing = !quiet,
                    blackFrames = emptyList(),
                    texts = snap.elements.map { it.name }.filter { it.isNotBlank() },
                    passwordField = facts.passwordField,
                ),
                httpStatus = tab.httpErrorStatus,
                frameUrls = facts.frameUrls,
                host = site,
            ),
        )
    }

    override suspend fun waitStable(timeoutMs: Long): Boolean = StepTimer.settle {
        val tab = currentTab()?.takeIf { !it.crashed } ?: return@settle true
        awaitQuiet(tab, QUIET_MS, timeoutMs)
    }

    /** The next page change (document change count, address, loading, pop-up box), and the same set of signals as quiet; Wait time limit without labels. */
    override suspend fun awaitChange(timeoutMs: Long): Boolean {
        // When the page pop-up is hanging, the page stops and doesn't change, and the script can't be read
        val tab = currentTab()?.takeIf { !it.crashed && it.dialogs.current == null } ?: run { delay(timeoutMs.coerceAtLeast(0)); return false }
        val s = script(tab)
        val deadline = clock() + timeoutMs
        val mut = s.mutationCount()
        val was = url(tab) to tab.loading
        while (clock() < deadline) {
            delay(POLL_MS)
            if (tab.crashed || tab.dialogs.current != null || (url(tab) to tab.loading) != was || s.mutationCount() != mut) return true
        }
        return false
    }

    // ---------- Action ----------

    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        val t = resolve(tab, ref, snapshotId) ?: return STALE
        val p = when (val hit = reachable(tab, t)) {
            is Reach.Point -> hit
            is Reach.Blocked -> return hit.result
        }
        return verified(tab, t.relocatedTo) {
            click(tab, p)
            true
        }
    }

    override suspend fun tapXY(x: Int, y: Int): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        return verified(tab) {
            val clicked = cdp(tab, "click") {
                val k = cssScale(tab)
                mouseClick(CdpGeometry.toCss(x, k), CdpGeometry.toCss(y, k))
            }
            if (!clicked) input(tab).tap(x, y)
            true
        }
    }

    override suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        val t = resolve(tab, ref, snapshotId) ?: return STALE
        val p = when (val hit = reachable(tab, t)) {
            is Reach.Point -> hit
            is Reach.Blocked -> return hit.result
        }
        return verified(tab, t.relocatedTo) {
            if (!cdp(tab, "double click") { mouseDoubleClick(p.cssX.toDouble(), p.cssY.toDouble()) }) nativeDoubleTap(tab, p.x, p.y)
            true
        }
    }

    override suspend fun doubleTapXY(x: Int, y: Int): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        return verified(tab) {
            val clicked = cdp(tab, "double click") {
                val k = cssScale(tab)
                mouseDoubleClick(CdpGeometry.toCss(x, k), CdpGeometry.toCss(y, k))
            }
            if (!clicked) nativeDoubleTap(tab, x, y)
            true
        }
    }

    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        val t = resolve(tab, ref, snapshotId) ?: return STALE
        val p = when (val hit = reachable(tab, t)) {
            is Reach.Point -> hit
            is Reach.Blocked -> return hit.result
        }
        return verified(tab, t.relocatedTo) {
            input(tab).hold(p.x, p.y, holdMs)
            true
        }
    }

    override suspend fun longPressXY(x: Int, y: Int, holdMs: Long): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        return verified(tab) {
            input(tab).hold(x, y, holdMs)
            true
        }
    }

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        return verified(tab) {
            input(tab).swipe(x1, y1, x2, y2, durationMs)
            true
        }
    }

    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        val s = script(tab)
        val (w, h) = viewSize(tab)
        val target = if (ref != null && snapshotId != null) resolve(tab, ref, snapshotId) ?: return STALE else null
        val cx: Int
        val cy: Int
        val distance: Int
        if (target != null) {
            val c = if (target.devtools) target.point ?: return STALE
            else s.centerOf(target.ref, target.key)?.let { px(it.first, target.scale) to px(it.second, target.scale) } ?: return STALE
            cx = c.first
            cy = c.second
            val heightPx = (target.element.bounds[3] - target.element.bounds[1]) * (h - 1) / 999
            distance = min(heightPx * 6 / 10, h / 2).coerceAtLeast(MIN_SCROLL_PX)
        } else {
            cx = w / 2
            cy = h / 2
            distance = h * 4 / 10
        }
        val before = s.scrollState(target?.ref, target?.key ?: PageScript.DEFAULT_KEY)
        // Desktop version with labels displayed: use the mouse wheel to scroll one by one (desktop identity does not reveal touch); Otherwise, or if the scroll wheel cannot be sent, use native sliding
        val wheeled = wheelable(tab) && try {
            cdp(tab, "wheel") {
                val k = cssScale(tab)
                mouseWheel(CdpGeometry.toCss(cx, k), CdpGeometry.toCss(cy, k), (if (down) distance else -distance) / k)
            }
        } catch (e: InputUncertain) {
            // Rolling is not an irreversible action: do not redo it, compare before and after as usual
            true
        }
        if (!wheeled) {
            val (from, to) = if (down) cy + distance / 2 to cy - distance / 2 else cy - distance / 2 to cy + distance / 2
            input(tab).swipe(cx, from, cx, to, SCROLL_SWIPE_MS)
        }
        awaitQuiet(tab, SCROLL_QUIET_MS, SCROLL_CAP_MS)
        val after = s.scrollState(target?.ref, target?.key ?: PageScript.DEFAULT_KEY)
        return ActionResult.Ok(
            changed = before != after,
            relocated = target?.relocatedTo != null,
            relocatedTo = target?.relocatedTo,
        )
    }

    /**
     * When paused, gently scroll the entire page: when there is a page pop-up, input method is on, the input box holds focus, and when labels are not displayed, do not scroll.
     * On desktop, use the scroll wheel (the pointer doesn't move); otherwise, use a slow native slide; No mouse movement, no clicking.
     */
    override suspend fun idleScroll(fraction: Double): Boolean {
        // The page the user is looking at doesn't roll for them
        val tab = (ready() as? Ready.Tab)?.tab?.takeIf { !borrowed(it) } ?: return false
        val shown = withContext(Dispatchers.Main) {
            val v = tab.view
            // WindowInsets.Type is only available starting from Android 11; Earlier systems did not check the input method; all other conditions remained unchanged.
            val ime = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                v.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true
            v.isAttachedToWindow && v.isShown && v.windowVisibility == android.view.View.VISIBLE && !ime
        }
        if (!shown) return false
        if (script(tab).fieldValue(null) !is FieldValue.NotAField) return false
        val (w, h) = viewSize(tab)
        val distance = (h * kotlin.math.abs(fraction)).roundToInt()
        if (distance < 1) return false
        val down = fraction > 0
        val wheeled = wheelable(tab) && try {
            cdp(tab, "idle wheel") {
                val k = cssScale(tab)
                wheelInPlace(CdpGeometry.toCss(w / 2, k), CdpGeometry.toCss(h / 2, k), (if (down) distance else -distance) / k)
            }
        } catch (e: InputUncertain) {
            true
        }
        if (!wheeled) {
            val cy = h / 2
            val (from, to) = if (down) cy + distance / 2 to cy - distance / 2 else cy - distance / 2 to cy + distance / 2
            input(tab).swipe(w / 2, from, w / 2, to, IDLE_SWIPE_MS)
        }
        return true
    }

    override suspend fun back(): ActionResult = historyBack()

    override suspend fun historyBack(): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        if (!withContext(Dispatchers.Main) { tab.view.canGoBack() }) return ActionResult.Failed(NO_HISTORY)
        return verified(tab) {
            withContext(Dispatchers.Main) { tab.view.goBack() }
            true
        }
    }

    override suspend fun pressKey(keyCode: Int): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        if (keyCode !in ALLOWED_KEYS) return ActionResult.Failed(KEY_NOT_ALLOWED)
        return verified(tab) {
            val k = CdpKeys.forAndroid(keyCode)
            if (k == null || !cdp(tab, "key") { pressCombo(KeyCombo(emptyList(), k)) }) input(tab).key(keyCode)
            true
        }
    }

    // ---------- web_interact ----------

    override suspend fun hover(at: WebPoint): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        devtools(tab) ?: return ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
        val p = when (val c = cssPoint(tab, at)) { is Spot.Fail -> return c.result; is Spot.At -> c }
        return verified(tab, p.relocatedTo, DEVTOOLS_UNAVAILABLE) { cdp(tab, "hover") { mouseMove(p.x, p.y) } }
    }

    /** Analyze the endpoint first (it will roll it into the viewport), then analyze the start point, and finally measure the endpoint again; If both ends cannot be in the viewport at the same time (too far apart), truthfully report offscreen. */
    override suspend fun drag(from: WebPoint, to: WebPoint, steps: Int): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        devtools(tab) ?: return ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
        (cssPoint(tab, to) as? Spot.Fail)?.let { return it.result }
        val a = when (val c = cssPoint(tab, from)) { is Spot.Fail -> return c.result; is Spot.At -> c }
        val b = when (val c = cssPoint(tab, to)) { is Spot.Fail -> return c.result; is Spot.At -> c }
        var native = false
        val r = verified(tab, a.relocatedTo ?: b.relocatedTo, DEVTOOLS_UNAVAILABLE) {
            cdp(tab, "drag") { native = mouseDrag(a.x, a.y, b.x, b.y, steps) }
        }
        return if (native && r is ActionResult.Ok) r.copy(hint = listOfNotNull(r.hint, "Dropped with the page's own drag and drop.").joinToString(" ")) else r
    }

    override suspend fun selectOption(ref: String, snapshotId: String, option: String): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        devtools(tab) ?: return ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
        val p = when (val c = cssPoint(tab, WebPoint.Ref(ref, snapshotId))) { is Spot.Fail -> return c.result; is Spot.At -> c }
        var outcome: SelectOutcome? = null
        val r = verified(tab, p.relocatedTo, DEVTOOLS_UNAVAILABLE) {
            cdp(tab, "select") { outcome = selectOptionAt(p.x, p.y, option) }
        }
        return when (val o = outcome) {
            null -> r
            is SelectOutcome.Selected -> if (r !is ActionResult.Ok) r else r.copy(
                changed = r.changed == true || o.changed,
                verification = Verification.MATCH,
                hint = listOfNotNull(
                    r.hint,
                    "Selected ${JsonPrimitive(o.text)} (option text comes from the page)." + if (o.changed) "" else " It was already selected.",
                    "The arrow keys did not change it, so it was set by script; check that the page reacted.".takeIf { o.byScript },
                ).joinToString(" "),
            )
            SelectOutcome.NotASelect -> ActionResult.Failed(NOT_A_SELECT)
            SelectOutcome.Disabled -> ActionResult.Failed(SELECT_DISABLED)
            is SelectOutcome.OptionDisabled -> ActionResult.Failed(OPTION_DISABLED, hint = JsonPrimitive(o.text).toString())
            is SelectOutcome.NotApplied -> ActionResult.Failed(SELECT_NOT_APPLIED)
            is SelectOutcome.NoSuchOption -> ActionResult.Failed(
                NO_SUCH_OPTION,
                hint = "Options: " + o.available.take(MAX_LISTED_OPTIONS).joinToString(", ") { JsonPrimitive(it).toString() } +
                    if (o.available.size > MAX_LISTED_OPTIONS) " and ${o.available.size - MAX_LISTED_OPTIONS} more." else ".",
            )
        }
    }

    /** Key combination: When DevTools is present, use its keyboard (modifier keys are pressed and lifted); otherwise, native keys have modifier status. */
    override suspend fun answerDialog(accept: Boolean, text: String?): ActionResult {
        val tab = currentTab()?.takeIf { !it.crashed } ?: return ActionResult.Failed(if (crashedTab() != null) TAB_CRASHED else NO_TAB)
        if (pool?.isLocked(tab.id) == true) return ActionResult.Failed(HANDED_OVER)
        val before = url(tab)
        val answered = when (val a = tab.dialogs.answer(accept, text)) {
            DialogAnswer.NoDialog -> return ActionResult.Failed(NO_DIALOG)
            is DialogAnswer.Answered -> a
        }
        val settled = settle(tab)
        val after = url(tab)
        val hint = listOfNotNull(
            "Answered the page's ${answered.dialog.kind} dialog (${if (accept) "accept" else "dismiss"}).",
            "The text was not used: only an accepted prompt dialog takes text.".takeIf { answered.textIgnored },
        ).joinToString(" ")
        return ActionResult.Ok(
            changed = true,
            appSwitched = after?.let(WebUrlPolicy::host)?.takeIf { it != before?.let(WebUrlPolicy::host) },
            hint = hint, settled = settled,
        )
    }

    override suspend fun pressCombo(combo: KeyCombo): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        return verified(tab) {
            if (!cdp(tab, "key") { pressCombo(combo) }) input(tab).key(combo.key.androidKeyCode, combo.androidMeta)
            true
        }
    }

    override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult =
        try { typeInto(ref, snapshotId, text) } catch (e: InputUncertain) { UNCERTAIN }

    override suspend fun clearText(ref: String?, snapshotId: String?): ActionResult =
        try { clearField(ref, snapshotId) } catch (e: InputUncertain) { UNCERTAIN }

    override suspend fun openApp(packageName: String, cold: Boolean): ActionResult =
        throw UnsupportedOperationException("the web surface cannot open apps")

    override suspend fun listApps(): List<Pair<String, String>> = throw UnsupportedOperationException("the web surface has no apps")

    // ---------- Web-exclusive ----------

    override suspend fun readPage(maxChars: Int, offset: Int, scrollLazy: Boolean): PageText {
        crashedTab()?.takeIf { currentTab() == null }?.let { throw WebTabCrashed(it) }
        val tab = currentTab() ?: return PageText("", "", "", emptyList(), emptyList(), false, null)
        if (tab.crashed) throw WebTabCrashed(tab.id)
        if (pool?.isLocked(tab.id) == true) throw WebTabHandedOver(tab.id)
        dialogGuard(tab)
        val raw = script(tab).readPage(maxChars, offset, scroll = scrollLazy)
        if (tab.crashed) throw WebTabCrashed(tab.id)
        val o = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        fun str(k: String) = (o?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        fun pairs(k: String, a: String) = (o?.get(k) as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val first = (m[a] as? JsonPrimitive)?.content.orEmpty()
            val url = (m["url"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            first to url
        }
        return PageText(
            url = str("url").ifEmpty { url(tab).orEmpty() },
            title = str("title"),
            text = str("text"),
            links = pairs("links", "text"),
            images = pairs("images", "alt"),
            truncated = (o?.get("truncated") as? JsonPrimitive)?.booleanOrNull == true,
            nextOffset = (o?.get("nextOffset") as? JsonPrimitive)?.intOrNull,
        )
    }

    /** web_read_page: The current tag is read with [digestTab]; When the URL is given, it reads in the temporary backend tab without changing the current tag. */
    override suspend fun read(req: PageRead): PageText {
        if (req.url != null) return readInBackground(req, req.url!!)
        crashedTab()?.takeIf { currentTab() == null }?.let { throw WebTabCrashed(it) }
        val tab = currentTab() ?: return PageText("", "", "", emptyList(), emptyList(), false, null)
        if (tab.crashed) throw WebTabCrashed(tab.id)
        if (pool?.isLocked(tab.id) == true) throw WebTabHandedOver(tab.id)
        dialogGuard(tab)
        return digestTab(tab, req)
    }

    /** Read script: run read-only in the read world of the current tag's real page (see [ReadScriptRunner]); One is reserved for each label, and state is reserved across calls. No DevTools session time devtools_unavailable. */
    override suspend fun evaluate(script: String, timeoutMs: Long, args: JsonObject?): EvalJs {
        crashedTab()?.takeIf { currentTab() == null }?.let { throw WebTabCrashed(it) }
        val tab = currentTab() ?: return EvalJs.Failed(NO_TAB, "No web page is open.")
        if (tab.crashed) throw WebTabCrashed(tab.id)
        if (pool?.isLocked(tab.id) == true) throw WebTabHandedOver(tab.id)
        dialogGuard(tab)
        val session = devtools(tab)
            ?: return EvalJs.Failed(DEVTOOLS_UNAVAILABLE, "This page has no DevTools connection, so read scripts cannot run here. Use web_read_page or web_observe instead.")
        val runner = readers[tab]?.takeIf { it.session === session } ?: ReadScriptRunner(session).also { readers[tab] = it }
        return try {
            runner.run(script, args, timeoutMs)
        } catch (e: CdpConnectionClosedException) {
            if (tab.crashed) throw WebTabCrashed(tab.id)
            EvalJs.Failed(DEVTOOLS_UNAVAILABLE, "The page's DevTools connection was lost.")
        }
    }

    /** web_script: Run in the isolated world of the current tag's real page; The action returns to the ULTRON-PRO action path via [bridge]. No DevTools session time devtools_unavailable. */
    override suspend fun runScript(code: String, timeoutMs: Long, bridge: ScriptBridge): ScriptRun {
        crashedTab()?.takeIf { currentTab() == null }?.let { throw WebTabCrashed(it) }
        val tab = currentTab() ?: return ScriptRun.Failed(NO_TAB, "No web page is open.")
        if (tab.crashed) throw WebTabCrashed(tab.id)
        if (pool?.isLocked(tab.id) == true) throw WebTabHandedOver(tab.id)
        dialogGuard(tab)
        val session = tab.devtools.session(tab)
            ?: return ScriptRun.Failed(DEVTOOLS_UNAVAILABLE, "This page has no DevTools connection, so page scripts cannot run here.")
        return try {
            // Check again before each ultronpro action: the page might have been handed over to the user or crashed while the script was running
            PageScriptRunner(session, preflight = {
                when {
                    tab.crashed -> ScriptRun.Failed("tab_crashed", "The page's tab crashed.")
                    pool?.isLocked(tab.id) == true -> ScriptRun.Failed("handed_over", "The user took over this page, so the script stopped.")
                    currentTab() !== tab -> ScriptRun.Failed("tab_changed", "The current tab changed, so the script stopped.")
                    else -> null
                }
            }).run(code, timeoutMs, bridge)
        } catch (e: CdpConnectionClosedException) {
            if (tab.crashed) throw WebTabCrashed(tab.id)
            ScriptRun.Failed(DEVTOOLS_UNAVAILABLE, "The page's DevTools connection was lost.")
        }
    }

    /**
     * Open URL: If there are no tags or you want a new tag, open one in the pool; otherwise, use the current tag. Wait until the main document loads (up to 20 seconds) before the page quiets
     * (Script redirects follow), returning the actual address, title, HTTP status of the main document (if available), and the blocked app link.
     */
    override suspend fun navigate(url: String, newTab: Boolean): NavResult {
        val pool = pool ?: throw UnsupportedOperationException(NO_POOL)
        val task = taskId!!
        var opened = false
        // The user is working on the current page without opening another URL on it
        pool.current(task)?.takeIf { !newTab && !borrowed(it) && pool.isLocked(it.id) }?.let { throw WebTabHandedOver(it.id) }
        // The current page pop-up says: reply first, don't open other URLs on the paused page
        pool.current(task)?.takeIf { !newTab && !it.crashed && !borrowed(it) }?.let(::dialogGuard)
        // If the user doesn't replace the page (borrowed), create a new tab for another URL
        val tab = withContext(Dispatchers.Main) {
            pool.current(task)?.takeIf { !newTab && !it.crashed && !borrowed(it) } ?: pool.open(task, null).also { opened = true }
        }
        val net = network(tab)
        val downloadsBefore = files?.downloads?.count() ?: 0
        tab.load(url, NAVIGATE_TIMEOUT_MS)
        if (tab.crashed) throw WebTabCrashed(tab.id)
        // Plaintext HTTP rejected: Try switching to https again. The app's network security configuration allows plaintext, which is just a fallback (if device policies or WebView still refuse)
        var upgraded: String? = null
        if (tab.mainFrameError?.contains(CLEARTEXT) == true && url.startsWith("http://", ignoreCase = true)) {
            upgraded = url
            tab.load("https://" + url.substring("http://".length), NAVIGATE_TIMEOUT_MS)
            if (tab.crashed) throw WebTabCrashed(tab.id)
        }
        // What you open is actually a file: to download, you need to ask the page for your name before registering, and wait until it registers before counting
        files?.downloads?.awaitNamed(DOWNLOAD_NAMING_CAP_MS)
        val download = files?.downloads?.since(downloadsBefore)?.lastOrNull()
        val error = tab.mainFrameError.takeIf { download == null && !tab.loadBecameDownload }
        // A pop-up message appears while loading: Loading waiting has stopped, page is frozen, no longer waiting or reading
        val dialog = tab.dialogs.current
        val settled = if (tab.lastLoadFinished && error == null && dialog == null) settle(tab, net) else null
        if (tab.crashed) throw WebTabCrashed(tab.id)
        val status = tab.httpErrorStatus ?: if (error == null && download == null && dialog == null) script(tab).navStatus() else null
        return NavResult(
            tab = TabInfo(tab.id, url(tab).orEmpty(), title(tab), current = true),
            loaded = tab.lastLoadFinished && error == null && download == null && dialog == null,
            httpStatus = status,
            newTab = opened,
            externalLink = tab.lastExternalLink,
            settled = settled,
            netError = error,
            upgradedFrom = upgraded,
            download = download,
            dialog = dialog,
        )
    }

    /**
     * This tab hasn't been connected to DevTools (pop-up window, memory reclaimed and reloaded, borrowed or taken from browser pages): connect first, wait for the page to quiet, then read and operate again.
     * If the page has already been loaded via a fallback before connecting, the first connection will reload to switch to the desktop version (or the selected language); If one does not wait for it to be completed first,
     * The numbers read and clicks sent fall on the page that is reloading (clicks missed). Cannot connect (this phone does not have DevTools) and immediately returns.
     */
    internal suspend fun attachFirst(tab: WebTab) {
        if (tab.devtools.targetId(tab) != null) return
        if (tab.devtools.awaitSession(tab) != null && !tab.crashed && !tab.destroyed) settle(tab)
    }

    /** The tag of this task at this moment; The web port for non-tasks (without tag pool) is null. */
    internal suspend fun tabsNow(): List<TabInfo>? {
        val p = pool ?: return null
        val t = taskId ?: return null
        return withContext(Dispatchers.Main) { p.list(t) }
    }

    override suspend fun tabs(): List<TabInfo> {
        val pool = pool ?: throw UnsupportedOperationException(NO_POOL)
        return withContext(Dispatchers.Main) { pool.list(taskId!!) }
    }

    /** Only the tag of the task can be cut; Other tasks that do not exist are null. */
    override suspend fun switchTab(tabId: String): TabInfo? {
        val pool = pool ?: throw UnsupportedOperationException(NO_POOL)
        // Current page in user hands: Do not switch (switching will remove it from the takeover interface)
        pool.current(taskId!!)?.takeIf { pool.isLocked(it.id) }?.let { throw WebTabHandedOver(it.id) }
        val tab = withContext(Dispatchers.Main) { pool.switchTo(taskId!!, tabId) } ?: return null
        attachFirst(tab)
        return withContext(Dispatchers.Main) { pool.list(taskId!!).firstOrNull { it.tabId == tabId } }
    }

    /** Only the tags of this task can be closed. */
    override suspend fun closeTab(tabId: String): Boolean {
        val pool = pool ?: throw UnsupportedOperationException(NO_POOL)
        return withContext(Dispatchers.Main) {
            pool.close(taskId!!, tabId)
        }
    }

    /**
     * Record the current page after completing the task (just note it, don't move anything at this moment); Undo when [keep] is false. The borrowed (user's) page is never assigned to the task level,
     * and there is no need to keep him. Just remember one page: then replace any other tags with them.
     */
    override suspend fun keepOpen(keep: Boolean, reason: String): KeepOpenResult? {
        val now = keptNow ?: throw UnsupportedOperationException("no page keeper")
        val pool = pool ?: throw UnsupportedOperationException(NO_POOL)
        if (!keep) {
            val had = keepMark
            keepMark = null
            return KeepOpenResult(false, had?.tabId, null, null, null, KEEP_OPEN_HOURS)
        }
        val tab = currentTab() ?: return crashedTab()?.let { throw WebTabCrashed(it) }
        if (tab.crashed) throw WebTabCrashed(tab.id)
        if (pool.isExternal(tab.id)) throw WebTabIsUsers(tab.id)
        val (u, title) = withContext(Dispatchers.Main) { tab.view.url to tab.view.title }
        keepMark = KeepMark(tab.id, reason)
        Log.i(TAG, "tab ${tab.id} marked to keep running after the task")
        return KeepOpenResult(true, tab.id, u, title?.takeIf { it.isNotBlank() }, u?.let(WebUrlPolicy::host), KEEP_OPEN_HOURS, replaces = now()?.host)
    }

    override suspend fun siteMode(): String? =
        currentTab()?.takeIf { !it.crashed }?.let { if (it.devtools.isMobile(it)) "mobile" else "desktop" }

    /** Note which version the current site is using, reopen the current page with the new version, and wait for it to quiet. */
    override suspend fun setSiteMode(mobile: Boolean): SiteModeResult? {
        val tab = currentTab() ?: return crashedTab()?.let { throw WebTabCrashed(it) }
        if (tab.crashed) throw WebTabCrashed(tab.id)
        if (pool?.isLocked(tab.id) == true) throw WebTabHandedOver(tab.id)
        val u = url(tab)?.takeIf { it.startsWith("http") } ?: return null
        val site = WebUrlPolicy.host(u) ?: return null
        tab.devtools.setSiteMode(site, mobile)
        tab.load(u, NAVIGATE_TIMEOUT_MS)
        if (tab.crashed) throw WebTabCrashed(tab.id)
        if (tab.lastLoadFinished) awaitQuiet(tab, QUIET_MS, CAP_MS)
        return SiteModeResult(site, tab.devtools.isMobile(tab), tab.lastLoadFinished)
    }

    // ---------- Network logging and waiting ----------

    override suspend fun captures(urlContains: String?, method: String?, sinceLastAction: Boolean): List<CapturedResponse> {
        val tab = netTab() ?: return emptyList()
        val n = NetworkTracker.of(tab, clock) ?: throw DevtoolsUnavailable()
        return n.list(urlContains, method, sinceLastAction)
    }

    override suspend fun capture(id: String): CapturedResponse? {
        val tab = netTab() ?: return null
        val n = NetworkTracker.of(tab, clock) ?: throw DevtoolsUnavailable()
        return n.get(id)
    }

    /** Text conditions read the entire page of the main text (no scrolling, no page movement); Network idle requires DevTools. */
    override suspend fun waitFor(kind: WaitKind, value: String?, timeoutMs: Long): WaitOutcome {
        val start = clock()
        val tab = netTab() ?: return WaitOutcome(kind == WaitKind.TEXT_ABSENT, 0, null)
        if (kind == WaitKind.NETWORK_IDLE) {
            val n = NetworkTracker.of(tab, clock) ?: throw DevtoolsUnavailable()
            val met = n.awaitIdle(timeoutMs - (clock() - start))
            return WaitOutcome(met, clock() - start, url(tab))
        }
        val deadline = start + timeoutMs
        while (true) {
            if (tab.crashed) throw WebTabCrashed(tab.id)
            val met = when (kind) {
                WaitKind.URL_CONTAINS -> url(tab).orEmpty().contains(value.orEmpty(), ignoreCase = true)
                else -> {
                    dialogGuard(tab)
                    script(tab).containsText(value.orEmpty()) == (kind == WaitKind.TEXT_PRESENT)
                }
            }
            if (met || clock() >= deadline) return WaitOutcome(met, clock() - start, url(tab))
            delay(WAIT_POLL_MS)
        }
    }

    /** Have the page script of [tab] read out a blob: URL (for download). */
    internal suspend fun readBlob(tab: WebTab, url: String, maxBytes: Long): PageScript.Blob = script(tab).readBlob(url, maxBytes)

    /** The download name given by the page on the link to [[url]]; None or null if the page is unreadable. */
    internal suspend fun downloadName(tab: WebTab, url: String): String? = script(tab).downloadName(url)

    /** Download of this task (sandbox path, size, type, status); Reports are unavailable when there is no workspace. */
    override suspend fun downloads(): List<DownloadInfo> =
        files?.downloads?.list() ?: throw UnsupportedOperationException(DOWNLOADS_UNAVAILABLE)

    /**
     * Upload: First, register the workspace file as "Pending," then click the file control in person; Submit these files when the page pops up the checkbox.
     * The path is not in the workspace, does not exist (tool layer checked, checked again before submitting here), reported as path_outside_workspace / file_not_found respectively.
     * I clicked but no selection box popped up: Honestly, the pending documents are void.
     */
    override suspend fun upload(ref: String, snapshotId: String, paths: List<String>): ActionResult {
        val tab = when (val r = ready()) { is Ready.Fail -> return r.result; is Ready.Tab -> r.tab }
        val f = files ?: return ActionResult.Failed(UPLOAD_UNAVAILABLE)
        val t = resolve(tab, ref, snapshotId) ?: return STALE
        val prepared = when (val u = withContext(Dispatchers.IO) { f.prepareUpload(paths) }) {
            is WebFiles.Upload.Refused -> return ActionResult.Failed(u.error)
            is WebFiles.Upload.Ok -> u
        }
        // The copy handed to the page is from the transit area: if the checkbox is removed, it is left for a while (only read when the page is submitted); if not, it is deleted immediately
        var handed = false
        try {
            val p = when (val hit = reachable(tab, t)) {
                is Reach.Point -> hit
                is Reach.Blocked -> return hit.result
            }
            withContext(Dispatchers.Main) { tab.pendingUpload = prepared.uris }
            val r = verified(tab, t.relocatedTo) {
                click(tab, p)
                true
            }
            handed = withContext(Dispatchers.Main) { (tab.pendingUpload == null).also { tab.pendingUpload = null } }
            return uploadResult(r, handed, prepared)
        } finally {
            f.release(prepared.staged, consumed = handed)
        }
    }

    /** [x], [[y] are view pixels (for native touch), [cssX], [cssY] are CSS pixels for the page viewport (for DevTools). */
    internal sealed interface Reach {
        class Point(val x: Int, val y: Int, val cssX: Int, val cssY: Int) : Reach
        class Blocked(val result: ActionResult) : Reach
    }

    internal sealed interface Focus {
        /** [target] is null means no numbering is assigned, using the current focus. */
        class Ok(val target: Target?) : Focus {
            val relocatedTo: String? get() = target?.relocatedTo
        }
        class Fail(val result: ActionResult) : Focus
    }

    /**
     * Waiting after the action. Page quiet as usual, etc. (upper limit [CAP_MS]); When DevTools is present, the request sent for this action is still pending and only needs to be delayed.
     * The total can be up to [SETTLE_CAP_MS] (see [SettlePolicy]), and returns whether the network has gone quiet; Returns null when DevTools is not available.
     */
    internal suspend fun settle(tab: WebTab, net: NetworkTracker? = null): Boolean? {
        val n = net ?: NetworkTracker.of(tab, clock)
        if (n == null) {
            awaitQuiet(tab, QUIET_MS, CAP_MS)
            return null
        }
        return SettlePolicy.settle(clock, { cap -> awaitQuiet(tab, QUIET_MS, cap) }, n::actionBusy, CAP_MS, SETTLE_CAP_MS, POLL_MS)
    }

    /** Failed after sending a DevTools input event: the page may have received it, and this action cannot be done again with native input. */
    internal class InputUncertain : Exception()

    /**
     * How many view pixels each CSS pixel occupies: according to the viewport width provided by the browser (on desktop, this is the simulated width, not the view width).
     * Do not read innerWidth in the page script: The page can override it and direct clicks elsewhere.
     */
    internal suspend fun InputTrack.cssScale(tab: WebTab): Double = CdpGeometry.scale(viewSize(tab).first, viewportCssWidth())

    internal sealed interface Spot {
        class At(val x: Double, val y: Double, val relocatedTo: String?) : Spot
        class Fail(val result: ActionResult) : Spot
    }

    internal suspend fun url(tab: WebTab): String? = withContext(Dispatchers.Main) { tab.view.url }
    internal suspend fun title(tab: WebTab): String = withContext(Dispatchers.Main) { tab.view.title.orEmpty() }
    @Synchronized
    internal fun nextId() = ++counter

    internal companion object {
        const val TAG = "UltronProWebScreen"
        /** The maximum number of DevTools input calls per time; Do not drag actions when the background page freezes. */
        const val INPUT_TIMEOUT_MS = 3_000L
        const val MAX_LISTED_OPTIONS = 30
        val SELECT_ALL = CdpKeys.parseCombo("Control+A")!!
        val BACKSPACE = CdpKeys.parseCombo("Backspace")!!
        const val NOT_A_SELECT = "not_a_select"
        const val SELECT_DISABLED = "select_disabled"
        const val OPTION_DISABLED = "option_disabled"
        const val NO_SUCH_OPTION = "no_such_option"
        const val SELECT_NOT_APPLIED = "select_not_applied"
        val UNCERTAIN = ActionResult.Failed("input_uncertain")
        const val KEEP_SNAPSHOTS = 4
        const val QUIET_MS = 500L
        const val CAP_MS = 3_000L
        /** When DevTools is present, the total limit for 'network idle + page quiet' after action. */
        const val SETTLE_CAP_MS = 5_000L
        const val WAIT_POLL_MS = 250L
        /** Stabilize the main text before reading: take samples every [CONTENT_POLL_MS], and if it remains unchanged for this many consecutive times, it is considered stable; Not a single word is missing, but it takes even longer. */
        const val CONTENT_POLL_MS = 250L
        const val CONTENT_STABLE_POLLS = 2
        const val CONTENT_EMPTY_POLLS = 6
        const val CONTENT_CAP_MS = 4_000L
        const val CONTENT_AFTER_SCROLL_CAP_MS = 2_500L
        /** Up to a few page-reading backend tabs can be open simultaneously across the entire process; Many people queued. */
        const val BACKGROUND_READS = 3
        val backgroundReads = Semaphore(BACKGROUND_READS)
        const val BACKGROUND_CRASHED = "the page crashed while loading"
        const val BACKGROUND_DOWNLOAD = "the address is a file download, not a page"
        const val BACKGROUND_DIALOG = "the page opened a JavaScript dialog while loading"
        /** Asking for a download name on the page is a single round trip with a script, usually taking tens of milliseconds; Do not drag the action result when the page is stuck. */
        const val DOWNLOAD_NAMING_CAP_MS = 1_500L
        const val POLL_MS = 100L
        const val FOCUS_QUIET_MS = 150L
        const val FOCUS_CAP_MS = 800L
        const val READBACK_QUIET_MS = 200L
        const val READBACK_CAP_MS = 1_500L
        const val SCROLL_SWIPE_MS = 300L
        /** When pausing, swipe down casually to avoid inertia. */
        const val IDLE_SWIPE_MS = 450L
        const val SCROLL_QUIET_MS = 300L
        const val SCROLL_CAP_MS = 2_000L
        const val MIN_SCROLL_PX = 40
        const val TYPE_ATTEMPTS = 2
        const val FOCUS_TAPS = 2

        const val NO_TAB = "no_tab_open"
        const val TAB_CRASHED = "tab_crashed"
        const val NO_HISTORY = "no_history"
        const val KEY_NOT_ALLOWED = "key_not_allowed"
        const val NO_FOCUS = "no_focus"
        const val NOT_EDITABLE = "not_editable"
        const val FOCUS_MOVED = "focus_moved"
        const val HANDED_OVER = "handed_over"
        const val UPLOAD_UNAVAILABLE = "upload_unavailable"
        const val UPLOAD_NOT_OPENED = "upload_not_opened"
        const val DOWNLOADS_UNAVAILABLE = "downloads are not available yet"
        const val OBSCURED = "obscured"
        const val OFFSCREEN = "offscreen"
        const val NO_POOL = "this web port has no tab pool"
        /** Retract with two fingers to zoom in: zoom out a few times at most, and after each click, wait until the page is updated. */
        const val UNZOOM_STEPS = 12
        const val UNZOOM_SETTLE_MS = 120L
        /** The visual viewport is "1" when narrower or shifted (after user zooming) than the layout viewport. */
        const val PINCH_PROBE = "(function(){var v=window.visualViewport;if(!v)return '0';" +
            "return (v.width<window.innerWidth*0.98||v.offsetLeft>1||v.offsetTop>1)?'1':'0';})()"
        const val NAVIGATE_TIMEOUT_MS = 20_000L
        /** Error code given by the browser when the system rejects plaintext HTTP. */
        internal const val CLEARTEXT = "ERR_CLEARTEXT_NOT_PERMITTED"
        /** Prefixes in [Target.ref] for elements known only to accessibility trees; The page script does not recognize it; searching by number treats the element as missing. */
        const val DEVTOOLS_REF = "devtools:"
        val STALE = ActionResult.Failed("ref_expired")

        /** Only press Enter, Backspace, Delete, Tab, arrow keys, and page-turn keys are accepted on the webpage. */
        val ALLOWED_KEYS = setOf(
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL,
            KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
        )

        internal val BLANK = Regex("[\\s\\u200B\\u200C\\u200D\\uFEFF]+")
        fun collapse(s: String) = s.replace(BLANK, " ").trim()
    }
}
