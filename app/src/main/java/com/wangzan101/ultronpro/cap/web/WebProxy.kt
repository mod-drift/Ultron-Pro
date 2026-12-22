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
 * The network proxy of the built-in browser (all WebViews in this process) takes the same address as Settings › Network Proxy.
 * Only the "agent over" ([ProxyController]) of Anjo can be represented by App alone
 * If it is not supported, or the proxy is SOCKS with account and password (the browser kernel does not support SOCKS authentication), the browser will connect directly and it will be stated on the settings page.
 * The local machine and LAN addresses are still directly connected; when the HTTP proxy asks for an account and password, it is answered by [credentialsFor] (see `WebTab`).
 */
object WebProxy {
    /** The current situation on the browser side. */
    enum class Mode {
        /** No proxy (or the proxy is only used by the container): direct connection. */
        Off,
        /** The browser uses the proxy. */
        Applied,
        /** This phone's WebView doesn't support a separate agent: a direct company. */
        Unsupported,
        /** The SOCKS proxy browser with account and password cannot be used: direct connection. */
        SocksWithCredentials,
    }

    private const val TAG = "UltronProWebProxy"
    @Volatile private var overridden = false

    /** Determines how the browser connects based on the current settings (pure function, easy for testing). */
    fun mode(address: ProxyAddress?, supported: Boolean): Mode = when {
        address == null -> Mode.Off
        !supported -> Mode.Unsupported
        address.socks && address.hasCredentials -> Mode.SocksWithCredentials
        else -> Mode.Applied
    }

    /** The proxy rule writing method recognized by the browser kernel. SOCKS Some kernels only recognize `socks://`, try `socks5://` first. */
    fun rules(address: ProxyAddress): List<String> {
        val host = if (address.host.contains(':')) "[${address.host}]" else address.host
        return if (address.socks) listOf("socks5://$host:${address.port}", "socks://$host:${address.port}")
        else listOf("http://$host:${address.port}")
    }

    /** WebView does not support setting up a separate proxy; the query itself will load the WebView and put it in the background thread. */
    fun supported(): Boolean = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) }.getOrDefault(false)

    /** The situation on the browser side at this moment (WebView will be loaded and placed in the background thread for adjustment). */
    fun mode(): Mode = NetProxy.shared.current().let { mode(it, it != null && supported()) }

    /**
     * Set up (or remove) the proxy for the WebView of this process according to the current settings. Do nothing (no WebView is loaded for this) if neither proxy nor proxy is set.
     * Do it on the main thread; can be called from any thread.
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

    /** Browser asks for account passwords: the current HTTP agent answers, and the other hosts (the website ' s own login box) do not answer. */
    fun credentialsFor(host: String?): Pair<String, String>? {
        val p = NetProxy.shared.current() ?: return null
        if (p.socks || !p.hasCredentials || host == null) return null
        if (!host.removeSurrounding("[", "]").equals(p.host, ignoreCase = true)) return null
        return p.user to p.password
    }
}

/** The main document of each label can be replaced up to three times; the next navigation will count again, and there is no need to close the label after changing the settings. Only used on the main thread. */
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
