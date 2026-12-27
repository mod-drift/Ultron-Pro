package com.wangzan101.ultronpro.core.net

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URLDecoder

/**
 * A network proxy address, as shown in 'Protocol://[User:Password@]Host:Port': The protocol is one of http, https, socks5, or socks5h, and no path is added afterward.
 * [toString] No account password; writing to logs or displaying on the interface will not leak.
 */
class ProxyAddress private constructor(
    val scheme: String,
    /** Hostname or IP; IPv6 without square brackets. */
    val host: String,
    val port: Int,
    val user: String,
    val password: String,
) {
    val socks: Boolean get() = scheme == "socks5" || scheme == "socks5h"
    val hasCredentials: Boolean get() = user.isNotEmpty()

    /**
     * Can ULTRON-PRO's own connections (model adjustment, update updates, built-in browser) work with it? The HTTPS proxy must first secure TLS with the proxy itself,
     * These network libraries for connections are not supported; only commands inside containers (such as curl) are useful.
     */
    val forApp: Boolean get() = scheme != "https"

    fun javaProxy(): Proxy = Proxy(if (socks) Proxy.Type.SOCKS else Proxy.Type.HTTP, InetSocketAddress.createUnresolved(host, port))

    /** Written for reference: protocol, host, port, without account or password. */
    val display: String get() = "$scheme://${if (host.contains(':')) "[$host]" else host}:$port"

    override fun toString(): String = display

    companion object {
        val SCHEMES = setOf("http", "https", "socks5", "socks5h")

        /** Resolve proxy addresses; Empty string or incorrect writing is null. */
        fun parse(text: String): ProxyAddress? {
            val v = text.trim()
            if (v.isEmpty() || v.any { it.isWhitespace() }) return null
            val u = runCatching { URI(v) }.getOrNull() ?: return null
            val scheme = u.scheme?.lowercase() ?: return null
            if (scheme !in SCHEMES) return null
            val host = u.host?.removeSurrounding("[", "]")?.takeIf { it.isNotEmpty() } ?: return null
            if (u.port !in 1..65535) return null
            if (!(u.rawPath.isNullOrEmpty() || u.rawPath == "/") || u.rawQuery != null || u.rawFragment != null) return null
            val info = u.rawUserInfo.orEmpty()
            val user = decodeCredential(info.substringBefore(':'))
            val password = decodeCredential(info.substringAfter(':', ""))
            return ProxyAddress(scheme, host, u.port, user, password)
        }

        // The plus sign in the URI is a literal character and is preserved during decoding.
        private fun decodeCredential(value: String): String = URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")

        /** Empty string (no proxy), or a proxy address that can be resolved. */
        fun valid(text: String): Boolean = text.isBlank() || parse(text) != null
    }
}
