package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.wangzan101.ultronpro.core.net.LocalHosts
import com.wangzan101.ultronpro.core.net.NetProxy
import com.wangzan101.ultronpro.core.net.ProxyAddress

/**
 * The built-in browser (all WebViews in this process) uses the same network proxy as the settings › Network Proxy.
 * Android's WebView can only be proxied for apps if it supports "proxy overlay" (androidx.webkit's [ProxyController]);
 * If the proxy is not supported or the proxy is SOCKS with account and password (the browser engine does not support SOCKS authentication), the browser connects directly, and the settings page specifies.
 * Local and LAN addresses remain directly connected; When the HTTP proxy requests the account password, the answer is [credentialsFor] (see `WebTab`).
 */
object WebProxy {
    /** The current situation on the browser's side. */
    enum class Mode {
        /** No proxy set up (or proxy only for containers): direct connection. */
        Off,
        /** Browser proxy usage. */
        Applied,
        /** This phone's WebView does not support setting a proxy separately: Direct Connection. */
        Unsupported,
        /** The SOCKS proxy browser with account and password is unusable: direct connection. */
        SocksWithCredentials,
    }

    private const val TAG = "UltronProWebProxy"
    @Volatile private var overridden = false

    /** The browser connection is decided by the current settings (pure functions, convenient for testing). */
    fun mode(address: ProxyAddress?, supported: Boolean): Mode = when {
        address == null -> Mode.Off
        !supported -> Mode.Unsupported
        address.socks && address.hasCredentials -> Mode.SocksWithCredentials
        else -> Mode.Applied
    }

    /** The syntax of proxy rules recognized by the browser. Some SOCKS kernels only recognize `socks://`, so try `socks5://` first. */
    fun rules(address: ProxyAddress): List<String> {
        val host = if (address.host.contains(':')) "[${address.host}]" else address.host
        return if (address.socks) listOf("socks5://$host:${address.port}", "socks://$host:${address.port}")
        else listOf("http://$host:${address.port}")
    }

    /** Does WebView support separate proxy setup? The query itself loads the WebView and runs it in the background thread. */
    fun supported(): Boolean = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) }.getOrDefault(false)

    /** The current browser situation (WebView is loaded and placed in the background thread). */
    fun mode(): Mode = NetProxy.shared.current().let { mode(it, it != null && supported()) }

    /**
     * Set (or uninstall) the proxy for this process's WebView according to the current settings. No proxy, no outdated setup, nothing done (no loading WebView for this).
     * Do it on the main thread; Can be called from any thread.
     */
    fun apply(context: Context) {
        val address = NetProxy.shared.current()
        if (address == null && !overridden) return
        Handler(Looper.getMainLooper()).post {
            runCatching { applyNow(address) }.onFailure { UltronProLog.w(TAG, "proxy override failed: ${it.javaClass.simpleName}") }
        }
    }

    private fun applyNow(address: ProxyAddress?) {
        if (!supported()) return
        val controller = ProxyController.getInstance()
        if (mode(address, true) != Mode.Applied || address == null) {
            if (overridden) controller.clearProxyOverride({ it.run() }, {})
            overridden = false
            return
        }
        for (rule in rules(address)) {
            val config = ProxyConfig.Builder().addProxyRule(rule).bypassSimpleHostnames().apply {
                LocalHosts.BYPASS_RULES.forEach { addBypassRule(it) }
            }.build()
            val ok = runCatching { controller.setProxyOverride(config, { it.run() }, {}) }.isSuccess
            if (ok) {
                overridden = true
                return
            }
        }
    }

    /** When the browser asks for your account password: only the current HTTP proxy will answer; other hosts (the website's own login box) will not answer. */
    fun credentialsFor(host: String?): Pair<String, String>? {
        val p = NetProxy.shared.current() ?: return null
        if (p.socks || !p.hasCredentials || host == null) return null
        if (!host.removeSurrounding("[", "]").equals(p.host, ignoreCase = true)) return null
        return p.user to p.password
    }
}

/** The main document of each label can substitute for the answer up to three times; The next navigation recount, and after changing the settings, you don't need to turn off the tag. Only used on the main thread. */
internal class WebProxyAuth {
    private var answers = 0

    fun onPageStarted() { answers = 0 }

    fun credentialsFor(host: String?): Pair<String, String>? {
        val credentials = WebProxy.credentialsFor(host) ?: return null
        if (answers >= 3) return null
        answers++
        return credentials
    }
}
