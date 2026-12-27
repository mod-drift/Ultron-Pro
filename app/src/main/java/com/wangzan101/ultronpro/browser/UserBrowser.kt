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
 * The web page currently open on the browser page. [desktop]: The tag is currently using the desktop version of the webpage; [loginFor]: This time, it's 'Login for ULTRON-PRO', which is the website to be logged into
 * (Open as the identity used when using ULTRON-PRO, see [BrowserIdentity]), normally browsing as null.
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

/** The file selection box pops up on the webpage in the user's browser, and the selected URI is only handed over to the tag that initiates the request. */
class FilePickRequest(val tab: WebTab, val callback: ValueCallback<Array<Uri>>, val params: WebChromeClient.FileChooserParams) {
    val id: String = UUID.randomUUID().toString()
    @Volatile var started = false
}

/** The item in the tab list: [active] is the one you are looking at at at this moment. */
data class BrowserTab(val id: String, val title: String, val url: String, val host: String?, val active: Boolean)

/** Full-screen video: the view provided by the webpage and the callback it requires. */
class FullscreenVideo(val view: View, val callback: WebChromeClient.CustomViewCallback)

/** When a webpage wants to open an app and waits for the user to nod: [appName] is null, more than one app can accept it; [store] The app to be installed is not installed, so go to the app store. Answer the tense tone [UserBrowser.answerAppLink]. */
class AppLinkAsk(val id: Long, val appName: String?, val store: Boolean, internal val intent: Intent)

/** In-page search: whether it is open, search terms, number of locations, current location (all counted from 1). */
data class FindState(val active: Boolean = false, val query: String = "", val matches: Int = 0, val index: Int = 0)

/** The current matching sequence number given by the WebView starts from 0; The interface displays counts from 1; if no match is found, it is 0. */
internal fun findMatchIndex(active: Int, matches: Int): Int =
    if (matches > 0) (active + 1).coerceIn(1, matches) else 0

/**
 * User's own browser (sidebar "Browser"): a visible [WebTab]], with the same webpage configuration (Cookies, web storage) as the Agent tab.
 * Log in here, and ULTRON-PRO is also logged in when handling tasks. Which version of the webpage to use is determined by [BrowserIdentity]: usually the default is mobile version, but you can switch to the desktop version by clicking the website
 * (Recorded in [modes]), 'Log in to ULTRON-PRO' according to the version used for ULTRON-PRO; The rule is only installed on this tab (WebDevtools.setModePolicy),
 * The agent's tag is not affected.
 *
 * No tag pools for any tasks, nor the [0]]] takeover: Agent tags and takeovers proceed as usual, without affecting each other.
 * Tags are placed in processes: screen rotation, page reconstruction, leaving and returning from browser pages are all used in the same batch of WebViews, only closing when the user closes. When there is more than one instance of the interface,
 * A browser page may have several locations simultaneously: where the view hangs and which one is considered leaving before it is considered exited. See [PageHosts].
 * The WebView environment is [MutableContextWrapper]: when hung on the interface, it switches to the Activity (dropdown box, long-press menu to ask for it); when removed, it switches back to the App.
 * Page opens once before [WebUrlPolicy.checkNavigable]; Pages visited are recorded as [recent]; After pausing the page, I glanced at the login status and recorded it on the site registration form.
 * When a user asks ULTRON-PRO on a page, the task borrowed from that conversation on this page is replaced when the current webpage tag (see [loans]): page pop-up is opened,
 * When closing a page, hand it over to the task to continue using without destroying it; When users touch the page ([userTouched]), they tell them the task they borrow.
 * Only called on the main thread.
 */
class UserBrowser private constructor(private val app: Context) {
    val sites: SiteRegistry = WebSites.registry(app)
    private val dir = File(app.filesDir, "web")
    val recent = RecentPages(dir)
    val favorites = BrowserFavorites(dir)
    val bookmarks = PageBookmarks(dir)
    val looks = SiteLooks(dir)
    /** User browser downloads: Leave the download to the system, and ask the system for the list as well. */
    val downloads = BrowserDownloads(app, dir)
    /** Search engines for the start page and address bar; Users can switch from the start page or add their own. */
    val searchEngine = SearchEngineStore(dir)
    private val modes = UserSiteModes(dir)
    /** The page I was looking at was lent to the task (see [PageLoans]). */
    val loans = PageLoans<WebTab>()
    /** Tag number: Each is different (the page and its pop-up window may be lent to the same task in sequence). */
    private var tabCount = 0

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wrapper = MutableContextWrapper(app)
    /** Regular tabs (the pop-up window is not inside), in the order they open. */
    private val openTabs = ArrayList<WebTab>()
    private var tab: WebTab? = null
        set(value) {
            if (field !== value) denyPendingPermissions()
            field = value
        }
    /** The pop-up window on the page (which is also a tab in [openTabs]) → the page that opens it. Return to that page when the popup closes. */
    private val openers = IdentityHashMap<WebTab, WebTab>()
    private val hosts = PageHosts<ViewGroup, Context>()
    /** Each tag has its own "Log in to ULTRON-PRO" website; Normal browsing is null. */
    private val loginFor = HashMap<WebTab, String?>()
    /** Each tag's own login detection task. */
    private val probes = HashMap<WebTab, Runnable>()
    /** Local (blob:, data:) downloads for each tag that are still unfinished at this moment; Cancel tags when closed, replaced, or handed over to a task. */
    private val localDownloads = IdentityHashMap<WebTab, MutableSet<Job>>()
    /** Each tag reads blob:, the page script used to get the download name (only the part needed for downloading); Register as soon as the tag is created, starting from the first page. */
    private val scripts = IdentityHashMap<WebTab, PageScript>()
    /** At most, multiple local downloads are being read simultaneously: each can go through memory at most once [PageDownloads.MAX_BYTES], not all at once. */
    private val localSlots = Semaphore(LOCAL_DOWNLOAD_SLOTS)

    private val _page = MutableStateFlow<BrowserPage?>(null)
    /** Webpages not opened when null (display the start page). */
    val page: StateFlow<BrowserPage?> = _page.asStateFlow()

    private val _tabs = MutableStateFlow<List<BrowserTab>>(emptyList())
    /** Open regular tabs, in the order they are opened; [BrowserTab.active] is the one watching. */
    val tabs: StateFlow<List<BrowserTab>> = _tabs.asStateFlow()

    private val _find = MutableStateFlow(FindState())
    /** The status of in-page searches; When closed, it is [FindState.active] = false. */
    val find: StateFlow<FindState> = _find.asStateFlow()

    private val _fullscreen = MutableStateFlow<FullscreenVideo?>(null)
    /** Videos playing in full screen; Not null. */
    val fullscreen: StateFlow<FullscreenVideo?> = _fullscreen.asStateFlow()

    private val _dialog = MutableStateFlow<PageDialog?>(null)
    /** A page pop-up box waiting for a user to respond. */
    val dialog: StateFlow<PageDialog?> = _dialog.asStateFlow()

    private val _appLink = MutableStateFlow<AppLinkAsk?>(null)
    /** The app the webpage wants to open and waits for the user's answer; See [AppLinks]. */
    val appLink: StateFlow<AppLinkAsk?> = _appLink.asStateFlow()
    private var appLinkIds = 0L

    private val _notice = MutableStateFlow<String?>(null)
    /** A prompt for the user (what was blocked, page crashed); Show posttone [noticeShown]. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _filePick = MutableStateFlow<FilePickRequest?>(null)
    /** To select a file for a webpage, wait for the system selector to pop up on the interface; Select the aftertone [answerFileChooser]. */
    val filePick: StateFlow<FilePickRequest?> = _filePick.asStateFlow()

    private val mediaPermissions = BrowserPermissionRequests<PermissionRequest>()
    /** Websites require cameras, microphones, etc., and wait for the interface to ask users; Answer the tense tone [answerPagePermission]. */
    internal val pagePermission = mediaPermissions.pending

    private val locationPermissions = BrowserPermissionRequests<GeolocationPermissions.Callback>()
    /** Webpage positioning requires asking users when the interface is needed; Answer the tense tone [answerGeolocation]. */
    internal val geoPermission = locationPermissions.pending

    /** The system selector is back: return the webpage; Cancel (empty) pass null. */
    fun answerFileChooser(id: String, uris: List<Uri>?) {
        val r = _filePick.takeFileRequest(id, FilePickRequest::id) ?: return
        r.callback.onReceiveValue(uris?.takeIf { tab === r.tab && it.isNotEmpty() }?.toTypedArray())
    }

    /** Users agree to or refuse web-based cameras and microphones. */
    fun answerPagePermission(id: String, grant: Boolean) {
        val request = mediaPermissions.take(id)?.value ?: return
        if (grant) {
            // Only cameras and microphones are provided, and MIDI and protected media are not allowed to enter
            val allowed = request.resources
                .filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE || it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }
                .toTypedArray()
            request.grant(allowed)
        } else {
            request.deny()
        }
    }

    /** Users agree to or refuse webpage location usage. */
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
     * Open a sentence in the address bar or search box (see [AddressInput]). The reason why it returns to the user when it can't be opened, and the current page is not moved.
     */
    fun submit(input: String): String? {
        val url = AddressInput.resolve(input, searchEngine.choices.value.selected) ?: return null
        return open(url)
    }

    /** Browse websites regularly and open them; Return the reason when it cannot open. Jumping to app links (like weixin:// in the address bar) is handled the same way as clicking on the page. */
    fun open(url: String): String? {
        WebUrlPolicy.external(url)?.let { appLink(it); return null }
        return load(url, null)
    }

    /** Jump to app links: if there is an app, ask the user; if not, open the website's backup URL; if none exist, tell the user (see [AppLinks]). */
    private fun appLink(link: ExternalLink) {
        when (val p = AppLinks.plan(app, link)) {
            is AppLinks.Plan.Ask -> _appLink.value = AppLinkAsk(++appLinkIds, p.appName, p.store, p.intent)
            is AppLinks.Plan.Fallback -> load(p.url, null)
            AppLinks.Plan.None -> _notice.value = tr(R.string.browser_app_link_none)
        }
    }

    /** Answer [appLink]: If [open] is true, let the system open it. */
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

    /** Open a page in a new tab; [select] remains in the background when false, does not skip through. [login] and [load]. Return the reason when it cannot open. */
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
     * Open the commonly used website: If you haven't logged in yet, go to 'Log in to ULTRON-PRO' and open it as in the same version as when ULTRON-PRO used to handle things.
     * At this moment, when viewing a webpage, it opens in a new tab (ULTRON-PRO does not replace the page the user is viewing when prompting login); Use this empty tag on the start page.
     */
    fun openFavorite(site: FavoriteSite): String? {
        val url = "https://${site.host}/"
        val login = site.host.takeIf { BrowserIdentity.loginFlow(site) }
        return if (_page.value == null) load(url, login) else openInNewTab(url, select = true, login = login)
    }

    /**
     * Switch the current website to the desktop version ([desktop]) or switch back to the mobile version. Remember, do the same next time; It no longer counts as "registering ULTRON-PRO."
     * Reopen the current page with the new version.
     */
    fun setDesktop(desktop: Boolean) {
        val t = tab ?: return
        val url = currentUrl() ?: return
        val host = WebUrlPolicy.host(url) ?: return
        modes.set(host, desktop)
        loginFor[t] = null
        navigate(t, url)
    }

    /** "Log in to ULTRON-PRO" — the website you need to log in to at this moment; Normal browsing is null. Only called on the main thread. */
    fun loginHost(): String? = tab?.let { loginFor[it] }

    /**
     * In 'Log in to ULTRON-PRO,' click 'Log in': take a look at the page. When you notice you haven't logged in yet, prompt a message; When you can see that you are logged in, or you can't see it (if you are a trusted user).
     * Mark this website as logged in and return to the start page. If the page is still loading and you can't see it, wait [CONFIRM_WAIT_MS] and then click 'Can't See' to count.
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
            // Same as the Agent tab: before navigating, follow the rules of this tab to set up the desktop or mobile version and the simulation (wait at most a little while).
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
     * System Back key: Revert the webpage whenever possible; If not, the page will pop up; if the page you opened is still there, close it and return to that page. Both of these return true (the return key is used up).
     * Returns false when none of these occur, the caller leaves the browser page, leaving the tag intact; [closeTab] is true (this page was opened from a link elsewhere in the app) or when the tab is empty on the start page,
     * Close the current tag before leaving.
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
     * The last browser page left (not the screen rotation): all the labels were kept, come back and continue reading, but remove the view first; and other interface reply requests (file selection, permissions) are voided,
     * Search within the page, collapse in full screen, and pause the videos and audio currently playing in the remaining tabs. The page lent to a task is handed over to the task to continue using (just like when the user closes it, the task must be hung on its own webpage display to continue operations).
     * Once you accept the task, take it from here; If you can't accept it, you can still stay here as usual.
     */
    private fun leave() {
        answerPendingRequests()
        stopFind()
        clearFullscreen()
        loans.current?.tab?.let { lent -> if (loans.closing(lent)) takeAway(lent) }
        loans.withdraw()
        // Tags remain, but webpage sounds are not kept: after leaving the browser page, there is nowhere to close it on the interface (#1251 before destroying the tag and stopping the sound)
        (listOfNotNull(tab) + openTabs).distinct().forEach { it.pauseMedia() }
        showActive()
        publishTabs()
    }

    /** Tag [t] has been assigned to the task: Remove from here (the popup returns to the page it opened, and the normal tab is moved to the next one). */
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

    /** Remove [t] from the tag list (in [index]), forget about its relationship with pop-ups; Return to the tab you should switch to when it is looking at the page: open the page; if not, then the next one. */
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

    /** Switch to tag [id]; I couldn't find a place to move. */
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

    /** Turn off tags [id]; If you close it, switch to the next one; if not, return to the start page. */
    fun closeTab(id: String) {
        val t = openTabs.firstOrNull { it.id == id } ?: return
        if (t === tab) denyPendingPermissions()
        // Closing a pop-up window: return to the page where it was opened; The page that closed was the one where the pop-up had been opened: the pop-up remained and became a regular tab
        val next = unlink(t, openTabs.indexOf(t))
        loginFor.remove(t)
        probes.remove(t)?.let(main::removeCallbacks)
        release(t)
        // Only the label that is lent or watched follows the lending logic; Closing the backend tag should not void the one agreed to be lent from the current page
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

    /** Close the tabs you are viewing (if it's a pop-up, return to the page where you opened it). */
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

    /** Hang the labels you see on the interface; Newly opened tabs that haven't loaded yet return to the start page. */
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

    // ---------- Find ---------- within pages

    /** Open the in-page lookup bar. */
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

    // ---------- Full-screen video ----------

    /** Exit fullscreen and restore embedded playback to the webpage. */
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

    /** Clear the selected browsing data. Website data will be removed from all websites, including those used by ULTRON-PRO for transactions. */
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
        // Cache the entire webpage configuration is shared: if tags are open, use it to clear them; if not, temporarily open one (when clearing from the settings page).
        if (cache) WebSites.clearCache(app, listOfNotNull(tab?.view) + openTabs.map { it.view })
    }

    // Tags assigned to tasks: no longer here (view has been hung from task to its webpage display), environment switched back to app (interface not retained)
    private fun handedOff(t: WebTab) {
        wrapper.baseContext = app
        Log.i(TAG, "browser page ${t.id} handed to the task that borrowed it")
    }

    // ---------- Ask ULTRON-PRO ---------- on this page

    /** The page I'm looking at now (for the instructions for ULTRON-PRO); Unopened webpages are null. */
    fun pageInfo(): com.wangzan101.ultronpro.core.agent.AttachedPage.Page? {
        val url = currentUrl()?.takeIf { it.startsWith("http") } ?: return null
        val title = tab?.view?.title?.takeIf { it != url }.orEmpty().ifEmpty { _page.value?.title.orEmpty() }
        return com.wangzan101.ultronpro.core.agent.AttachedPage.Page(url, title)
    }

    /** Read the words selected by the user on the page and hand them to [onText] (if not selected or unread, null). */
    fun readSelection(onText: (String?) -> Unit) {
        val t = tab ?: return onText(null)
        t.view.evaluateJavascript(SELECTION_SCRIPT) { raw ->
            val text = runCatching { org.json.JSONArray("[$raw]").optString(0) }.getOrNull()
            onText(text?.takeIf { raw != "null" && it.isNotBlank() })
        }
    }

    /** The user asked on this page, and the page lends the next task to the conversation [conversationId]. */
    fun lend(conversationId: String) = loans.offer(conversationId)

    /** Dialogue [conversationId] Task [[runKey] to retrieve the page promised to lend it when it starts; Never agreed, page gone, or already lent out as null. */
    fun claim(conversationId: String, runKey: String): PageLoans.Loan<WebTab>? =
        loans.claim(conversationId, runKey, tab?.takeIf { !it.destroyed && !it.crashed })

    /** Users personally touch the page they are viewing (real touch, not input sent by ULTRON-PRO itself). */
    fun userTouched() {
        tab?.let(loans::touched)
    }

    /** Response page pop-up box. */
    fun answerDialog(accept: Boolean, text: String?) {
        tab?.dialogs?.answer(accept, text)
        _dialog.value = tab?.dialogs?.current
    }

    fun noticeShown() {
        _notice.value = null
    }

    /** A browser page (an instance of the interface) where it should be used; Give [openHost], [[setContainer], [hostStarted], [[closeHost]]. */
    fun newHost(activity: Context): PageHosts.Host<ViewGroup, Context> = PageHosts.Host(activity)

    /** This leads to the browser page. */
    fun openHost(host: PageHosts.Host<ViewGroup, Context>) {
        hosts.open(host)
        place()
    }

    /** This brings us back to the front end: the web view is attached to it. */
    fun hostStarted(host: PageHosts.Host<ViewGroup, Context>) {
        hosts.started(host)
        place()
    }

    /** The container left for the webpage here is either ([container]) or missing (null). */
    fun setContainer(host: PageHosts.Host<ViewGroup, Context>, container: ViewGroup?) {
        val old = host.container
        hosts.setContainer(host, container)
        if (old !== container) old?.removeAllViews()
        place()
    }

    /**
     * This part leaves the browser page. If it is the last spot and not a screen rotation ([keepPage] is false), it is considered a departure ([leave]: keep the label, remove the view);
     * If not the last location, leave the webpage somewhere else (switch the view to another location).
     */
    fun closeHost(host: PageHosts.Host<ViewGroup, Context>, keepPage: Boolean) {
        host.container?.removeAllViews()
        if (hosts.close(host) && !keepPage) leave() else place()
    }

    /**
     * Hang the web view to the desired location ([PageHosts.target]]), and switch the environment to that interface; When there's nowhere to hang it, remove it and switch the environment back to the app
     * (No old interface remains.)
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
        // Users can view and click with their own hands: the desktop version also has fixed zooming and can be zoomed in with two fingers
        t.devtools.setHandOperated(t)
        t.devtools.setModePolicy(t) { host ->
            BrowserIdentity.mobile(loginForUltronPro = loginFor[t] != null, agentMobile = t.devtools.agentWantsMobile(host), userDesktop = modes.isDesktop(host))
        }
        t.view.setFindListener { active, matches, _ ->
            if (t === tab) {
                // activeMatchOrdinal: count from 0; The interface displays numbers from 1, showing 0 when 0 is used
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

        /** Main document starts page transition: unread blob:/data: on this page, you don't need to continue reading it. */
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

        /** The tab users themselves see should select files: hand over to the interface to pop up the system selector. */
        override fun onFileChooser(tab: WebTab, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
            if (tab !== this@UserBrowser.tab) return false
            val previous = _filePick.value
            _filePick.value = FilePickRequest(tab, callback, params)
            previous?.callback?.onReceiveValue(null)
            return true
        }

        /** The label users see themselves needs the camera, microphone, etc.: leave it to the interface to ask the user. */
        override fun onPermissionRequest(tab: WebTab, request: PermissionRequest): Boolean {
            if (tab !== this@UserBrowser.tab) return false
            // Only connect to the camera and microphone; MIDI and protected media continue to be rejected
            if (request.resources.none { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE || it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }) return false
            mediaPermissions.replace(request.origin.toString(), request)?.value?.deny()
            return true
        }

        override fun onPermissionRequestCanceled(tab: WebTab, request: PermissionRequest) {
            pagePermission.value?.takeIf { it.value === request }?.let { mediaPermissions.take(it.id) }
        }

        /** The tab users themselves see should be positioned: hand it over to the interface to ask the user. */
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
            // The page lent to ULTRON-PRO follows the Agent's rules: no jumps (ULTRON-PRO knows from lastExternalLink)
            if (loans.current?.tab === tab) _notice.value = tr(R.string.browser_blocked_app_link) else appLink(link)
        }

        /** Downloads triggered by the page itself: http(s) is handed over to the system for download (or downloaded by the app with cookies); blob: Allows the page to be read aloud; data: Solve directly. */
        override fun onDownload(tab: WebTab, url: String, userAgent: String, contentDisposition: String?, mime: String?) {
            // After standardizing protocol names, the traffic is split: type judgment, cookie judgment, and system download using the same address
            val target = PageDownloads.normalized(url)
            val kind = PageDownloads.kind(target) ?: run {
                if (tab === this@UserBrowser.tab) _notice.value = tr(R.string.browser_download_failed_start)
                return
            }
            // Local reads are attached first, then run by co-processing; only after attachment can they be canceled: to avoid ending immediately after recording, leaving a useless record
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
            // Destroy outside the callback
            main.post {
                closeTab(tab.id)
                _notice.value = tr(R.string.browser_crashed)
            }
        }

        /**
         * The page must open a new window (target=_blank, window.open): only recognize the user who clicks it. The new window is a new tab in the tab list immediately next to the current page; switch to it;
         * You can also open pop-ups in the window. The page that opens it is left ([[openers]): "Log in with a third-party account" pop-up after logging in and return the results to the page that opened it.
         * When the page disappears, it freezes on the white screen. Close the pop-up window, or if you can't exit the pop-up with nowhere to go, return to the page where you opened it.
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
            // The task is lent to the visible one: then switch to a pop-up window
            loans.swapped(tab, popup)
            publishTabs()
            return true
        }

        override fun onCloseWindow(tab: WebTab) {
            // It is located at the outer gate of the callback
            main.post { closeTab(tab.id) }
        }
    }

    /**
     * Read a local (blob:, data:) to download and save; When a tag is closed, the main document is changed, or assigned to a task during this period,
     * When you return to the read step and find the tag is invalid, do not save it (cancellation has already been issued by [cancelLocalDownloads].
     */
    private suspend fun localSave(
        tab: WebTab, kind: PageDownloads.Kind, url: String, contentDisposition: String?, mime: String?,
    ): PageDownloads.LocalSave = coroutineScope {
        val script = scripts[tab] ?: return@coroutineScope PageDownloads.LocalSave(null)
        // blob: Start reading first and name simultaneously: Don't delay reading for naming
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

    /** The prompt only falls when the tag that initiated the download is still viewed, so you don't link to other tags. */
    private fun noticeFor(tab: WebTab, saved: PageDownloads.LocalSave) {
        if (tab !== this.tab) return
        _notice.value = when {
            saved.name != null -> tr(R.string.browser_download_started, saved.name)
            saved.tooLarge -> tr(R.string.browser_download_too_large)
            else -> tr(R.string.browser_download_failed_start)
        }
    }

    /** Remove the record under [tab] after the local download finishes (completed, failed, or canceled). */
    private fun settled(tab: WebTab, job: Job) {
        val jobs = localDownloads[tab] ?: return
        jobs -= job
        if (jobs.isEmpty()) localDownloads.remove(tab)
    }

    /** When closing tags, changing the main document, or assigning tasks to a task: cancel any unfinished local reads, don't read them in the background, and don't save again. */
    private fun cancelLocalDownloads(t: WebTab) {
        localDownloads.remove(t)?.forEach { it.cancel() }
    }

    /** Tags no longer belong here (closed, handed over to task): Cancel local download and discard its page script. */
    private fun release(t: WebTab) {
        cancelLocalDownloads(t)
        scripts.remove(t)
    }

    /**
     * The page script usually draws the account area after loading completely: pause for a moment to check the login status; If it's still loading or the address changes, wait a bit more, at most a few times.
     * Some websites in the registration form are marked or removed based on what they see; If not, only record it when it is confirmed that the user is logged in (the user has logged into the new website here).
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
                // When "Log in to ULTRON-PRO," you can see that you are logged in: Notify the user (banner will collapse with login status)
                if (login != null && !wasIn && state == LoginState.SignedIn && BrowserFavorites.siteKey(host) == BrowserFavorites.siteKey(login)) {
                    _notice.value = LOGGED_IN_NOTICE
                }
                Log.i(TAG, "browser login probe $host: $state (known=$known)")
            }
        }
        probes[t] = run
        main.postDelayed(run, PROBE_DELAY_MS)
    }

    /** After the page loads, read the website name (the site name or title declared by the page), and record it as [looks]. */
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
        /** This label does not belong to any task. */
        const val OWNER = "user-browser"
        private const val PROBE_DELAY_MS = 1_500L
        private const val PROBE_RETRIES = 3
        private const val CONFIRM_WAIT_MS = 2_500L
        /** Read several local downloads simultaneously (see [localSlots]). */
        private const val LOCAL_DOWNLOAD_SLOTS = 2
        /** The website icon I received was at least this big, and when I saved it, it was at most this big (pixels). */
        private const val MIN_ICON_PX = 16
        private const val MAX_ICON_PX = 128
        val LOGGED_IN_NOTICE: String get() = tr(R.string.browser_logged_in)
        /** Selected words on the page (including the paragraph selected in the input box). */
        private const val SELECTION_SCRIPT = "(function(){var s=window.getSelection();var t=s?String(s):'';" +
            "var a=document.activeElement;if(!t&&a&&typeof a.selectionStart==='number'&&a.type!=='password')" +
            "t=String(a.value||'').substring(a.selectionStart,a.selectionEnd);return t;})()"

        /** The portion already present in the process; Browser page has never been opened yet and is null (no one is created for it). */
        fun existing(): UserBrowser? = instance

        @Volatile private var instance: UserBrowser? = null

        fun of(context: Context): UserBrowser =
            instance ?: synchronized(this) { instance ?: UserBrowser(context.applicationContext).also { instance = it } }
    }
}
