package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewDatabase
import com.wangzan101.ultronpro.cap.web.DataUrl
import com.wangzan101.ultronpro.cap.web.LoginProbe
import com.wangzan101.ultronpro.cap.web.LoginState
import com.wangzan101.ultronpro.cap.web.PageScript
import com.wangzan101.ultronpro.cap.web.SiteRegistry
import com.wangzan101.ultronpro.cap.web.WebSites
import com.wangzan101.ultronpro.cap.web.WebTab
import com.wangzan101.ultronpro.core.cap.web.ExternalLink
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import com.wangzan101.ultronpro.core.screen.uistate.PageDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.IdentityHashMap
import java.util.UUID

/**
 * Browser page opens at this time. [desktop]: The label is on a computer page; [loginFor]: This is "Loging to ULTRON-PRO" for the site to log in
 * (Open as ULTRON-PRO service identity, see [BrowserIdentity]), normal browsing is null.
 */
data class BrowserPage(
    val url: String,
    val title: String,
    val progress: Int,
    val loading: Boolean,
    val canBack: Boolean,
    val canForward: Boolean,
    val desktop: Boolean = false,
    val loginFor: String? = null,
)

/** The file selection box of the web page popup in the user browser, which is selected for URI, is given only to the tab that initiated the request. */
class FilePickRequest(val tab: WebTab, val callback: ValueCallback<Array<Uri>>, val params: WebChromeClient.FileChooserParams) {
    val id: String = UUID.randomUUID().toString()
    @Volatile var started = false
}

/** One item in the tab list: [active] is the one you are looking at at the moment. */
data class BrowserTab(val id: String, val title: String, val url: String, val host: String?, val active: Boolean)

/** Full screen video: the view given by the web page and the callback it requires. */
class FullscreenVideo(val view: View, val callback: WebChromeClient.CustomViewCallback)

/** The web page wants to open an App and waits for the user to nod: when [appName] is null, more than one App can be connected; [store] means that the App to be installed has not been installed, so go to the App Store. Call [UserBrowser.answerAppLink] when answering. */
class AppLinkAsk(val id: Long, val appName: String?, val store: Boolean, internal val intent: Intent)

/** Search within the page: whether it is open, the words searched, how many places in total, and where it is now (all counted from 1). */
data class FindState(val active: Boolean = false, val query: String = "", val matches: Int = 0, val index: Int = 0)

/** The current matching sequence number given by WebView is counted from 0; the interface display is counted from 1, and it is 0 when there is no match. */
internal fun findMatchIndex(active: Int, matches: Int): Int =
    if (matches > 0) (active + 1).coerceIn(1, matches) else 0

/**
 * Users use their own browser (sidebar "browser"): a visible [WebTab], which shares the same web configuration (Cookie, WebSearch) as the Agent label.
 * If you log in here, you will also log in when ULTRON-PRO is working. Which version of the web page to use is determined by [BrowserIdentity]: the mobile version is usually the default, and it can be changed to the computer version by pressing the website.
 * The ULTRON-PRO version of the ULTRON-PRO business was taken when "Down to ULTRON-PRO" (on [modes]); the rules are only on this label (WebDevtools.setModePolicy), and the rules are only on this label
 * Agent tags are not affected.
 *
 * Do not enter the tag pool of any task, nor go through the takeover of [com.wangzan101.ultronpro.cap.web.WebHandover]: Agent tags and takeovers proceed as usual without affecting each other.
 * Labels are placed in the process: turning the screen, rebuilding the page, leaving the browser page and coming back are all the same WebViews that are used again, and are only closed when the user closes them. When there is more than one instance of the interface,
 * The browser page may have several places at the same time: where the view is hung and where it is left before leaving, see [PageHosts].
 * The environment of WebView is [MutableContextWrapper]: when it is hung on the interface, it is changed to that Activity (drop-down box, long press menu to get it), and when it is taken off, it is changed back to the App.
 * Go through [WebUrlPolicy.checkNavigable] before opening the page; the visited pages are recorded in [recent]; after the page stops, take a look at the login status and record it in the site registration form.
 * When the user asks about ULTRON-PRO on the page, the page he is looking at is lent to the task of that conversation. When the current web page label (see [loans]): the page is switched and the pop-up window is changed,
 * When the page is closed, the task is handed over to the task for continued use and not destroyed; when the user touches the page ([userTouched]), the task is notified.
 * Only called on the main thread.
 */
class UserBrowser private constructor(private val app: Context) {
    val sites: SiteRegistry = WebSites.registry(app)
    private val dir = File(app.filesDir, "web")
    val recent = RecentPages(dir)
    val favorites = BrowserFavorites(dir)
    val bookmarks = PageBookmarks(dir)
    val looks = SiteLooks(dir)
    /** User browser download: leave it to the system to download, and ask the system for the list. */
    val downloads = BrowserDownloads(app, dir)
    /** The search engine used for the start page and address bar; users can change it on the start page or add it themselves. */
    val searchEngine = SearchEngineStore(dir)
    private val modes = UserSiteModes(dir)
    /** The page being looked at is loaned to the task (see [PageLoans]). */
    val loans = PageLoans<WebTab>()
    /** Tag number: Each one is different (the page and its pop-up window may be lent to the same task one after another). */
    private var tabCount = 0

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wrapper = MutableContextWrapper(app)
    /** Ordinary tab (the pop-up window is not inside), in the order of opening. */
    private val openTabs = ArrayList<WebTab>()
    private var tab: WebTab? = null
        set(value) {
            if (field !== value) denyPendingPermissions()
            field = value
        }
    /** The window that pops up on the page (it is also a tab in [openTabs]) → open the page it is on. Return to that page when the pop-up window is closed. */
    private val openers = IdentityHashMap<WebTab, WebTab>()
    private val hosts = PageHosts<ViewGroup, Context>()
    /** Each label is "Loging to ULTRON-PRO" website; it is usually viewed as null. */
    private val loginFor = HashMap<WebTab, String?>()
    /** Respective login detection task for each tag. */
    private val probes = HashMap<WebTab, Runnable>()
    /** The unfinished local (blob:, data:) download of each tag at the moment; the tags are canceled when they are turned off, replaced, and handed over to the task. */
    private val localDownloads = IdentityHashMap<WebTab, MutableSet<Job>>()
    /** Each tag reads blob: and the page script used to get the download name (only the part needed for downloading is installed); the tag is registered when it is created, starting from the first page. */
    private val scripts = IdentityHashMap<WebTab, PageScript>()
    /** There are at most this many local downloads being read at the same time: each one can be passed through the memory once at most [PageDownloads.MAX_BYTES], and they will not be filled together. */
    private val localSlots = Semaphore(LOCAL_DOWNLOAD_SLOTS)

    private val _page = MutableStateFlow<BrowserPage?>(null)
    /** When null, there is no open web page (show the start page). */
    val page: StateFlow<BrowserPage?> = _page.asStateFlow()

    private val _tabs = MutableStateFlow<List<BrowserTab>>(emptyList())
    /** Open common tabs, in order of opening; [BrowserTab.active] is the one you are looking at. */
    val tabs: StateFlow<List<BrowserTab>> = _tabs.asStateFlow()

    private val _find = MutableStateFlow(FindState())
    /** The state of the page search; [FindState.active] = false when closed. */
    val find: StateFlow<FindState> = _find.asStateFlow()

    private val _fullscreen = MutableStateFlow<FullscreenVideo?>(null)
    /** The video being played in full screen; null if not. */
    val fullscreen: StateFlow<FullscreenVideo?> = _fullscreen.asStateFlow()

    private val _dialog = MutableStateFlow<PageDialog?>(null)
    /** The page pops up and waits for the user to reply. */
    val dialog: StateFlow<PageDialog?> = _dialog.asStateFlow()

    private val _appLink = MutableStateFlow<AppLinkAsk?>(null)
    /** The App you want to open on the web page, waiting for the user to answer; see [AppLinks]. */
    val appLink: StateFlow<AppLinkAsk?> = _appLink.asStateFlow()
    private var appLinkIds = 0L

    private val _notice = MutableStateFlow<String?>(null)
    /** A reminder to the user (something was blocked, the page crashed); call [noticeShown] after display. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _filePick = MutableStateFlow<FilePickRequest?>(null)
    /** To select a file on a web page, wait for the interface to pop up the system selector; after selecting, call [answerFileChooser]. */
    val filePick: StateFlow<FilePickRequest?> = _filePick.asStateFlow()

    private val mediaPermissions = BrowserPermissionRequests<PermissionRequest>()
    /** If the web page requires a camera, microphone, etc., wait for the interface to ask the user; adjust [answerPagePermission] when answering. */
    internal val pagePermission = mediaPermissions.pending

    private val locationPermissions = BrowserPermissionRequests<GeolocationPermissions.Callback>()
    /** To locate the web page, wait for the interface to ask the user; call [answerGeolocation] when answering. */
    internal val geoPermission = locationPermissions.pending

    /** The system selector is back: return the web page; cancel (empty) and return null. */
    fun answerFileChooser(id: String, uris: List<Uri>?) {
        val r = _filePick.takeFileRequest(id, FilePickRequest::id) ?: return
        r.callback.onReceiveValue(uris?.takeIf { tab === r.tab && it.isNotEmpty() }?.toTypedArray())
    }

    /** The user agrees or refuses to use the camera and microphone on the web page. */
    fun answerPagePermission(id: String, grant: Boolean) {
        val request = mediaPermissions.take(id)?.value ?: return
        if (grant) {
            // Only cameras and microphones, MIDI, protected media
            val allowed = request.resources
                .filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE || it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }
                .toTypedArray()
            request.grant(allowed)
        } else {
            request.deny()
        }
    }

    /** The user agrees or rejects positioning for web pages. */
    fun answerGeolocation(id: String, grant: Boolean) {
        val r = locationPermissions.take(id) ?: return
        r.value.invoke(r.origin, grant, false)
    }

    private fun answerPendingRequests() {
        _filePick.value?.callback?.onReceiveValue(null)
        _filePick.value = null
        denyPendingPermissions()
    }

    private fun denyPendingPermissions() {
        pagePermission.value?.let { answerPagePermission(it.id, false) }
        geoPermission.value?.let { answerGeolocation(it.id, false) }
    }

    /**
     * Open a sentence in the address bar or search box (see [AddressInput]). The reason why it is returned to the user when it cannot be opened, and the current page is not moved.
     */
    fun submit(input: String): String? {
        val url = AddressInput.resolve(input, searchEngine.choices.value.selected) ?: return null
        return open(url)
    }

    /** Open the URL for normal browsing; return the reason when it cannot be opened. Links to jump to the App (such as weixin:// entered in the address bar) are handled the same as those clicked on the page. */
    fun open(url: String): String? {
        WebUrlPolicy.external(url)?.let { appLink(it); return null }
        return load(url, null)
    }

    /** Link to jump to App: If there is an App, ask the user, if not, open the backup URL provided by the website, if not, tell the user (see [AppLinks]). */
    private fun appLink(link: ExternalLink) {
        when (val p = AppLinks.plan(app, link)) {
            is AppLinks.Plan.Ask -> _appLink.value = AppLinkAsk(++appLinkIds, p.appName, p.store, p.intent)
            is AppLinks.Plan.Fallback -> load(p.url, null)
            AppLinks.Plan.None -> _notice.value = tr(R.string.browser_app_link_none)
        }
    }

    /** Answer [appLink]:[open] is handed to the system to open when it is true. */
    fun answerAppLink(id: Long, open: Boolean) {
        val ask = _appLink.value?.takeIf { it.id == id } ?: return
        _appLink.value = null
        if (!open) return
        try {
            wrapper.startActivity(Intent(ask.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            UltronProLog.w(TAG, "app link failed", e)
            _notice.value = tr(R.string.browser_app_link_none)
        }
    }

    /** Open a page in a new tab; when [select] is false, it stays in the background and does not switch to it. [login] is the same as [load]. The reason is returned when it cannot be opened. */
    fun openInNewTab(url: String, select: Boolean, login: String? = null): String? {
        refusal(url)?.let { return it }
        val prev = tab
        newTab()
        val error = load(url, login)
        if (error != null) {
            tab?.let { closeTab(it.id) }
            prev?.let { selectTab(it.id) }
            return error
        }
        if (!select && prev != null) selectTab(prev.id)
        return null
    }

    /**
     * Opens the common website: Unlogged-in "To ULTRON-PRO Login" and opens it in the version of the ULTRON-PRO business.
     * When viewing the web page at the moment, open it in a new tab (when ULTRON-PRO asks the user to log in, it does not change the page the user is viewing); use this empty tab on the start page.
     */
    fun openFavorite(site: FavoriteSite): String? {
        val url = "https://${site.host}/"
        val login = site.host.takeIf { BrowserIdentity.loginFlow(site) }
        return if (_page.value == null) load(url, login) else openInNewTab(url, select = true, login = login)
    }

    /**
     * Current website to computer version([desktop])Or switch back to the phone version.,Remember.,Next time, too.;No more "give" UltronPro The blog posts a video of the event.
     * Reopen the current page with a new version.
     */
    fun setDesktop(desktop: Boolean) {
        val t = tab ?: return
        val url = currentUrl() ?: return
        val host = WebUrlPolicy.host(url) ?: return
        modes.set(host, desktop)
        loginFor[t] = null
        navigate(t, url)
    }

    /** The website that is to log in to ULTRON-PRO is to be accessed at this time; it is usually viewed as null. It is only called on the main line. */
    fun loginHost(): String? = tab?.let { loginFor[it] }

    /**
     * "Loging ULTRON-PRO" is marked "logged in": look at the page. When you see that you have not yet entered, you hint when you see that you are already on the login, or when you do not see it (in the words of the user of the letter),
     * Mark this website as logged in and return to the start page. If the page is still loading and cannot be viewed, wait for [CONFIRM_WAIT_MS] and then press the button.
     */
    fun confirmLogin() {
        val t = tab ?: return
        val site = loginFor[t] ?: return
        var done = false
        fun finish(state: LoginState) {
            if (done || t !== tab || t.destroyed) return
            done = true
            if (state == LoginState.SignedOut) {
                _notice.value = tr(R.string.browser_not_logged_in)
                return
            }
            sites.markLoggedIn(site)
            currentUrl()?.let(WebUrlPolicy::host)?.takeIf { it != site && BrowserFavorites.siteKey(it) == BrowserFavorites.siteKey(site) }?.let(sites::markLoggedIn)
            WebTab.cookieManager().flush()
            Log.i(TAG, "browser login confirmed for $site ($state)")
            _notice.value = LOGGED_IN_NOTICE
            closeActiveTab()
        }
        val timeout = Runnable { finish(LoginState.Unknown) }
        main.postDelayed(timeout, CONFIRM_WAIT_MS)
        LoginProbe.probe(t) { _, state ->
            main.post {
                main.removeCallbacks(timeout)
                finish(state)
            }
        }
    }

    private fun load(url: String, login: String?): String? {
        refusal(url)?.let { return it }
        stopFind()
        val t = tab ?: newTopTab()
        loginFor[t] = login
        _page.value = BrowserPage(url, "", 0, true, false, false, desktop = !t.devtools.isMobile(t), loginFor = login)
        navigate(t, url)
        return null
    }

    private fun navigate(t: WebTab, url: String) {
        scope.launch {
            // Like the Agent label: replace desktop or mobile version settings with simulations before navigation according to the label rule (for a few minutes at most)
            t.devtools.beforeLoad(t, url)
            if (!t.destroyed) t.view.loadUrl(url)
        }
    }

    private fun currentUrl(): String? = tab?.view?.url?.takeIf { it.startsWith("http") } ?: _page.value?.url

    fun back() { tab?.view?.takeIf { it.canGoBack() }?.goBack() }
    fun forward() { tab?.view?.takeIf { it.canGoForward() }?.goForward() }
    fun reload() { tab?.view?.reload() }
    fun stop() {
        tab?.view?.stopLoading()
        refresh()
    }

    /**
     * System return key: Go back if the webpage can go back; when it cannot, this page will be a pop-up window of the page. The page that opened it is still there, so close it and return to that page. Both of these return true (the return key is used).
     * Returns false if neither, the caller leaves the browser page and the tab remains; [closeTab] is true (this page is opened from a link elsewhere in the App) or when it is an empty tab on the start page.
     * Close the current tab before leaving.
     */
    fun systemBack(closeTab: Boolean): Boolean {
        val v = tab?.view ?: return false
        if (v.canGoBack()) {
            v.goBack()
            return true
        }
        val t = tab!!
        if (openers[t]?.let { it in openTabs } == true) {
            this.closeTab(t.id)
            return true
        }
        if (closeTab || _page.value == null) closeActiveTab()
        return false
    }

    /**
     * The last browser page is left (not rotated): all the tabs are left, come back and read again, and remove the view first; the request to wait for the interface to reply (select files, permissions) is invalid,
     * Search within the page, collapse the full screen, and pause the video and audio playing in the remaining tabs. The page lent to the task is handed over to the task for continued use (just like the user closing it, the task must be linked to its own web page display before the task can continue to operate),
     * If you accept the task, take it from here; if you cannot accept it, leave it here.
     */
    private fun leave() {
        answerPendingRequests()
        stopFind()
        clearFullscreen()
        loans.current?.tab?.let { lent -> if (loans.closing(lent)) takeAway(lent) }
        loans.withdraw()
        // Keep the tag and keep the sound on the web page: there's no place to turn it off after leaving the browser page (#1251 was destroyed with the tags, the sound stopped)
        (listOfNotNull(tab) + openTabs).distinct().forEach { it.pauseMedia() }
        showActive()
        publishTabs()
    }

    /** Tag [t] has been handed over to the task: take it from here (the pop-up window returns to the page where it was opened, and the normal tag is changed to the next one). */
    private fun takeAway(t: WebTab) {
        loginFor.remove(t)
        probes.remove(t)?.let(main::removeCallbacks)
        release(t)
        handedOff(t)
        val index = openTabs.indexOf(t)
        if (index < 0) return
        val next = unlink(t, index)
        if (t === tab) tab = next
    }

    /** Remove [t] from the tag list (in [index]), forget its relationship with the pop-up window; return it to the tag it should be changed to when it is the page it is looking at: the page it is opened on, or the one next to it. */
    private fun unlink(t: WebTab, index: Int): WebTab? {
        openTabs.removeAt(index)
        val back = openers.remove(t)?.takeIf { it in openTabs }
        openers.entries.removeAll { it.value === t }
        return back ?: openTabs.getOrNull(index) ?: openTabs.lastOrNull()
    }

    /** Open an empty tab and display the start page. */
    fun newTab() {
        stopFind()
        clearFullscreen()
        newTopTab()
        _page.value = null
        _dialog.value = null
    }

    /** Change to tag [id]; cannot be found and does not move. */
    fun selectTab(id: String) {
        val target = openTabs.firstOrNull { it.id == id } ?: return
        if (target === tab) return
        stopFind()
        exitFullscreen()
        val prev = tab
        if (prev != null && loans.closing(prev)) takeAway(prev)
        tab = target
        showActive()
        publishTabs()
    }

    /** Close the label [id]; if it is closed, you can change it to the one next to it. If it is not closed, go back to the home page. */
    fun closeTab(id: String) {
        val t = openTabs.firstOrNull { it.id == id } ?: return
        if (t === tab) denyPendingPermissions()
        // Close the pop-up window: return to the page where it was opened; close the page where the pop-up window was opened: the pop-up window remains and becomes a normal tab
        val next = unlink(t, openTabs.indexOf(t))
        loginFor.remove(t)
        probes.remove(t)?.let(main::removeCallbacks)
        release(t)
        // Only the tag that / looks at is loaned out of logic; closing backstage labels should not invalidate the one that the current page promised to borrow
        val handed = if (t === tab || loans.current?.tab === t) loans.closing(t) else false
        if (!handed) t.destroy() else handedOff(t)
        if (t === tab) {
            stopFind()
            clearFullscreen()
            tab = next
            if (tab == null) {
                _page.value = null
                _dialog.value = null
                wrapper.baseContext = app
            } else {
                showActive()
            }
        }
        publishTabs()
    }

    /** Close the tab you are looking at (if it is a pop-up window, return to the page where it was opened). */
    fun closeActiveTab() {
        tab?.let { closeTab(it.id) } ?: run {
            _page.value = null
            publishTabs()
        }
    }

    private fun newTopTab(): WebTab = createTab().also {
        openTabs += it
        tab = it
        loginFor[it] = null
        place()
        publishTabs()
    }

    private fun publishTabs() {
        val active = tab
        _tabs.value = openTabs.map { t ->
            val url = t.view.url?.takeIf { it.startsWith("http") }.orEmpty()
            val title = t.view.title?.takeIf { it.isNotBlank() && it != url } ?: url
            BrowserTab(t.id, title, url, WebUrlPolicy.host(url), t === active)
        }
    }

    /** Hang the tab you are looking at on the interface; open a new tab that has not yet been loaded and return to the start page. */
    private fun showActive() {
        val t = tab ?: run {
            _page.value = null
            return
        }
        place()
        val url = t.view.url
        if (url == null || url.isEmpty() || url == "about:blank") _page.value = null else refresh()
        _dialog.value = t.dialogs.current
    }

    // ---------- Search within page ----------

    /** Open the search bar within the page. */
    fun startFind() {
        if (tab == null) return
        _find.value = FindState(active = true)
    }

    fun setFindQuery(query: String) {
        val v = tab?.view ?: return
        val q = query.trim()
        if (q.isEmpty()) {
            v.clearMatches()
            _find.value = FindState(active = true)
        } else {
            v.findAllAsync(q)
            _find.value = FindState(active = true, query = query, matches = 0, index = 0)
        }
    }

    fun findNext(forward: Boolean) {
        tab?.view?.findNext(forward)
    }

    fun stopFind() {
        tab?.view?.clearMatches()
        _find.value = FindState()
    }

    // ---------- Full screen video ----------

    /** Exit full screen and allow the web page to resume inline playback. */
    fun exitFullscreen() {
        val f = _fullscreen.value ?: return
        _fullscreen.value = null
        f.callback.onCustomViewHidden()
    }

    private fun clearFullscreen() {
        val f = _fullscreen.value ?: return
        _fullscreen.value = null
        (f.view.parent as? ViewGroup)?.removeView(f.view)
    }

    // ---------- Clear browsing data ----------

    /** Clear the selected browsing data. Website data is logged out of all websites, including those used by ULTRON-PRO. */
    fun clearBrowsingData(history: Boolean, siteData: Boolean, cache: Boolean) {
        if (history) recent.clear()
        if (siteData) {
            runCatching {
                WebTab.cookieManager().removeAllCookies(null)
                WebTab.cookieManager().flush()
                WebTab.webStorage().deleteAllData()
                WebViewDatabase.getInstance(app).clearHttpAuthUsernamePassword()
                sites.clear()
            }
            loginFor.keys.forEach { loginFor[it] = null }
            refresh()
        }
        // Cache entire web configuration shared: with an open tab, clear it, and not open (from set page clear) on a temporary basis
        if (cache) WebSites.clearCache(app, listOfNotNull(tab?.view) + openTabs.map { it.view })
    }

    //The label handed over to the task: it is no longer here (the view has been hung from the task to its web page display), the environment is changed back to App (no interface is left)
    private fun handedOff(t: WebTab) {
        wrapper.baseContext = app
        Log.i(TAG, "browser page ${t.id} handed to the task that borrowed it")
    }

    // ---------- Ask ULTRON-PRO on this page ----------

    /** The page you are looking at at the moment (for ULTRON-PRO instructions); web pages that are not open are null. */
    fun pageInfo(): com.wangzan101.ultronpro.core.agent.AttachedPage.Page? {
        val url = currentUrl()?.takeIf { it.startsWith("http") } ?: return null
        val title = tab?.view?.title?.takeIf { it != url }.orEmpty().ifEmpty { _page.value?.title.orEmpty() }
        return com.wangzan101.ultronpro.core.agent.AttachedPage.Page(url, title)
    }

    /** Read the word selected by the user on the page and hand it to [onText] (null if not selected or cannot be read). */
    fun readSelection(onText: (String?) -> Unit) {
        val t = tab ?: return onText(null)
        t.view.evaluateJavascript(SELECTION_SCRIPT) { raw ->
            val text = runCatching { org.json.JSONArray("[$raw]").optString(0) }.getOrNull()
            onText(text?.takeIf { raw != "null" && it.isNotBlank() })
        }
    }

    /** The user asked on this page, and the page is lent to the conversation [conversationId] to run the next task. */
    fun lend(conversationId: String) = loans.offer(conversationId)

    /** The task [runKey] of the conversation [conversationId] is to retrieve the page that has been lent to it when it starts running; it is null when it has not been agreed, the page is gone, or it has been lent. */
    fun claim(conversationId: String, runKey: String): PageLoans.Loan<WebTab>? =
        loans.claim(conversationId, runKey, tab?.takeIf { !it.destroyed && !it.crashed })

    /** The user touched the page he was looking at (a real touch, not an input sent by ULTRON-PRO itself). */
    fun userTouched() {
        tab?.let(loans::touched)
    }

    /** Answer the page pop-up box. */
    fun answerDialog(accept: Boolean, text: String?) {
        tab?.dialogs?.answer(accept, text)
        _dialog.value = tab?.dialogs?.current
    }

    fun noticeShown() {
        _notice.value = null
    }

    /** The location to be used for a browser page (on an instance of the interface); handed over to [openHost], [setContainer], [hostStarted], [closeHost]. */
    fun newHost(activity: Context): PageHosts.Host<ViewGroup, Context> = PageHosts.Host(activity)

    /** This enters the browser page. */
    fun openHost(host: PageHosts.Host<ViewGroup, Context>) {
        hosts.open(host)
        place()
    }

    /** This is back to the front desk: the web view is hung here. */
    fun hostStarted(host: PageHosts.Host<ViewGroup, Context>) {
        hosts.started(host)
        place()
    }

    /** The container left for the web page here is ([container]) or missing (null). */
    fun setContainer(host: PageHosts.Host<ViewGroup, Context>, container: ViewGroup?) {
        val old = host.container
        hosts.setContainer(host, container)
        if (old !== container) old?.removeAllViews()
        place()
    }

    /**
     * This location leaves the browser page. It is considered as leaving when it is the last place and it is not a screen rotation ([keepPage] is false) ([leave]: the label is kept and the view is removed);
     * When it is not the last place, the web page is left elsewhere (the view is changed to another place).
     */
    fun closeHost(host: PageHosts.Host<ViewGroup, Context>, keepPage: Boolean) {
        host.container?.removeAllViews()
        if (hosts.close(host) && !keepPage) leave() else place()
    }

    /**
     * Hang the web view to the place where it should be hung ([PageHosts.target]), and the environment will be changed to the interface of that place; when there is no place to hang it, take it off, and the environment will be changed back to App
     * (Old interface is not retained).
     */
    private fun place() {
        val v = tab?.view
        val target = hosts.target()
        val container = target?.container
        if (v == null || container == null) {
            v?.let { (it.parent as? ViewGroup)?.removeView(it) }
            wrapper.baseContext = app
            return
        }
        if (v.parent === container) return
        (v.parent as? ViewGroup)?.removeView(v)
        wrapper.baseContext = target.activity
        container.addView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun refusal(url: String): String? {
        WebUrlPolicy.checkNavigable(url) ?: return null
        return if (WebUrlPolicy.external(url) != null) tr(R.string.browser_external_link) else tr(R.string.browser_bad_scheme)
    }

    private fun createTab(): WebTab = WebTab(wrapper, "browser${++tabCount}", OWNER).also { t ->
        t.view.settings.apply {
            builtInZoomControls = true
            displayZoomControls = false
        }
        // See and see for yourself: the computer version is not gonna be scaled up, so it can zoom in on both fingers
        t.devtools.setHandOperated(t)
        t.devtools.setModePolicy(t) { host ->
            BrowserIdentity.mobile(loginForUltronPro = loginFor[t] != null, agentMobile = t.devtools.agentWantsMobile(host), userDesktop = modes.isDesktop(host))
        }
        t.view.setFindListener { active, matches, _ ->
            if (t === tab) {
                // activeMatchOrdinal counts from 0; the interface displays counting from 1, and displays 0 when it is 0
                _find.value = _find.value.copy(
                    matches = matches.coerceAtLeast(0),
                    index = findMatchIndex(active, matches),
                )
            }
        }
        t.listener = listener
        scripts[t] = PageScript(t, downloadsOnly = true).also { it.registerDocumentStart() }
    }

    private fun refresh() {
        val t = tab ?: return
        val v = t.view
        val url = v.url?.takeIf { it.isNotEmpty() && it != "about:blank" } ?: _page.value?.url ?: return
        _page.value = BrowserPage(
            url, v.title.orEmpty().takeIf { it != url }.orEmpty(), t.progress, t.loading, v.canGoBack(), v.canGoForward(),
            desktop = !t.devtools.isMobile(t), loginFor = loginFor[t],
        )
    }

    private val listener = object : WebTab.Listener {
        override fun onPageChanged(tab: WebTab) {
            publishTabs()
            val url = tab.view.url
            if (url != null && url.startsWith("http")) tab.view.title?.let { recent.retitle(url, it) }
            if (tab === this@UserBrowser.tab) refresh()
        }

        /** The main document starts to change pages: the unfinished blobs on this page:/data: download do not need to be read anymore. */
        override fun onNavigationStarted(tab: WebTab) {
            cancelLocalDownloads(tab)
        }
        override fun onPageFinished(tab: WebTab) {
            publishTabs()
            val url = tab.view.url ?: return
            if (!url.startsWith("http")) return
            recent.add(url, tab.view.title?.takeIf { it != url })
            bookmarks.retitle(url, tab.view.title.orEmpty())
            WebTab.cookieManager().flush()
            readName(tab, url)
            scheduleProbe(tab, 0)
            if (tab === this@UserBrowser.tab) refresh()
        }

        override fun onIcon(tab: WebTab, icon: Bitmap) {
            val host = tab.view.url?.takeIf { it.startsWith("http") }?.let(WebUrlPolicy::host) ?: return
            if (icon.width < MIN_ICON_PX || icon.height < MIN_ICON_PX) return
            val side = minOf(maxOf(icon.width, icon.height), MAX_ICON_PX)
            val scaled = runCatching { Bitmap.createScaledBitmap(icon, side, side, true) }.getOrNull() ?: return
            scope.launch {
                val targets = looks.iconTargets(host)
                val saved = withContext(Dispatchers.IO) {
                    targets.filter { h ->
                        runCatching {
                            val f = looks.iconFile(h)
                            f.parentFile?.mkdirs()
                            f.outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        }.getOrDefault(false)
                    }
                }
                saved.forEach(looks::iconSaved)
            }
        }

        /** The user needs to select the file for this label: leave it to the interface to pop up the system selector. */
        override fun onFileChooser(tab: WebTab, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
            if (tab !== this@UserBrowser.tab) return false
            val previous = _filePick.value
            _filePick.value = FilePickRequest(tab, callback, params)
            previous?.callback?.onReceiveValue(null)
            return true
        }

        /** The label that the user sees requires a camera, microphone, etc.: leave it to the interface and ask the user. */
        override fun onPermissionRequest(tab: WebTab, request: PermissionRequest): Boolean {
            if (tab !== this@UserBrowser.tab) return false
            // Cameras and microphones only; MIDI, protected media, as usual
            if (request.resources.none { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE || it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }) return false
            mediaPermissions.replace(request.origin.toString(), request)?.value?.deny()
            return true
        }

        override fun onPermissionRequestCanceled(tab: WebTab, request: PermissionRequest) {
            pagePermission.value?.takeIf { it.value === request }?.let { mediaPermissions.take(it.id) }
        }

        /** The label that the user sees needs to be positioned: leave it to the interface and ask the user. */
        override fun onGeolocationRequest(tab: WebTab, origin: String?, callback: GeolocationPermissions.Callback): Boolean {
            if (tab !== this@UserBrowser.tab || origin.isNullOrBlank()) return false
            geoPermission.value?.let { answerGeolocation(it.id, false) }
            locationPermissions.replace(origin, callback)
            return true
        }

        override fun onGeolocationPermissionsHidePrompt(tab: WebTab) {
            if (tab === this@UserBrowser.tab) geoPermission.value?.let { locationPermissions.take(it.id) }
        }

        override fun onDialog(tab: WebTab) {
            if (tab === this@UserBrowser.tab) _dialog.value = tab.dialogs.current
        }

        override fun onFullscreen(tab: WebTab, view: View, callback: WebChromeClient.CustomViewCallback): Boolean {
            if (tab !== this@UserBrowser.tab) return false
            clearFullscreen()
            _fullscreen.value = FullscreenVideo(view, callback)
            return true
        }

        override fun onExitFullscreen(tab: WebTab) {
            if (tab === this@UserBrowser.tab) clearFullscreen()
        }

        override fun onExternalLink(tab: WebTab, link: ExternalLink) {
            if (tab !== this@UserBrowser.tab) return
            // The page loaned to ULTRON-PRO takes the Agent rule: no jump
            if (loans.current?.tab === tab) _notice.value = tr(R.string.browser_blocked_app_link) else appLink(link)
        }

        /** Download triggered by the page itself: http(s) is handed over to the system for download (or downloaded by the application with cookies); blob: let the page be read; data: directly interpreted. */
        override fun onDownload(tab: WebTab, url: String, userAgent: String, contentDisposition: String?, mime: String?) {
            // Protocol name is unified and then split: Type of sentence, Cookie, system download with the same address
            val target = PageDownloads.normalized(url)
            val kind = PageDownloads.kind(target) ?: run {
                if (tab === this@UserBrowser.tab) _notice.value = tr(R.string.browser_download_failed_start)
                return
            }
            // Local readings are hung up before the co-run is cancelled: before the record is closed, leaving a useless record
            val job = if (kind == PageDownloads.Kind.WEB) null else {
                scope.launch(start = CoroutineStart.LAZY) {
                    localSlots.withPermit {
                        val saved = try {
                            localSave(tab, kind, target, contentDisposition, mime)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            UltronProLog.w(TAG, "download failed", e)
                            PageDownloads.LocalSave(null)
                        }
                        noticeFor(tab, saved)
                    }
                }.also { localDownloads.getOrPut(tab) { mutableSetOf() }.add(it) }
            }
            if (job != null) {
                job.invokeOnCompletion {
                    main.post { settled(tab, job) }
                }
                job.start()
                return
            }
            scope.launch {
                val saved = try {
                    PageDownloads.LocalSave(withContext(Dispatchers.IO) { downloads.enqueue(target, userAgent, contentDisposition, mime) })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    UltronProLog.w(TAG, "download failed", e)
                    PageDownloads.LocalSave(null)
                }
                noticeFor(tab, saved)
            }
        }

        override fun onCrashed(tab: WebTab) {
            // Destroyed outside of callback
            main.post {
                closeTab(tab.id)
                _notice.value = tr(R.string.browser_crashed)
            }
        }

        /**
         * If the page needs to open a new window (target=_blank, window.open): only the ones clicked by the user will be recognized. The new window is a new tab next to the current page in the tab list, switch to it;
         * The window can be opened again. The page that opens it is kept ([openers]) "Book in third-party accounts" and then log in to return the result to the page that opened it
         * When the page is gone, it stops at a white screen. When the pop-up window closes itself, or when there is no way out of the pop-up window, return to the page on which it was opened.
         */
        override fun onCreateWindow(tab: WebTab, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture || tab !== this@UserBrowser.tab) return false
            val at = openTabs.indexOf(tab)
            if (at < 0) return false
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            stopFind()
            exitFullscreen()
            val popup = createTab()
            transport.webView = popup.view
            resultMsg.sendToTarget()
            (tab.view.parent as? ViewGroup)?.removeView(tab.view)
            openTabs.add(at + 1, popup)
            openers[popup] = tab
            loginFor[popup] = null
            this@UserBrowser.tab = popup
            place()
            // The one lent to the task is the visible one: then replace it with the pop-up window
            loans.swapped(tab, popup)
            publishTabs()
            return true
        }

        override fun onCloseWindow(tab: WebTab) {
            // Off-Range
            main.post { closeTab(tab.id) }
        }
    }

    /**
     * Read a local (blob:, data:) download and save; when the label is closed, the main document is changed, or the task is handed over during this period,
     * When you come back from the reading step and find that the tag has been invalidated, you will not save it (cancellation has been issued by [cancelLocalDownloads]).
     */
    private suspend fun localSave(
        tab: WebTab, kind: PageDownloads.Kind, url: String, contentDisposition: String?, mime: String?,
    ): PageDownloads.LocalSave = coroutineScope {
        val script = scripts[tab] ?: return@coroutineScope PageDownloads.LocalSave(null)
        // blob: Start reading first and name at the same time: do not delay reading for naming
        val read = if (kind == PageDownloads.Kind.BLOB) async { script.readBlob(url, PageDownloads.MAX_BYTES) } else null
        val pageName = script.downloadName(url)
        if (tab.destroyed || tab.crashed) return@coroutineScope PageDownloads.LocalSave(null).also { read?.cancel() }
        when (kind) {
            PageDownloads.Kind.DATA -> downloads.saveDataUrl(url, contentDisposition, pageName)
            PageDownloads.Kind.BLOB -> when (val r = read!!.await()) {
                is PageScript.Blob.Ok -> downloads.saveBytes(r.bytes, contentDisposition, pageName, r.mime ?: mime)
                is PageScript.Blob.Failed -> PageDownloads.LocalSave(null, tooLarge = r.error == DataUrl.TOO_LARGE)
            }
            PageDownloads.Kind.WEB -> PageDownloads.LocalSave(null)
        }
    }

    /** The prompt only falls when the tag that initiated the download is still being viewed, so as not to be linked to other tags. */
    private fun noticeFor(tab: WebTab, saved: PageDownloads.LocalSave) {
        if (tab !== this.tab) return
        _notice.value = when {
            saved.name != null -> tr(R.string.browser_download_started, saved.name)
            saved.tooLarge -> tr(R.string.browser_download_too_large)
            else -> tr(R.string.browser_download_failed_start)
        }
    }

    /** After the local download is completed (completed, failed or canceled), remove its record under the [tab] name. */
    private fun settled(tab: WebTab, job: Job) {
        val jobs = localDownloads[tab] ?: return
        jobs -= job
        if (jobs.isEmpty()) localDownloads.remove(tab)
    }

    /** When the label is closed, the main document is changed, or a task is handed over: cancel its unfinished local reading, do not read it in the background, and do not save it again. */
    private fun cancelLocalDownloads(t: WebTab) {
        localDownloads.remove(t)?.forEach { it.cancel() }
    }

    /** Tag no longer returns here (closed, handed over to task): cancel local download, discard its page script. */
    private fun release(t: WebTab) {
        cancelLocalDownloads(t)
        scripts.remove(t)
    }

    /**
     * Most of the page scripts draw the account area after loading: stop for a while and then check the login status; wait again while it is loading or the address has changed, at most a few times.
     * Some websites in the registration form can be recorded or deleted according to the ones seen; those that do not exist can only be recorded when logged in (the user has logged in to a new website here).
     */
    private fun scheduleProbe(t: WebTab, attempt: Int) {
        probes.remove(t)?.let(main::removeCallbacks)
        val urlThen = t.view.url
        val run = Runnable {
            probes.remove(t)
            if (t.destroyed || (t !in openTabs && t !== tab)) return@Runnable
            if (t.loading || t.view.url != urlThen) {
                if (attempt < PROBE_RETRIES) scheduleProbe(t, attempt + 1)
                return@Runnable
            }
            LoginProbe.probe(t) { host, state ->
                val known = sites.list().any { it.host == host }
                val login = loginFor[t]
                val wasIn = login != null && BrowserFavorites.loggedIn(sites.list(), login)
                when {
                    known -> sites.loginObserved(host, state)
                    state == LoginState.SignedIn -> sites.markLoggedIn(host)
                    else -> Unit
                }
                // When you log in to ULTRON-PRO, you see it's login: tell the user
                if (login != null && !wasIn && state == LoginState.SignedIn && BrowserFavorites.siteKey(host) == BrowserFavorites.siteKey(login)) {
                    _notice.value = LOGGED_IN_NOTICE
                }
                Log.i(TAG, "browser login probe $host: $state (known=$known)")
            }
        }
        probes[t] = run
        main.postDelayed(run, PROBE_DELAY_MS)
    }

    /** After the page is loaded, read the website name (the website name or title declared on the page) and record it in [looks]. */
    private fun readName(t: WebTab, url: String) {
        val host = WebUrlPolicy.host(url) ?: return
        if (AddressInput.searchQuery(url, searchEngine.choices.value.all) != null) return
        t.view.evaluateJavascript(SiteNames.SCRIPT) { raw ->
            if (t.destroyed) return@evaluateJavascript
            val (declared, title) = SiteNames.parse(raw) ?: return@evaluateJavascript
            val (name, rank) = SiteNames.pick(declared, title, SiteNames.isHomePage(url)) ?: return@evaluateJavascript
            looks.named(host, name, rank)
        }
    }

    companion object {
        private const val TAG = "UltronProUserBrowser"
        /** This tag does not belong to any task. */
        const val OWNER = "user-browser"
        private const val PROBE_DELAY_MS = 1_500L
        private const val PROBE_RETRIES = 3
        private const val CONFIRM_WAIT_MS = 2_500L
        /** Read several local downloads simultaneously (see [localSlots]). */
        private const val LOCAL_DOWNLOAD_SLOTS = 2
        /** The received website icon must be at least this big, and the saved website icon must be at most this big (in pixels). */
        private const val MIN_ICON_PX = 16
        private const val MAX_ICON_PX = 128
        val LOGGED_IN_NOTICE: String get() = tr(R.string.browser_logged_in)
        /** The selected word on the page (including the selected paragraph in the input box). */
        private const val SELECTION_SCRIPT = "(function(){var s=window.getSelection();var t=s?String(s):'';" +
            "var a=document.activeElement;if(!t&&a&&typeof a.selectionStart==='number'&&a.type!=='password')" +
            "t=String(a.value||'').substring(a.selectionStart,a.selectionEnd);return t;})()"

        /** The copy that already exists in the process; if the browser page has not been opened yet, it is null (do not create a copy for it). */
        fun existing(): UserBrowser? = instance

        @Volatile private var instance: UserBrowser? = null

        fun of(context: Context): UserBrowser =
            instance ?: synchronized(this) { instance ?: UserBrowser(context.applicationContext).also { instance = it } }
    }
}
