package com.wangzan101.ultronpro.takeover

import android.view.Display
import android.view.accessibility.AccessibilityEvent

/**
 * During the takeover period, count the number of times the user clicks, inputs, and scrolls on [packageName] on the home screen; one swipe will send many scrolling events in succession.
 * The intervals of less than [MERGE_MS] are counted as the same time; the text changes in the same input box are the same. The longest number of bursts [BURST_CAP_MS],
 * The excess part will be counted separately to avoid long-term swiping or typing and only count it once. By the way, write down the short name of the activity last switched to by the package, which can be used when the page title cannot be obtained.
 * The event comes from the coroutine where the accessibility callback is located, and the reading comes from the returned coroutine, so it is locked.
 */
class HandoverActivityCounter(val packageName: String) {
    private var count = 0
    private var scrollBurst: Burst? = null
    private var typingBurst: Burst? = null
    private var typingSource: Any? = null
    private var activity: String? = null

    val inputCount: Int @Synchronized get() = count
    val lastActivity: String? @Synchronized get() = activity

    @Synchronized
    fun onEvent(displayId: Int, eventPackage: CharSequence?, eventType: Int, className: CharSequence?, timeMs: Long, source: Any? = null) {
        if (displayId != Display.DEFAULT_DISPLAY || eventPackage?.toString() != packageName) return
        when (eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> count++
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                // Change the input box to be a new one
                if (typingSource != source) typingBurst = null
                typingSource = source
                typingBurst = advance(typingBurst, timeMs)
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> scrollBurst = advance(scrollBurst, timeMs)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                className?.toString()?.substringAfterLast('.')?.takeIf { it.isNotEmpty() }?.let { activity = it }
        }
    }

    private class Burst(val startAt: Long, var lastAt: Long)

    private fun advance(burst: Burst?, timeMs: Long): Burst {
        if (burst != null && timeMs - burst.lastAt < MERGE_MS && timeMs - burst.startAt < BURST_CAP_MS) {
            burst.lastAt = timeMs
            return burst
        }
        count++
        return Burst(timeMs, timeMs)
    }

    companion object {
        const val MERGE_MS = 1_000L
        const val BURST_CAP_MS = 5_000L
    }
}

/**
 * "Where to stop": the window title is often a App name, which is then a short name for the page (Activity), which is both and is not the same as the other one
 * If the title cannot be obtained, use the page abbreviation.
 */
fun stoppedAt(title: String?, appLabel: String?, activity: String?): String? {
    val t = title?.takeIf { it.isNotBlank() }
    if (t == null || t == appLabel) return activity ?: t
    return t
}
