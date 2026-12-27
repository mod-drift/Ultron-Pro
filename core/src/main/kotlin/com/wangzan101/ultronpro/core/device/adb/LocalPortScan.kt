package com.wangzan101.ultronpro.core.device.adb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

/** A candidate for the connection port: which address and port of the local machine. */
data class AdbEndpoint(val host: String, val port: Int)

/** ULTRON-PRO itself has its own listening port open locally (such as login callbacks): skip the port when scanning to avoid connecting to itself. */
object OwnListeningPorts {
    private val ports = ConcurrentHashMap.newKeySet<Int>()
    fun add(port: Int) { ports += port }
    fun remove(port: Int) { ports -= port }
    fun snapshot(): Set<Int> = ports.toSet()
}

/** Sweep the underlying actions of local ports; Replace the test with a fake one. */
interface LocalPortScanner {
    /** [host] which can establish TCP connections (ascending) in [ports]], skipping [skip]; [budgetMs] Stop when you're done, and give whatever you find to you. */
    suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int>

    /** Sending CNXN and the other party replying to STLS counts as wireless debugging adbd (other services don't even reply to STLS). */
    fun speaksAdbTls(host: String, port: Int, timeoutMs: Int): Boolean
}

/** Results of a local scan: several ports open, several like adbd (diagnostic information counted only in counts). */
data class ScanResult(val endpoints: List<AdbEndpoint>, val open: Int, val adb: Int)

/**
 * The last trick to find the connection port: if none of the previous sources provide a connectable port, scan the local machine's own address.
 * Wireless debugging adbd monitors a randomly assigned system port, which falls within the temporary port range ([range]; if it cannot be read, it uses [[FALLBACK_RANGE]).
 * Scan address by address in the order of [hosts] (first 127.0.0.1, then local Wi-Fi address; adbd may only bind one of them),
 * Each open port sends CNXN to see if STLS is returned; If an address has something like adbd, it won't scan the next one. Only scan the device, do not touch other devices.
 * Each time you scan [PORT_BATCH_SIZE] ports, after scanning this section, check which ports are open; If you find something like adbd, stop and don't scan the next section; otherwise, scan the next one.
 * The total of scans and reconciliations must not exceed [budgetMs].
 */
class LocalPortScan(
    private val scanner: LocalPortScanner,
    private val hosts: () -> List<String>,
    private val range: () -> IntRange = { FALLBACK_RANGE },
    private val ownPorts: () -> Set<Int> = OwnListeningPorts::snapshot,
    private val budgetMs: Long = 10_000,
    private val probeTimeoutMs: Int = 1_000,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Scan once; [skip] is the port that the previous source has already tried. */
    suspend fun scan(skip: Set<Int>): ScanResult {
        val deadline = now() + budgetMs
        val ports = range()
        val excluded = skip + ownPorts()
        val found = ArrayList<AdbEndpoint>()
        var open = 0
        hosts@ for (host in hosts().distinct()) {
            // Scanning by segments, checking immediately after each segment: Scan the entire section in one go and then check. If it's slow, the entire budget is spent on scanning, and the ADBD that is already running won't have time to check
            var first = ports.first
            while (first <= ports.last) {
                val left = deadline - now()
                if (left <= 0) break@hosts
                val last = (first.toLong() + PORT_BATCH_SIZE - 1).coerceAtMost(ports.last.toLong()).toInt()
                val openPorts = scanner.openPorts(host, first..last, excluded, left)
                open += openPorts.size
                for (port in openPorts) {
                    if (now() >= deadline) break@hosts
                    if (scanner.speaksAdbTls(host, port, probeTimeoutMs)) found += AdbEndpoint(host, port)
                }
                // If adbd is found in this section, it will no longer scan the following segments or the next address
                if (found.isNotEmpty()) break@hosts
                if (last == ports.last) break
                first = last + 1
            }
        }
        return ScanResult(found, open, found.size)
    }

    companion object {
        /** Scan a few ports before verifying. */
        const val PORT_BATCH_SIZE = 1_024

        /** Scan this section when the system's temporary port range cannot be read (overriding common settings in various versions). */
        val FALLBACK_RANGE = 30_000..65_535

        /**
         * Parse `/proc/sys/net/ipv4/ip_local_port_range` (two numbers, separated by spaces). Used when unreadable, incorrectly formatted, or unreasonable in scope.
         */
        fun parseRange(text: String?): IntRange {
            val nums = text?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toIntOrNull() } ?: return FALLBACK_RANGE
            if (nums.size != 2) return FALLBACK_RANGE
            val (lo, hi) = nums
            return if (lo in 1024..65_535 && hi in lo..65_535) lo..hi else FALLBACK_RANGE
        }
    }
}

/**
 * True scan: java.nio non-blocking joins, with up to [concurrency] continuities at the same time, each up to [connectTimeoutMs].
 * Ports that cannot connect to the local address are immediately rejected, and the entire segment is scanned for a few seconds. Runs on IO threads, stopping when coroutines cancel.
 */
class NioPortScanner(
    private val concurrency: Int = 200,
    private val connectTimeoutMs: Long = 150,
) : LocalPortScanner {
    override suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int> = withContext(Dispatchers.IO) {
        val address = AdbHosts.ownAddress(host) ?: return@withContext emptyList()
        val ctx = currentCoroutineContext()
        sweep(address, ports, skip, System.currentTimeMillis() + budgetMs) { ctx.isActive }
    }

    private fun sweep(addr: InetAddress, ports: IntRange, skip: Set<Int>, deadline: Long, active: () -> Boolean): List<Int> {
        val open = TreeSet<Int>()
        val next = ports.iterator()
        Selector.open().use { selector ->
            val startedAt = HashMap<SelectionKey, Long>()
            try {
                while ((next.hasNext() || startedAt.isNotEmpty()) && System.currentTimeMillis() < deadline && active()) {
                    while (next.hasNext() && startedAt.size < concurrency) {
                        val port = next.nextInt()
                        if (port in skip) continue
                        val ch = SocketChannel.open()
                        try {
                            ch.configureBlocking(false)
                            if (ch.connect(InetSocketAddress(addr, port))) {
                                if (!selfConnected(ch, port)) open += port
                                ch.close()
                            } else {
                                startedAt[ch.register(selector, SelectionKey.OP_CONNECT, port)] = System.currentTimeMillis()
                            }
                        } catch (e: IOException) {
                            ch.close()
                        }
                    }
                    selector.select(SELECT_MS)
                    for (key in selector.selectedKeys()) {
                        val ch = key.channel() as SocketChannel
                        val ok = try { ch.finishConnect() } catch (e: IOException) { false }
                        if (ok && !selfConnected(ch, key.attachment() as Int)) open += key.attachment() as Int
                        startedAt.remove(key)
                        key.cancel()
                        ch.close()
                    }
                    selector.selectedKeys().clear()
                    val t = System.currentTimeMillis()
                    val late = startedAt.filterValues { t - it > connectTimeoutMs }.keys
                    for (key in late) {
                        startedAt.remove(key)
                        key.cancel()
                        key.channel().close()
                    }
                }
            } finally {
                for (key in startedAt.keys) runCatching { key.channel().close() }
            }
        }
        return open.toList()
    }

    /** When scanning the temporary port range, the system may have assigned this connection to the same local port, so it connected itself. */
    private fun selfConnected(ch: SocketChannel, port: Int): Boolean = runCatching {
        val s = ch.socket()
        s.localPort == port && s.localAddress == s.inetAddress
    }.getOrDefault(false)

    override fun speaksAdbTls(host: String, port: Int, timeoutMs: Int): Boolean = try {
        val target = AdbHosts.ownSocketAddress(host, port) ?: return false
        Socket().use { s ->
            s.connect(target, timeoutMs)
            if (s.localPort == port && s.localAddress == s.inetAddress) return false
            s.soTimeout = timeoutMs
            s.getOutputStream().apply {
                write(AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, HOST_BANNER).encode())
                flush()
            }
            AdbMessage.read(DataInputStream(s.getInputStream()), maxData = 4096)?.command == AdbMessage.STLS
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private companion object {
        const val SELECT_MS = 20L
        val HOST_BANNER = "host::\u0000".toByteArray(Charsets.US_ASCII)
    }
}
