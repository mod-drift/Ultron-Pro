package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.core.tool.HandoverActivity
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.content.Context
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import android.os.SystemClock
import android.util.Log
import androidx.webkit.WebViewAssetLoader
import com.wangzan101.ultronpro.core.run.ResourceScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import com.wangzan101.ultronpro.core.net.NetProxy
import java.io.File
import com.wangzan101.ultronpro.core.workspace.SandboxTree

/**
 * A built-in browser for tasks: its own backend web display, a pool of tags, a web port, and an isolated scripting engine.
 * Each task is set (each current label hangs on its own display during parallel rendering). Build and close on the main thread.
 */
class WebStack private constructor(
    private val context: Context,
    val taskId: String,
    val host: WebHost,
    val pool: WebTabPool,
    workspace: Workspace?,
    /** After the task ends, leave a page and hand it over; No page retention allowed when null (web_keep_open report unavailable). */
    private val keeper: PageKeeper?,
) {
    /**
     * The workspace for this conversation: [dir] is the host directory (work/<Dialogue>, if it does not exist, create it; sandbox installation is not required);
     * Download, write, upload, and read from inside, all go through [gate] (open once and verify by handle).
     */
    class Workspace(val dir: File, val gate: WorkspaceFileGate, val tree: SandboxTree)

    // Downloads are performed in the background; When the task ends, cancel it all at once. If you leave unfinished files, mark them as cancelled and delete half of the file
    private val transfers = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Download and upload; Empty when there is no workspace (both are reported as unavailable). */
    val files: WebFiles? = workspace?.let { w ->
        // To retrieve cookies, the main thread is used: When multiple configurations are supported, WebTab.cookieManager() goes through the ProfileStore (marked as only called on the main thread),
        // And download is asked in the IO thread's interceptor; Network transmission and transaction placement are still in IO; only this query switches to the main thread.
        val cookies: (String) -> String? = { url -> runBlocking(Dispatchers.Main.immediate) { WebTab.cookieManager().getCookie(url) } }
        val downloads = WebDownloads(w.dir, w.gate, w.tree, NetProxy.shared.client(), cookies = cookies, scope = transfers)
        WebFiles(context, w.dir, downloads, w.gate, transfers)
    }

    val screen: WebScreen = WebScreen(pool, taskId, host, SystemClock::uptimeMillis, files, keptNow = keeper?.let { k -> { k.page.value } })

    /** The page left behind is under whose name (dialogue, runtime, original words); Take it at the end of the task. No page left when not given. */
    @Volatile var keepOrigin: (() -> KeptOrigin)? = null

    init {
        files?.let { f -> pool.downloadHandler = { tab, url, ua, cd, mime -> onDownload(f, tab, url, ua, cd, mime) } }
    }

    // Page-triggered download: http(s) directly retrieves, blob: reads the page script, data: directly decrypts; Ignore other things (such as intent:). Files are only saved, not opened.
    // For all three, first ask the name provided on the page link (<a download>): Download monitoring only includes the name in the response header, blob:/data: doesn't even have a response header
    private fun onDownload(f: WebFiles, tab: WebTab, url: String, ua: String, cd: String?, mime: String?) {
        val d = f.downloads
        val pageName: suspend () -> String? = { screen.downloadName(tab, url) }
        when {
            url.startsWith("http://", true) || url.startsWith("https://", true) -> {
                val referer = tab.view.url
                // If you can't connect due to TLS, the page uses the browser's network stack to retrieve it: only provide addresses with the same source as the current page
                val viaPage: (suspend (Long) -> Pair<ByteArray, String?>?)? = if (!sameOrigin(url, referer)) null else { max ->
                    (screen.readBlob(tab, url, max) as? PageScript.Blob.Ok)?.let { it.bytes to it.mime }
                }
                d.withPageName(pageName) { name -> d.start(url, ua, cd, mime, referer, name, viaPage) }
            }
            url.startsWith("blob:", true) -> d.withPageName(pageName) { name ->
                d.startFrom(url, cd, mime, name) { max ->
                    when (val b = screen.readBlob(tab, url, max)) {
                        is PageScript.Blob.Ok -> b.bytes to b.mime
                        is PageScript.Blob.Failed -> throw WebDownloads.BlobRefused(b.error)
                    }
                }
            }
            url.startsWith("data:", true) -> d.withPageName(pageName) { name -> d.dataUrl(url, cd, name) }
            else -> Log.i(TAG, "download with an unsupported address ignored")
        }
    }

    /** Both URLs share the same source (protocol, host, and port are all the same); One is not false. */
    private fun sameOrigin(a: String, b: String?): Boolean {
        fun origin(u: String?) = u?.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }
        val x = origin(a) ?: return false
        return x == origin(b)
    }

    /** Tags handed over to the user (in the process of takeover); Not null. */
    @Volatile private var handedTab: WebTab? = null

    /** The page is currently in the user's hands (taking over). */
    val handedOver: Boolean get() = handedTab != null

    /** Does this task have a current tag (the current tag is displayed on the webpage and is visible); Only when reading the webpage in the temporary backend tab, it does not appear. */
    val hasVisibleTab: Boolean get() = pool.current(taskId) != null

    /** The current tag is borrowed and viewed by the user (see [borrow]): it is not on the webpage display, picture-in-picture does not include the image. */
    val onBorrowedTab: Boolean get() = pool.current(taskId)?.let { pool.isExternal(it.id) } == true

    // ---------- Borrowed Tags ----------

    /**
     * Borrow the tag [tab] that the user is viewing on the browser page, and treat it as the current tag for this task (see [WebTabPool.attachExternal]); Life and death still belong to their original masters.
     * Cannot borrow (already closed, crashed) returns false. Main thread.
     */
    fun borrow(tab: WebTab): Boolean = pool.attachExternal(taskId, tab).also { if (it) Log.i(TAG, "task $taskId borrowed tab ${tab.id}") }

    /** Return the borrowed tag [tab] (task ended, user no longer gives it); It's not borrowed or unmoving. Main thread. */
    fun giveBack(tab: WebTab) {
        if (pool.detachExternal(tab.id)) Log.i(TAG, "task $taskId returned tab ${tab.id}")
    }

    /**
     * The borrowed tag was changed to [next] (the user's page opened or closed a pop-up window, so the visible tag became another one): return the original one, borrow the new one;
     * It turns out that the current tag is new too. Main thread.
     */
    fun swapBorrowed(prev: WebTab, next: WebTab) {
        val wasCurrent = pool.current(taskId) === prev
        giveBack(prev)
        if (wasCurrent || pool.current(taskId) == null) borrow(next)
    }

    /**
     * The user closes the browser page where the borrowed page is located, and the tag is assigned to this task ([adopt]): return the borrowed copy and accept the same WebView in the pool as a regular label.
     * Hang it on the webpage display and it runs normally, with page status (scrolling, forms, single-page application status) not lost; Close with other tags at the end of the quest. Cannot accept (already closed, crashed) returns false,
     * The caller destroys it themselves. Main thread.
     */
    fun adopt(tab: WebTab): Boolean {
        val wasCurrent = pool.current(taskId) === tab
        giveBack(tab)
        return pool.adopt(taskId, tab, current = wasCurrent).also { if (it) Log.i(TAG, "task $taskId adopted tab ${tab.id}") }
    }

    /**
     * Takeover: Lock the current tab and bring it to the takeover interface on the main screen. Returns false when there is no current tag or the interface cannot open.
     * [actions] Handed the buttons on the interface to the task (done, I finished it myself, cancel, set aside for now); [currentKey] is the task's current waiting number.
     */
    fun showForTakeover(reason: String, message: String?, waitKey: Int, actions: (WebHandover.Action) -> Unit, currentKey: () -> Int?): Boolean {
        val tab = pool.current(taskId) ?: return false
        pool.lock(tab.id)
        // The borrowed tag is already right in front of the user (browser page): don't move, lock it, wait for the user to handle it there and return it
        val shown = if (pool.isExternal(tab.id)) !tab.destroyed
            else WebHandover.show(context, tab, host, reason, message, waitKey, taskId, actions, currentKey)
        if (shown) handedTab = tab else pool.unlock(tab.id)
        // If human-machine authentication or access interception really blocks the task (hand it over to the user): the website where the task is located is recorded as having encountered interception
        if (shown && reason in SiteRegistry.CHALLENGE_KINDS) {
            tab.view.url?.takeIf { it.startsWith("http") }?.let(WebUrlPolicy::host)?.let { WebSites.registry(context).challenged(it, reason) }
        }
        return shown
    }

    /** Return: Exit the takeover interface, return tags to the backend and unlock; [loggedIn] When the page shows you are logged in, the website will be marked as logged in. Not in takeover is null. */
    fun returnFromTakeover(loggedIn: Boolean): HandoverActivity? {
        val tab = handedTab ?: return null
        handedTab = null
        if (pool.isExternal(tab.id)) {
            pool.unlock(tab.id)
            if (loggedIn && !tab.destroyed) LoginProbe.probe(tab) { host, state -> if (state == LoginState.SignedIn) WebSites.registry(context).markLoggedIn(host) }
            return HandoverActivity(borrowedTouches?.invoke(tab) ?: 0, tab.view.title?.takeIf { it.isNotBlank() })
        }
        val r = WebHandover.end(loggedIn, WebSites.registry(context), tab)
        pool.unlock(tab.id)
        return r
    }

    /** The user touched the borrowed tag a few times (the result was recorded when handed over after handover); The lending party gives the money. */
    @Volatile var borrowedTouches: ((WebTab) -> Int)? = null

    /**
     * Task ended: If the task is still taking over, retract it first, then turn off the task's tags and display. When the model is marked with web_keep_open over a page, that page along with this display is handed over to [keeper]
     * Leave it in the background and continue running (if displayed, it won't be turned off); If you can't hand it over (that page is already closed or collapsed), then close it all as usual.
     */
    fun close() {
        runCatching { returnFromTakeover(loggedIn = false) }.onFailure { UltronProLog.w(TAG, "takeover not returned cleanly", it) }
        // First, take the page you want to keep from the pool; when other tabs are closed, you won't hang other pages onto the display to override them
        val kept = runCatching { pool.closeKeeping(taskId, screen.keepMark?.tabId) }.onFailure { UltronProLog.w(TAG, "kept page not released", it) }.getOrNull()
        runCatching { pool.close() }
        val handed = kept != null && runCatching { handOff(kept) }.onFailure { UltronProLog.w(TAG, "kept page not handed off", it) }.getOrDefault(false)
        if (kept != null && !handed) runCatching { kept.destroy() }
        if (!handed) runCatching { host.close() }
        runCatching { files?.close() }
        transfers.cancel()
    }

    /** Give the remaining page to [keeper]; Accepted and returned true. */
    private fun handOff(tab: WebTab): Boolean {
        val k = keeper ?: return false
        val origin = keepOrigin?.invoke() ?: return false
        return k.keep(tab, host, origin) != null
    }

    companion object {
        private const val TAG = "UltronProWebStack"

        /** Each parallel subtask uses a backend browser, is created only the first time you navigate or read a website, and closes after finishing. */
        internal fun childPort(
            context: Context, childId: String, widthPx: Int, heightPx: Int, densityDpi: Int,
            resources: ResourceScope, assetLoaders: List<WebViewAssetLoader> = emptyList(),
        ): LazyWebPort = LazyWebPort {
            resources.acquire(Dispatchers.Main, WebStack::close) {
                create(context, childId, widthPx, heightPx, densityDpi, assetLoaders, keeper = null)
            }.screen
        }

        /** Build a single unit; If the system WebView cannot be created due to reasons such as being unavailable, it is thrown up, and the caller only provides the phone interface. Main thread call. */
        fun create(
            context: Context, taskId: String, widthPx: Int, heightPx: Int, densityDpi: Int,
            assetLoaders: List<WebViewAssetLoader> = emptyList(),
            workspace: Workspace? = null,
            keeper: PageKeeper? = WebOwner.of(context).pageKeeper,
        ): WebStack {
            val host = WebHost(context, widthPx, heightPx, densityDpi)
            return try {
                val pool = WebTabPool(context, host, assetLoaders = assetLoaders, registry = WebSites.registry(context))
                WebStack(context.applicationContext, taskId, host, pool, workspace, keeper)
            } catch (e: Exception) {
                host.close()
                throw e
            }
        }
    }
}
