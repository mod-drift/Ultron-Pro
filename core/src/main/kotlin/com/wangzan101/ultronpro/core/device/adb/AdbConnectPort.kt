package com.wangzan101.ultronpro.core.device.adb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Last connected wireless debug port (App private storage). */
interface PortCache {
    fun load(): Int?
    fun save(port: Int)
}

/**
 * Each source of the connection port is found at once, and several candidates are provided (excluding the port itself, used for diagnostic information).
 * [scanned] when true, scan the local machine: [[scanOpen] ports are open, among which [scanAdb] are like adbd; [manual] is the port that was filled in this time with the user.
 */
data class ConnectCandidates(
    val property: Int,
    val mdns: Int,
    val cache: Int,
    val connected: Boolean,
    val scanned: Boolean = false,
    val scanOpen: Int = 0,
    val scanAdb: Int = 0,
    val manual: Boolean = false,
)

/**
 * Find the connection port for wireless debugging on this machine and connect it. Try in order, stopping whenever you connect: port last connected, system properties (only used if readable), every mDNS lookup,
 * Scan local ports ([scan], only scan when none of the previous ones work), and the ports entered by the user on the boot page ([[manual]).
 * Relying solely on mDNS doesn't work: adbd only registers services once when wireless debugging is enabled, but once the mDNS daemon restarts, registration disappears. Some networks even block multicast;
 * mDNS may also find old ports that are already expired, so try finding as many as you can. Cache ports are quickly rejected when they fail, so they are ranked first.
 * Once the user enters the port, it stops scanning (previously, it was only allowed because it couldn't be scanned), so just try it directly.
 * A TLS rejection (UNAUTHORIZED, TLS_FAILED) does not necessarily mean the key is wrong: some systems have another service first receive the first TLS handshake on the same port,
 * Reject everyone's certificate, then reconnect and then land on ADBD. So try again on the same port [tlsRetryDelayMs], and if that doesn't work, try the other candidates;
 * Only when we tried again and couldn't connect and some ports rejected us did it report UNAUTHORIZED. If some ports are rejected, we still scan the local port (skipping those already tried):
 * Cache, properties, and mDNS might be old ports, and there are service replies on it that don't recognize the current key, while adbd has already been switched to another port.
 * Scanning has a time limit; if nothing else is scanned, it will report UNAUTHORIZED.
 */
class AdbConnectPort(
    private val property: () -> Int?,
    private val finder: AdbServiceFinder,
    private val cache: PortCache,
    private val mdnsTimeoutMs: Long = 3_000,
    /** Each time a connection ends (connected or fails), the number of candidates for each source is reported. */
    private val report: (ConnectCandidates) -> Unit = {},
    private val scan: LocalPortScan? = null,
    /** The port the user entered this time; If not filled with null. */
    private val manual: () -> Int? = { null },
    /** Reports are made once each when starting and ending local port scanning (the interface shows "Searching locally..."). */
    private val scanning: (Boolean) -> Unit = {},
    private val localHost: String = LOCALHOST,
    private val tlsRetryDelayMs: Long = 300,
) {
    /** Use [open] to test candidates in order and return the result of the first link; If none connect, the port is rejected by UNAUTHORIZED; otherwise, the last error is thrown. */
    suspend fun <T> connect(open: (host: String, port: Int) -> T): T {
        val tried = HashSet<AdbEndpoint>()
        val triedPorts = HashSet<Int>()
        var last: AdbConnectionException? = null
        var rejected: AdbConnectionException? = null
        val manualPort = manual()?.takeIf { it in 1..65535 }
        var scanResult: ScanResult? = null
        fun local(vararg ports: Int?) = ports.filterNotNull().map { AdbEndpoint(localHost, it) }
        val sources: List<suspend () -> List<AdbEndpoint>> = listOf(
            { local(cache.load()) },
            { local(property()) },
            { finder.findPorts(AdbServiceTypes.CONNECT, mdnsTimeoutMs).map { AdbEndpoint(localHost, it) } },
            {
                if (scan == null || manualPort != null) emptyList() else {
                    scanning(true)
                    try {
                        scan.scan(triedPorts).also { scanResult = it }.endpoints
                    } finally {
                        scanning(false)
                    }
                }
            },
            { local(manualPort) },
        )
        val counts = IntArray(sources.size)
        var connected = false
        try {
            for ((i, source) in sources.withIndex()) {
                // Unreadable sources (such as blocked attributes or mDNS failing) are treated as non-existent and do not count as failures
                val endpoints = try {
                    source()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
                counts[i] = endpoints.size
                for (ep in endpoints) {
                    if (ep.port !in 1..65535 || !tried.add(ep)) continue
                    triedPorts += ep.port
                    var retried = false
                    while (true) {
                        try {
                            return open(ep.host, ep.port).also { cache.save(ep.port); connected = true }
                        } catch (e: AdbConnectionException) {
                            // Address policy failure does not mean the port is temporarily unavailable: you cannot switch ports to continue, and you cannot automatically retry later.
                            if (e.reason == AdbConnectionException.Reason.NOT_LOCAL) throw e
                            val tls = e.reason == AdbConnectionException.Reason.UNAUTHORIZED ||
                                e.reason == AdbConnectionException.Reason.TLS_FAILED
                            if (tls && !retried) {
                                retried = true
                                delay(tlsRetryDelayMs)
                                continue
                            }
                            if (e.reason == AdbConnectionException.Reason.UNAUTHORIZED) rejected = e
                            last = e
                            break
                        }
                    }
                }
            }
            throw rejected ?: last ?: AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "no wireless debugging port found")
        } finally {
            val s = scanResult
            report(
                ConnectCandidates(
                    property = counts[1], mdns = counts[2], cache = counts[0], connected = connected,
                    scanned = s != null, scanOpen = s?.open ?: 0, scanAdb = s?.adb ?: 0, manual = manualPort != null,
                ),
            )
        }
    }

    companion object {
        const val LOCALHOST = "127.0.0.1"
        /** `adb tcpip` Open local port (the one used in USB boot commands). */
        const val TCPIP_PORT = 5555
    }
}
