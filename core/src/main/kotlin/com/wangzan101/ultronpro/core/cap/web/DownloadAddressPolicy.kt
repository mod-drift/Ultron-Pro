package com.wangzan101.ultronpro.core.cap.web

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Which downloadable addresses can be taken: first pass [WebUrlPolicy.checkNavigable] (same rule as web_navigate), then prohibit local, LAN, and reserved addresses.
 * Downloading is done by the app itself in the background, and the page borrows it to access devices on the phone's local network, so it's stricter than opening a webpage.
 * Every redirect and domain name resolution is checked according to this rule ([guardedDns] blocks domains resolving to the internal network).
 *
 * Proxy software (Clash/mihomo, sing-box, Surge, etc.) uses the Fake-IP model to first resolve each domain name into a fake address, then switch back to the domain name to use the proxy when connecting.
 * These fake addresses fall into segments like 198.18.0.0/15 (RFC 2544 benchmark segment), fc00::/8, and fdfe:dcba:9876::/64, which do not belong to any real local area network,
 * Allowed to proceed as usual; True local and LAN segments will still be blocked as before.
 */
object DownloadAddressPolicy {
    /** Reasons why it cannot be removed; Can be taken as null. */
    fun refusal(url: String): String? {
        WebUrlPolicy.checkNavigable(url)?.let { return it }
        val host = url.toHttpUrlOrNull()?.host ?: return "not a web address"
        return if (blockedHost(host)) "$host is a local or private network address" else null
    }

    /** The name of the local machine or local area network, or literally the intranet/reserved IP. Ordinary domains must wait for resolution to be determined by [guardedDns]. */
    fun blockedHost(host: String): Boolean {
        val h = host.trim().trimEnd('.').lowercase().removePrefix("[").removeSuffix("]")
        if (h.isEmpty() || h == "localhost" || LOCAL_SUFFIXES.any { h.endsWith(it) }) return true
        if (!IPV4.matches(h) && ':' !in h) return false
        // Literal IP: getByName does not check DNS
        val a = runCatching { InetAddress.getByName(h) }.getOrNull() ?: return true
        return blockedAddress(a)
    }

    fun blockedAddress(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return true
        val b = a.address
        return when (a) {
            is Inet4Address -> blockedV4(b)
            is Inet6Address -> {
                val u0 = b[0].toInt() and 0xff
                // fc00::/7 is the only local fd00::/8 assigned by the local area network (RFC 4193); fc00::/8 and the commonly used fdfe:dcba:9876::/64 in Fake-IP do not count.
                // ::ffff:a.b.c.d and 64:ff9b::/96 embedded IPv4 are judged as IPv4
                (u0 == 0xfd && !b.copyOfRange(0, 8).contentEquals(FAKE_IP6)) ||
                    (b.copyOfRange(0, 10).all { it == 0.toByte() } && b[10] == 0xff.toByte() && b[11] == 0xff.toByte() && blockedV4(b.copyOfRange(12, 16))) ||
                    (b.copyOfRange(0, 12).contentEquals(NAT64) && blockedV4(b.copyOfRange(12, 16)))
            }
            else -> true
        }
    }

    private fun blockedV4(b: ByteArray): Boolean {
        val o0 = b[0].toInt() and 0xff
        val o1 = b[1].toInt() and 0xff
        return o0 == 0 || o0 == 10 || o0 == 127 || o0 >= 224 ||
            (o0 == 100 && o1 in 64..127) || (o0 == 169 && o1 == 254) || (o0 == 172 && o1 in 16..31) ||
            (o0 == 192 && o1 == 168) || (o0 == 192 && o1 == 0 && (b[2].toInt() and 0xff) == 0)
    }

    /** If one of the addresses is internal/reserved, the entire address is rejected ([BlockedAddress]). */
    fun guardedDns(delegate: Dns = Dns.SYSTEM): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (blockedHost(hostname)) throw BlockedAddress(hostname, null)
            val all = delegate.lookup(hostname)
            all.firstOrNull(::blockedAddress)?.let { throw BlockedAddress(hostname, it.hostAddress) }
            return all
        }
    }

    /** [address] is the address that was parsed and blocked; The hostname itself is null when blocked. */
    class BlockedAddress(val host: String, val address: String?) : UnknownHostException(
        if (address == null) "$host is a local or private network address" else "$host resolves to $address, a local or private network address",
    )

    // getByName also recognizes shortcomings, integers, and octal IPv4 for 127.1 / 2130706433 / 0300.0250.0.1;
    // Hosts composed only of numbers and dots should be treated as literal IPs and parsed, then the internal network should be identified based on the parse results. Do not let short letters bypass this check.
    private val IPV4 = Regex("^[0-9]+(?:\\.[0-9]+)*$")
    private val LOCAL_SUFFIXES = listOf(".localhost", ".local", ".lan", ".home.arpa", ".internal", ".intranet")
    private val NAT64 = byteArrayOf(0, 0x64, 0xff.toByte(), 0x9b.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
    private val FAKE_IP6 = byteArrayOf(0xfd.toByte(), 0xfe.toByte(), 0xdc.toByte(), 0xba.toByte(), 0x98.toByte(), 0x76, 0, 0)
}
