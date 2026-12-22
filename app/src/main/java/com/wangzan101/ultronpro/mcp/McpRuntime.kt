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

/** The current status of the computer connection: it is closed, which port it is listening on, or it cannot be opened (the port is occupied, etc.). */
sealed interface McpServerState {
    data object Off : McpServerState
    data class Listening(val port: Int) : McpServerState
    data class Failed(val message: String) : McpServerState
}

/**
 * Computer connection (MCP) switches and services: one copy of the entire process. For the monitoring range of LAN ([settings]) and USB ([usb]), see [McpModes],
 * The remote gateway ([relaySettings]) uses independent outbound channels. There is a front-end service [McpService] that starts when it is turned on.
 * Local monitoring and outbound connections are determined by their respective switches; they will stop when both are turned off. Tasks in the three modes share [tasks] and the same protocol entry.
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
    /** Remote mission log: one in each job on the computer, read on the "computer connection" page. */
    val taskLog = RemoteTaskLog(File(context.filesDir, RemoteTaskLog.FILE))
    /**
     * The tokens entered AI (name, route, when used), "let AI appear in ULTRON-PRO" and one can be removed.
     * Copy the connection description and the token issued to each AI during configuration are also here. Only the summary is saved; the name is not a secret and is saved in plain text.
     */
    val tokenClients = com.wangzan101.ultronpro.core.remote.TokenClients(
        load = { File(context.filesDir, TOKEN_CLIENTS_FILE).takeIf { it.isFile }?.readText() },
        save = { text -> com.wangzan101.ultronpro.core.workspace.AtomicFiles.write(File(context.filesDir, TOKEN_CLIENTS_FILE), text.toByteArray(), durable = false) })
    private val endpoints = RemoteEndpoints(tasks, BuildConfig.VERSION_NAME, device = device.access, history = history, records = records, calls = calls, companion = companion,
        log = taskLog, tokenClients = tokenClients,
        // Small application tools: each request for an immediate port, neither available nor available
        miniapps = {
            runCatching { com.wangzan101.ultronpro.miniapp.MiniApps.get(context).port }
                .onFailure { UltronProLog.w("McpRuntime", "mini apps unavailable over MCP", it) }.getOrNull()
        },
        // The computer delivered .ultronproapp along the same path as the import page (cleaning up, checking and running the storage, copying the data with them) and recording the source import
        miniappInstall = { content ->
            com.wangzan101.ultronpro.miniapp.MiniAppTransfer.install(context, content, com.wangzan101.ultronpro.core.miniapp.AppOrigin.Imported)
        },
        protocol = McpEndpoint,
        // Other AIs are sent to the front desk of the dialogue (and typed in the ULTRON-PRO); files handed by the computer are uploaded in the task interface section
        desk = com.wangzan101.ultronpro.frontdesk.ExternalDeskEntry(context.applicationContext as com.wangzan101.ultronpro.UltronProApp, tasks.fileAccess?.uploads))
    /** Authorization of the web version of AI: the authorization code and authorized list are all here; the public network address (given by Tailscale or the gateway) is the address of the authorized service. */
    val oauth = com.wangzan101.ultronpro.core.remote.RemoteOAuth(
        issuer = { publicBase() },
        resourcePath = McpEndpoint.path,
        load = { runCatching { oauthStore?.load() }.onFailure { UltronProLog.w("McpRuntime", "oauth store unreadable", it) }.getOrNull() },
        save = { text -> oauthStore?.save(text) })
    private val relayAccess = RemoteAccess(token = { if (relaySettings.config.value.enabled) settings.token() else null }, oauth = oauth, protocol = McpEndpoint,
        grants = { t -> if (relaySettings.config.value.enabled) tokenClients.grantFor(t) else null })
    // To turn on the screen and unlock the screen, just look at the switch in the phone operation (DeviceAccess makes your own judgment), do not press the connection method to set it separately.
    private val relay = RelayClient(CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
        oauth.handle(req) ?: relayAccess.handle(req) { endpoints.handle(it) }
    })
    private val relayNetwork = RelayNetwork(context, relay::networkChanged)
    val relayState get() = relay.state

    private val tailscaleAccess = RemoteAccess(token = { if (tailscaleOn) settings.token() else null }, oauth = oauth, protocol = McpEndpoint,
        grants = { t -> if (tailscaleOn) tokenClients.grantFor(t) else null })
    /** "With Tailscale": The cell phone is structured with the program (arm64), and there is no self-built gateway. */
    val tailscale: TailscaleNode? = File(context.applicationInfo.nativeLibraryDir, TailscaleNode.BINARY).takeIf { it.isFile }?.let { bin ->
        TailscaleNode(bin, File(context.noBackupFilesDir, "tailscale"), CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
            oauth.handle(req) ?: tailscaleAccess.handle(req) { endpoints.handle(it) }
        }, onError = { UltronProLog.w(TAG, "tailscale link error", it) })
    }
    private val tailscaleNetwork = TailscaleNetwork(context) { tailscale?.networkChanged(it) }

    /** The "Link" method for remote pages: Click if you have selected; no old twinkling gateway is selected, or Tailscale. */
    val remoteMode: String get() = when {
        tailscale == null -> TailscaleSettings.GATEWAY
        else -> tailscaleSettings.config.value.mode ?: if (relaySettings.config.value.paired) TailscaleSettings.GATEWAY else TailscaleSettings.TAILSCALE
    }
    private val relayOn get() = remoteMode == TailscaleSettings.GATEWAY && relaySettings.config.value.enabled
    private val tailscaleOn get() = remoteMode == TailscaleSettings.TAILSCALE && tailscale != null && tailscaleSettings.config.value.on
    private val active get() = listen() != McpModes.Listen.Off || relayOn || tailscaleOn
    /** Remote access (according to the current connection method) is on: the notification says remote. */
    internal val remoteOn get() = relayOn || tailscaleOn

    /** The public network address of the web version of the AI connection (without the trailing slash): according to the current connection method; null if not yet (not paired, Tailscale is not ready). */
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

    /** Exiting the Tailscale: phone from the user 's Tailscale network, off-putting remote access; authorization is given to this address and cancelled. */
    fun logoutTailscale() {
        tailscaleNetwork.stop()
        tailscale?.logout()
        tailscaleSettings.setEnabled(false)
        apply()
        oauth.revokeAll()
    }

    /** The most recently connected client and the last request; empty when not listening. */
    val activity: RemoteActivity get() = if (active) endpoints.activity.value else RemoteActivity()

    /** Pairing only saves credentials, the user must enable remote access separately. */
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
        // The authorization was given to this gateway. The switch is not going to pass
        oauth.revokeAll()
    }

    fun listen(): McpModes.Listen = McpModes.listen(settings.enabled.value, usb.enabled.value)

    /** The LAN switch on the settings page. */
    fun setEnabled(on: Boolean) {
        settings.setEnabled(on)
        apply()
    }

    /** The USB switch on the settings page (the computer uses the [McpService] action via the adb switch, the same set). */
    fun setUsbEnabled(on: Boolean) {
        if (on) usb.enable() else usb.disable()
        apply()
    }

    /** Change the listening port: save and rewrite the script running on the computer according to the new port; if there is a connection open, restart the service according to the new port and resend the connection information. */
    fun setPort(port: Int) {
        settings.setPort(port)
        writeUsbScript()
        apply()
    }

    /** Switch changed: There is also a way to let the service press the new switch to re-monitor if it is turned on, and stop the service if it is turned off. */
    private fun apply() {
        if (active) ensureRunning() else {
            context.stopService(Intent(context, McpService::class.java))
            _state.value = McpServerState.Off
        }
    }

    /**
     * There is a way to start the service when it is turned on (if it is already running, just press the switch to readjust it). The front-end service may be rejected by the system from the background, and then it will be recorded as not started.
     * Wait until you open the ULTRON-PRO interface next time.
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
     * Adjusted by [McpService]: synchronize local monitoring and remote channels. The service is reused when the listening range does not change, and connection information is published when USB is turned on.
     * Returns false if neither the local listening nor the remote channel is enabled or fails to start.
     */
    @Synchronized internal fun sync(): Boolean {
        val want = listen()
        // We'll re-tie the port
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

    /** Script for running a computer "USB Connect": without secrets, App is written once on startup (jump if external storage is not available). */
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

    /** The command to be run on the computer (it is what is displayed on the settings page). */
    fun usbCommand(): String {
        val path = context.getExternalFilesDir(null)?.let { File(it, McpUsb.SCRIPT).absolutePath }
            ?: "/storage/emulated/0/Android/data/${context.packageName}/files/${McpUsb.SCRIPT}"
        return "adb shell sh " + shortPath(path)
    }

    /** Send a new token to the AI to be connected (when copying the connection description, request header, configuration, and command line token), [token] comes from [TokenClients.newToken]. */
    fun issueToken(token: String, source: String) = tokenClients.issue(token, source)

    /**
     * Remove an AI that accesses with a token: its own token is invalidated on the spot. Use the one that used to share the token, replace the shared token, and disconnect it together (explain it clearly on the page first).
     * The authorization of web version AI has been removed in [oauth].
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

        /** The external storage of the main user in shell is also called /sdcard; the command is short (like a script "to be started with a computer"). */
        private fun shortPath(path: String) = HelperHandoff.usbScriptCommand(path).removePrefix("adb shell sh ")

        /** The address that the computer can connect to: the LAN and private network IPv4 address on the enabled network card. */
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

        /** Configuration fragment for the MCP client on the computer: address plus Authorization header. */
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
