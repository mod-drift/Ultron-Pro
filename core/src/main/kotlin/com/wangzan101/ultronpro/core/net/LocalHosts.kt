package com.wangzan101.ultronpro.core.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Whether the address is on the local machine or within the local area network. Only look at the address itself, without domain name resolution.
 * - [isLocal] (strict): Local (localhost, 127.0.0.0/8, ::1), private subnet (10/8, 172.16/12, 192.168/16, IPv6 fc00::/7),
 *   Link local (169.254/16, fe80::/10) and `.local` names. Used to determine whether plaintext HTTP is secure or not.
 * - [bypassesProxy] (a bit wider): the address that remains directly connected when using a network proxy—besides [isLocal], there are also hostnames without dots (machine names in the local network),
 *   Common LAN suffixes (`.lan`, [`.home.arpa`, [`.internal`) and carrier-grade NAT shared subnet 100.64/10 (networking tools often assign this segment to devices).
 *   Most model service agents running locally or within the LAN cannot reach the site, so direct connections are used.
 */
object LocalHosts {
    fun isLocal(host: String): Boolean {
        val h = normalize(host)
        if (h.isEmpty()) return false
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        ipv4(h)?.let { (a, b) -> return privateIpv4(a, b) }
        if (':' in h) {
            // The full form of ::1 is also a local loop
            if (h == "::1" || h == "0:0:0:0:0:0:0:1") return true
            // ::ffff:a.b.c.d is IPv4-mapped IPv6, judged by the IPv4 segment inside; This is how the native model service is often written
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
     * Is it the local, LAN, or commonly used CGNAT subnet 100.64/10 for networking tools?
     * VPNs like Tailscale assign this address to your device, and the traffic is encrypted at the network layer, and plaintext HTTP is also secure;
     * Therefore, judgments like "Is plaintext HTTP acceptable" treat them as private addresses? Recognize this passage more than [isLocal].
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

    /** When using a network proxy, this host still connects directly. */
    fun bypassesProxy(host: String): Boolean {
        if (isLocal(host)) return true
        val h = normalize(host)
        if (h.isEmpty()) return false
        if (PROXY_SUFFIXES.any { h.endsWith(it) }) return true
        ipv4(h)?.let { (a, b) -> return a == 100 && b in 64..127 }
        if (':' in h) return false
        return '.' !in h
    }

    /** Plaintext http, addresses that are not local or LAN: keys and conversations are transmitted over the internet without encryption. Addresses that are not recognized do not count. */
    fun unencryptedRemote(url: String): Boolean {
        val u = url.trim().toHttpUrlOrNull() ?: return false
        return !u.isHttps && !isLocal(u.host)
    }

    private val PROXY_SUFFIXES = listOf(".lan", ".home.arpa", ".internal")

    /**
     * Browser direct connection rules (the same set as [bypassesProxy], written in the browser's default format); The local address kernel is already directly connected,
     * Hostnames without dots are managed by the "Simple Hostname Direct Connection."
     */
    val BYPASS_RULES: List<String> = listOf(
        "localhost", "*.localhost", "*.local", "*.lan", "*.home.arpa", "*.internal",
        "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "100.64.0.0/10",
        "fc00::/7", "fe80::/10",
    )

    /** no_proxy for command-line tools: comma-separated hosts, suffixes, and segments (tools that do not recognize segments also recognize at least the first three). */
    const val NO_PROXY = "localhost,127.0.0.1,::1,127.0.0.0/8,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,169.254.0.0/16,100.64.0.0/10," +
        "fc00::/7,fe80::/10,.localhost,.local,.lan,.home.arpa,.internal"

    private fun normalize(host: String) = host.trim().trimStart('[').trimEnd(']').trimEnd('.').lowercase()

    /** The first two segments of IPv4 are divided into four segments; Not IPv4 is null. */
    private fun ipv4(h: String): Pair<Int, Int>? {
        val parts = h.split('.')
        if (parts.size != 4) return null
        val n = parts.map { p -> p.toIntOrNull()?.takeIf { p.isNotEmpty() && p.all(Char::isDigit) && it in 0..255 } ?: return null }
        return n[0] to n[1]
    }
}
