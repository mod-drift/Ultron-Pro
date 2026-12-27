package com.wangzan101.ultronpro.core.net

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.net.Authenticator as JavaAuthenticator
import okhttp3.Authenticator as OkAuthenticator

/** Mistakes made during network proxy use are separated from those on the service provider's side. */
enum class ProxyFailure {
    /** Unable to connect to the agent, or the agent did not forward the request. */
    Unreachable,
    /** The agent asked for the account password and gave it incorrectly (or didn't give it). */
    AuthFailed,
}

/**
 * ULTRON-PRO's own network connection (model adjustment, column model, account login token exchange, update update, built-in browser download) is a network proxy.
 * [source] Each time the proxy address stored at that moment is provided (no empty string is used); According to the original cache parsing result, the posttone setting [changed] was changed.
 *
 * - The OkHttp client built by [[client] asks for [selector]: Local and LAN addresses ([[LocalHosts.bypassesProxy]) connect directly, others use proxies;
 *   Direct connection when no agent is set or if the proxy is not applicable ([ProxyAddress.forApp] is false). Stream replies read each segment as usual, without buffering.
 * - The HTTP proxy account password should be included when the proxy requests (and before building the tunnel); If the same request is ignored and rejected, no retry is given.
 * - The SOCKS proxy account password can only be installed by one [java.net.Authenticator] throughout the entire process: [installSocksAuth].
 *   Only respond to queries sent to the current SOCKS proxy (host and port match); nothing else is answered.
 */
class NetProxy(private val source: () -> String) {
    private class Parsed(val raw: String, val address: ProxyAddress?)

    @Volatile private var parsed: Parsed? = null
    private val pools = CopyOnWriteArrayList<WeakReference<okhttp3.ConnectionPool>>()

    /** At this moment, ULTRON-PRO's own connection is about to go through the agent; If not set, written incorrectly, or not applicable, it is null. */
    fun current(): ProxyAddress? {
        val raw = runCatching(source).getOrDefault("")
        parsed?.takeIf { it.raw == raw }?.let { return it.address }
        val address = ProxyAddress.parse(raw)?.takeIf { it.forApp }
        parsed = Parsed(raw, address)
        return address
    }

    /** Even the agent that this host is about to leave; Local and LAN addresses are directly connected (null). */
    fun proxyFor(host: String): ProxyAddress? = current()?.takeUnless { LocalHosts.bypassesProxy(host) }

    val selector: ProxySelector = Selector()

    val authenticator: OkAuthenticator = OkAuthenticator { route, response -> authenticate(route, response) }

    private fun authenticate(route: Route?, response: Response): Request? {
        // Tried to bring the account password but was still refused: no retry, handed it over to the caller to report "the proxy account or password is incorrect"
        if (response.request.header(PROXY_AUTHORIZATION) != null) return null
        val proxy = current() ?: return null
        if (proxy.socks || !proxy.hasCredentials) return null
        if (route != null && route.proxy.type() != Proxy.Type.HTTP) return null
        return response.request.newBuilder().header(PROXY_AUTHORIZATION, Credentials.basic(proxy.user, proxy.password)).build()
    }

    /** Press [builder] to create a client that goes through the proxy settings here; Its connection pool will clear free connections when the settings are changed. */
    fun client(builder: OkHttpClient.Builder = OkHttpClient.Builder()): OkHttpClient =
        builder.proxySelector(selector).proxyAuthenticator(authenticator).build().also { pools += WeakReference(it.connectionPool) }

    /** Settings changed: re-parsing, all idle connections disconnected, the next request was connected according to the new settings (ongoing requests continued as usual). */
    fun changed() {
        parsed = null
        pools.removeAll { it.get() == null }
        pools.forEach { it.get()?.evictAll() }
    }

    /** SOCKS agent account password: only answers queries sent to the current SOCKS agent. */
    val socksAuthenticator: JavaAuthenticator = object : JavaAuthenticator() {
        override fun getPasswordAuthentication(): PasswordAuthentication? =
            socksCredentials(requestingProtocol, requestingHost, requestingPort)
    }

    internal fun socksCredentials(protocol: String?, host: String?, port: Int): PasswordAuthentication? {
        val proxy = current() ?: return null
        if (!proxy.socks || !proxy.hasCredentials) return null
        if (protocol?.startsWith("SOCKS", ignoreCase = true) != true) return null
        if (host == null || !host.removeSurrounding("[", "]").equals(proxy.host, ignoreCase = true) || port != proxy.port) return null
        return PasswordAuthentication(proxy.user, proxy.password.toCharArray())
    }

    /** Install [socksAuthenticator] (one for the entire process); Adjust once when the app starts. */
    fun installSocksAuth() = JavaAuthenticator.setDefault(socksAuthenticator)

    private inner class Selector : ProxySelector() {
        val owner: NetProxy get() = this@NetProxy

        override fun select(uri: URI?): List<Proxy> {
            val host = uri?.host ?: return listOf(Proxy.NO_PROXY)
            return listOf(proxyFor(host)?.javaProxy() ?: Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    companion object {
        private const val PROXY_AUTHORIZATION = "Proxy-Authorization"

        /** The one in the product: when the app starts, it connects [sharedSource] to the saved settings. */
        @Volatile var sharedSource: () -> String = { "" }
        val shared: NetProxy = NetProxy { sharedSource() }

        /** The copy corresponding to the client created by [client]; Other clients are null. */
        fun of(http: OkHttpClient): NetProxy? = (http.proxySelector as? Selector)?.owner

        /** Is this failure a proxy issue? [http] Left the proxy when linking [[url], and the mistake lies in linking the proxy and passing the proxy section. */
        fun failure(http: OkHttpClient, url: HttpUrl, e: IOException): ProxyFailure? {
            of(http)?.proxyFor(url.host) ?: return null
            return classify(e)
        }

        /**
         * Network error classification when using a proxy: the proxy rejects account and password calculations [[ProxyFailure.AuthFailed]; Unable to connect to the proxy (connection refused, host not found, connection timeout),
         * Failed tunnel construction on behalf of the agent, SOCKS handshake error; Issues like interrupted replies when reading are not considered proxies (null).
         */
        fun classify(e: IOException): ProxyFailure? {
            val chain = generateSequence(e as Throwable) { it.cause }.take(6).toList()
            val messages = chain.map { it.message.orEmpty() }
            if (messages.any { it.contains("authenticate with proxy", true) || (it.contains("SOCKS", true) && it.contains("auth", true)) }) {
                return ProxyFailure.AuthFailed
            }
            if (messages.any { it.contains("for CONNECT", true) || it.contains("SOCKS", true) }) return ProxyFailure.Unreachable
            val connecting = chain.any {
                it is ConnectException || it is NoRouteToHostException || it is UnknownHostException ||
                    (it is SocketTimeoutException && it.message.orEmpty().contains("connect", true))
            }
            return if (connecting) ProxyFailure.Unreachable else null
        }
    }
}
