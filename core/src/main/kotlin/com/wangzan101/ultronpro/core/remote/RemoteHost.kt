package com.wangzan101.ultronpro.core.remote

import com.wangzan101.ultronpro.core.device.DeviceAccess
import java.net.InetAddress
import java.net.InetSocketAddress

/** A slight movement displayed on the settings page: how many clients have recently connected to it, and when the last request was. */
data class RemoteActivity(val recentClients: Int = 0, val lastRequestAtMs: Long? = null)

/**
 * Computer connection combined entry point: shared HTTP listening and authentication, regular task APIs and MCP are connected in a single [RemoteTaskService].
 * Listen only to [port]; [allowAllInterfaces] If set to false, only the local loopback 127.0.0.1 (via USB computer connection and testing) will be bound; if set to true, all network cards will be bound.
 * But it only accepts connections with private addresses at both ends (LAN or private network), and the public network is immediately disconnected.
 * [token] Recognize any connection from anywhere; [loopbackToken] Only recognizes loops coming from the local machine (computers entering via `adb forward` are loopbacks).
 */
class RemoteHost(
    tasks: RemoteTasks,
    private val token: () -> String?,
    private val port: Int,
    private val allowAllInterfaces: Boolean,
    serverVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onError: (Throwable) -> Unit = {},
    loopbackToken: () -> String? = { null },
    device: DeviceAccess? = null,
    history: RemoteHistory? = null,
    records: RunExportSource? = null,
    /** Parallel MCP entry (core/mcp McpEndpoint); When null, only task APIs exist. When you pass [endpoints], it must also bring the same one. */
    protocol: ProtocolEndpoint? = null,
    private val endpoints: RemoteEndpoints = RemoteEndpoints(tasks, serverVersion, clock, device, history, records, protocol = protocol),
    /** Tokens issued to each AI ([TokenClients.grantFor]); When null, only [token] and [[loopbackToken] are recognized. */
    grants: ((String) -> String?)? = null,
) {
    private val access = RemoteAccess(token, clock, loopbackToken = loopbackToken, protocol = protocol, grants = grants)
    val activity get() = endpoints.activity
    private var server: MiniHttpServer? = null

    val boundPort: Int get() = server?.port ?: -1

    fun handle(req: HttpRequest): HttpResponse = access.handle(req, endpoints::handle)

    /** Start monitoring; Throws exception when binding fails such as port occupation. */
    fun start() {
        val s = MiniHttpServer(bindAddress(allowAllInterfaces, port), ::handle, accept = { local, remote ->
            RemoteAccess.privateAddress(local) && RemoteAccess.privateAddress(remote)
        }, onError = onError)
        s.start()
        server = s
    }

    fun stop() {
        server?.stop()
        server = null
    }

    companion object {
        const val RECENT_MS = 10 * 60_000L

        /**
         * Addresses to listen on: All network cards, or only IPv4 loopback 127.0.0.1. Loopback is written as IPv4: on Android `InetAddress.getLoopbackAddress()` may give ::1,
         * And `adb forward` is connected to 127.0.0.1.
         */
        fun bindAddress(allowAllInterfaces: Boolean, port: Int): InetSocketAddress =
            if (allowAllInterfaces) InetSocketAddress(port) else InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port)
    }
}
