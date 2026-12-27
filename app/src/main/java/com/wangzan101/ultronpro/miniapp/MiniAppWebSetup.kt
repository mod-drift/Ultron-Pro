package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.diag.UltronProLog
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.wangzan101.ultronpro.core.miniapp.MiniAppManifest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.ByteArrayInputStream
import java.io.File

/**
 * WebView settings of the mini application page (design draft §8.1, §8.3): The interface directory is mapped to `https://app.ultronpro.local/`，
 * The component library that comes with the APK (assets `miniapp-lib/`) is mapped to `https://lib.ultronpro.local/`； Other addresses only have manifest declarations
 * `uses: net` Only allow it if it is https, otherwise 403 will be returned. Interception can only see ordinary requests, WebSocket cannot see: every file returned by the small application address has
 * [contentSecurityPolicy], when net is not declared, the page can only connect itself and the component library. WebRTC is not under the control of CSP, nor is it something that net should let go of:
 * Regardless of whether the statement declares net, its constructor is removed at the beginning of the document, and the iframe added by the page itself is also removed as soon as it is inserted into the document; the same is true for pre-connections that are not managed by CSP
 * (`<link rel=preconnect|dns-prefetch>`) and remove ([GUARD]) before entering the document.
 * File addresses and new windows are not allowed; the jump away from app.ultronpro.local is blocked, and the real interface is handed over to the system browser ([handOffExternal]).
 *
 * [install] Only set the WebView and do not load it; load [entryUrl]. When trying to run (`bridge == null`), put a fake `window.ultronpro` before the page script:
 * The query is given to an empty table, and the write is successful but does not touch any library. The schema is the tables and actions in the list; the page adjusts the actions that are not in the list and records them.
 * `window.__ultronproProbeErrors`. The real interface is [Look]: before the page script, put the theme variable on :root and put `window.ultronproStrings`.
 */
object MiniAppWebSetup {
    const val APP_HOST = "app.ultronpro.local"
    const val LIB_HOST = "lib.ultronpro.local"

    /** The address of the entrance to the mini application interface. */
    fun entryUrl(manifest: MiniAppManifest): String = "https://$APP_HOST/" + manifest.ui.trimStart('/')

    /** True Interface gives the page a look and feel with fixed text: [vars] are `--ultronpro-*` variable names to CSS values, [strings] are those keys for the component library FALLBACK. */
    data class Look(val vars: Map<String, String>, val strings: Map<String, String>)

    /** [appId] is only used for logging: the bridge recognizes small applications by itself. [look] Only the real interface is given (the theme and text are not included in the trial run). */
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun install(
        web: WebView,
        appId: String,
        uiDir: File,
        manifest: MiniAppManifest,
        bridge: MiniAppBridge?,
        probeMode: Boolean,
        look: Look? = null,
        /** The rendering process of the page is gone (crash or recovered by the system): This WebView can no longer be used, and the caller must tear it down and replace it with a new one. */
        onRenderGone: () -> Unit = {},
    ) {
        val context = web.context.applicationContext
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        val appLoader = WebViewAssetLoader.Builder().setDomain(APP_HOST)
            .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(context, uiDir))
            .build()
        val assets = WebViewAssetLoader.AssetsPathHandler(context)
        val libLoader = WebViewAssetLoader.Builder().setDomain(LIB_HOST)
            .addPathHandler("/", WebViewAssetLoader.PathHandler { path ->
                if (path.split('/').any { it == ".." }) null else assets.handle("$LIB_ASSETS/$path")
            })
            .build()
        val net = "net" in manifest.uses
        val csp = contentSecurityPolicy(net)
        val scripts = documentStartScripts(manifest, fakeBridge = bridge == null, look = look)
        if (bridge != null) web.addJavascriptInterface(bridge, BRIDGE_NAME)
        val documentStart = scripts.isNotEmpty() && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (documentStart) scripts.forEach { WebViewCompat.addDocumentStartJavaScript(web, it, setOf("https://$APP_HOST")) }

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                return when (url.host) {
                    // When the file cannot be found at its two addresses, it returns 404, preventing WebView from actually fetching it online.
                    APP_HOST -> if (url.scheme == "https") withCsp(appLoader.shouldInterceptRequest(url) ?: notFound(), csp) else forbidden()
                    LIB_HOST -> if (url.scheme == "https") libLoader.shouldInterceptRequest(url) ?: notFound() else forbidden()
                    else -> if (net && url.scheme == "https") null else forbidden()
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (navigationAllowed(request.url)) return false
                // The trial run can only be blocked; the external links clicked by the user in the real interface are handed over to the system browser. The script jumps by itself (without user gestures) and does not deliver:
                // Otherwise, the page can encode data into the address and open the browser without the user.
                if (!probeMode && request.hasGesture()) handOffExternal(view, request.url)
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // If not processed, the entire App will exit.
                UltronProLog.w(TAG, "render process of $appId gone (crashed=${detail.didCrash()})")
                onRenderGone()
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                // The old WebView does not have a document start script: it is added as soon as the page starts (maybe later than the script at the front of the page)
                if (!documentStart && url != null && Uri.parse(url).host == APP_HOST) {
                    scripts.forEach { view.evaluateJavascript(it, null) }
                }
            }
        }
    }

    /** Only jump to the small application's own address. */
    private fun navigationAllowed(url: Uri): Boolean = url.scheme == "https" && url.host == APP_HOST

    /**
     * External links are clicked in the real interface (not trial run): only http and https are handed over to the system browser (the user can see where to go), other protocols (intent:,
     * javascript:, custom scheme) can only be blocked. Trial runs will never be tuned here.
     */
    private fun handOffExternal(web: WebView, url: Uri) {
        if (url.scheme != "https" && url.scheme != "http") return
        val view = Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            web.context.startActivity(view)
        } catch (_: ActivityNotFoundException) {
            UltronProLog.w(TAG, "no browser for an external link")
        }
    }

    /**
     * CSP for mini app pages. No declaration of net: scripts, styles, pictures, and connections (including WebSocket) can only be made by yourself and component libraries;
     * Declare net: pictures, media, fonts, connections and then release https (in CSP3, https: is also allowed, wss:, ws:, http: are still not allowed).
     * Write self as `https://app.ultronpro.local` instead of 'self': the source of the iframe of about:blank and srcdoc follows the parent page, and is written to death without inheritance.
     * The framework only allows app.ultronpro.local's own pages (the document start script there still runs).
     * Pages and components have inline scripts and styles, so leave 'unsafe-inline'; eval, plug-ins, workers, and form submissions are not allowed.
     */
    internal fun contentSecurityPolicy(net: Boolean): String {
        val own = "https://$APP_HOST https://$LIB_HOST"
        val remote = if (net) " https:" else ""
        return listOf(
            "default-src $own",
            "script-src $own 'unsafe-inline'",
            "style-src $own 'unsafe-inline'",
            "img-src $own data: blob:$remote",
            "media-src $own data: blob:$remote",
            "font-src $own data:$remote",
            "connect-src $own$remote",
            "worker-src 'none'",
            "frame-src https://$APP_HOST",
            "child-src https://$APP_HOST",
            "object-src 'none'",
            "base-uri 'none'",
            "form-action 'none'",
        ).joinToString("; ")
    }

    private fun withCsp(r: WebResourceResponse, csp: String) = r.apply {
        responseHeaders = responseHeaders.orEmpty() + (CSP_HEADER to csp) + (DNS_PREFETCH_HEADER to "off")
    }

    /** What needs to be run before the page script: remove WebRTC and pre-connection; put the theme and text on the real interface, and try to run the holiday `window.ultronpro`. */
    private fun documentStartScripts(manifest: MiniAppManifest, fakeBridge: Boolean, look: Look?): List<String> =
        listOfNotNull(GUARD, look?.let(::lookScript), fakeUltronPro(manifest).takeIf { fakeBridge })

    /**
     * The theme variables are placed on the inline style of :root (the variable with the same name on :root in the page style sheet cannot cover it; the page needs to be changed on the body),
     * `window.ultronproStrings` Freeze. The documentElement may not be available when the document starts: put it in after it is available.
     */
    internal fun lookScript(look: Look): String {
        val vars = JsonObject(look.vars.mapValues { JsonPrimitive(it.value) })
        val strings = JsonObject(look.strings.mapValues { JsonPrimitive(it.value) })
        return """
            (function () {
              var VARS = $vars;
              try { Object.defineProperty(window, 'ultronproStrings', { value: Object.freeze($strings), writable: false, configurable: false }); } catch (e) {}
              function apply() {
                var el = document.documentElement;
                if (!el) return false;
                Object.keys(VARS).forEach(function (k) { el.style.setProperty(k, VARS[k]); });
                return true;
              }
              if (!apply()) {
                var mo = new MutationObserver(function () { if (apply()) mo.disconnect(); });
                mo.observe(document, { childList: true });
              }
            })();
        """.trimIndent()
    }

    /** False `window.ultronpro`: The same set of interfaces as the bridge of the component library, all returns Promise, and does not touch any library. */
    internal fun fakeUltronPro(manifest: MiniAppManifest): String {
        val schema = MiniAppBridge.schema(manifest)
        val kinds = buildJsonObject { manifest.actions.forEach { (name, a) -> put(name, JsonPrimitive(a.kind.name)) } }
        return """
            (function () {
              if (window.ultronpro) return;
              var SCHEMA = $schema;
              var KINDS = $kinds;
              var errors = window.__ultronproProbeErrors = [];
              function fail(code, detail) {
                errors.push(code + ': ' + detail);
                var e = new Error(code + ': ' + detail);
                e.code = code; e.detail = detail;
                return Promise.reject(e);
              }
              function done(v) { return Promise.resolve(v === undefined ? null : v); }
              window.ultronpro = {
                run: function (action, params) {
                  var kind = KINDS[action];
                  if (!kind) return fail('no_action', String(action));
                  if (kind === 'query' || kind === 'aggregate') return done({ columns: [], rows: [], total: 0 });
                  if (kind === 'insert' || kind === 'update' || kind === 'delete') return done({ batch: 0, op: kind, rows: [] });
                  return done(null);
                },
                query: function () { return done([]); },
                schema: function () { return done(JSON.parse(JSON.stringify(SCHEMA))); },
                undo: function () { return done({ batch: 0, op: 'undo', rows: [] }); },
                onChange: function () { return function () {}; },
                ui: {
                  toast: function () { return done(null); },
                  share: function () { return done(null); },
                  openFile: function () { return done(null); },
                  pickFile: function () { return done(null); }
                }
              };
            })();
        """.trimIndent()
    }

    private fun forbidden() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private const val CSP_HEADER = "Content-Security-Policy"
    private const val DNS_PREFETCH_HEADER = "X-DNS-Prefetch-Control"

    /**
     * There are two lines of defense installed at the beginning of the document, exits that CSP cannot control (regardless of whether net is declared or not):
     * - WebRTC: Data can be taken out by sending a request to any STUN/TURN server; it will not be given even if net is declared. Once removed, the page cannot be changed back if it is reassigned.
     * The document start script in the about:blank and srcdoc iframes added by the page itself will not run. The window there must be removed before the page code can get it again:
     * Before calling the methods of inserting and moving (appendChild, append, replaceWith, moveBefore, insertNode...), write down the node inserted as a parameter.
     * The iframe/frame (including the document fragment and the noted shadow root) will be removed one by one after the native call returns (the same batch of element objects are moved over);
     * Range.surroundContents moves the existing content in the range, and finds it in newParent after returning; execCommand (formatBlock, indent...
     * Existing iframes will also be moved) and searched in the entire document after completion; writing methods such as innerHTML and document.write are searched in the subtree after completion;
     * The values of contentWindow and contentDocument are also removed first. The page code may also run in the native call and before returning, and be blocked separately:
     * Scripts inserted with the frame are first replaced with placeholder comments, and the frame is removed and then replaced before running; the life cycle callback of the custom element is wrapped in a layer when defining,
     * First remove the top-level document and the frames in the document (if it cannot be included, define will not be allowed); input, focus, blur, focusin, focusout are the possibilities.
     * Synchronously dispatched events do the same thing first in the window's capture phase, as does load. After the framework changes the document (srcdoc, jump), get it again on load:
     * The capture phase monitor on the document is first mounted when the document starts, and each frame also mounts one of its own (the frame in the shadow root cannot load the document).
     * Finally, there's MutationObserver to take care of that. These are also installed in the removed window, and the original method borrowed from iframe cannot be bypassed.
     * To find the framework, mount the listener, and callback MutationObserver, we only use the native methods (localName, querySelectorAll,
     * addEventListener, the value of MutationRecord, Array.prototype.slice), use a prototype-less object to write the descriptor: change the page tagName,
     * querySelectorAll, array method, addEventListener, Function.prototype.call/apply, Object.defineProperty,
     * Or adding get/set to Object.prototype will not affect it (the windows obtained by `window[n]` and `frames[n]` have also been removed.
     * Unpreventable: The srcdoc document's own script is run before load, and the new window has not been removed at this time (whether the document start script of WebView enters srcdoc
     * The frame has not been confirmed on the real machine); from before load to load, the parent page may also get the new window; the iframe at the `javascript:` address has not been checked;
     * document.write scripts written together with the framework are run when they are written; before WebView 127, there were synchronous change events (DOMNodeInserted, etc.);
     * The prototype of the constructor is a custom element of Proxy. The callback read by define may not be the same as the one wrapped.
     * If the page defines the subscript setter on Array.prototype, it will only make relList.add add less (more conservative) and will not let go.
     * - Pre-connection: `<link rel=preconnect|dns-prefetch|prerender>` is not under the control of CSP. WebView will still resolve domain names and establish TLS connections (checked on real machine).
     * The data is compiled into the domain name and taken out. Remove these words before a link is entered into the document and before the rel is changed: the insertion method first goes through the node to be inserted.
     * (Including the template content, the noted shadow root, and the srcdoc of the iframe), where the HTML string is written, it is first parsed in the lazy template, removed, and then handed over.
     * The ways to change attributes such as setAttribute, rel, relList, Attr, and attributes are also filtered first. Hard-coded links in page HTML are provided by MutationObserver
     * Remove it before the next script on the page: the hard-coded connection will still occur, but its address is fixed and no data can be brought out.
     * The native methods used are selected at the beginning of the document, and page changes to the built-in prototypes (Methods of Array, RegExp, WeakMap, etc.) will not affect the filtering itself.
     * Try your best: Only the writing method (asynchronous) that MutationObserver can handle can still be obtained in the same script before the end; the writing method that is hard-coded in the page HTML,
     * The links and iframes in closed's declarative shadow root are not on these paths.
     */
    private val GUARD = """
        (function () {
          var KEYS = ['RTCPeerConnection', 'webkitRTCPeerConnection', 'RTCDataChannel', 'RTCSessionDescription', 'RTCIceCandidate',
                      'RTCRtpSender', 'RTCRtpReceiver', 'RTCRtpTransceiver', 'RTCDtlsTransport', 'RTCIceTransport', 'RTCSctpTransport'];
          var HINT = /(^|\s)(preconnect|dns-prefetch|prerender)(?![^\s])/i;
          var LINK_TAG = /<link/i, SRCDOC = /srcdoc/i;
          var R = Reflect.apply;
          var exec = RegExp.prototype.exec;
          var toLower = String.prototype.toLowerCase;
          var wmHas = WeakMap.prototype.has, wmGet = WeakMap.prototype.get, wmSet = WeakMap.prototype.set;
          var wsHas = WeakSet.prototype.has, wsAdd = WeakSet.prototype.add;
          var gopd = Object.getOwnPropertyDescriptor, defProp = Object.defineProperty;
          var hasOwn = Object.prototype.hasOwnProperty, slice = Array.prototype.slice;
          function d(o, k) { return gopd(o, k); }
          var nodeTypeGet = d(Node.prototype, 'nodeType').get;
          var localNameGet = d(Element.prototype, 'localName').get;
          var parentGet = d(Node.prototype, 'parentNode').get, ownerDocGet = d(Node.prototype, 'ownerDocument').get;
          var rawReplace = Node.prototype.replaceChild, createComment = Document.prototype.createComment;
          var addEL = EventTarget.prototype.addEventListener, targetGet = d(Event.prototype, 'target').get;
          var MO = MutationObserver, observe = MutationObserver.prototype.observe;
          var mrType = d(MutationRecord.prototype, 'type').get, mrTarget = d(MutationRecord.prototype, 'target').get;
          var mrAdded = d(MutationRecord.prototype, 'addedNodes').get;
          // \u539f\u59cb\u7684 contentWindow \u53d6\u503c\uff08\u8de8 realm \u7684 iframe \u4e5f\u80fd\u7528\uff09\uff1b\u4e0b\u9762 hook \u628a\u9875\u9762\u770b\u5230\u7684\u90a3\u4e2a\u5305\u8d77\u6765
          var cwGets = [d(HTMLIFrameElement.prototype, 'contentWindow').get];
          if (window.HTMLFrameElement) cwGets[1] = d(HTMLFrameElement.prototype, 'contentWindow').get;
          var getAttr = Element.prototype.getAttribute, setAttr = Element.prototype.setAttribute;
          var qsa = { 1: Element.prototype.querySelectorAll, 9: Document.prototype.querySelectorAll, 11: DocumentFragment.prototype.querySelectorAll };
          var nlLen = d(NodeList.prototype, 'length').get, nlItem = NodeList.prototype.item;
          var ownerGet = d(Attr.prototype, 'ownerElement').get, attrNameGet = d(Attr.prototype, 'name').get;
          var attrValue = d(Attr.prototype, 'value');
          var createEl = Document.prototype.createElement;
          var tplContent = d(HTMLTemplateElement.prototype, 'content').get;
          var inner = d(Element.prototype, 'innerHTML');
          var top = document;
          var lists = new WeakMap();   // \u94fe\u63a5\u7684 relList \u2192 \u94fe\u63a5
          var maps = new WeakMap();    // \u5143\u7d20\u7684 attributes \u2192 \u5143\u7d20
          var shadows = new WeakMap(); // \u5bbf\u4e3b \u2192 \u5f71\u5b50\u6839\uff08\u542b closed\uff09
          var shadowCount = 0;
          var watched = new WeakSet();
          var sweptFns = new WeakSet(); // \u5305\u8fc7\u7684\u81ea\u5b9a\u4e49\u5143\u7d20\u56de\u8c03
          var SKIP = {};
          var CE_CALLBACKS = ['connectedCallback', 'disconnectedCallback', 'adoptedCallback', 'attributeChangedCallback',
                              'connectedMoveCallback', 'formAssociatedCallback', 'formResetCallback', 'formDisabledCallback',
                              'formStateRestoreCallback'];
          // \u539f\u751f DOM \u8c03\u7528\u91cc\u9762\u53ef\u80fd\u540c\u6b65\u6d3e\u53d1\u3001\u8ba9\u9875\u9762\u4ee3\u7801\u5728\u63d2\u5165\u65b9\u6cd5\u8fd4\u56de\u4e4b\u524d\u5c31\u8dd1\u8d77\u6765\u7684\u4e8b\u4ef6
          var SYNC_EVENTS = ['input', 'focus', 'blur', 'focusin', 'focusout'];

          function loop(a, f) { for (var i = 0; i < a.length; i++) f(a[i]); }
          function hit(re, s) { return R(exec, re, [s]) !== null; }
          function type(n) { try { return R(nodeTypeGet, n, []); } catch (e) { return 0; } }
          function named(n, name) { return type(n) === 1 && R(localNameGet, n, []) === name; }
          function lower(v) { return R(toLower, '' + v, []); }
          function each(list, f) { var n = R(nlLen, list, []); for (var i = 0; i < n; i++) f(R(nlItem, list, [i])); }
          function cleanRel(v) { v = '' + v; return hit(HINT, v) ? '' : v; }
          function fixLink(el) { var v = R(getAttr, el, ['rel']); if (v !== null && hit(HINT, v)) R(setAttr, el, ['rel', '']); }
          function fixFrame(f) {
            var v = R(getAttr, f, ['srcdoc']);
            if (v === null) return;
            var c = cleanHtml(v);
            if (c !== v) R(setAttr, f, ['srcdoc', c]);
          }
          function strip(node) {
            var t = type(node);
            if (t !== 1 && t !== 9 && t !== 11) return;
            try {
              if (t === 1) {
                var own = R(localNameGet, node, []);
                if (own === 'link') fixLink(node);
                else if (own === 'iframe') fixFrame(node);
                else if (own === 'template') strip(R(tplContent, node, []));
              }
              var q = qsa[t];
              each(R(q, node, ['link']), fixLink);
              each(R(q, node, ['iframe[srcdoc]']), fixFrame);
              each(R(q, node, ['template']), function (el) { strip(R(tplContent, el, [])); });
              if (shadowCount) {
                if (t === 1 && R(wmHas, shadows, [node])) strip(R(wmGet, shadows, [node]));
                each(R(q, node, ['*']), function (el) { if (R(wmHas, shadows, [el])) strip(R(wmGet, shadows, [el])); });
              }
            } catch (e) {}
          }
          function cleanHtml(v) {
            var s = '' + v;
            // \u6807\u7b7e\u540d\u3001\u5c5e\u6027\u540d\u90fd\u4e0d\u80fd\u5199\u6210\u5b57\u7b26\u5b9e\u4f53\uff1a\u6ca1\u6709\u5b57\u9762\u7684 <link \u548c srcdoc \u5c31\u4e0d\u4f1a\u89e3\u6790\u51fa\u9884\u8fde\u63a5
            if (!hit(LINK_TAG, s) && !hit(SRCDOC, s)) return s;
            var t = R(createEl, top, ['template']);
            R(inner.set, t, [s]);
            strip(R(tplContent, t, []));
            return R(inner.get, t, []);
          }
          // \u6539\u5c5e\u6027\uff1arel \u53bb\u6389\u9884\u8fde\u63a5\uff0ciframe \u7684 srcdoc \u5148\u8fc7\u6ee4
          function attrValueFor(el, name, value) {
            var n = lower(name);
            if (n === 'rel' && named(el, 'link')) return cleanRel(value);
            if (n === 'srcdoc' && named(el, 'iframe')) return cleanHtml(value);
            return value;
          }
          function fixAttrNode(el, attr) {
            try {
              if (type(attr) !== 2 || !el) return;
              var v = R(attrValue.get, attr, []);
              var c = attrValueFor(el, R(attrNameGet, attr, []), v);
              if (c !== v) R(attrValue.set, attr, [c]);
            } catch (e) {}
          }

          function guard(w) {
            try { if (R(hasOwn, w, ['__ultronproNoRtc'])) return; } catch (e) { return; }
            try { defProp(w, '__ultronproNoRtc', { __proto__: null, value: true }); } catch (e) {}
            for (var i = 0; i < KEYS.length; i++) {
              try { defProp(w, KEYS[i], { __proto__: null, value: undefined, writable: false, configurable: false }); } catch (e) {}
            }
            hook(w);
          }
          function rawWindow(f) {
            for (var i = 0; i < cwGets.length; i++) {
              try { return R(cwGets[i], f, []); } catch (e) {}
            }
            return null;
          }
          function guardFrame(f) { try { var w = rawWindow(f); if (w) guard(w); } catch (e) {} }
          /** \u6846\u67b6\u6362\u4e86\u6587\u6863\uff08srcdoc\u3001\u8df3\u8f6c\uff09\u662f\u4e00\u4e2a\u65b0\u7a97\u53e3\uff1a\u52a0\u8f7d\u5b8c\u518d\u62ff\u4e00\u6b21\uff08\u5f71\u5b50\u6839\u91cc\u7684\u6846\u67b6\uff0cload \u4e8b\u4ef6\u5230\u4e0d\u4e86 document\uff09\u3002 */
          function watchFrame(f) {
            if (R(wsHas, watched, [f])) return;
            R(wsAdd, watched, [f]);
            try { R(addEL, f, ['load', function () { guardFrame(f); }]); } catch (e) {}
          }
          /** [node] \u81ea\u5df1\u3001\u5b50\u6811\u91cc\u3001\u8bb0\u4e0b\u7684\u5f71\u5b50\u6839\u91cc\u7684 iframe/frame\uff0c\u8bb0\u8fdb [L]\uff08\u65e0\u539f\u578b\u7684\u8868\uff0c\u9875\u9762\u6539\u4e0d\u5230\u5b83\u7684\u5199\u5165\uff09\u3002 */
          function collect(node, L) {
            var t = type(node);
            if (t !== 1 && t !== 9 && t !== 11) return L;
            try {
              var q = qsa[t];
              if (t === 1) {
                var own = R(localNameGet, node, []);
                if (own === 'iframe' || own === 'frame') L[L.n++] = node;
                if (shadowCount && R(wmHas, shadows, [node])) collect(R(wmGet, shadows, [node]), L);
              }
              each(R(q, node, ['iframe,frame']), function (f) { L[L.n++] = f; });
              if (shadowCount) each(R(q, node, ['*']), function (el) { if (R(wmHas, shadows, [el])) collect(R(wmGet, shadows, [el]), L); });
            } catch (e) {}
            return L;
          }
          function list() { return { __proto__: null, n: 0 }; }
          function guardAll(L) { for (var i = 0; i < L.n; i++) { guardFrame(L[i]); watchFrame(L[i]); } }
          function frames(node) { guardAll(collect(node, list())); }
          /**
           * \u9875\u9762\u4ee3\u7801\u53ef\u80fd\u5728\u539f\u751f\u8c03\u7528\u91cc\u9762\u5c31\u8dd1\u8d77\u6765\uff08\u81ea\u5b9a\u4e49\u5143\u7d20\u56de\u8c03\u3001\u540c\u6b65\u6d3e\u53d1\u7684\u4e8b\u4ef6\uff09\uff0c\u6b64\u65f6\u521a\u63d2\u8fdb\u6216\u642c\u52a8\u7684\u6846\u67b6\u8fd8\u6ca1\u8f6e\u5230\u63d2\u5b8c\u518d\u62ff\uff1a
           * \u5148\u628a\u9876\u5c42\u6587\u6863\u548c [node] \u6240\u5728\u6587\u6863\u91cc\u7684\u6846\u67b6\u90fd\u62ff\u6389\u3002
           */
          function sweep(node) {
            frames(top);
            try { var doc = type(node) === 9 ? node : R(ownerDocGet, node, []); if (doc && doc !== top) frames(doc); } catch (e) {}
          }
          /**
           * \u548c\u6846\u67b6\u4e00\u8d77\u63d2\u8fdb\u6765\u7684\u811a\u672c\uff08\u542b SVG \u7684\uff09\u5728\u539f\u751f\u63d2\u5165\u91cc\u9762\u5c31\u4f1a\u8fd0\u884c\uff0c\u90a3\u65f6\u6846\u67b6\u8fd8\u6ca1\u62ff\u6389\uff1a\u5148\u6362\u6210\u5360\u4f4d\u6ce8\u91ca\uff0c\u6846\u67b6\u62ff\u6389\u4e4b\u540e\u518d\u6362\u56de\u53bb\uff0c
           * \u8fd9\u65f6\u624d\u8fd0\u884c\u3002[from]..[to) \u662f\u771f\u6b63\u88ab\u63d2\u8fdb\u53bb\u7684\u53c2\u6570\uff1b\u53c2\u6570\u672c\u8eab\u662f\u811a\u672c\u65f6\u6362\u6389\u53c2\u6570\uff0c[added] \u628a\u8fd4\u56de\u503c\u6362\u56de\u539f\u6765\u7684\u811a\u672c\u3002
           */
          function holdScripts(a, from, to) {
            var H = list();
            for (var i = from; i < to && i < a.length; i++) {
              var n = a[i], t = type(n);
              if (t === 1 && R(localNameGet, n, []) === 'script') {
                var c0 = R(createComment, R(ownerDocGet, n, []) || top, ['']);
                a[i] = c0; H[H.n++] = n; H[H.n++] = c0;
                continue;
              }
              if (t !== 1 && t !== 11) continue;
              each(R(qsa[t], n, ['script']), function (s) {
                var p = R(parentGet, s, []);
                if (!p) return;
                var c = R(createComment, R(ownerDocGet, s, []) || top, ['']);
                R(rawReplace, p, [c, s]); H[H.n++] = s; H[H.n++] = c;
              });
            }
            return H;
          }
          function releaseScripts(H) {
            for (var i = 0; i < H.n; i += 2) {
              try { var p = R(parentGet, H[i + 1], []); if (p) R(rawReplace, p, [H[i], H[i + 1]]); } catch (e) {}
            }
          }
          /** \u81ea\u5b9a\u4e49\u5143\u7d20\u7684\u751f\u547d\u5468\u671f\u56de\u8c03\u5148 [sweep] \u518d\u8dd1\uff1b\u5305\u4e0d\u4e0a\uff08\u4e0d\u53ef\u914d\u7f6e\u7684\u81ea\u6709\u5c5e\u6027\uff09\u5c31\u4e0d\u8ba9 define\u3002 */
          function sweepFirst(f) {
            var g = function () { sweep(this); return R(f, this, R(slice, arguments, [])); };
            R(wsAdd, sweptFns, [g]);
            return g;
          }
          function wrapCallbacks(self, a) {
            var C = a[1];
            if (typeof C !== 'function') return;
            var proto = C.prototype;
            if (!proto || (typeof proto !== 'object' && typeof proto !== 'function')) return;
            for (var i = 0; i < CE_CALLBACKS.length; i++) {
              var k = CE_CALLBACKS[i], f = proto[k];
              if (typeof f !== 'function' || R(wsHas, sweptFns, [f])) continue;
              var g = sweepFirst(f);
              try { defProp(proto, k, { __proto__: null, value: g, writable: true, configurable: true, enumerable: false }); } catch (e) {}
              if (proto[k] !== g) return SKIP;
            }
          }
          /** \u5305\u4e00\u4e2a\u65b9\u6cd5\uff1a[pre] \u5148\u8fc7\u4e00\u904d\u53c2\u6570\uff08\u53ef\u6539\uff1b\u8fd4\u56de SKIP \u5c31\u4e0d\u8c03\u539f\u65b9\u6cd5\u3001\u56de false\uff09\uff0c[post] \u8c03\u5b8c\u518d\u770b\uff08\u7b2c\u56db\u4e2a\u53c2\u6570\u662f [pre] \u7684\u8fd4\u56de\u503c\uff0c\u8fd4\u56de\u975e undefined \u65f6\u6362\u6389\u8fd4\u56de\u503c\uff09\u3002 */
          function wrap(proto, name, pre, post) {
            var orig = proto && proto[name];
            if (typeof orig !== 'function') return;
            try {
              defProp(proto, name, { __proto__: null, configurable: false, writable: false, value: function () {
                var a = R(slice, arguments, []);
                var p = pre ? pre(this, a) : undefined;
                if (p === SKIP) return false;
                var r = R(orig, this, a);
                if (post) { var o = post(this, a, r, p); if (o !== undefined) r = o; }
                return r;
              } });
            } catch (e) {}
          }
          /** \u5305\u4e00\u4e2a\u5c5e\u6027\u7684 setter\uff08[pre] \u8fd4\u56de\u8981\u771f\u6b63\u5199\u8fdb\u53bb\u7684\u503c\uff09\uff0c[post] \u5199\u5b8c\u518d\u770b\u3002 */
          function wrapSet(proto, name, pre, post) {
            var p = proto && d(proto, name);
            if (!p || !p.set) return;
            try {
              defProp(proto, name, { __proto__: null, configurable: false, enumerable: p.enumerable, get: p.get, set: function (v) {
                var parent = null;
                if (post) { try { parent = R(parentGet, this, []); } catch (e) {} }
                R(p.set, this, [pre ? pre(this, v) : v]);
                if (post) post(this, parent);
              } });
            } catch (e) {}
          }
          /**
           * \u63d2\u5165\u4e4b\u524d\uff1a\u8fc7\u6ee4 [from]..[to) \u8fd9\u51e0\u4e2a\u8981\u63d2\u7684\u8282\u70b9\uff0c\u5e76\u8bb0\u4e0b\u5176\u4e2d\u7684\u6846\u67b6\uff08\u6587\u6863\u7247\u6bb5\u63d2\u5b8c\u5c31\u7a7a\u4e86\uff0c\u63d2\u5b8c\u518d\u627e\u5c31\u627e\u4e0d\u5230\uff09\uff1b
           * \u6709\u6846\u67b6\u5c31\u5148\u6263\u4e0b\u4e00\u8d77\u63d2\u7684\u811a\u672c\u3002\u53c2\u8003\u8282\u70b9\u3001\u88ab\u6362\u6389\u7684\u65e7\u8282\u70b9\u4e0d\u7b97\u3002
           */
          function ins(from, to) {
            return function (self, a) {
              var L = list();
              for (var i = from; i < to && i < a.length; i++) { strip(a[i]); collect(a[i], L); }
              return { __proto__: null, L: L, H: L.n ? holdScripts(a, from, to) : null };
            };
          }
          var ALL = 1e9;
          /** \u63d2\u5b8c\uff1a\u9010\u4e2a\u62ff\u6389\u8bb0\u4e0b\u7684\u6846\u67b6\uff0c\u518d\u653e\u56de\u6263\u4e0b\u7684\u811a\u672c\uff1b\u53c2\u6570\u672c\u8eab\u662f\u811a\u672c\u65f6\u628a\u8fd4\u56de\u503c\u6362\u56de\u5b83\u3002 */
          function added(self, a, r, p) {
            if (!p) return;
            guardAll(p.L);
            if (!p.H) return;
            releaseScripts(p.H);
            for (var i = 0; i < p.H.n; i += 2) if (r === p.H[i + 1]) return p.H[i];
          }
          function around(self) { frames(self); try { frames(R(parentGet, self, [])); } catch (e) {} }
          function htmlAt(i) { return function (self, a) { if (a.length > i) a[i] = cleanHtml(a[i]); }; }
          function htmlAll(self, a) { for (var i = 0; i < a.length; i++) a[i] = cleanHtml(a[i]); }
          function hook(w) {
            try {
              var E = w.Element.prototype;
              // \u53c2\u6570\u5c31\u662f\u88ab\u63d2\u3001\u88ab\u642c\u7684\u8282\u70b9\uff1a\u63d2\u4e4b\u524d\u8bb0\u4e0b\u5176\u4e2d\u7684\u6846\u67b6\uff0c\u63d2\u5b8c\u62ff\u6389\uff08\u540c\u4e00\u6279\u5143\u7d20\u5bf9\u8c61\uff0c\u642c\u8fc7\u53bb\u540e\u662f\u65b0\u7a97\u53e3\uff09
              loop(['appendChild', 'insertBefore', 'replaceChild'], function (n) { wrap(w.Node.prototype, n, ins(0, 1), added); });
              loop(['append', 'prepend', 'after', 'before', 'replaceWith', 'replaceChildren'], function (n) { wrap(E, n, ins(0, ALL), added); });
              wrap(E, 'moveBefore', ins(0, 1), added);
              wrap(E, 'insertAdjacentElement', ins(1, 2), added);
              loop(['append', 'prepend', 'replaceChildren'], function (n) {
                wrap(w.Document.prototype, n, ins(0, ALL), added);
                wrap(w.DocumentFragment.prototype, n, ins(0, ALL), added);
              });
              wrap(w.Document.prototype, 'moveBefore', ins(0, 1), added);
              wrap(w.DocumentFragment.prototype, 'moveBefore', ins(0, 1), added);
              wrap(w.Range.prototype, 'insertNode', ins(0, 1), added);
              // surroundContents \u628a range \u91cc\u5df2\u6709\u7684\u5185\u5bb9\u642c\u8fdb newParent\uff08\u4e0d\u662f\u53c2\u6570\uff09\uff1a\u63d2\u5b8c\u5728 newParent \u91cc\u627e
              wrap(w.Range.prototype, 'surroundContents', ins(0, 1), function (self, a, r, p) { added(self, a, r, p); frames(a[0]); });
              // \u5199 HTML \u5b57\u7b26\u4e32\uff1a\u5199\u5b8c\u5728\u6240\u5728\u5b50\u6811\u91cc\u627e
              wrap(E, 'insertAdjacentHTML', htmlAt(1), around);
              wrap(E, 'setHTMLUnsafe', htmlAt(0), around);
              if (w.ShadowRoot) wrap(w.ShadowRoot.prototype, 'setHTMLUnsafe', htmlAt(0), function (self) { frames(self); });
              loop(['write', 'writeln'], function (n) { wrap(w.Document.prototype, n, htmlAll, function (doc) { frames(doc); }); });
              // execCommand\uff08formatBlock\u3001indent\u3001\u5217\u8868\u2026\u2026\uff09\u4f1a\u628a\u5df2\u6709\u7684 iframe \u642c\u8fdb\u65b0\u5757\uff1a\u505a\u5b8c\u5728\u6574\u7bc7\u6587\u6863\u91cc\u627e
              wrap(w.Document.prototype, 'execCommand', function (self, a) { if (lower(a[0]) === 'inserthtml' && a.length > 2) a[2] = cleanHtml(a[2]); },
                   function (self) { sweep(self); });
              loop(['innerHTML', 'outerHTML'], function (n) {
                wrapSet(E, n, function (self, v) { return cleanHtml(v); }, function (self, parent) { frames(self); frames(parent); });
              });
              if (w.ShadowRoot) wrapSet(w.ShadowRoot.prototype, 'innerHTML', function (self, v) { return cleanHtml(v); }, function (self) { frames(self); });
              // \u539f\u751f\u8c03\u7528\u91cc\u9762\u8dd1\u8d77\u6765\u7684\u9875\u9762\u4ee3\u7801\uff1a\u81ea\u5b9a\u4e49\u5143\u7d20\u56de\u8c03\u5148 sweep\uff1b\u540c\u6b65\u4e8b\u4ef6\u5728\u7a97\u53e3\u7684\u6355\u83b7\u9636\u6bb5\u3001\u6587\u6863\u5f00\u59cb\u65f6\u6700\u5148 sweep
              if (w.CustomElementRegistry) wrap(w.CustomElementRegistry.prototype, 'define', wrapCallbacks, null);
              var wd = w.document;
              loop(SYNC_EVENTS, function (n) {
                R(addEL, w, [n, function (e) { var t = null; try { t = R(targetGet, e, []); } catch (x) {} sweep(type(t) ? t : wd); }, true]);
              });
              // \u6539\u5c5e\u6027\u7684\u51e0\u6761\u8def
              wrap(E, 'setAttribute', function (self, a) { if (a.length > 1) { a[0] = '' + a[0]; a[1] = attrValueFor(self, a[0], a[1]); } }, null);
              wrap(E, 'setAttributeNS', function (self, a) { if (a.length > 2) { a[1] = '' + a[1]; a[2] = attrValueFor(self, a[1], a[2]); } }, null);
              loop(['setAttributeNode', 'setAttributeNodeNS'], function (n) { wrap(E, n, function (self, a) { fixAttrNode(self, a[0]); }, null); });
              loop(['setNamedItem', 'setNamedItemNS'], function (n) {
                wrap(w.NamedNodeMap.prototype, n, function (self, a) { if (R(wmHas, maps, [self])) fixAttrNode(R(wmGet, maps, [self]), a[0]); }, null);
              });
              var attrs = d(E, 'attributes');
              if (attrs && attrs.get) defProp(E, 'attributes', { __proto__: null, configurable: false, enumerable: attrs.enumerable, get: function () {
                var m = R(attrs.get, this, []); R(wmSet, maps, [m, this]); return m;
              } });
              var onAttr = function (self, v) {
                if (type(self) !== 2) return v;
                var el = R(ownerGet, self, []);
                return el ? attrValueFor(el, R(attrNameGet, self, []), v) : v;
              };
              wrapSet(w.Attr.prototype, 'value', onAttr, null);
              wrapSet(w.Node.prototype, 'nodeValue', onAttr, null);
              wrapSet(w.Node.prototype, 'textContent', onAttr, null);
              wrapSet(w.HTMLLinkElement.prototype, 'rel', function (self, v) { return cleanRel(v); }, null);
              wrapSet(w.HTMLIFrameElement.prototype, 'srcdoc', function (self, v) { return cleanHtml(v); }, null);
              var rl = d(w.HTMLLinkElement.prototype, 'relList');
              if (rl && rl.get) defProp(w.HTMLLinkElement.prototype, 'relList', { __proto__: null, configurable: false, enumerable: rl.enumerable, get: function () {
                var l = R(rl.get, this, []); R(wmSet, lists, [l, this]); return l;
              }, set: rl.set });
              var TL = w.DOMTokenList.prototype;
              function mine(l) { return R(wmHas, lists, [l]); }
              wrap(TL, 'add', function (self, a) {
                if (!mine(self)) return;
                var keep = [];
                for (var i = 0; i < a.length; i++) if (!hit(HINT, '' + a[i])) keep[keep.length] = '' + a[i];
                a.length = 0;
                for (var j = 0; j < keep.length; j++) a[j] = keep[j];
              }, null);
              wrap(TL, 'toggle', function (self, a) { if (mine(self) && hit(HINT, '' + a[0])) return SKIP; }, null);
              wrap(TL, 'replace', function (self, a) { if (mine(self) && hit(HINT, '' + a[1])) return SKIP; }, null);
              wrapSet(TL, 'value', function (self, v) { return mine(self) ? cleanRel(v) : v; }, null);
              wrap(E, 'attachShadow', null, function (self, a, root) { if (root) { R(wmSet, shadows, [self, root]); shadowCount++; } });
              loop([w.HTMLIFrameElement, w.HTMLFrameElement], function (C) {
                if (!C) return;
                var cw = d(C.prototype, 'contentWindow');
                var cd = d(C.prototype, 'contentDocument');
                if (!cw || !cw.get) return;
                defProp(C.prototype, 'contentWindow', { __proto__: null, configurable: false, enumerable: cw.enumerable, get: function () {
                  var win = R(cw.get, this, []); if (win) guard(win); return win;
                } });
                if (cd && cd.get) defProp(C.prototype, 'contentDocument', { __proto__: null, configurable: false, enumerable: cd.enumerable, get: function () {
                  var win = R(cw.get, this, []); if (win) guard(win); return R(cd.get, this, []);
                } });
              });
              // load\uff1a\u6846\u67b6\u6362\u6587\u6863\u540e\u518d\u62ff\u4e00\u6b21\uff1b\u522b\u7684\u5143\u7d20\u7684 load\uff08\u53ef\u80fd\u5728\u539f\u751f\u8c03\u7528\u91cc\u9762\u540c\u6b65\u6d3e\u53d1\uff09\u5148 sweep\u3002
              // \u6355\u83b7\u9636\u6bb5\u3001\u6587\u6863\u5f00\u59cb\u65f6\u6700\u5148\u6302\u4e0a\uff0c\u9875\u9762\u5728 document \u4e0a stopImmediatePropagation \u4e5f\u62e6\u4e0d\u4f4f\u5b83\uff08load \u4e0d\u7ecf\u8fc7 window\uff09
              R(addEL, wd, ['load', function (e) {
                try { var t = R(targetGet, e, []); if (named(t, 'iframe') || named(t, 'frame')) guardFrame(t); else sweep(t); } catch (x) {}
              }, true]);
              // \u515c\u5e95\uff1a\u9875\u9762 HTML \u91cc\u5199\u6b7b\u7684 link\u3001\u4e0a\u9762\u6ca1\u5305\u5230\u7684\u5199\u6cd5\u3002\u8fc7\u6ee4\u5217\u8868\u7528\u90a3\u4e2a\u7a97\u53e3\u81ea\u5df1\u7684 Array\uff08\u6b64\u65f6\u9875\u9762\u8fd8\u6ca1\u78b0\u8fc7\u5b83\uff09
              var mo = new MO(function (records) {
                for (var i = 0; i < records.length; i++) {
                  try {
                    var rec = records[i];
                    if (R(mrType, rec, []) === 'attributes') { strip(R(mrTarget, rec, [])); continue; }
                    each(R(mrAdded, rec, []), function (n) { strip(n); frames(n); });
                  } catch (e) {}
                }
              });
              R(observe, mo, [w.document, { __proto__: null, childList: true, subtree: true, attributes: true, attributeFilter: new w.Array('rel', 'srcdoc') }]);
            } catch (e) {}
          }
          guard(window);
        })();
    """.trimIndent()

    private const val TAG = "MiniAppWeb"
    private const val BRIDGE_NAME = "UltronProBridge"
    private const val LIB_ASSETS = "miniapp-lib"
}
