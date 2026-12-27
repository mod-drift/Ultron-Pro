package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Log
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.webkit.WebViewAssetLoader
import com.wangzan101.ultronpro.core.cap.web.TabInfo
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.Closeable
import com.wangzan101.ultronpro.core.cap.web.ExternalLink as Link
import com.wangzan101.ultronpro.cap.web.cdp.WebDevtools

/** Events in the tag pool: new opening, closing (reason), crashing, blocked app links, memory reclamation and reloading when switching back. */
sealed interface PoolEvent {
    data class NewTab(val tabId: String, val taskId: String, val fromPopup: Boolean) : PoolEvent
    /**
     * [reason]: closed: Closed Actively close, limit Close the most unused item if the limit is exceeded, task_end Task ended, page_closed The page closed the window itself (window.close());
     * Borrowed tags ([[WebTabPool.attachExternal]) are returned when returned, and left in the background at the end of the mission ([[WebTabPool.release]) are kept (these tags themselves are not disabled).
     */
    data class Closed(val tabId: String, val reason: String) : PoolEvent
    data class Crashed(val tabId: String) : PoolEvent
    data class ExternalLink(val tabId: String, val link: Link) : PoolEvent
    data class Reloaded(val tabId: String) : PoolEvent
}

/**
 * Web tag pool: up to [perTask] tags per task; All tasks combined up to [budget] limit (one shared across tasks);
 * If it exceeds the limit, turn off the one that has been unused for the longest in this quest. Only if there is nothing else to disable in this quest will you close the one that has been the longest in other tasks.
 * At the same time, only the most recently opened or switched tab is displayed on [host] for drawing; the rest run normally in the background (the page shows the background tags).
 * The new window that pops up only opens a new tab in the pool when the user clicks (with gestures), allowing access to any website just like a regular tag; When a page closes its own window, close that tab.
 * Skip app links without jumping; send [PoolEvent.ExternalLink]. The reason for closing the tag is recorded in [closedReason], and the webpage action tells the model accordingly.
 * Rendering process crash: Destroy the tag, send [PoolEvent.Crashed], and next time you open the URL, create a new tag.
 * When system memory is tight, close the backend tab and only record the address; when switching back, reload; When the page loads, tasks end, or the app enters the backend, cookies are written to the disk and not lost during login.
 * Borrowed tags ([attachExternal], the one the user looks at on the browser page): used as the current tag of the task, but not managed by the pool—not attached to [host] (which is in the user's interface),
 * It does not count as a limit, is not turned off by freeing up space or memory reclamation, and the pool does not handle tasks on it (downloads, pop-ups, login detections are managed by its original owner); Close it; at the end of the mission, just return it ([detachExternal]]), not destroy it.
 *
 * Methods that affect WebView ([open], [[switchTo], [close], [closeAll], [[list], [[onTrimMemory]) are all called by the main thread;
 * [current], [[isLive], [[crashedTab] Any thread can be adjusted.
 */
class WebTabPool(
    private val context: Context,
    private val host: WebHost,
    private val perTask: Int = 4,
    /** The maximum number of tags shared by each task; By default, it is the part in the process. */
    private val budget: TabBudget = WebOwner.of(context).tabBudget,
    private val assetLoaders: List<WebViewAssetLoader> = emptyList(),
    private val registry: SiteRegistry? = null,
    /** DevTools session entry for pool tags; By default, it is the part in the process. */
    private val devtools: WebDevtools = WebDevtools.of(context),
) : WebTab.Listener, Closeable, TabBudget.Member {
    /**
     * [background]: Temporary backend tags used for page reading, not currently the current tag, not included in the tag list, not counted as limits, closed immediately after reading (see [openBackground]).
     * [external]: Borrowed tags (see [attachExternal]), not counted as a limit, only returned when closed.
     */
    private class Entry(
        val id: String, val taskId: String, var tab: WebTab?, var url: String?, var title: String, var lastUsed: Long,
        val background: Boolean = false, val external: Boolean = false,
    ) {
        /** Count into the per-mission and global limits, and the normal tags that can be turned off by making space. */
        val counted: Boolean get() = !background && !external
    }

    private val entries = LinkedHashMap<String, Entry>()
    private val currentByTask = HashMap<String, String>()
    private val crashedByTask = HashMap<String, String>()
    /** Tags handed directly to users for processing (taking over): tasks cannot operate on them, and the pool neither shuts nor recycles them. */
    private val locked = HashSet<String>()
    private var counter = 0
    private val main = Handler(Looper.getMainLooper())
    /** Why close the most recently closed tags (Closed reason, crashed when crashed), only keep the most recent ones. */
    private val closedWhy = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > CLOSED_REASONS
    }
    /** Login status checks for all tags waiting to run (main threads are active). */
    private val loginProbes = HashMap<String, Runnable>()

    private val _events = MutableSharedFlow<PoolEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<PoolEvent> = _events.asSharedFlow()

    private val memory = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) = this@WebTabPool.onTrimMemory(level)
        override fun onConfigurationChanged(newConfig: Configuration) {}
        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = this@WebTabPool.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    init {
        context.applicationContext.registerComponentCallbacks(memory)
        budget.join(this)
    }

    /** Open a new tag in the quest and switch to it; [url] Starts loading when not empty (does not wait for loading to finish). */
    fun open(taskId: String, url: String?): WebTab {
        checkMain()
        makeRoom(taskId, keep = null)
        val tab = create(taskId)
        url?.let { u ->
            val refused = WebUrlPolicy.checkNavigable(u)
            if (refused == null) tab.view.loadUrl(u) else UltronProLog.w(TAG, "refused to open a non-web address: $refused")
        }
        emit(PoolEvent.NewTab(tab.id, taskId, fromPopup = false))
        return tab
    }

    /**
     * Create a temporary backend tag for page reading: don't cut past, don't attach to the host (no one formatted it, just press [width]×[[height] once to get the viewport),
     * It does not appear in [list], does not count the tag limits per task or global (and several are limited by the caller), nor is it disabled by space clearance or memory reclamation. Use the key [close].
     */
    fun openBackground(taskId: String, width: Int, height: Int): WebTab {
        checkMain()
        val id = synchronized(this) { "t${++counter}" }
        val tab = newTab(id, taskId)
        synchronized(this) { entries[id] = Entry(id, taskId, tab, null, "", budget.tick(), background = true) }
        val w = View.MeasureSpec.makeMeasureSpec(width.coerceAtLeast(1), View.MeasureSpec.EXACTLY)
        val h = View.MeasureSpec.makeMeasureSpec(height.coerceAtLeast(1), View.MeasureSpec.EXACTLY)
        tab.view.measure(w, h)
        tab.view.layout(0, 0, width, height)
        return tab
    }

    @Synchronized
    fun current(taskId: String): WebTab? = currentByTask[taskId]?.let { entries[it]?.tab }

    /**
     * Lend a non-pool tag (the one the user looks at on the browser page) to the task [taskId], treating it as its current tag: then the web tool reads it and operates on it,
     * Just like the tags in the pool. Monitoring that does not attach to [host], does not count as limits, and does not take over its monitoring; If the same tag is already borrowed, just switch over.
     * Closed, broken, numbered, and labels in the pool cannot be borrowed; returns false. Main thread.
     */
    fun attachExternal(taskId: String, tab: WebTab): Boolean {
        checkMain()
        if (tab.destroyed || tab.crashed) return false
        val entry = synchronized(this) {
            val existing = entries[tab.id]
            if (existing != null && (!existing.external || existing.tab !== tab || existing.taskId != taskId)) return false
            existing ?: Entry(tab.id, taskId, tab, tab.view.url, tab.view.title.orEmpty(), 0, external = true).also {
                entries[tab.id] = it
                crashedByTask.remove(taskId)
            }
        }
        makeCurrent(entry)
        emit(PoolEvent.NewTab(tab.id, taskId, fromPopup = false))
        return true
    }

    /**
     * Return borrowed tags [tabId]: Remove the view from the pool without destroying or modifying it; When the current tag is used, swap to another recently used task (if not, there is no current tag).
     * Returns false if not borrowed. Main thread.
     */
    fun detachExternal(tabId: String): Boolean {
        checkMain()
        if (synchronized(this) { entries[tabId]?.external != true }) return false
        remove(tabId, PoolEvent.Closed(tabId, "returned"), force = true)
        return true
    }

    /**
     * Accept a tag that was originally not managed by the pool [tab] as a regular tag for task [taskId] (the browser page for borrowing pages is closed, and the page is handed over to the task for reuse):
     * Accept the tasks above, calculate the limit, and can be freed up. When the quest ends, it will be closed along with others. [current] Or if the task does not have the current tag, switch to the current tag and hang it onto the host; otherwise, it will be in the background.
     * Closed, broken, or numbered in the pool cannot be collected, returns false. Main thread.
     */
    fun adopt(taskId: String, tab: WebTab, current: Boolean): Boolean {
        checkMain()
        if (tab.destroyed || tab.crashed || synchronized(this) { entries.containsKey(tab.id) }) return false
        makeRoom(taskId, keep = null)
        (tab.view.parent as? android.view.ViewGroup)?.removeView(tab.view)
        tab.ownerTaskId = taskId
        tab.listener = this
        val entry = Entry(tab.id, taskId, tab, tab.view.url, tab.view.title.orEmpty(), budget.tick())
        val makeIt = synchronized(this) {
            entries[tab.id] = entry
            current || currentByTask[taskId] == null
        }
        if (makeIt) makeCurrent(entry)
        emit(PoolEvent.NewTab(tab.id, taskId, fromPopup = false))
        return true
    }

    /**
     * At the end of the task, hand over the tag [tabId] to be left behind (see [PageKeeper]): remove it from the pool, do not destroy it, do not remove it from the host, and do not attach any other tags
     * (If it is the current tag, the task will no longer have the current tag); After that, you won't take on any more of its tasks, won't count as caps, and won't follow quest levels. Send Closed (kept).
     * Borrowed, temporary backend, memory-reclaimed, crashed, or non-existent items cannot be handed over, and returns null. Main thread.
     */
    fun release(tabId: String): WebTab? {
        checkMain()
        val tab = synchronized(this) {
            val e = entries[tabId]?.takeIf { it.counted } ?: return null
            val t = e.tab?.takeIf { !it.destroyed && !it.crashed } ?: return null
            entries.remove(tabId)
            locked -= tabId
            if (currentByTask[e.taskId] == tabId) currentByTask.remove(e.taskId)
            t
        }
        loginProbes.remove(tabId)?.let(main::removeCallbacks)
        tab.listener = null
        emit(PoolEvent.Closed(tabId, "kept"))
        return tab
    }

    /** [tabId] is a borrowed label (see [attachExternal]). */
    @Synchronized
    fun isExternal(tabId: String): Boolean = entries[tabId]?.external == true

    /** Tag [tabId] Why was it last shut down (see [[[1] reason, crashed as crashed); Not recorded as null. */
    @Synchronized
    fun closedReason(tabId: String): String? = closedWhy[tabId]

    @Synchronized
    fun isLive(tabId: String): Boolean = entries[tabId]?.tab != null

    /** Takeover start: lock the tag until [unlock]. */
    @Synchronized
    fun lock(tabId: String) {
        locked += tabId
    }

    @Synchronized
    fun unlock(tabId: String) {
        locked -= tabId
    }

    @Synchronized
    fun isLocked(tabId: String): Boolean = tabId in locked

    /** The tag that recently crashed and hasn't opened a new tag since; Not null. */
    @Synchronized
    fun crashedTab(taskId: String): String? = crashedByTask[taskId]

    /** Switch to a tag of this task; Items that are not this task or do not exist are null. Tags that have been reclaimed by memory are reloaded concurrently [PoolEvent.Reloaded]. */
    fun switchTo(taskId: String, tabId: String): WebTab? {
        checkMain()
        val entry = synchronized(this) { entries[tabId]?.takeIf { it.taskId == taskId } } ?: return null
        var reloaded = false
        val tab = entry.tab ?: newTab(entry.id, taskId).also { t ->
            synchronized(this) { entry.tab = t }
            entry.url?.let { t.view.loadUrl(it) }
            reloaded = true
        }
        makeCurrent(entry)
        if (reloaded) emit(PoolEvent.Reloaded(tabId))
        return tab
    }

    /** Turn off a tag (regardless of which task it is). Close the tag for the task itself using close(taskId, tabId). */
    fun close(tabId: String) = remove(tabId, PoolEvent.Closed(tabId, "closed"))

    /** Tasks related to their own labels; Returns false for tasks that are not for this task, do not exist, or are currently being handed over to the user for processing. */
    fun close(taskId: String, tabId: String): Boolean {
        checkMain()
        if (synchronized(this) { entries[tabId]?.taskId != taskId || tabId in locked }) return false
        close(tabId)
        return true
    }

    /** Exit all and clear web data. The open tab is not closed, but it is no longer logged in. */
    fun clearAll() {
        checkMain()
        val views = synchronized(this) { entries.values.mapNotNull { it.tab?.view } }
        WebLogin(WebTab.cookieManager(), WebTab.webStorage(), registry).logoutAll(views, WebViewDatabase.getInstance(context))
    }

    /** Task ended: Close all opened tabs (return borrowed ones), set up cookies (login status does not lose tags when closed). */
    fun closeAll(taskId: String) {
        checkMain()
        val ids = synchronized(this) { entries.values.filter { it.taskId == taskId }.map { it.id } }
        ids.forEach { remove(it, PoolEvent.Closed(it, if (isExternal(it)) "returned" else "task_end"), force = isExternal(it)) }
        synchronized(this) { crashedByTask.remove(taskId) }
        flushCookies()
    }

    /**
     * Task [taskId] ends, leaving the page with [[keep]: hand it over first ([[release]), then close the other tags of this task ([closeAll]).
     * The submitted tag is then handed over by the caller; [keep] is null, or if not delivered, null (all levels as usual). Main thread.
     */
    fun closeKeeping(taskId: String, keep: String?): WebTab? {
        checkMain()
        val tab = keep?.takeIf { synchronized(this) { entries[it]?.taskId == taskId } }?.let(::release)
        closeAll(taskId)
        return tab
    }

    /** The tabs for this task are in the order they are opened. */
    fun list(taskId: String): List<TabInfo> {
        checkMain()
        val (rows, cur) = synchronized(this) { entries.values.filter { it.taskId == taskId && !it.background } to currentByTask[taskId] }
        return rows.map { e ->
            val live = e.tab
            TabInfo(e.id, live?.view?.url ?: e.url.orEmpty(), live?.view?.title ?: e.title, e.id == cur)
        }
    }

    /**
     * When memory is low (RUNNING_LOW or above, or has been requested to be released in the background), turn off the non-current tag of each task, only recording the address;
     * When the app enters the background (UI_HIDDEN), it writes the cookie to the disk.
     */
    fun onTrimMemory(level: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { onTrimMemory(level) }
            return
        }
        @Suppress("DEPRECATION")
        val pressure = level in ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW until ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) flushCookies()
        if (!pressure) return
        val victims = synchronized(this) {
            entries.values.filter { it.tab != null && it.counted && currentByTask[it.taskId] != it.id && it.id !in locked }
        }
        for (e in victims) {
            val tab = e.tab ?: continue
            e.url = tab.view.url ?: e.url
            e.title = tab.view.title ?: e.title
            synchronized(this) { e.tab = null }
            tab.destroy()
            Log.i(TAG, "tab ${e.id} released under memory pressure (level $level)")
        }
    }

    /** Turn off all task tags and stop receiving system memory callbacks. */
    override fun close() {
        checkMain()
        val tasks = synchronized(this) { entries.values.map { it.taskId }.toSet() }
        tasks.forEach(::closeAll)
        budget.leave(this)
        context.applicationContext.unregisterComponentCallbacks(memory)
    }

    // ---------- Global Limit ----------

    @Synchronized
    override fun tabCount(): Int = entries.values.count { it.counted }

    @Synchronized
    override fun oldestSpare(except: String?): Pair<String, Long>? =
        entries.values.filter { it.id != except && it.counted && it.id !in locked }.minByOrNull { it.lastUsed }?.let { it.id to it.lastUsed }

    override fun evictForBudget(tabId: String) = remove(tabId, PoolEvent.Closed(tabId, "limit"))

    // ---------- Things on the Tag ----------

    override fun onPageFinished(tab: WebTab) {
        val url = tab.view.url
        synchronized(this) {
            entries[tab.id]?.let {
                it.url = url
                it.title = tab.view.title.orEmpty()
            }
        }
        url?.let { u -> WebUrlPolicy.host(u)?.takeIf { u.startsWith("http") }?.let { registry?.visited(it) } }
        flushCookies()
        scheduleLoginProbe(tab, 0)
    }

    /**
     * The page script usually draws the account area after loading completely: wait until the page stops to check the login status, and the registration form follows the actual page state.
     * Reload (jump) and reclock; Only check the tags currently in use and hanging on the host; If the address is still changing or loading, wait a few more times. Main thread.
     */
    private fun scheduleLoginProbe(tab: WebTab, attempt: Int) {
        val r = registry ?: return
        loginProbes.remove(tab.id)?.let(main::removeCallbacks)
        val urlThen = tab.view.url
        val run = Runnable {
            loginProbes.remove(tab.id)
            if (tab.destroyed) return@Runnable
            val current = synchronized(this) { currentByTask[tab.ownerTaskId] == tab.id }
            if (!current || !tab.view.isAttachedToWindow) return@Runnable
            if (tab.loading || tab.view.url != urlThen) {
                if (attempt < LOGIN_PROBE_RETRIES) scheduleLoginProbe(tab, attempt + 1)
                return@Runnable
            }
            LoginProbe.probe(tab) { host, state -> r.loginObserved(host, state) }
        }
        loginProbes[tab.id] = run
        main.postDelayed(run, LOGIN_PROBE_DELAY_MS)
    }

    override fun onCrashed(tab: WebTab) {
        // Destroy outside the callback; do not call destroy inside the WebView's own callback stack
        main.post {
            // Temporary backend tags collapsed, tags that don't count as tasks collapsed: Page Reading reports it yourself
            synchronized(this) { if (entries[tab.id]?.background != true) crashedByTask[tab.ownerTaskId] = tab.id }
            remove(tab.id, PoolEvent.Crashed(tab.id), force = true)
        }
    }

    /** Page-triggered downloads are handed over to it (tasks connect them to the workspace); Ignore when empty. Main thread callback: (tag, URL, UA, Content-Disposition, type). */
    var downloadHandler: ((WebTab, String, String, String?, String?) -> Unit)? = null

    override fun onDownload(tab: WebTab, url: String, userAgent: String, contentDisposition: String?, mime: String?) {
        val h = downloadHandler
        if (h == null) Log.i(TAG, "download ignored on tab ${tab.id}") else h(tab, url, userAgent, contentDisposition, mime)
    }

    override fun onExternalLink(tab: WebTab, link: Link) {
        emit(PoolEvent.ExternalLink(tab.id, link))
    }

    override fun onCreateWindow(tab: WebTab, isUserGesture: Boolean, resultMsg: Message): Boolean {
        // No pop-ups without user intervention will be opened
        if (!isUserGesture) return false
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        makeRoom(tab.ownerTaskId, keep = tab.id)
        val popup = create(tab.ownerTaskId)
        transport.webView = popup.view
        resultMsg.sendToTarget()
        emit(PoolEvent.NewTab(popup.id, tab.ownerTaskId, fromPopup = true))
        return true
    }

    override fun onCloseWindow(tab: WebTab) {
        // At the outer gate of the callback; Borrowed tags are managed by their original owners
        main.post { if (synchronized(this) { entries[tab.id]?.let { it.tab === tab && !it.external } == true }) remove(tab.id, PoolEvent.Closed(tab.id, "page_closed")) }
    }

    // ---------- Internal ----------

    private fun create(taskId: String): WebTab {
        val id = synchronized(this) { "t${++counter}" }
        val tab = newTab(id, taskId)
        val entry = Entry(id, taskId, tab, null, "", 0)
        synchronized(this) {
            entries[id] = entry
            crashedByTask.remove(taskId)
        }
        makeCurrent(entry)
        return tab
    }

    private fun newTab(id: String, taskId: String) = WebTab(context, id, taskId, assetLoaders, devtools).also { it.listener = this }

    private fun makeCurrent(entry: Entry) {
        synchronized(this) {
            currentByTask[entry.taskId] = entry.id
            entry.lastUsed = budget.tick()
        }
        // Borrowed tags remain in the user's interface; The original one hanging on the host is still kept (runs normally in the background).
        if (!entry.external) entry.tab?.let { host.attach(it) }
    }

    /**
     * Make room for this quest: when this quest is full, lock the ones it has been the longest use; All tasks are fully combined. Clear the main task first, and avoid the ones that have been unused for the longest time elsewhere.
     * [keep] and locked (in process) are not related to the one being takeover, but it still counts. If there really is nothing to close, then don't close it (better to slightly exceed than touch the user's page).
     */
    private fun makeRoom(taskId: String, keep: String?) {
        while (true) {
            val (own, perTaskFull) = synchronized(this) {
                val all = entries.values.filter { it.taskId == taskId && it.counted }
                all.filter { it.id != keep && it.id !in locked }.minByOrNull { it.lastUsed } to (all.size >= perTask)
            }
            when {
                perTaskFull && own != null -> remove(own.id, PoolEvent.Closed(own.id, "limit"))
                budget.full() && own != null -> remove(own.id, PoolEvent.Closed(own.id, "limit"))
                budget.full() -> if (!budget.evictOldest(except = keep)) return
                else -> return
            }
        }
    }

    /** Close a tag; Taking over (locked) items is not turned off unless [force] (render process is gone, return borrowed tags). Borrowed items are only taken away, not destroyed. */
    private fun remove(tabId: String, event: PoolEvent, force: Boolean = false) {
        checkMain()
        val (entry, next) = synchronized(this) {
            if (tabId in locked && !force) {
                Log.i(TAG, "tab $tabId is with the user, not closed")
                return
            }
            locked -= tabId
            val e = entries.remove(tabId) ?: return
            when (event) {
                is PoolEvent.Closed -> closedWhy[tabId] = event.reason
                is PoolEvent.Crashed -> closedWhy[tabId] = "crashed"
                else -> {}
            }
            var nextEntry: Entry? = null
            if (currentByTask[e.taskId] == tabId) {
                nextEntry = entries.values.filter { it.taskId == e.taskId && !it.background }.maxByOrNull { it.lastUsed }
                if (nextEntry == null) currentByTask.remove(e.taskId) else currentByTask[e.taskId] = nextEntry.id
            }
            e to nextEntry
        }
        if (!entry.external) entry.tab?.let {
            host.detach(it.view)
            it.destroy()
        }
        next?.let { n ->
            // If the next current tag has been reclaimed by memory, reload it when the task switches to it; Borrowed items remain with the user
            if (!n.external) n.tab?.let { host.attach(it) }
        }
        emit(event)
    }

    private fun flushCookies() {
        runCatching { WebTab.cookieManager().flush() }
    }

    private fun emit(e: PoolEvent) {
        _events.tryEmit(e)
    }

    private fun checkMain() = check(Looper.myLooper() == Looper.getMainLooper()) { "WebTabPool must be used on the main thread" }

    private companion object {
        const val TAG = "UltronProWebTabPool"
        const val LOGIN_PROBE_DELAY_MS = 1_500L
        const val LOGIN_PROBE_RETRIES = 3
        const val CLOSED_REASONS = 32
    }
}
