package com.wangzan101.ultronpro.mcp

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.core.mcp.McpEndpoint
import com.wangzan101.ultronpro.core.mcp.McpRpc
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.core.remote.RemoteAccess
import com.wangzan101.ultronpro.core.remote.RemoteActivity
import com.wangzan101.ultronpro.core.remote.RemoteHost
import com.wangzan101.ultronpro.core.remote.RemoteEndpoints
import com.wangzan101.ultronpro.core.remote.RemoteTaskLog
import com.wangzan101.ultronpro.core.remote.RelayClient
import com.wangzan101.ultronpro.core.remote.RelayGateway
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.RelaySettings
import com.wangzan101.ultronpro.settings.TailscaleSettings
import com.wangzan101.ultronpro.core.remote.TailscaleNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.wangzan101.ultronpro.core.mcp.McpUsb
import com.wangzan101.ultronpro.core.device.shell.HelperHandoff
import com.wangzan101.ultronpro.device.AndroidDeviceAccess
import com.wangzan101.ultronpro.core.remote.RemoteTasks
import com.wangzan101.ultronpro.core.remote.RunExportSource
import com.wangzan101.ultronpro.task.RemoteRunExport
import com.wangzan101.ultronpro.task.RemoteTaskHub
import com.wangzan101.ultronpro.settings.McpSettings
import com.wangzan101.ultronpro.settings.McpUsbSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

/** The current state of the computer connection: off, monitoring a certain port, or unable to turn on (port occupied, etc.). */
sealed interface McpServerState {
    data object Off : McpServerState
    data class Listening(val port: Int) : McpServerState
    data class Failed(val message: String) : McpServerState
}

/**
 * Computer Connection (MCP) switches and services: the entire process is one copy. The listening ranges for LAN ([settings]) and USB ([[usb]) are shown in [McpModes],
 * The remote gateway ([relaySettings]) uses an independent outbound channel. There is a type of front desk service that starts up as soon as it's open,
 * Local monitoring and outbound connections are determined by their respective switches; Once everything is closed, it stops. The three types of tasks share [tasks] and the same protocol entry point.
 */
class McpRuntime(
    private val context: Context, val settings: McpSettings, val usb: McpUsbSettings, private val tasks: RemoteTasks,
    val device: AndroidDeviceAccess,
    val relaySettings: RelaySettings,
    private val history: com.wangzan101.ultronpro.core.remote.RemoteHistory? = null,
    calls: com.wangzan101.ultronpro.core.calls.PhoneCallPort? = null,
    companion: com.wangzan101.ultronpro.core.remote.RemoteCompanion? = null,
    oauthStore: com.wangzan101.ultronpro.settings.RelayOAuthStore? = null,
    val tailscaleSettings: TailscaleSettings = TailscaleSettings(File(context.filesDir, "settings")),
) {
    private val _state = MutableStateFlow<McpServerState>(McpServerState.Off)
    val state: StateFlow<McpServerState> = _state.asStateFlow()
    @Volatile private var host: RemoteHost? = null
    private var hostListen = McpModes.Listen.Off
    private val records: RunExportSource? = (tasks as? RemoteTaskHub)?.let { hub -> RemoteRunExport(hub) { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).runRecords } }
    /** Remote Task Log: For each task opened on the computer, check the "Computer Connection" page. */
    val taskLog = RemoteTaskLog(File(context.filesDir, RemoteTaskLog.FILE))
    /**
     * AIs connected via tokens (name, route used, when used) are listed in the "Let AI use ULTRON-PRO" and can be removed one by one.
     * Copy connection instructions and the tokens issued to each AI during configuration are also here, with only a summary stored; The name is not a secret, clearly written in the script.
     */
    val tokenClients = com.wangzan101.ultronpro.core.remote.TokenClients(
        load = { File(context.filesDir, TOKEN_CLIENTS_FILE).takeIf { it.isFile }?.readText() },
        save = { text -> com.wangzan101.ultronpro.core.workspace.AtomicFiles.write(File(context.filesDir, TOKEN_CLIENTS_FILE), text.toByteArray(), durable = false) })
    private val endpoints = RemoteEndpoints(tasks, BuildConfig.VERSION_NAME, device = device.access, history = history, records = records, calls = calls, companion = companion,
        log = taskLog, tokenClients = tokenClients,
        // Mini app tools: Every time you request a port on the spot, if you can't get it, it's just because these tools are absent
        miniapps = {
            runCatching { com.wangzan101.ultronpro.miniapp.MiniApps.get(context).port }
                .onFailure { UltronProLog.w("McpRuntime", "mini apps unavailable over MCP", it) }.getOrNull()
        },
        // The .ultronproapp submitted by the computer follows the same path as the import page (binding, saver check and test run, verify and copy the data as before), and record the source as imported
        miniappInstall = { content ->
            com.wangzan101.ultronpro.miniapp.MiniAppTransfer.install(context, content, com.wangzan101.ultronpro.core.miniapp.AppOrigin.Imported)
        },
        protocol = McpEndpoint,
        // Messages from other AIs are sent to the forefront of the conversation (the same way as typing in ULTRON-PRO); Files submitted from the computer are uploaded in blocks using the task interface
        desk = com.wangzan101.ultronpro.frontdesk.ExternalDeskEntry(context.applicationContext as com.wangzan101.ultronpro.UltronProApp, tasks.fileAccess?.uploads))
    /** Authorization for web version AI: authorization codes and authorized lists are all here; The public address (provided by Tailscale or gateway) is the address of the authorized service. */
    val oauth = com.wangzan101.ultronpro.core.remote.RemoteOAuth(
        issuer = { publicBase() },
        resourcePath = McpEndpoint.path,
        load = { runCatching { oauthStore?.load() }.onFailure { UltronProLog.w("McpRuntime", "oauth store unreadable", it) }.getOrNull() },
        save = { text -> oauthStore?.save(text) })
    private val relayAccess = RemoteAccess(token = { if (relaySettings.config.value.enabled) settings.token() else null }, oauth = oauth, protocol = McpEndpoint,
        grants = { t -> if (relaySettings.config.value.enabled) tokenClients.grantFor(t) else null })
    // Screen activation and unlocking depend on the switch in phone operation (Device Access determines it yourself), not by the connection method
    private val relay = RelayClient(CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
        oauth.handle(req) ?: relayAccess.handle(req) { endpoints.handle(it) }
    })
    private val relayNetwork = RelayNetwork(context, relay::networkChanged)
    val relayState get() = relay.state

    private val tailscaleAccess = RemoteAccess(token = { if (tailscaleOn) settings.token() else null }, oauth = oauth, protocol = McpEndpoint,
        grants = { t -> if (tailscaleOn) tokenClients.grantFor(t) else null })
    /** "Using Tailscale": This phone's architecture only comes with that program (arm64); if not, you only have to build your own gateway. */
    val tailscale: TailscaleNode? = File(context.applicationInfo.nativeLibraryDir, TailscaleNode.BINARY).takeIf { it.isFile }?.let { bin ->
        TailscaleNode(bin, File(context.noBackupFilesDir, "tailscale"), CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
            oauth.handle(req) ?: tailscaleAccess.handle(req) { endpoints.handle(it) }
        }, onError = { UltronProLog.w(TAG, "tailscale link error", it) })
    }
    private val tailscaleNetwork = TailscaleNetwork(context) { tailscale?.networkChanged(it) }

    /** Remote page 'linking method': if selected, click select; If you haven't selected a paired gateway, press Gateway; for others, press Tailscale. */
    val remoteMode: String get() = when {
        tailscale == null -> TailscaleSettings.GATEWAY
        else -> tailscaleSettings.config.value.mode ?: if (relaySettings.config.value.paired) TailscaleSettings.GATEWAY else TailscaleSettings.TAILSCALE
    }
    private val relayOn get() = remoteMode == TailscaleSettings.GATEWAY && relaySettings.config.value.enabled
    private val tailscaleOn get() = remoteMode == TailscaleSettings.TAILSCALE && tailscale != null && tailscaleSettings.config.value.on
    private val active get() = listen() != McpModes.Listen.Off || relayOn || tailscaleOn
    /** Remote access (according to current connection method) enabled: the notification says remote. */
    internal val remoteOn get() = relayOn || tailscaleOn

    /** The public address of the web version AI link (without trailing slash): follow the current linking method; If not yet (not paired, Tailscale not ready), it is null. */
    fun publicBase(): String? = if (remoteMode == TailscaleSettings.TAILSCALE)
        (tailscale?.state?.value as? TailscaleNode.State.Ready)?.url
    else relaySettings.config.value.gateway?.let { g -> runCatching { RelayGateway.parse(g).toString().removeSuffix("/") }.getOrNull() }

    fun setRemoteMode(mode: String) {
        tailscaleSettings.setMode(mode)
        apply()
    }

    fun setTailscaleEnabled(on: Boolean) {
        if (!on) { tailscaleNetwork.stop(); tailscale?.stop() }
        try { tailscaleSettings.setEnabled(on) } finally { if (!on) apply() }
        if (on) apply()
    }

    /** Log out of Tailscale: The phone is logged out of the user's Tailscale network, and remote access is turned off; The authorization is given to this address and is revoked together. */
    fun logoutTailscale() {
        tailscaleNetwork.stop()
        tailscale?.logout()
        tailscaleSettings.setEnabled(false)
        apply()
        oauth.revokeAll()
    }

    /** Recently connected clients and last request; Empty when not monitored. */
    val activity: RemoteActivity get() = if (active) endpoints.activity.value else RemoteActivity()

    /** Pairing only stores credentials; users must enable remote access separately. */
    suspend fun pairRelay(gateway: String, code: String) {
        check(!relaySettings.config.value.paired) { "Unpair the previous gateway first" }
        val remote = RelayGateway(RelayGateway.parse(gateway), RelayGateway.http())
        val paired = remote.pair(code)
        try { relaySettings.save(paired) }
        catch (e: Exception) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { remote.unpair(paired.deviceToken) } }
            throw e
        }
    }

    fun setRelayEnabled(on: Boolean) {
        if (!on) { relayNetwork.stop(); relay.stop() }
        try { relaySettings.setEnabled(on) } finally { if (!on) apply() }
        if (on) apply()
    }

    suspend fun unpairRelay() {
        setRelayEnabled(false)
        relaySettings.pairing()?.let { RelayGateway(RelayGateway.parse(it.gateway), RelayGateway.http()).unpair(it.deviceToken) }
        relaySettings.clear()
        // Authorization is given to this gateway; don't bring it over when switching gateways
        oauth.revokeAll()
    }

    fun listen(): McpModes.Listen = McpModes.listen(settings.enabled.value, usb.enabled.value)

    /** The LAN switch on the settings page. */
    fun setEnabled(on: Boolean) {
        settings.setEnabled(on)
        apply()
    }

    /** The USB switch on the settings page (the computer uses the adb switch to perform [McpService], same as the one). */
    fun setUsbEnabled(on: Boolean) {
        if (on) usb.enable() else usb.disable()
        apply()
    }

    /** Change the listening port: save and rewrite scripts running on the computer using the new port; There is a type of connection that restarts while the service reboots and resends connection information on the new port. */
    fun setPort(port: Int) {
        settings.setPort(port)
        writeUsbScript()
        apply()
    }

    /** Switch changes: Another option is to have the service press a new switch to listen while on, and stop the service once it's all off. */
    private fun apply() {
        if (active) ensureRunning() else {
            context.stopService(Intent(context, McpService::class.java))
            _state.value = McpServerState.Off
        }
    }

    /**
     * One type starts service while running (if it's already running, press the switch to re-engage it). Starting from the background, the frontend service may be rejected by the system, so it is recorded as not running.
     * Next time I open the ULTRON-PRO interface, it will start again.
     */
    fun ensureRunning() {
        if (!active) return
        runCatching { context.startForegroundService(Intent(context, McpService::class.java)) }
            .onFailure { e ->
                UltronProLog.w(TAG, "could not start computer access service", e)
                _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            }
    }

    /**
     * Tuned by [McpService]: Synchronize local listeners and remote channels. If the monitoring range remains unchanged, the service is reused; when the USB is on, connection information is published.
     * Returns false when both local listening and remote channels are not enabled or fail to start.
     */
    @Synchronized internal fun sync(): Boolean {
        val want = listen()
        // If the port is changed, it must be rebounded (RemoteHost binds to the exact port, boundPort is the port that actually listens).
        if (host != null && (hostListen != want || host!!.boundPort != settings.port)) stopListener()
        if (want == McpModes.Listen.Off) _state.value = McpServerState.Off
        val ok = want != McpModes.Listen.Off && (host != null || startServer(want))
        if (ok && usb.enabled.value) runCatching { usb.publish(host!!.boundPort) }.onFailure { UltronProLog.w(TAG, "cannot write USB connection info", it) }
        else usb.unpublish()
        val remoteOn = relayOn
        if (remoteOn) {
            val pairing = relaySettings.pairing()
            if (pairing != null) { relayNetwork.start(); relay.start(pairing) }
            else { relayNetwork.stop(); relay.stop(); relaySettings.setEnabled(false) }
        } else { relayNetwork.stop(); relay.stop() }
        val tailscaleUp = tailscaleOn
        if (tailscaleUp) { tailscaleNetwork.start(); tailscale!!.start(tailscaleNetwork.current()) }
        else { tailscaleNetwork.stop(); tailscale?.stop() }
        return ok || remoteOn && relaySettings.config.value.enabled || tailscaleUp
    }

    private fun startServer(want: McpModes.Listen): Boolean {
        val network = want == McpModes.Listen.PrivateNetworks
        val h = RemoteHost(tasks, { if (settings.enabled.value) settings.token() else null }, settings.port, allowAllInterfaces = network,
            serverVersion = BuildConfig.VERSION_NAME, onError = { UltronProLog.w(TAG, "computer access server error", it) },
            loopbackToken = usb::token, device = device.access, protocol = McpEndpoint, endpoints = endpoints, grants = tokenClients::grantFor)
        return try {
            h.start()
            host = h
            hostListen = want
            _state.value = McpServerState.Listening(h.boundPort)
            true
        } catch (e: Exception) {
            UltronProLog.w(TAG, "could not listen on port ${settings.port}", e)
            _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            false
        }
    }

    @Synchronized internal fun stopServer() {
        relayNetwork.stop()
        relay.stop()
        tailscaleNetwork.stop()
        tailscale?.stop()
        stopListener()
    }

    private fun stopListener() {
        host?.stop()
        host = null
        hostListen = McpModes.Listen.Off
        if (_state.value is McpServerState.Listening) _state.value = McpServerState.Off
    }

    /** Script for the computer to run via USB: no secret, written once when the app starts (skips if external storage is unavailable). */
    fun writeUsbScript() {
        val dir = context.getExternalFilesDir(null) ?: return
        val f = File(dir, McpUsb.SCRIPT)
        val text = McpUsb.script(
            scriptPath = shortPath(f.absolutePath),
            helperScript = File(dir, HelperHandoff.USB_SCRIPT).absolutePath,
            infoPath = File(dir, McpUsb.INFO_FILE).absolutePath,
            component = "${context.packageName}/${McpService::class.java.name}",
            onAction = McpModes.ACTION_USB_ON, offAction = McpModes.ACTION_USB_OFF, port = settings.port,
        )
        if (runCatching { f.readText() }.getOrNull() == text) return
        check(AtomicFiles.write(f, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)) { "rename failed" }
    }

    /** The command you want to run on your computer (the one shown on the settings page) is the one you want to run. */
    fun usbCommand(): String {
        val path = context.getExternalFilesDir(null)?.let { File(it, McpUsb.SCRIPT).absolutePath }
            ?: "/storage/emulated/0/Android/data/${context.packageName}/files/${McpUsb.SCRIPT}"
        return "adb shell sh " + shortPath(path)
    }

    /** Send a new token to the AI to be connected (when copying connection description, request header, configuration, command line token), [token] from [TokenClients.newToken]. */
    fun issueToken(token: String, source: String) = tokenClients.issue(token, source)

    /**
     * Remove an AI accessed via token: its own token becomes invalid on the spot. Use the previously shared token, replace the shared token, and disconnect it together (explained on the page).
     * The authorization for the web version of AI is removed in [oauth].
     */
    fun removeTokenClient(id: String) {
        val c = tokenClients.clients.value.firstOrNull { it.id == id } ?: return
        when (c.kind) {
            com.wangzan101.ultronpro.core.remote.TokenKind.Shared -> { settings.regenerate(); tokenClients.clearShared() }
            com.wangzan101.ultronpro.core.remote.TokenKind.Own -> tokenClients.remove(id)
            com.wangzan101.ultronpro.core.remote.TokenKind.Usb -> Unit
        }
    }

    companion object {
        private const val TAG = "UltronProMcp"
        private const val TOKEN_CLIENTS_FILE = "token-clients.json"

        /** The external storage of the main user in the shell is also called /sdcard; Commands shown are shortened (similar to the script for "start from computer"). */
        private fun shortPath(path: String) = HelperHandoff.usbScriptCommand(path).removePrefix("adb shell sh ")

        /** Addresses the computer can connect to: LAN or private IPv4 address on the active network card. */
        fun addresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && RemoteAccess.privateAddress(it) }
                .mapNotNull { it.hostAddress }
                .distinct()
        }.getOrDefault(emptyList())

        fun url(address: String, port: Int) = "http://$address:$port${McpRpc.PATH}"

        /** Configuration snippet for the MCP client on the computer: address followed by the Authorization header. */
        fun clientConfig(url: String, token: String): String = """
            {
              "mcpServers": {
                "ultronpro": {
                  "type": "http",
                  "url": "$url",
                  "headers": { "Authorization": "Bearer $token" }
                }
              }
            }
        """.trimIndent()
    }
}
