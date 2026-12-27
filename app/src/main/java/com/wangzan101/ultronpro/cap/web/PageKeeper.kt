package com.wangzan101.ultronpro.cap.web

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.wangzan101.ultronpro.core.cap.web.KeptPageClose
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * The "webpage left after the task ends" in the process: at the end of the task ([WebStack.close]), take the page marked with web_keep_open from the task's tag pool,
 * Along with the backend web display it was hanging on, it was delivered here—the page remained on the task period display, visible and running as usual as during the task, without any other modifications.
 * Globally up to one page ([KeptPageSlot]), [KEEP_OPEN_HOURS][com.wangzan101.ultronpro.core.cap.web.KEEP_OPEN_HOURS] will automatically close after hours;
 * When memory is tight and the system requires release, the rendering process crashes or is reclaimed by the system, the user closes it, or when another page is left behind, it also closes. When shutting down, delete labels, remove displays, and set cookies,
 * And hand it over to [onClosed] (note the reason during the source conversation round).
 * The page left is not in any task tag pool: subsequent tasks cannot be listed or closed; It counts toward the total number of tags shared by each task (see [TabBudget]), but will not be turned off by making space.
 * Processes rely on frontend notifications from the task service (see TaskService). Anything that moves to the WebView is on the main thread; [close] Any thread can be adjusted.
 */
class PageKeeper(
    private val context: Context,
    private val budget: TabBudget,
    clock: () -> Long = System::currentTimeMillis,
) : TabBudget.Member {
    /** Supporting the page's label and the display it hangs. */
    class Held(val tab: WebTab, val host: WebHost)

    private val main = Handler(Looper.getMainLooper())

    /** After closing a page (which may be called outside the main thread): note the reason during the source dialogue round. Connected by the app. */
    @Volatile var onClosed: (KeptPage, KeptPageClose) -> Unit = { _, _ -> }

    private val slot: KeptPageSlot<Held> = KeptPageSlot(clock, release = ::release, onClosed = { p, r ->
        Log.i(TAG, "kept page ${p.id} closed: ${r.wire}")
        main.removeCallbacks(expiry)
        onClosed(p, r)
    })

    /** The page left at this moment; Not null. */
    val page: StateFlow<KeptPage?> get() = slot.page

    private val expiry: Runnable = object : Runnable {
        override fun run() {
            if (slot.expireIfDue()) return
            // When the system is in deep sleep, this timer stops: every so often, it presses the wall clock to check, and when it wakes up past a certain time, it turns off
            slot.remainingMs()?.let { main.postDelayed(this, it.coerceIn(1_000L, CHECK_MS)) }
        }
    }

    private val memory = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            @Suppress("DEPRECATION")
            if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) close(KeptPageClose.Memory)
        }
        override fun onConfigurationChanged(newConfig: Configuration) {}
        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    /** What happened on the page I retained: just keep crashing; No pop-ups, downloads, or app jumps (no tasks to watch it). */
    private inner class Listener(val id: Long) : WebTab.Listener {
        override fun onCrashed(tab: WebTab) {
            // Outside the WebView's own callback
            main.post { slot.closeIf(id, if (tab.reclaimed) KeptPageClose.Memory else KeptPageClose.Crashed) }
        }
    }

    init {
        context.applicationContext.registerComponentCallbacks(memory)
        budget.join(this)
    }

    /**
     * Receive [tab] (already taken from the task's tag pool) and its display [host], and leave them in the background to continue running; Close the remaining page for now.
     * If the label is closed, broken, or displayed as closed, it cannot be accepted, returns null, and the caller destroys it themselves. Main thread.
     */
    fun keep(tab: WebTab, host: WebHost, origin: KeptOrigin): KeptPage? {
        check(Looper.myLooper() == Looper.getMainLooper()) { "PageKeeper.keep must run on the main thread" }
        if (tab.destroyed || tab.crashed || host.closed) return null
        val url = tab.view.url
        val site = url?.let(WebUrlPolicy::host) ?: url.orEmpty()
        // Hang it back to the display (it might not be the hanging one when the task ends); The page still considers itself visible
        host.attach(tab)
        runCatching { WebTab.cookieManager().flush() }
        val p = slot.keep(Held(tab, host), origin, site, url, tab.view.title)
        tab.listener = Listener(p.id)
        main.removeCallbacks(expiry)
        main.postDelayed(expiry, (p.closesAt - p.keptAt).coerceIn(1_000L, CHECK_MS))
        Log.i(TAG, "kept page ${p.id} on $site from conversation ${p.conversationId}")
        return p
    }

    /** Close the page you left (users click close, notifications buttons, memory shortages, etc.); Returns false for non-retained items. Any thread. */
    fun close(reason: KeptPageClose): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            if (slot.page.value == null) return false
            main.post { slot.close(reason) }
            return true
        }
        return slot.close(reason)
    }

    /** How long is left for automatic shutdown (milliseconds); Items not kept are null. */
    fun remainingMs(): Long? = slot.remainingMs()

    /** The tag I kept (check whether the test and actual device acceptance page is still running); Not null. */
    fun keptTab(): WebTab? = slot.handle()?.tab

    /** Record the page to note during the [runId] cycle: (site, reason for closing), see [KeptPageSlot.recordFor]. */
    fun recordFor(runId: String?): Pair<String, String?>? = slot.recordFor(runId)

    /** For the remaining page of the real-time image, each [FRAME_MS] takes one frame (the latest frame displayed in the same source as the picture-in-picture during the task); Send null when there is no picture. */
    fun frames(): Flow<Bitmap?> = flow {
        while (true) {
            emit(slot.handle()?.host?.takeIf { !it.closed }?.latestFrame())
            delay(FRAME_MS)
        }
    }.flowOn(Dispatchers.IO)

    // ---------- Global Limit ----------

    override fun tabCount(): Int = if (slot.page.value != null) 1 else 0

    /** Close the page that remains without making space: users want it to keep running. */
    override fun oldestSpare(except: String?): Pair<String, Long>? = null

    override fun evictForBudget(tabId: String) = Unit

    private fun release(h: Held) {
        val run = Runnable {
            runCatching { WebTab.cookieManager().flush() }
            runCatching { h.tab.destroy() }
            runCatching { h.host.close() }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else main.post(run)
    }

    private companion object {
        const val TAG = "UltronProPageKeeper"
        /** How often does it take to press the wall clock once to check if it doesn't hit the time? */
        const val CHECK_MS = 60_000L
        const val FRAME_MS = 500L
    }
}
