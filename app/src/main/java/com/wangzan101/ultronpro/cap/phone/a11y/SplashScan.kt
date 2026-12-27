package com.wangzan101.ultronpro.cap.phone.a11y

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.ultronpro.core.screen.uistate.SkipNode
import com.wangzan101.ultronpro.core.screen.uistate.SkipScan
import com.wangzan101.ultronpro.core.screen.uistate.normalize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Targeted search for splash screen ads (see [com.wangzan101.ultronpro.core.screen.uistate.ScreenPort.skipScan]).
 * Use findAccessibilityNodeInfosByText / ByViewId to have the system search within the App process, only returning the controlled hit without pulling the entire tree over;
 * The splash screen page lasts a few milliseconds each time, while the large page only takes one or two hundred milliseconds. The approach references GKD's fastQuery and Android-Touch-Helper, and I wrote the code myself.
 */
internal class SplashScan(
    /** The window on this screen; The screen is null when not yet available. */
    private val windows: () -> List<AccessibilityWindowInfo>?,
    /** Screen width and height (pixels). */
    private val size: () -> Pair<Int, Int>,
    /** Tap this control (or its tapped ancestor); if not, tap its center with a gesture. */
    private val clickNode: suspend (AccessibilityNodeInfo) -> Boolean,
) {
    /** ULTRON-PRO's own screen (the part where you open apps in tasks). */
    constructor(screen: AndroidScreen) : this(
        { if (screen.hasDisplay) screen.windows() else null },
        { screen.screenWidth to screen.screenHeight },
        { screen.click(it) },
    )

    private val found = ConcurrentHashMap<Int, AccessibilityNodeInfo>()

    /** The root nodes and package names of the top app windows; Package name is null when unreadable. */
    private fun roots(all: List<AccessibilityWindowInfo>): Pair<String?, List<AccessibilityNodeInfo>> {
        val roots = ScreenReader.contentWindows(all).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root }
        val pkg = roots.firstOrNull()?.packageName?.toString() ?: return null to emptyList()
        return pkg to roots.filter { it.packageName?.toString() == pkg }
    }

    /** [ids]: Remember the button ID (full name) of this app, first to check; If the visible one hits, this round no longer looks up characters or generic IDs. */
    suspend fun scan(thorough: Boolean, ids: List<String> = emptyList()): SkipScan? = withContext(Dispatchers.IO) {
        val all = windows() ?: return@withContext null
        val (w, h) = size()
        val (pkg, mine) = roots(all)
        var visible = emptyList<AccessibilityNodeInfo>()
        if (pkg != null && ids.isNotEmpty()) {
            val known = LinkedHashSet<AccessibilityNodeInfo>()
            for (root in mine) ids.forEach { known += root.findAccessibilityNodeInfosByViewId(it).orEmpty() }
            visible = known.filter { it.isVisibleToUser }
        }
        if (visible.isEmpty()) {
            val hits = LinkedHashSet<AccessibilityNodeInfo>()
            if (pkg != null) for (root in mine) {
                TEXTS.forEach { hits += root.findAccessibilityNodeInfosByText(it).orEmpty() }
                if (thorough) {
                    MORE_TEXTS.forEach { hits += root.findAccessibilityNodeInfosByText(it).orEmpty() }
                    IDS.map { "$pkg:id/$it" }.filter { it !in ids }.forEach { hits += root.findAccessibilityNodeInfosByViewId(it).orEmpty() }
                }
            }
            visible = hits.filter { it.isVisibleToUser }
        }
        val rect = Rect()
        found.clear()
        val nodes = visible.mapIndexed { i, n ->
            n.getBoundsInScreen(rect)
            found[i] = n
            SkipNode(
                key = i,
                text = (n.text ?: n.contentDescription)?.toString().orEmpty(),
                id = n.viewIdResourceName,
                bounds = listOf(normalize(rect.left, w), normalize(rect.top, h), normalize(rect.right, w), normalize(rect.bottom, h)),
                centerX = rect.centerX(), centerY = rect.centerY(),
            )
        }
        SkipScan(pkg, nodes, w, h)
    }

    suspend fun click(key: Int): Boolean {
        val n = found[key] ?: return false
        return withContext(Dispatchers.IO) { n.refresh() && clickNode(n) }
    }

    /** The number of controlled objects with text or clickable or visible counts stops when [cap] is reached. */
    suspend fun content(cap: Int): Int? = withContext(Dispatchers.IO) {
        val (pkg, mine) = roots(windows() ?: return@withContext null)
        if (pkg == null) return@withContext 0
        var n = 0
        for (root in mine) {
            if (n >= cap) break
            n += root.breadthFirst(MAX_VISIT).filter {
                it.isVisibleToUser && (it.isClickable || !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank())
            }.take(cap - n).count()
        }
        n
    }

    companion object {
        /**
         * The system matches text and descriptions by "include, case-insensitive." Each time you look up a keyword, the app's main thread responds once (when it first starts, it's busy and takes tens of milliseconds each time).
         * So each round only checks the two most common ones, while the rest are checked every few rounds.
         */
        val TEXTS = listOf("Skip", "skip")
        val MORE_TEXTS = listOf("Skip", "Turn off ads")
        /** Common ad SDKs and the app's own skip button IDs (skip buttons often have no text, only IDs). */
        val IDS = listOf("tt_splash_skip_btn", "skip", "skip_view", "skip_btn", "btn_skip", "tv_skip", "splash_skip", "ksad_splash_skip_view")
        /** The splash page tree is small, completing dozens of nodes; Stop once the large page count reaches the limit or reaches that many. */
        const val MAX_VISIT = 300
    }
}
