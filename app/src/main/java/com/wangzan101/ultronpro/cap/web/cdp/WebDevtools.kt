package com.wangzan101.ultronpro.cap.web.cdp

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.icu.util.ULocale
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebViewCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpDiscovery
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpSession
import com.wangzan101.ultronpro.core.cap.web.cdp.CdpTransport
import com.wangzan101.ultronpro.core.cap.web.cdp.evaluate
import com.wangzan101.ultronpro.core.device.shell.DevtoolsSocket
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import android.os.ParcelFileDescriptor
import com.wangzan101.ultronpro.cap.web.WebHost
import com.wangzan101.ultronpro.cap.web.WebTab
import com.wangzan101.ultronpro.i18n.AppLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import com.wangzan101.ultronpro.cap.web.WebOwner

/**
 * DevTools session entry for each web page tag. It is null when the connection cannot be made (the system does not support it, it is blocked, or the label is closed).
 * The caller returns the injection script. All tabs default to the desktop version, which is the new baseline and does not depend on sessions: when there is no session, the WebView settings
 * Desktop UA, UA-CH (when supported) and wide viewports still take effect, but the simulation layer (viewport width, navigator.platform) is missing.
 *
 * Even the method is sequentially done and the result is remembered: `webview_devtools_remote_<pid>`, which is directly linked to the process; it is denied by the [relay] proxy company (inline assistant, shell identity; fed by assembly layers); it is not possible.
 * There is usually one copy in the process (given by the App, see [of]); the test can create one by itself. Changing the session source and connection method will only affect itself.
 * The first time each tag is used, write down the tag, find it one by one and remember the targetId. After that, keep using this session; disconnect and reconnect once, and if it fails, the tag will be downgraded (try again after a while).
 *
 * The desktop version of the web page is also here: as soon as the label is created, change the WebView setting to desktop UA (a fallback when the DevTools cannot be connected) and inject the identity patch at the beginning of the document.
 * After the session is connected, use simulation to replace UA-CH, viewport, touch and pointer together with the desktop (see [DesktopProfile]); all the mobile sites memorized by site are returned to the default.
 * When the user selects the interface language in ULTRON-PRO, both versions of the web page are requested in that language (see [PageLanguage]); it does not change when following the system.
 */
class WebDevtools(private val relay: ((String) -> ParcelFileDescriptor?)?) {
    enum class Route { Unknown, Direct, Relay, None }

    /** For testing: only use direct connection / only use proxy connection / treat as unable to connect; null means automatic. After making the change, adjust [resetRoute]. */
    @Volatile var forceRoute: Route? = null

    private val _route = MutableStateFlow(Route.Unknown)
    /** The latest detected connection method; Unknown has not been tested yet. */
    val route: StateFlow<Route> = _route.asStateFlow()

    private val _available = MutableStateFlow(false)
    /** DevTools (for diagnostics and interfaces) can now be used. */
    val available: StateFlow<Boolean> = _available.asStateFlow()

    @Volatile var provider: (WebTab) -> CdpSession? = this::cached

    /** Already connected session; start connecting in the background before it is connected and return null first. No blocking, any thread can be adjusted. */
    fun session(tab: WebTab): CdpSession? =
        // The session from which the source was changed (test-made, etc.) also uses the video imitation of this label to convert the Input coordinates
        provider(tab)?.also { s -> links[tab]?.let { s.inputScale = it.inputScale } }

    /** Wait for the session to be linked (up to [timeoutMs]); it is not connected to null. Do not wait where you hold the main thread. */
    suspend fun awaitSession(tab: WebTab, timeoutMs: Long = ATTACH_TIMEOUT_MS): CdpSession? {
        val link = links[tab] ?: return null
        return bounded(timeoutMs) { attach(link) }
    }

    /** This tag now uses the mobile version of the web page. */
    fun isMobile(tab: WebTab): Boolean = links[tab]?.mobile ?: false

    /** The DevTools target id of this tag; it is null if it has not been connected. */
    fun targetId(tab: WebTab): String? = links[tab]?.targetId

    // ---------- Label life cycle (WebTab adjustment) ----------

    /** The label has just been created (main thread): open the debugging interface, change to the desktop version of WebView settings, and turn off the X-Requested-With header. */
    fun prepare(tab: WebTab, context: Context) {
        val st = tab.view.settings
        init(context, st)
        val link = Link(tab)
        links[tab] = link
        // View is resized (replaced host display, access to takeover interface): desktop-based visual scaling and focus
        tab.view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) onViewResized(link)
        }
        // REQUESTED_WITH_HEADER_ALLOW_LIST is a public constant of androidx.webkit, lint falsely reports that it is visible inside the library
        @Suppress("RestrictedApi")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(st, emptySet()) }
        }
        applySettings(st, mobile = false)
        applyIdentityScript(link)
        link.acceptLanguage = chosenAcceptLanguage()
    }

    /** Before loading the main document (main thread, can be suspended): Select the mobile version or desktop version according to the target website, and try to connect the session and set up the simulation before the first navigation. */
    suspend fun beforeLoad(tab: WebTab, url: String) {
        val link = links[tab] ?: return
        val mobile = wantsMobile(link, url) ?: false
        val changed = link.mobile != mobile
        if (changed) switchMode(link, mobile)
        // User has changed the ULTRON-PRO language halfway: the already opened tag is changed before the next main document is loaded (reset simulation here, this page is requested by the new language)
        chosenAcceptLanguage().let { lang ->
            if (lang != link.acceptLanguage) {
                link.acceptLanguage = lang
                link.configured = null
            }
        }
        // Connections and simulations are done backstage, and at most a little while: load as you like at the point (this page is followed by the back path set by WebView, linked and replaced)
        bounded(BEFORE_LOAD_WAIT_MS) {
            val s = attach(link)
            if (s != null && link.configured != link.mobile) link.lock.withLock { configure(link, s) }
            s
        }
    }

    // In a separate program, callers wait until the ceiling is up, and they don't slow down reading and writing
    private suspend fun <T> bounded(timeoutMs: Long, block: suspend () -> T?): T? {
        val job = scope.async { block() }
        return withTimeoutOrNull(timeoutMs) { job.await() }
    }

    /**
     * The main document starts loading (main thread): when you click on the link and jump to another version of the website, change it and reload it.
     * Not for web pages (about:blank, etc.).
     */
    fun onPageStarted(tab: WebTab, url: String?) {
        val link = links[tab] ?: return
        if (url == null || !url.startsWith("http")) return
        link.loadedBeforeAttach = true
        val mobile = wantsMobile(link, url) ?: return
        if (link.mobile == mobile) return
        switchMode(link, mobile)
        scope.launch {
            link.session?.takeIf { !it.closed.value }?.let { runCatching { configure(link, it) } }
            withContext(Dispatchers.Main) { if (!tab.destroyed) tab.view.reload() }
        }
    }

    /**
     * This label specifies which version of each site ([policy] hosts, returns to true for mobile) and no longer reads the one that you remember by clicking on (Agent);
     * Set to null to get that copy back. Only affects this tag and will take effect the next time the main document is loaded (the current page is reloaded by the caller). Called by the main thread.
     */
    fun setModePolicy(tab: WebTab, policy: ((String?) -> Boolean)?) {
        links[tab]?.policy = policy
    }

    /**
     * This label is viewed and clicked by the user (the label in the browser page): the desktop version does not include viewport simulation, and the page can be zoomed in and out with two fingers (see [DesktopProfile.viewportCall]).
     * Effective the next time the session is configured. Called by the main thread.
     */
    fun setHandOperated(tab: WebTab) {
        links[tab]?.handOperated = true
    }

    /** Whether to use the mobile version when opening the Agent label [host] (press the one remembered by the site; click the default desktop version when no label has been created). */
    fun agentWantsMobile(host: String?): Boolean = modes?.isMobile(host) ?: false

    // Labels their own rules first; not read in null without just clicking on the site
    private fun wantsMobile(link: Link, url: String): Boolean? {
        val host = WebUrlPolicy.host(url)
        link.policy?.let { return it(host) }
        return modes?.isMobile(host)
    }

    /** This view should be hung on the host display of the desktop viewport size (use the desktop version for the label). Unknown views are false. */
    fun wantsDesktopHost(view: WebView): Boolean = links.values.firstOrNull { it.tab.view === view }?.let { !it.mobile } ?: false

    //Main thread: Switch the two-layer settings, and switch the view hanging on the host to the display of the corresponding size
    private fun switchMode(link: Link, mobile: Boolean) {
        link.mobile = mobile
        applySettings(link.tab.view.settings, mobile)
        applyIdentityScript(link)
        WebHost.followMode(link.tab)
    }

    /**
     * Main thread: The desktop version injects the identity patch ([DesktopProfile.identityScript]) at the beginning of each document (including frames), and the mobile version removes it.
     * The system does not support document injection at the beginning, which is replaced by Page.addScriptToEvaluateOnNewDocument on the session (see [configure]).
     */
    private fun applyIdentityScript(link: Link) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        if (link.mobile) {
            link.identityScript?.let { runCatching { it.remove() } }
            link.identityScript = null
        } else if (link.identityScript == null) {
            link.identityScript = runCatching { WebViewCompat.addDocumentStartJavaScript(link.tab.view, DesktopProfile.identityScript(), setOf("*")) }
                .onFailure { UltronProLog.w(TAG, "identity script on tab ${link.tab.id}: ${it.message}") }.getOrNull()
        }
    }

    private fun onViewResized(link: Link) {
        if (link.mobile) return
        val s = link.session?.takeIf { !it.closed.value } ?: return
        scope.launch {
            link.lock.withLock {
                if (link.session === s && !link.mobile) runCatching { configure(link, s) }.onFailure { UltronProLog.w(TAG, "re-fit tab ${link.tab.id}: ${it.message}") }
            }
        }
    }

    /** Tag closed: disconnect the session and forget about it. */
    fun release(tab: WebTab) {
        val link = links.remove(tab) ?: return
        link.session?.let { s -> scope.launch { s.close() } }
        link.session = null
    }

    /** Note whether the site uses the mobile version or the desktop version; the current page will be reloaded by the caller ([beforeLoad] will be changed before loading). */
    fun setSiteMode(host: String, mobile: Boolean) {
        modes?.set(host, mobile)
    }

    /** For testing: Change back to the real session source (when other tests have changed [provider] but not changed back). */
    fun resetProvider() {
        provider = this::cached
    }

    /** For testing: Forget the detected connection method and retest next time. */
    fun resetRoute() {
        path = null
        directFailed = false
        _route.value = Route.Unknown
        _available.value = false
    }

    // ---------- Internal ----------

    private class Link(val tab: WebTab) {
        val lock = Mutex()
        @Volatile var session: CdpSession? = null
        @Volatile var targetId: String? = null
        @Volatile var mobile = false
        /** This label has its own version of the rules (see [setModePolicy]); the one that you remember when you click on the site for null. */
        @Volatile var policy: ((String?) -> Boolean)? = null
        /** Labels operated by the user (see [setHandOperated]): do not add viewport simulation. */
        @Volatile var handOperated = false
        /** In which language the web page is requested (the value of Accept-Language); null means following the system and not covering it. Create tags and select the ULTRON-PRO language before each master document is loaded. */
        @Volatile var acceptLanguage: String? = null
        /** The version that has been set on the session; null means it has not been set yet. */
        @Volatile var configured: Boolean? = null
        @Volatile var degradedAt = 0L
        @Volatile var loadedBeforeAttach = false
        @Volatile var everAttached = false
        /** The ratio of Input domain coordinates to CSS pixels under the current simulation (see [CdpSession.inputScale]). */
        @Volatile var inputScale = 1.0
        /** The devicePixelRatio (how many view pixels each CSS pixel of WebView occupies) of the page without viewport simulation, and the display where the view is when measuring it. */
        @Volatile var baseDpr: Double? = null
        @Volatile var baseDprDisplay = -1
        /** Viewport emulation has been set up on this session; set the devicePixelRatio read on the subsequent page. */
        @Volatile var metricsSet = false
        @Volatile var emulatedDpr: Double? = null
        /** Desktop identity patch injected at the beginning of the document (main thread active); null for mobile version. */
        var identityScript: ScriptHandler? = null
        /** The system does not support the same patch number registered on this session when the document starts to be injected. */
        @Volatile var sessionScriptId: String? = null
    }

    /** A connection method. */
    private class Path(val route: Route, val transport: CdpTransport)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val links = ConcurrentHashMap<WebTab, Link>()
    private val pathLock = Mutex()
    @Volatile private var path: Path? = null
    @Volatile private var directFailed = false
    @Volatile private var relayFailedAt = 0L
    @Volatile private var modes: SiteModes? = null
    @Volatile private var desktop: JsonObject? = null
    @Volatile private var desktopUa: String? = null
    @Volatile private var desktopMetadata: UserAgentMetadata? = null
    @Volatile private var defaultMetadata: UserAgentMetadata? = null
    /** The default mobile identity of WebView (UA-CH in the form of UA and CDP): When the language is selected in the mobile version, it will be copied and only the language will be changed. */
    @Volatile private var defaultUa: String = ""
    @Volatile private var defaultMetadataJson: JsonObject? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var debuggingOn = false

    private val socketName: String get() = DevtoolsSocket.name(Process.myPid())

    @Synchronized
    private fun init(context: Context, st: WebSettings) {
        if (!debuggingOn) {
            WebView.setWebContentsDebuggingEnabled(true)
            debuggingOn = true
        }
        if (modes == null) modes = SiteModes(File(context.applicationContext.filesDir, "web"))
        if (appContext == null) appContext = context.applicationContext
        if (desktopUa != null) return
        val defaultUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        this.defaultUa = defaultUa
        val (major, full) = DesktopProfile.version(defaultUa) ?: ("120" to "120.0.0.0")
        val metadataOk = WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)
        // Get your core, UA-CH, and switch it back to the mobile site before you change the settings for the first time
        val probe = if (metadataOk) runCatching { WebSettingsCompat.getUserAgentMetadata(st) }.getOrNull() else null
        val engine = probe?.brandVersionList?.map { Brand(it.brand, it.majorVersion, it.fullVersion) }
        val brands = DesktopProfile.brands(engine, major, full)
        defaultMetadata = probe
        defaultMetadataJson = probe?.let { m ->
            DesktopProfile.metadata(
                m.brandVersionList.map { Brand(it.brand, it.majorVersion, it.fullVersion) }, m.fullVersion.orEmpty(), m.platform.orEmpty(),
                m.platformVersion.orEmpty(), m.architecture.orEmpty(), m.model.orEmpty(), m.isMobile,
                if (m.bitness == UserAgentMetadata.BITNESS_DEFAULT) "" else m.bitness.toString(), m.isWow64,
            )
        }
        desktopMetadata = if (metadataOk) {
            UserAgentMetadata.Builder()
                .setBrandVersionList(brands.map { UserAgentMetadata.BrandVersion.Builder().setBrand(it.brand).setMajorVersion(it.major).setFullVersion(it.full).build() })
                .setFullVersion(full).setPlatform(DesktopProfile.PLATFORM).setPlatformVersion("").setArchitecture("x86")
                .setModel("").setMobile(false).setBitness(64).setWow64(false).build()
        } else null
        desktop = DesktopProfile.userAgentOverride(major, full, brands)
        desktopUa = DesktopProfile.userAgent(major)
    }

    /**
     * The Accept-Language corresponding to the language selected by the user in ULTRON-PRO; the following system is null. The label is first completed according to the common writing method of ICU.
     * (en → en-Latn-US) is then written as a request header.
     */
    private fun chosenAcceptLanguage(): String? {
        val tag = appContext?.let { runCatching { AppLanguage.current(it).tag }.getOrNull() } ?: return null
        return PageLanguage.acceptLanguage(ULocale.addLikelySubtags(ULocale.forLanguageTag(tag)).toLanguageTag())
    }

    // Backward level: UA, UA-CH (when supported), wide view. Simulation is followed by simulation (language only is authentic, see reloading in [attach])
    private fun applySettings(st: WebSettings, mobile: Boolean) {
        st.userAgentString = if (mobile) null else desktopUa
        st.useWideViewPort = !mobile
        st.loadWithOverviewMode = !mobile
        val meta = if (mobile) defaultMetadata else desktopMetadata
        if (meta != null && WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            runCatching { WebSettingsCompat.setUserAgentMetadata(st, meta) }
        }
    }

    private fun cached(tab: WebTab): CdpSession? {
        val link = links[tab] ?: return null
        link.session?.takeIf { !it.closed.value }?.let { return it }
        if (!tab.destroyed && !link.lock.isLocked && retryAllowed(link)) scope.launch { attach(link) }
        return null
    }

    private fun retryAllowed(link: Link) =
        link.degradedAt == 0L || SystemClock.elapsedRealtime() - link.degradedAt >= DEGRADED_RETRY_MS

    private suspend fun attach(link: Link): CdpSession? = link.lock.withLock {
        link.session?.takeIf { !it.closed.value }?.let { return it }
        val tab = link.tab
        if (tab.destroyed || tab.crashed || links[tab] !== link || !retryAllowed(link)) return null
        val p = path() ?: return null
        val s = try {
            link.targetId?.let { reopen(p, it) } ?: find(p, link)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UltronProLog.w(TAG, "attach tab ${tab.id}: ${e.message}")
            null
        }
        if (s == null) {
            link.degradedAt = SystemClock.elapsedRealtime()
            // The proxy connection path may have been broken (the assistant is gone): recheck next time
            if (p.route == Route.Relay) invalidate(p)
            return null
        }
        link.session = s
        link.degradedAt = 0L
        link.configured = null
        // No simulation on new session (WebView canceled when disconnected)
        link.metricsSet = false
        link.sessionScriptId = null
        runCatching { configure(link, s) }.onFailure { UltronProLog.w(TAG, "emulation on tab ${tab.id}: ${it.message}") }
        if (!link.everAttached && link.loadedBeforeAttach && (!link.mobile || link.acceptLanguage != null)) {
            // The page is loaded (out of the tag, first page does not wait for the session, etc.) before the simulation is completed: reload the page by desktop or the selected language.
            // There is no language item in the WebView settings. Only simulation can change the request header, so the mobile version must also reload when the language is selected.
            withContext(Dispatchers.Main) { if (!tab.destroyed) tab.view.reload() }
        }
        link.everAttached = true
        watch(link, s)
        s
    }

    private suspend fun configure(link: Link, s: CdpSession) {
        val mobile = link.mobile
        if (mobile) {
            // Following system timespace UA is the uncovering back to the WebView settings (reverted default); copying default identity when language is selected, changing only language
            s.send("Emulation.setUserAgentOverride", PageLanguage.mobileOverride(defaultUa, defaultMetadataJson, link.acceptLanguage), timeoutMs = CALL_TIMEOUT_MS)
            s.send("Emulation.clearDeviceMetricsOverride", timeoutMs = CALL_TIMEOUT_MS)
            link.metricsSet = false
            s.inputScale = 1.0
            link.inputScale = 1.0
            DesktopProfile.clearMediaCall().let { (m, p) -> runCatching { s.send(m, p, timeoutMs = CALL_TIMEOUT_MS) } }
            link.sessionScriptId?.let { id ->
                runCatching { s.send("Page.removeScriptToEvaluateOnNewDocument", buildJsonObject { put("identifier", id) }, timeoutMs = CALL_TIMEOUT_MS) }
                link.sessionScriptId = null
            }
        } else {
            // Use host 's default desktop viewer size when unset
            val (size, display) = withContext(Dispatchers.Main) {
                val v = link.tab.view
                (if (v.width > 0 && v.height > 0) v.width to v.height else DesktopProfile.HOST_WIDTH to DesktopProfile.HOST_HEIGHT) to (v.display?.displayId ?: -1)
            }
            val (w, h) = size
            desktop?.let { s.send("Emulation.setUserAgentOverride", PageLanguage.withLanguage(it, link.acceptLanguage), timeoutMs = CALL_TIMEOUT_MS) }
            // Touch, pointer and suspension: each one is fired alone, the one that is not recognized by the kernel is not the other
            for ((m, p) in DesktopProfile.emulationCalls()) {
                runCatching { s.send(m, p, timeoutMs = CALL_TIMEOUT_MS) }.onFailure { Log.i(TAG, "$m not applied on tab ${link.tab.id}: ${it.message}") }
            }
            if (link.sessionScriptId == null && !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                link.sessionScriptId = runCatching {
                    s.send("Page.addScriptToEvaluateOnNewDocument", buildJsonObject { put("source", DesktopProfile.identityScript()) }, timeoutMs = CALL_TIMEOUT_MS)["identifier"]
                        ?.jsonPrimitive?.contentOrNull
                }.getOrNull()
            }
            val hand = link.handOperated
            val fit = if (hand) null else DesktopProfile.fitScale(w, baseDpr(link, s, display).toFloat())
            DesktopProfile.viewportCall(hand, w, h, fit).let { (m, p) -> s.send(m, p, timeoutMs = CALL_TIMEOUT_MS) }
            link.metricsSet = !hand
            link.emulatedDpr = if (hand) null else readDpr(s)
            // The coordinates of the Input domain after scaling explain by the view (DIP) before scaling: caller to CSS pixels as usual, multiply the dispatch
            s.inputScale = fit ?: 1.0
            link.inputScale = s.inputScale
            Log.i(TAG, if (hand) "tab ${link.tab.id} desktop identity without viewport emulation (hand-operated)" else "tab ${link.tab.id} desktop viewport fitted to ${w}x$h view px (scale $fit)")
        }
        link.configured = mobile
    }

    /**
     * How many view pixels does WebView occupy per CSS pixel without emulation. It depends on the display density recognized by WebView. The display may change when the view is changed.
     * So press the display mark; when you want the weight, cancel the simulation first, and then take the value read on the page when you leave the simulation.
     */
    private suspend fun baseDpr(link: Link, s: CdpSession, display: Int): Double {
        link.baseDpr?.takeIf { link.baseDprDisplay == display }?.let { return it }
        var v = if (link.metricsSet) {
            s.send("Emulation.clearDeviceMetricsOverride", timeoutMs = CALL_TIMEOUT_MS)
            link.metricsSet = false
            var cur: Double? = null
            val until = SystemClock.elapsedRealtime() + DPR_SETTLE_MS
            while (SystemClock.elapsedRealtime() < until) {
                cur = readDpr(s)
                if (cur != null && cur != link.emulatedDpr) break
                delay(DPR_POLL_MS)
            }
            cur
        } else readDpr(s)
        if (v == null || v <= 0) v = link.baseDpr ?: withContext(Dispatchers.Main) { link.tab.view.resources.displayMetrics.density.toDouble() }
        link.baseDpr = v
        link.baseDprDisplay = display
        return v
    }

    private suspend fun readDpr(s: CdpSession): Double? = runCatching {
        s.evaluate("devicePixelRatio", timeoutMs = CALL_TIMEOUT_MS)["value"]?.jsonPrimitive?.contentOrNull?.toDouble()
    }.getOrNull()

    private fun watch(link: Link, s: CdpSession) {
        scope.launch {
            s.closed.first { it }
            val tab = link.tab
            if (links[tab] !== link || tab.destroyed || tab.crashed || link.session !== s) return@launch
            link.session = null
            // Every breakout line is reconnected; it's not connected to this label, so try again in a while
            delay(RECONNECT_BACKOFF_MS)
            if (attach(link) == null) UltronProLog.w(TAG, "tab ${tab.id} lost its devtools session and could not reconnect: degraded")
        }
    }

    /** Known targetId: Directly connect back (the correspondence between the label and the target remains unchanged across navigations). If the target is gone, it is null. */
    private suspend fun reopen(p: Path, targetId: String): CdpSession? {
        val t = CdpDiscovery.list(p.transport, socketName, timeoutMs = DISCOVERY_TIMEOUT_MS).firstOrNull { it.id == targetId } ?: return null
        val ws = t.webSocketDebuggerUrl ?: return null
        return connect(p, ws)
    }

    private suspend fun find(p: Path, link: Link): CdpSession? {
        val tab = link.tab
        val marker = UUID.randomUUID().toString()
        if (!mark(tab, marker)) return null
        val claimed = links.values.mapNotNull { l -> l.targetId.takeIf { l !== link } }.toSet()
        val tabUrl = withContext(Dispatchers.Main) { tab.view.url }
        val candidates = TargetMatch.candidates(CdpDiscovery.list(p.transport, socketName, timeoutMs = DISCOVERY_TIMEOUT_MS), claimed, tabUrl)
        for (t in candidates) {
            val s = connect(p, t.webSocketDebuggerUrl!!) ?: continue
            val v = runCatching {
                s.evaluate(TargetMatch.READ_SCRIPT, timeoutMs = MARK_TIMEOUT_MS)["value"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            if (TargetMatch.isMarker(v, marker)) {
                runCatching { s.evaluate(TargetMatch.CLEAR_SCRIPT, timeoutMs = MARK_TIMEOUT_MS) }
                link.targetId = t.id
                return s
            }
            s.close()
        }
        UltronProLog.w(TAG, "no devtools target carries tab ${tab.id}'s marker (${candidates.size} candidates)")
        return null
    }

    // Handshakes have ceilings, and the handshakes that are stuck don't keep locks on labels
    private suspend fun connect(p: Path, webSocketUrl: String): CdpSession? =
        try {
            CdpSession.connect(p.transport, socketName, CdpDiscovery.webSocketPath(webSocketUrl), handshakeTimeoutMs = CONNECT_TIMEOUT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UltronProLog.w(TAG, "devtools connect via ${p.route}: ${e.message}")
            null
        }

    /** Write the tag in the current document of the tag (executed by the main thread) and wait for it to complete. */
    private suspend fun mark(tab: WebTab, marker: String): Boolean {
        val done = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) {
            if (tab.destroyed) done.complete(false)
            else tab.view.evaluateJavascript(TargetMatch.markScript(marker)) { done.complete(true) }
        }
        return withTimeoutOrNull(MARK_TIMEOUT_MS) { done.await() } ?: false
    }

    private suspend fun path(): Path? = pathLock.withLock {
        val forced = forceRoute
        if (forced == Route.None) return publish(null, Route.None)
        path?.let { if (forced == null || it.route == forced) return it }
        if (forced == Route.Direct || (forced == null && !directFailed)) {
            val direct = DirectTransport()
            if (probe(direct)) return publish(Path(Route.Direct, direct), Route.Direct)
            if (forced == null) {
                directFailed = true
                Log.i(TAG, "direct devtools connection refused; trying the phone helper")
            }
        }
        if (forced == Route.Relay || forced == null) {
            if (forced == null && SystemClock.elapsedRealtime() - relayFailedAt < RELAY_RETRY_MS && relayFailedAt != 0L) return publish(null, Route.None)
            relay?.let { open ->
                val t = RelayTransport(open)
                if (probe(t)) return publish(Path(Route.Relay, t), Route.Relay)
                relayFailedAt = SystemClock.elapsedRealtime()
            }
        }
        publish(null, Route.None)
    }

    private fun publish(p: Path?, r: Route): Path? {
        path = p
        _route.value = r
        _available.value = p != null
        return p
    }

    private suspend fun invalidate(p: Path) = pathLock.withLock {
        if (path === p) publish(null, Route.Unknown)
    }

    private suspend fun probe(t: CdpTransport): Boolean =
        runCatching { CdpDiscovery.version(t, socketName, timeoutMs = PROBE_TIMEOUT_MS) }.isSuccess

    companion object {
        private const val TAG = "UltronProDevtools"
        private const val ATTACH_TIMEOUT_MS = 3_000L
        /** The upper limit of the waiting session before the first navigation: you cannot delay opening the webpage for too long if you cannot connect. */
        private const val BEFORE_LOAD_WAIT_MS = 2_500L
        private const val PROBE_TIMEOUT_MS = 2_000L
        private const val DISCOVERY_TIMEOUT_MS = 3_000L
        private const val CONNECT_TIMEOUT_MS = 2_000L
        private const val MARK_TIMEOUT_MS = 2_000L
        private const val CALL_TIMEOUT_MS = 3_000L
        private const val RECONNECT_BACKOFF_MS = 500L
        private const val DPR_SETTLE_MS = 500L
        private const val DPR_POLL_MS = 50L
        /** Retry the downgraded label after so long (the assistant may have started again). */
        private const val DEGRADED_RETRY_MS = 60_000L
        /** It took so long to test again after the proxy connection test failed (the assistant may not have gotten up yet). */
        private const val RELAY_RETRY_MS = 15_000L

        /** The copy in the process (given by App). */
        fun of(context: Context): WebDevtools = WebOwner.of(context).webDevtools
    }
}
