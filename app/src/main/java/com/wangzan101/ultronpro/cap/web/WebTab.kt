package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.diag.UltronProLog
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Message
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.wangzan101.ultronpro.core.cap.web.DialogReply
import com.wangzan101.ultronpro.core.cap.web.ExternalLink
import com.wangzan101.ultronpro.core.cap.web.PageDialogs
import com.wangzan101.ultronpro.core.screen.uistate.PageDialog
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import com.wangzan101.ultronpro.cap.web.cdp.WebDevtools
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A webpage tag: a WebView plus its loading status. By default, the desktop version opens the webpage, and by clicking the site, you can switch back to the mobile version (see [WebDevtools]).
 * Must be created on the main thread; [assetLoaders] Only for local fixtures on the webpages that come with these apps (one per domain).
 * When the system supports multiple configurations, a standalone web configuration called ultronpro is used (cookies and storage are separated from other WebViews in the system).
 * Permission requests for pages (positioning, camera, microphone, MIDI, protected media) are silently rejected by default; The label users themselves view is asked by the interface.
 * Skip to app links; Downloads are not being accepted for now.
 * Page pop-up (alert/confirm/prompt, exit page confirmation) does not show system dialogs; instead, reply from agents such as [dialogs] (or the user's own browser page).
 */
@SuppressLint("SetJavaScriptEnabled")
class WebTab(
    context: Context,
    val id: String,
    ownerTaskId: String,
    private val assetLoaders: List<WebViewAssetLoader> = emptyList(),
    /** This tab is the DevTools session entry; By default, it is the part in the process. */
    val devtools: WebDevtools = WebDevtools.of(context),
) {
    /** The label pool receives what happens on the label. All are pullbacks on the main thread. */
    interface Listener {
        fun onPageFinished(tab: WebTab) {}
        fun onCrashed(tab: WebTab) {}
        fun onExternalLink(tab: WebTab, link: ExternalLink) {}
        /** The page should open a new window; Returning true means it has been received (handing over the WebView with the new tag to [resultMsg]). */
        fun onCreateWindow(tab: WebTab, isUserGesture: Boolean, resultMsg: Message): Boolean = false
        /** The page should close its own window (window.close()). */
        fun onCloseWindow(tab: WebTab) {}
        /** The page triggered the download (save only, do not open or install). */
        fun onDownload(tab: WebTab, url: String, userAgent: String, contentDisposition: String?, mime: String?) {}
        /** Page address, title, or loading progress have changed (refresh the address bar and progress bar for visible tags). */
        fun onPageChanged(tab: WebTab) {}
        /** The main document begins to switch to a new page (not just address changes or in-page navigation). */
        fun onNavigationStarted(tab: WebTab) {}
        /** A pop-up box appeared on the page; I recorded it in [dialogs] and waited for a reply. */
        fun onDialog(tab: WebTab) {}
        /** Received the site icon for the current page. */
        fun onIcon(tab: WebTab, icon: Bitmap) {}
        /** For the label the user wants to select: the system selector will pop up in the interface, and [callback] will receive the selected file (unmarked as null). Returning true means to continue. */
        fun onFileChooser(tab: WebTab, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean = false
        /** Tags the user themselves see require camera, microphone, etc.: the interface asks the user, and the interface agrees or rejects. Returning true means to continue. */
        fun onPermissionRequest(tab: WebTab, request: PermissionRequest): Boolean = false
        fun onPermissionRequestCanceled(tab: WebTab, request: PermissionRequest) {}
        /** Tags the user is viewing themselves should be positioned: the interface asks the user, and the interface responds with [callback]. Returning true means to continue. */
        fun onGeolocationRequest(tab: WebTab, origin: String?, callback: GeolocationPermissions.Callback): Boolean = false
        fun onGeolocationPermissionsHidePrompt(tab: WebTab) {}
        /** To play video in full screen on a webpage: the interface covers [view] across the entire screen, leaving the callback open and handing it over to the caller when exiting. Returning true means to continue. */
        fun onFullscreen(tab: WebTab, view: View, callback: WebChromeClient.CustomViewCallback): Boolean = false
        /** Webpage must exit full screen. */
        fun onExitFullscreen(tab: WebTab) {}
    }

    /**
     * web_upload The files placed here first to be sent to the page file selection box (the content:// address of the workspace file);
     * Pick once when the selection box pops up. If there are no documents to be submitted, the checkbox is cleared directly. Only read and write on the main thread.
     */
    var pendingUpload: List<Uri>? = null

    /** Number of times the page popped up a checkbox but no pending files (canceled). */
    var choosersRefused: Int = 0
        private set

    /** Which task does this tag belong to (the user's own browser page is its own number); When a user closes the page borrowed to a task, the task is accepted and changed to that task. */
    var ownerTaskId: String = ownerTaskId
        internal set

    val view: WebView = WebView(context)

    /** This tab shows a pop-up on the page waiting for a reply. */
    val dialogs = PageDialogs()

    var listener: Listener? = null

    /** The agent authentication retry quota for the current main document (only on the main thread). */
    private val proxyAuth = WebProxyAuth()

    /** Whether the main document is loading. Only read and write on the main thread. */
    var loading: Boolean = false
        private set

    /** Load progress of the main document (0–100). Only read and write on the main thread. */
    var progress: Int = 0
        private set

    /** Did the most recent [load] wait for loading to complete (including error pages); Timeout is false. */
    var lastLoadFinished: Boolean = false
        private set

    /** HTTP error status of the most recent main document (4xx/5xx); Cannot be obtained or no error is null. */
    var httpErrorStatus: Int? = null
        private set

    /** The error code the browser gave when the main document was not opened most recently (e.g., net::ERR_NAME_NOT_RESOLVED); Enabled or no error is null. */
    var mainFrameError: String? = null
        private set

    /** During the most recent [load] period, the page changed to download (the main document is a file). */
    var loadBecameDownload: Boolean = false
        private set

    /** The most recent app link that was stopped; [load] Clear at the start. */
    var lastExternalLink: ExternalLink? = null
        private set

    /** True after [destroy]. */
    @Volatile var destroyed: Boolean = false
        private set

    /** If the rendering process crashes or is reclaimed by the system, it returns to true, and the tag can no longer be used and is reopened by the higher-level platform. */
    @Volatile var crashed: Boolean = false
        private set

    /** The rendering process did not crash itself; it was reclaimed by the system to free up memory ([crashed] and set to true). */
    @Volatile var reclaimed: Boolean = false
        private set

    private var pending: CompletableDeferred<Boolean>? = null
    // After starting a new load, it must wait for its own onPageStarted before recognizing onPageFinished; a late completion callback from the last navigation does not count
    private var armed = false
    private var mainFrameFailed = false
    private var mainUrl: String? = null

    init {
        // Configure settings before WebView does anything else
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getOrCreateProfile(PROFILE)
            WebViewCompat.setProfile(view, PROFILE)
        }
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            @Suppress("DEPRECATION")
            saveFormData = false
            setGeolocationEnabled(false)
            // The new window is handed over to the tag pool via onCreateWindow; Scripts cannot open windows automatically without user intervention
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
        }
        devtools.prepare(this, context)
        // Third-party cookie closure (ruling); If there are future stations that need to be assigned separately
        cookieManager().setAcceptThirdPartyCookies(view, false)
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? =
                assetLoaders.firstNotNullOfOrNull { it.shouldInterceptRequest(request.url) }

            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                // Do not jump to app links (intent:, custom protocols, app store); Only the main document tells the tag pool (silence in the subframe is blocked).
                WebUrlPolicy.external(url)?.let { link ->
                    if (request.isForMainFrame) {
                        lastExternalLink = link
                        listener?.onExternalLink(this@WebTab, link)
                    }
                    return true
                }
                return false
            }

            override fun onPageStarted(v: WebView, url: String?, favicon: Bitmap?) {
                proxyAuth.onPageStarted()
                loading = true
                armed = true
                mainFrameFailed = false
                mainFrameError = null
                httpErrorStatus = null
                mainUrl = url
                devtools.onPageStarted(this@WebTab, url)
                listener?.onNavigationStarted(this@WebTab)
                listener?.onPageChanged(this@WebTab)
            }

            override fun doUpdateVisitedHistory(v: WebView, url: String?, isReload: Boolean) {
                listener?.onPageChanged(this@WebTab)
            }

            override fun onPageFinished(v: WebView, url: String?) {
                if (!armed) return
                loading = false
                finish(!mainFrameFailed)
                listener?.onPageFinished(this@WebTab)
            }

            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    mainFrameFailed = true
                    mainFrameError = error.description?.toString()?.takeIf { it.isNotBlank() } ?: "net::error ${error.errorCode}"
                }
            }

            override fun onReceivedHttpError(v: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) {
                    httpErrorStatus = response.statusCode
                    mainFrameFailed = true
                }
            }

            // When a network proxy asks for account and password: only answer the HTTP proxy in Settings › Network Proxy. If you answer a few times and still ask (account and password are incorrect), then stop answering;
            // The website's own login box is not filled here
            override fun onReceivedHttpAuthRequest(v: WebView, handler: HttpAuthHandler, host: String?, realm: String?) {
                val credentials = proxyAuth.credentialsFor(host)
                if (credentials == null) {
                    handler.cancel()
                    return
                }
                handler.proceed(credentials.first, credentials.second)
            }

            // If there is a problem with the certificate, it will not proceed
            override fun onReceivedSslError(v: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (error.url == mainUrl) {
                    mainFrameFailed = true
                    mainFrameError = "certificate_error ${error.primaryError}"
                }
            }

            // Returning true prevents the entire app from being killed; Labels are voided and destroyed by the label pool
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                UltronProLog.w(TAG, "renderer gone for tab $id crashed=${detail.didCrash()}")
                crashed = true
                reclaimed = !detail.didCrash()
                loading = false
                (view.parent as? ViewGroup)?.removeView(view)
                finish(false)
                listener?.onCrashed(this@WebTab)
                return true
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(v: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                if (resultMsg == null) return false
                return listener?.onCreateWindow(this@WebTab, isUserGesture, resultMsg) ?: false
            }

            override fun onCloseWindow(window: WebView) {
                listener?.onCloseWindow(this@WebTab)
            }

            override fun onProgressChanged(v: WebView, newProgress: Int) {
                progress = newProgress
                listener?.onPageChanged(this@WebTab)
            }

            override fun onReceivedTitle(v: WebView, title: String?) {
                listener?.onPageChanged(this@WebTab)
            }

            override fun onReceivedIcon(v: WebView, icon: Bitmap?) {
                if (icon != null) listener?.onIcon(this@WebTab, icon)
            }

            // Page pop-ups: Record them and return them (returning true means handling it yourself; the system won't pop up the box), does not occupy interface threads; The script on the previous page is paused
            override fun onJsAlert(v: WebView, url: String?, message: String?, result: JsResult): Boolean =
                held(PageDialog.ALERT, message, null, result)

            override fun onJsConfirm(v: WebView, url: String?, message: String?, result: JsResult): Boolean =
                held(PageDialog.CONFIRM, message, null, result)

            override fun onJsPrompt(v: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean =
                held(PageDialog.PROMPT, message, defaultValue, result)

            override fun onJsBeforeUnload(v: WebView, url: String?, message: String?, result: JsResult): Boolean =
                held(PageDialog.BEFORE_UNLOAD, message, null, result)

            // Users may not see this tag and may not click agree on their behalf; The label users view themselves is asked by the interface
            override fun onPermissionRequest(request: PermissionRequest) {
                if (listener?.onPermissionRequest(this@WebTab, request) == true) return
                request.deny()
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                listener?.onPermissionRequestCanceled(this@WebTab, request)
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                if (callback != null && listener?.onGeolocationRequest(this@WebTab, origin, callback) == true) return
                callback?.invoke(origin, false, false)
            }

            override fun onGeolocationPermissionsHidePrompt() {
                listener?.onGeolocationPermissionsHidePrompt(this@WebTab)
            }

            // File selection box: agent first uses web_upload to pre-set workspace files (remove and clear); The user can view the label interface and pop up the system selector
            // Full-screen video: Assign the visible label side to cover the entire screen; If no one answers, they immediately withdraw
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (listener?.onFullscreen(this@WebTab, view, callback) == true) return
                callback.onCustomViewHidden()
            }

            override fun onHideCustomView() {
                listener?.onExitFullscreen(this@WebTab)
            }

            // File selection box: Only submit web_upload Pre-placed workspace files, remove them and clear immediately; If not, cancel it; the system selector won't pop up
            override fun onShowFileChooser(v: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                val files = pendingUpload
                pendingUpload = null
                if (!files.isNullOrEmpty()) {
                    val picked = if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) files else files.take(1)
                    callback.onReceiveValue(picked.toTypedArray())
                    return true
                }
                if (listener?.onFileChooser(this@WebTab, callback, params) == true) return true
                choosersRefused++
                callback.onReceiveValue(null)
                return true
            }
        }
        // Downloads are temporarily not accepted; the download module takes over
        // Downloads are handed over to the tag pool (which falls into the workspace); Files do not open or install
        view.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            val l = listener
            if (l == null) Log.i(TAG, "download ignored on tab $id: ${url.take(80)}")
            else l.onDownload(this, url, userAgent.orEmpty(), contentDisposition, mimetype)
            // The navigation waiting to load changed to download: the page stopped loading and didn't have to wait for a timeout
            if (pending != null) {
                loadBecameDownload = true
                loading = false
                finish(false)
            }
        }
    }

    /** Record the page pop-ups; Replies are passed to the browser on the main thread (JsResult can only be recalled once). */
    private fun held(kind: String, message: String?, defaultText: String?, result: JsResult): Boolean {
        val text = message.orEmpty().take(PageDialog.MAX_MESSAGE)
        dialogs.open(PageDialog(kind, text, defaultText?.take(PageDialog.MAX_MESSAGE)), object : DialogReply {
            override fun accept(text: String?) {
                view.post { if (result is JsPromptResult && text != null) result.confirm(text) else result.confirm() }
            }
            override fun dismiss() {
                view.post { result.cancel() }
            }
        })
        Log.i(TAG, "page dialog $kind held on tab $id")
        listener?.onDialog(this)
        // Loading pop-up box: The page has stopped here, and the loading wait no longer takes timeout
        if (pending != null) finish(true)
        return true
    }

    private fun finish(ok: Boolean) {
        pending?.complete(ok)
        pending = null
        armed = false
    }

    /** Open the website and wait for the main document to load; Timeout, master document error, or HTTP 4xx/5xx return false. Only http/https URLs are accepted. */
    suspend fun load(url: String, timeoutMs: Long = 20_000): Boolean = withContext(Dispatchers.Main) {
        if (crashed) return@withContext false
        WebUrlPolicy.checkNavigable(url)?.let {
            UltronProLog.w(TAG, "refused to load a non-web address on tab $id: $it")
            lastLoadFinished = false
            return@withContext false
        }
        // Set up the desktop version simulation before the first navigation (if you can't connect, wait at most a short time, then open it as usual).
        devtools.beforeLoad(this@WebTab, url)
        if (crashed || destroyed) return@withContext false
        finish(false)
        lastExternalLink = null
        lastLoadFinished = false
        mainFrameError = null
        loadBecameDownload = false
        val done = CompletableDeferred<Boolean>()
        pending = done
        loading = true
        // ULTRON-PRO opens a website URL, and what you need is the current page: the main document is like a browser "refreshing" it first asks the server (if you haven't changed it, it returns to 304, still using the cache),
        // Don't treat old copies without expiration dates as new; Images and scripts on the page are cached as usual
        view.loadUrl(url, REVALIDATE)
        val ok = withTimeoutOrNull(timeoutMs) { done.await() }
        lastLoadFinished = ok != null
        if (ok == null) {
            if (pending === done) finish(false)
            view.stopLoading()
            loading = false
        }
        ok ?: false
    }

    /**
     * Pause video and audio on the page: pause both the main document and the source iframe (cross-source iframes cannot access its documentation).
     * Used when the tab is still in place but there is nowhere to turn off its sound on the interface (when leaving the browser page); After returning, it won't continue streaming by itself; users need to click again. Main thread call.
     */
    fun pauseMedia() {
        if (destroyed) return
        view.evaluateJavascript(PAUSE_MEDIA, null)
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        dialogs.close()
        devtools.release(this)
        listener = null
        finish(false)
        (view.parent as? ViewGroup)?.removeView(view)
        view.stopLoading()
        view.destroy()
    }

    companion object {
        private const val TAG = "UltronProWebTab"
        private const val PROFILE = "ultronpro"
        /** Pause video and audio on the page: main document and iframe from the same source, up to 4 layers down; Cross-source document reading will be discarded and returned as soon as it is caught. */
        private const val PAUSE_MEDIA = "(function(){function p(w,d){var m,i,f;try{m=w.document.querySelectorAll('video,audio')}catch(e){return}" +
            "for(i=0;i<m.length;i++){try{m[i].pause()}catch(e){}}if(d<=0)return;" +
            "f=w.document.querySelectorAll('iframe');for(i=0;i<f.length;i++){try{if(f[i].contentWindow)p(f[i].contentWindow,d-1)}catch(e){}}}" +
            "p(window,4)})()"
        private val REVALIDATE = mapOf("Cache-Control" to "max-age=0")

        /**
         * Cookie library containing webpage login data: Ultronpro is configured when multiple configurations are supported; otherwise, it is the default. Main thread call.
         * When multi-configuration is not supported, it can be shared with any other WebView in the app process: no other WebView in the app can handle website logins, otherwise login states will be mixed.
         */
        fun cookieManager(): CookieManager =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getOrCreateProfile(PROFILE).cookieManager
            } else {
                CookieManager.getInstance()
            }

        /** Web storage (localStorage, IndexedDB, etc.) configured in the same configuration as [cookieManager]. Main thread call. */
        fun webStorage(): WebStorage =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getOrCreateProfile(PROFILE).webStorage
            } else {
                WebStorage.getInstance()
            }
    }
}
