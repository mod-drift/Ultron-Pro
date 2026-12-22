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
 * Targeted search for open-screen advertisements (see [com.wangzan101.ultronpro.core.screen.uistate.ScreenPort.skipScan]).
 * Use findAccessibilityNodeInfosByText / ByViewId to let the system search in the App process and only return the hit control without pulling the entire tree;
 * Opens the page in milliseconds at a time, and the big page in 200 milliseconds. The idea is to refer to GKD's fastQuery and Android-Touch-Helper, the code is written by itself.
 */
internal class SplashScan(
    /** The window on this screen; null when the screen is not yet available. */
    private val windows: () -> List<AccessibilityWindowInfo>?,
    /** The width and height of the screen (pixels). */
    private val size: () -> Pair<Int, Int>,
    /** Click this control (or its clickable ancestor), and you cannot gesture-click its center. */
    private val clickNode: suspend (AccessibilityNodeInfo) -> Boolean,
) {
    /** ULTRON-PRO own screen (the block in which the App is opened). */
    constructor(screen: AndroidScreen) : this(
        { if (screen.hasDisplay) screen.windows() else null },
        { screen.screenWidth to screen.screenHeight },
        { screen.click(it) },
    )

    private val found = ConcurrentHashMap<Int, AccessibilityNodeInfo>()

    /** The window root nodes and package names of the top App; if the package name cannot be read, the package name is null. */
    private fun roots(all: List<AccessibilityWindowInfo>): Pair<String?, List<AccessibilityNodeInfo>> {
        val roots = ScreenReader.contentWindows(all).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root }
        val pkg = roots.firstOrNull()?.packageName?.toString() ?: return null to emptyList()
        return pkg to roots.filter { it.packageName?.toString() == pkg }
    }

    /** [ids]: The memorized button ID (full name) of this App is checked first; if the visible one is hit, the word search and general ID will no longer be searched this round. */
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

    /** The number of controls with words or clickable and visible controls. Stop when counting reaches [cap]. */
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
         * The system matches text and description by "include, case-by-case" (App) and every word is answered by the main line (it was busy at the start of the operation, for several dozen milliseconds) and the system is not able to use the word "inclusion" (in the case of a single word)
         * So only the two most common ones are checked in each round, and the rest are checked every few rounds.
         */
        val TEXTS = listOf("Skip", "skip")
        val MORE_TEXTS = listOf("Skip", "Close Advertising")
        /** Common advertising SDKs and App’s own skip button ids (skip buttons often have no words, only ids). */
        val IDS = listOf("tt_splash_skip_btn", "skip", "skip_view", "skip_btn", "btn_skip", "tv_skip", "splash_skip", "ksad_splash_skip_view")
        /** The tree of the open screen page is small, and it will be completed after dozens of nodes; the number of large pages reaches the upper limit or stops when it reaches this many nodes. */
        const val MAX_VISIT = 300
    }
}
