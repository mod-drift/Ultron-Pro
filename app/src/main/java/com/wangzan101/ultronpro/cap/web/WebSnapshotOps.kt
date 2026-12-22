package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.diag.UltronProLog
import android.util.Log
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpSession
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ElementLocator
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.cap.web.ElementProbe
import com.wangzan101.ultronpro.core.cap.web.PageTree
import com.wangzan101.ultronpro.core.screen.uistate.WebInfo
import com.wangzan101.ultronpro.core.screen.uistate.PageDialog
import com.wangzan101.ultronpro.core.cap.web.DIALOG_OPEN
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import com.wangzan101.ultronpro.cap.web.WebScreen.Ready
import com.wangzan101.ultronpro.cap.web.WebScreen.Snap
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.TAG
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.NO_TAB
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.TAB_CRASHED
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.HANDED_OVER
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.UNZOOM_STEPS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.UNZOOM_SETTLE_MS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.PINCH_PROBE

// Web screen: page snapshots, dialogue box snapshots, element positioning and visual scaling
internal fun WebScreen.ready(): Ready {
    val tab = currentTab() ?: return Ready.Fail(ActionResult.Failed(if (crashedTab() != null) TAB_CRASHED else NO_TAB))
    if (tab.crashed) return Ready.Fail(ActionResult.Failed(TAB_CRASHED))
    // Users are running this page in the takeover interface: Agent cannot move it simultaneously
    if (pool?.isLocked(tab.id) == true) return Ready.Fail(ActionResult.Failed(HANDED_OVER))
    // Page stopped when the frame was hanging, and no point was left or typed: respond first
    if (tab.dialogs.current != null) return Ready.Fail(ActionResult.Failed(DIALOG_OPEN))
    return Ready.Tab(tab)
}

/** When [fuse] is true and the tag has a DevTools session, element fusion is performed; screen reading for verification and obstacle determination is not performed to keep it fast. */
internal suspend fun WebScreen.read(tab: WebTab, key: String?, id: String, fuse: Boolean = false): Snap {
    // Page scripts stop while the frame is hanging, reading pages only wait until time is out: only the frame
    tab.dialogs.current?.let { d -> return dialogSnap(tab, id, d) }
    val s = script(tab)
    val urlBefore = url(tab)
    val mutBefore = s.mutationCount()
    val json = s.tree(key)
    val (w, h) = viewSize(tab)
    val urlAfter = url(tab)
    val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull()
    val mut = (root?.get("mut") as? JsonPrimitive)?.longOrNull ?: mutBefore
    val vw = (root?.get("vw") as? JsonPrimitive)?.doubleOrNull?.takeIf { it > 0 }
    val info = WebInfo(urlAfter.orEmpty(), title(tab), tab.id, tab.httpErrorStatus)
    val parsed = PageTree.parse(json, w, h, id, info)
    val snapshot = parsed.copy(
        packageName = urlAfter?.let(WebUrlPolicy::host),
        changedDuringRead = urlBefore != urlAfter || mut != mutBefore,
    )
    val scale = vw?.let { w / it } ?: 1.0
    val session = if (fuse && snapshot.elements.isNotEmpty()) tab.devtools.session(tab) else null
    if (session != null) fused(tab, s, session, key, id, snapshot, scale, mut)?.let { return it }
    return Snap(id, tab, key, snapshot, locators(snapshot.elements), scale, mut)
}

/** Element fusion; when DevTools times out or an error occurs, it is null (note the reason), and the result of the page script is used to read the screen. */
internal suspend fun WebScreen.fused(tab: WebTab, s: PageScript, session: CdpSession, key: String?, id: String, snapshot: ScreenSnapshot, scale: Double, mut: Long): Snap? {
    val outcome = try {
        ElementProbe(session).enrich(snapshot, s.refNodesExpression(key), scale)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ElementProbe.Outcome.Skipped(e.message ?: e.javaClass.simpleName)
    }
    if (outcome !is ElementProbe.Outcome.Fused) {
        Log.i(TAG, "element fusion skipped on tab ${tab.id}: ${(outcome as ElementProbe.Outcome.Skipped).reason}")
        return null
    }
    if (BuildConfig.DEBUG) Log.d(TAG, "element fusion $id: ${outcome.stats}")
    val r = outcome.result
    // Page moved during the supplement: as it is marked
    val moved = s.mutationCount() != mut
    val out = snapshot.copy(
        elements = r.elements,
        changedDuringRead = snapshot.changedDuringRead || moved,
        web = snapshot.web?.let { it.copy(truncated = it.truncated || r.omitted > 0, omitted = r.omitted) },
    )
    return Snap(id, tab, key, out, locators(out.elements), scale, mut, r.pageRefs, r.backendIds, outcome.anchors)
}

internal suspend fun WebScreen.dialogSnap(tab: WebTab, id: String, d: PageDialog): Snap {
    val u = url(tab).orEmpty()
    val (w, h) = viewSize(tab)
    val snapshot = ScreenSnapshot(id, WebUrlPolicy.host(u), emptyList(), w, h,
        web = WebInfo(u, title(tab), tab.id, tab.httpErrorStatus, dialog = d))
    return Snap(id, tab, null, snapshot, emptyList(), 1.0, 0L)
}

internal fun WebScreen.emptySnapshot(tab: WebTab?) = ScreenSnapshot(
    snapshotId = "w${tab?.id ?: "none"}-empty", packageName = null, elements = emptyList(),
    width = host.width, height = host.height, hasWindow = false,
)

// The context is the most recent named element in the traversal sequence to prevent elements with the same name elsewhere from being misidentified.
internal fun WebScreen.locators(elements: List<UiElement>): List<ElementLocator> {
    var last: String? = null
    return elements.map { e ->
        ElementLocator(e.role, e.name, e.resourceId, e.centerX, e.centerY, last, hint = e.hint).also {
            if (e.name.isNotBlank()) last = e.name
        }
    }
}

/** The current label is borrowed (in the user interface, not on the web page display). */
internal fun WebScreen.borrowed(tab: WebTab): Boolean = pool?.isExternal(tab.id) == true

/**
 * What the borrowed label looks like now: draw the view itself into a picture (one-to-one correspondence with the view pixels, click on the coordinates to apply), without the interface (dialog panel) covering it.
 * It is null when the view has not been typeset.
 */
internal suspend fun WebScreen.viewFrame(tab: WebTab): android.graphics.Bitmap? = withContext(Dispatchers.Main) {
    val v = tab.view
    if (tab.destroyed || v.width <= 0 || v.height <= 0) return@withContext null
    runCatching {
        android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
    }.onFailure { UltronProLog.w(TAG, "could not draw borrowed tab ${tab.id}", it) }.getOrNull()
}

/**
 * The user has zoomed in on the borrowed label with two fingers: retract the entire page and read the screen again. The page script reports the coordinates according to the layout viewport. After zooming in, only one part is visible.
 * If the coordinates of the numbers are not retracted, they will not fit on the screen. If it is not zoomed in, do nothing; if it cannot be zoomed in (the page is not zoomed in, etc.), it will be read as usual.
 */
internal suspend fun WebScreen.unzoom(tab: WebTab) {
    if (!pinched(tab)) return
    repeat(UNZOOM_STEPS) {
        val more = withContext(Dispatchers.Main) { !tab.destroyed && tab.view.zoomOut() }
        delay(UNZOOM_SETTLE_MS)
        if (!more || !pinched(tab)) return
    }
}

// The visible piece is narrower than the layout or is moved: users zoom in
internal suspend fun WebScreen.pinched(tab: WebTab): Boolean {
    val raw = kotlinx.coroutines.withTimeoutOrNull(UNZOOM_SETTLE_MS * 4) {
        kotlinx.coroutines.suspendCancellableCoroutine<String?> { c ->
            tab.view.post {
                if (tab.destroyed) c.resumeWith(Result.success(null))
                else tab.view.evaluateJavascript(PINCH_PROBE) { c.resumeWith(Result.success(it)) }
            }
        }
    }
    return raw?.trim('"') == "1"
}
