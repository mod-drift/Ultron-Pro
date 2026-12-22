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
 * A web page tag: a WebView plus its loading status. The desktop version of the web page is opened by default, and you can switch back to the mobile version by pressing the site (see [WebDevtools]).
 * Must be created in the main thread; [assetLoaders] is only used for web pages that come with apps such as local fixtures (one for each domain name).
 * When the system supports multiple configurations, use an independent web configuration named ultronpro (cookies and storage are separated from other WebViews in the system).
 * The permission application for the page (positioning, camera, microphone, MIDI, protected media) is silently rejected by default; the user will be asked by the interface for tags that the user sees.
 * Links to the App will not be jumped; downloads will not be accepted at the moment.
 * The page-bulb box (alert/confirm/prompt, exit page confirmation) does not pop up the system dialogue box and records the return of [dialogs] and so on (or the browser page for the user).
 */
@SuppressLint("SetJavaScriptEnabled")
class WebTab(
    context: Context,
    val id: String,
    ownerTaskId: String,
    private val assetLoaders: List<WebViewAssetLoader> = emptyList(),
    /** The DevTools session entry for this label; the default is the one in the process. */
    val devtools: WebDevtools = WebDevtools.of(context),
) {
    /** The tag pool receives what happens on the tag. All are called back on the main thread. */
    interface Listener {
        fun onPageFinished(tab: WebTab) {}
        fun onCrashed(tab: WebTab) {}
        fun onExternalLink(tab: WebTab, link: ExternalLink) {}
        /** The page needs to open a new window; return true to indicate that it has been accepted (hand the WebView of the new tab to [resultMsg]). */
        fun onCreateWindow(tab: WebTab, isUserGesture: Boolean, resultMsg: Message): Boolean = false
        /** The page needs to close its own window (window.close()). */
        fun onCloseWindow(tab: WebTab) {}
        /** The page triggers downloading (only saves, does not open or install). */
        fun onDownload(tab: WebTab, url: String, userAgent: String, contentDisposition: String?, mime: String?) {}
        /** The page address, title or loading progress has changed (refresh the address bar and progress bar for visible tags). */
        fun onPageChanged(tab: WebTab) {}
        /** The main document starts to change to a new page (not just address changes, page jumps). */
        fun onNavigationStarted(tab: WebTab) {}
        /** The page pops up, record it in [dialogs] and wait for a reply. */
        fun onDialog(tab: WebTab) {}
        /** Received the favicon of the current page. */
        fun onIcon(tab: WebTab, icon: Bitmap) {}
        /** The user needs to select a file when viewing the tag: the system selector is popped up from the interface, and [callback] receives the selected file (cancel to null). Return true to continue. */
        fun onFileChooser(tab: WebTab, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean = false
        /** The tags viewed by the user themselves require a camera, microphone, etc.: the user is asked by the interface, and [request] is agreed or rejected by the interface. Return true to continue. */
        fun onPermissionRequest(tab: WebTab, request: PermissionRequest): Boolean = false
        fun onPermissionRequestCanceled(tab: WebTab, request: PermissionRequest) {}
        /** Positioning of tags viewed by the user: the interface asks the user, [callback] the interface responds. Return true to continue. */
        fun onGeolocationRequest(tab: WebTab, origin: String?, callback: GeolocationPermissions.Callback): Boolean = false
        fun onGeolocationPermissionsHidePrompt(tab: WebTab) {}
        /** If the webpage wants to play the video in full screen: the interface covers the [view] on the entire screen, and keeps the callback, and hands it to the caller when exiting. Return true to continue. */
        fun onFullscreen(tab: WebTab, view: View, callback: WebChromeClient.CustomViewCallback): Boolean = false
        /** The web page needs to exit full screen. */
        fun onExitFullscreen(tab: WebTab) {}
    }

    /**
     * web_upload is the file that is placed here first and is to be handed over to the page file selection box (the content:// address of the workspace file);
     * Take it away once when the selection box pops up. If there are no documents to be submitted, the selection box is directly canceled. Only read and write on the main thread.
     */
    var pendingUpload: List<Uri>? = null

    /** The number of times the selection box was popped up on the page but there were no pending documents (cancelled). */
    var choosersRefused: Int = 0
        private set

    /** This label belongs to a task (the user ' s own browser page is its own number); the user closes the page to which the task is lent, and the task is replaced by the task. */
    var ownerTaskId: String = ownerTaskId
        internal set

    val view: WebView = WebView(context)

    /** The page popup that waits for a reply on this label. */
    val dialogs = PageDialogs()

    var listener: Listener? = null

    /** The proxy authentication retry limit of the current main document (only moved on the main thread). */
    private val proxyAuth = WebProxyAuth()

    /** Whether the main document is loading. Only read and write on the main thread. */
    var loading: Boolean = false
        private set

    /** The loading progress of the main document (0–100). Only read and write on the main thread. */
    var progress: Int = 0
        private set

    /** Whether the latest [load] has waited until the loading is completed (including the error page); the timeout is false. */
    var lastLoadFinished: Boolean = false
        private set

    /** The latest HTTP error status of the main document (4xx/5xx); if it cannot be obtained or there is no error, it is null. */
    var httpErrorStatus: Int? = null
        private set

    /** The error code given by the browser when the main document was not opened last time (such as net::ERR_NAME_NOT_RESOLVED); if it is opened or there is no error, it is null. */
    var mainFrameError: String? = null
        private set

    /** During the latest [load], the page became a download (the main document is a file). */
    var loadBecameDownload: Boolean = false
        private set

    /** The latest blocked app link; cleared at the beginning of [load]. */
    var lastExternalLink: ExternalLink? = null
        private set

    /** True after [destroy]. */
    @Volatile var destroyed: Boolean = false
        private set

    /** This is true after the rendering process crashes or is recycled by the system. The tag can no longer be used and will be reopened by the upper layer. */
    @Volatile var crashed: Boolean = false
        private set

    /** The rendering process did not crash by itself, but was recovered by the system to free up memory ([crashed] is true at the same time). */
    @Volatile var reclaimed: Boolean = false
        private set

    private var pending: CompletableDeferred<Boolean>? = null
    // After launching the new load, wait until it has its own onPageStarted to recognize onPageFinished. The last scheduled return of the late navigation is not counted
    private var armed = false
    private var mainFrameFailed = false
    private var mainUrl: String? = null

    init {
        // Configure to be set before WebView does anything else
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
            // New window handed to tab pool via onCreateWindow; script cannot open a window without user operations
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
        }
        devtools.prepare(this, context)
        // Third party Cookie closed (decided); follow-up site required separate
        cookieManager().setAcceptThirdPartyCookies(view, false)
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? =
                assetLoaders.firstNotNullOfOrNull { it.shouldInterceptRequest(request.url) }

            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                // Jump App links (intent:, custom protocol, application store) do not jump; only the master document tells the tab pool (silently stopped in the subframe)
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

            // The network agent wants the account code: only the HTTP agent in the setup network agent, and then the answer is no more
            // The site's own login box is not filled in here
            override fun onReceivedHttpAuthRequest(v: WebView, handler: HttpAuthHandler, host: String?, realm: String?) {
                val credentials = proxyAuth.credentialsFor(host)
                if (credentials == null) {
                    handler.cancel()
                    return
                }
                handler.proceed(credentials.first, credentials.second)
            }

            // There's no question of continuing the certificate
            override fun onReceivedSslError(v: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (error.url == mainUrl) {
                    mainFrameFailed = true
                    mainFrameError = "certificate_error ${error.primaryError}"
                }
            }

            // Returning true is not linked to the entire App killed; tags are disabled and destroyed by label pool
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

            // Page Blink: return if recorded (return to true for self-processing, system does not pop) and do not take the interface line; the script stops before answering
            override fun onJsAlert(v: WebView, url: String?, message: String?, result: JsResult): Boolean =
                held(PageDialog.ALERT, message, null, result)

            override fun onJsConfirm(v: WebView, url: String?, message: String?, result: JsResult): Boolean =
                held(PageDialog.CONFIRM, message, null, result)

            override fun onJsPrompt(v: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean =
                held(PageDialog.PROMPT, message, defaultValue, result)

            override fun onJsBeforeUnload(v: WebView, url: String?, message: String?, result: JsResult): Boolean =
                held(PageDialog.BEFORE_UNLOAD, message, null, result)

            // Users may not see this label and do not agree on behalf of user points; user-viewed tabs are asked by interface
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

            // File selection box: agent first put the pre-positioned workspace file (take-out and clear); user-reader 's tab-interface system selection
            //Full-screen video: the side that is given to the visible label covers the entire screen; exit immediately if no one picks up the video
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (listener?.onFullscreen(this@WebTab, view, callback) == true) return
                callback.onCustomViewHidden()
            }

            override fun onHideCustomView() {
                listener?.onExitFullscreen(this@WebTab)
            }

            // File Selection Box: Hand web_upload only the pre-positioned workspace file and remove it; cancel without, not click the system selection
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
        // The download is not accepted yet, and will be taken over by the download module.
        //The download is handed over to the tag pool (dropped into the workspace); the file is not opened or installed.
        view.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            val l = listener
            if (l == null) Log.i(TAG, "download ignored on tab $id: ${url.take(80)}")
            else l.onDownload(this, url, userAgent.orEmpty(), contentDisposition, mimetype)
            // The navigation that was waiting for loading was turned into a download: the page was not loaded, and not waiting for time to be overloaded
            if (pending != null) {
                loadBecameDownload = true
                loading = false
                finish(false)
            }
        }
    }

    /** Note down the page pop-up box; the reply is handed to the browser in the main thread (JsResult can only be returned once). */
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
        // Loaded bullet frame: Page stopped here, loaded and waiting no longer until time was out
        if (pending != null) finish(true)
        return true
    }

    private fun finish(ok: Boolean) {
        pending?.complete(ok)
        pending = null
        armed = false
    }

    /** Open the URL and wait for the main document to load; timeout, main document error, or HTTP 4xx/5xx returns false. Only http/https URLs are accepted. */
    suspend fun load(url: String, timeoutMs: Long = 20_000): Boolean = withContext(Dispatchers.Main) {
        if (crashed) return@withContext false
        WebUrlPolicy.checkNavigable(url)?.let {
            UltronProLog.w(TAG, "refused to load a non-web address on tab $id: $it")
            lastLoadFinished = false
            return@withContext false
        }
        // Set the desktop table before the first navigation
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
        // ULTRON-PRO is going to open a web site, and it is going to be a page at this moment: the main document is like a browser "upload" asking the server (no change back to 304, use the cache) and it is going to be a new one
        // Do not treat old copies without a valid date as new ones; images and scripts on the page will be cached as usual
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
     * Pause the video and audio in the page: both the main document and the same-origin iframe are paused (a cross-origin iframe cannot enter its document).
     * Use it when the label is still there but there is no place to turn off its sound on the interface (leave the browser page); when you come back, it will not continue playing by itself and requires the user to click again. Called by the main thread.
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
        /** Pause the video and audio in the page: the main document and the same-origin iframe, at most 4 levels down; the cross-origin read document will be thrown, and it will be returned after catching it. */
        private const val PAUSE_MEDIA = "(function(){function p(w,d){var m,i,f;try{m=w.document.querySelectorAll('video,audio')}catch(e){return}" +
            "for(i=0;i<m.length;i++){try{m[i].pause()}catch(e){}}if(d<=0)return;" +
            "f=w.document.querySelectorAll('iframe');for(i=0;i<f.length;i++){try{if(f[i].contentWindow)p(f[i].contentWindow,d-1)}catch(e){}}}" +
            "p(window,4)})()"
        private val REVALIDATE = mapOf("Cache-Control" to "max-age=0")

        /**
         * Cookie library where web page login data is located: When supporting multiple configurations, it is configured by ultronpro, otherwise it is the default. Called by the main thread.
         * When multiple configurations are not supported, it is shared with any other WebView in the App process: there must be no other WebView in the App to handle website login, otherwise the login status will be mixed together.
         */
        fun cookieManager(): CookieManager =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getOrCreateProfile(PROFILE).cookieManager
            } else {
                CookieManager.getInstance()
            }

        /** Web storage (localStorage, IndexedDB, etc.) with the same configuration as [cookieManager]. Called by the main thread. */
        fun webStorage(): WebStorage =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getOrCreateProfile(PROFILE).webStorage
            } else {
                WebStorage.getInstance()
            }
    }
}
