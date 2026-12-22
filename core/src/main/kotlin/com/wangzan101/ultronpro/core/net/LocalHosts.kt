package com.wangzan101.ultronpro.core.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Whether the address is on the local machine or the local area network. Only look at the address itself, without domain name resolution.
 * - [isLocal] (strict): local machine (localhost, 127.0.0.0/8, ::1), private network segment (10/8, 172.16/12, 192.168/16, fc00::/7 of IPv6),
 * Link local (169.254/16, fe80::/10) and `.local` names. Used to determine whether plaintext http is safe or not.
 * - [bypassesProxy] (wider): The address that is still directly connected when using a network proxy - [isLocal], there are also host names without dots (machine names in the LAN),
 * Commonly used suffixes for LAN (`.lan`, `.home.arpa`, `.internal`) and the shared network segment of carrier-grade NAT 100.64/10 (networking tools often divide the device into this segment).
 * Most of the model service agents running on this machine and LAN cannot reach them, so they are connected directly.
 */
object LocalHosts {
    fun isLocal(host: String): Boolean {
        val h = normalize(host)
        if (h.isEmpty()) return false
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        ipv4(h)?.let { (a, b) -> return privateIpv4(a, b) }
        if (':' in h) {
            // The complete way of writing ::1 is also a native loopback
            if (h == "::1" || h == "0:0:0:0:0:0:0:1") return true
            // ::ffff:a.b.c.d is IPv4-mapped IPv6, judge based on the IPv4 part inside; native model services are often written like this
            if (h.startsWith("::ffff:")) {
                val (a, b) = ipv4(h.removePrefix("::ffff:")) ?: return false
                return privateIpv4(a, b)
            }
            val first = h.substringBefore(':').toIntOrNull(16) ?: return false
            return first and 0xfe00 == 0xfc00 || first and 0xffc0 == 0xfe80
        }
        return false
    }

    private fun privateIpv4(a: Int, b: Int) =
        a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)

    /**
     * Is it the CGNAT network segment 100.64/10 commonly used by the local machine, LAN, or networking tools.
     * VPNs such as Tailscale assign this address to the device, the traffic is encrypted at the network layer, and plain text http is also safe;
     * So a "unable to say that http" type of judgment looks at it as a private address.
     */
    fun isPrivateOrMesh(host: String): Boolean {
        if (isLocal(host)) return true
        val h = normalize(host)
        if (h.isEmpty()) return false
        ipv4(h)?.let { (a, b) -> return a == 100 && b in 64..127 }
        if (h.startsWith("::ffff:")) {
            val (a, b) = ipv4(h.removePrefix("::ffff:")) ?: return false
            return a == 100 && b in 64..127
        }
        return false
    }

    /** This host is still directly connected when using a network proxy. */
    fun bypassesProxy(host: String): Boolean {
        if (isLocal(host)) return true
        val h = normalize(host)
        if (h.isEmpty()) return false
        if (PROXY_SUFFIXES.any { h.endsWith(it) }) return true
        ipv4(h)?.let { (a, b) -> return a == 100 && b in 64..127 }
        if (':' in h) return false
        return '.' !in h
    }

    /** The address of a specific http, which is not on-line or local area network (LAN): Key and the Talk will be available online without encryption. The address that you cannot recognize does not count. */
    fun unencryptedRemote(url: String): Boolean {
        val u = url.trim().toHttpUrlOrNull() ?: return false
        return !u.isHttps && !isLocal(u.host)
    }

    private val PROXY_SUFFIXES = listOf(".lan", ".home.arpa", ".internal")

    /**
     * The direct connection rules for browsers (the same set of [bypassesProxy]s, written in the format approved within the browser); the kernel is already connected at the address of the machine
     * The host name without a point is also controlled by the "Simply Hostname Straight Company".
     */
    val BYPASS_RULES: List<String> = listOf(
        "localhost", "*.localhost", "*.local", "*.lan", "*.home.arpa", "*.internal",
        "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "100.64.0.0/10",
        "fc00::/7", "fe80::/10",
    )

    /** no_proxy for command line tools: host, suffix and network segment separated by commas (tools that do not recognize network segments will recognize at least the first three). */
    const val NO_PROXY = "localhost,127.0.0.1,::1,127.0.0.0/8,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,169.254.0.0/16,100.64.0.0/10," +
        "fc00::/7,fe80::/10,.localhost,.local,.lan,.home.arpa,.internal"

    private fun normalize(host: String) = host.trim().trimStart('[').trimEnd(']').trimEnd('.').lowercase()

    /** The first two segments of dotted four-segment IPv4; null if not IPv4. */
    private fun ipv4(h: String): Pair<Int, Int>? {
        val parts = h.split('.')
        if (parts.size != 4) return null
        val n = parts.map { p -> p.toIntOrNull()?.takeIf { p.isNotEmpty() && p.all(Char::isDigit) && it in 0..255 } ?: return null }
        return n[0] to n[1]
    }
}
