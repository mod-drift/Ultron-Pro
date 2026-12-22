package com.wangzan101.ultronpro.core.remote

import com.wangzan101.ultronpro.core.device.DeviceAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Another protocol entrance hanging behind the same door as the task API (MCP for computers, implemented in core/mcp). remote only transfers by [path] and does not know the protocol itself;
 * The task service and mobile tool and task API handed over to it use the same one.
 */
interface ProtocolEndpoint {
    val path: String
    /** When the doorway ([RemoteAccess]) rejects a request on this path, an error will be returned in the format of this protocol. */
    fun rejected(status: Int, message: String, headers: Map<String, String>): HttpResponse
    /** [desk]: The path to enter the conversation front desk when handed over by other AI (null when the phone is not answered); [onClient]: The client name reported by the other party, recorded in the recent connection. */
    fun handle(
        req: HttpRequest, service: RemoteTaskService, phone: PhoneTools, desk: ExternalDesk?, serverVersion: String, onClient: (String?) -> Unit,
    ): HttpResponse
}

/**
 * Each HTTP and MCP request constructs the task service from the same authenticated owner, preventing a certain protocol path from bypassing task, file or export permissions.
 * The read-only web console ([RemoteCompanion]) is parallel to the task API, and you also use the authentication entrance here.
 */
class RemoteEndpoints(
    private val tasks: RemoteTasks,
    private val serverVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val device: DeviceAccess? = null,
    private val history: RemoteHistory? = null,
    private val records: RunExportSource? = null,
    private val calls: com.wangzan101.ultronpro.core.calls.PhoneCallPort? = null,
    private val companion: RemoteCompanion? = null,
    /** Remote task record: record one task for each task opened by the computer (which way, where it came from, what to do). */
    private val log: RemoteTaskLog? = null,
    /** Mini application (Design Draft §13): Each time a request is made for instant access, null is given when the main switch is turned off, and the ultronpro_miniapp_* tools will not appear. */
    private val miniapps: () -> com.wangzan101.ultronpro.core.miniapp.MiniAppPort? = { null },
    /** Install an .ultronproapp (same path as the import page); when it is null, there is no ultronpro_miniapp_import. */
    private val miniappInstall: (suspend (com.wangzan101.ultronpro.core.miniapp.PackageContent) -> com.wangzan101.ultronpro.core.miniapp.InstallResult)? = null,
    /** Parallel MCP entry; when null only has the task API. */
    private val protocol: ProtocolEndpoint? = null,
    /** If other AIs are handed in through MCP, they will enter the dialogue front desk; when it is null, MCP is the old task tool. */
    private val desk: ExternalDesk? = null,
    /** The AI that connects with the access token is recorded here (let the AI be listed using the ULTRON-PRO page); if it is null, it is not recorded. */
    private val tokenClients: TokenClients? = null,
) {
    private val companionApi = companion?.let(::CompanionApi)
    private val clients = LinkedHashMap<String, Long>()
    /** The name recently reported by each client ([HttpRequest.connection]): the old generation MCP only reports during the handshake, and subsequent requests are recognized by it. */
    private val names = LinkedHashMap<String, String>()
    private val mutable = MutableStateFlow(RemoteActivity())
    val activity = mutable.asStateFlow()

    fun handle(req: HttpRequest, deviceAccess: Boolean = true): HttpResponse {
        // Relay adapters do not carry the phone's bearer token. They still get one isolated task namespace,
        // never the internal unscoped view.
        val owner = req.accessOwner ?: "relay"
        val scopedTasks = tasks.scope(owner).let { scoped ->
            log?.let { RemoteTaskLog.origin(req).let { (via, from) -> LoggedRemoteTasks(scoped, it, via, from) } } ?: scoped
        }
        val service = RemoteTaskService(scopedTasks, records = records?.scope(owner))
        // Bright screen/call/small application: use the same copy of MCP tool and HTTP interface
        val phone = PhoneTools(device.takeIf { deviceAccess }, calls.takeIf { deviceAccess }, miniapps(), miniappInstall)
        if (protocol != null && req.path == protocol.path) return protocol.handle(req, service, phone, desk, serverVersion) { seen(req, it) }
        if (req.path == RemoteTaskApi.ROOT || req.path.startsWith("${RemoteTaskApi.ROOT}/")) {
            seen(req, req.header("x-ultronpro-client")?.take(64))
            if (companionApi != null && CompanionApi.owns(req.path)) return companionApi.handle(req)
            val api = RemoteTaskApi(service, serverVersion, device.takeIf { deviceAccess }, history, companion = companion != null, phone = phone)
            return api.handle(req)
        }
        return RemoteTaskApi.error(404, "not_found", "No such endpoint")
    }

    /** Recent connections according to [HttpRequest.connection] note: priority is given to independent tokens, otherwise they are distinguished by source and User-Agent. */
    private fun seen(req: HttpRequest, name: String?) {
        val now = clock()
        val known = synchronized(this) {
            val conn = req.connection
            if (name != null) { names.remove(conn); names[conn] = name; if (names.size > 256) names.keys.firstOrNull()?.let(names::remove) }
            val known = name ?: names[conn]
            val key = req.grantKey ?: "$conn|${known.orEmpty()}"
            clients.remove(key); clients[key] = now
            clients.entries.removeAll { now - it.value > RemoteHost.RECENT_MS }
            mutable.value = RemoteActivity(clients.size, now)
            known
        }
        // It's from the token.(Web version AI The authorization was recorded elsewhere.)Remember "Entries Accessed" AI」:Your own token is on the token.;
        // Shared tokens and USB are recorded by name. Those whose names are not known yet (the other party did not shake hands after the phone restarted) will not be remembered this time.
        if (req.accessClient == null && req.accessOwner != null)
            // His tokens recognize the name that AI: used to ask for his own report, not to cover it with names from the same source
            tokenClients?.seen(if (req.accessGrant != null) name else known, RemoteTaskLog.origin(req).first, req.accessGrant,
                usb = req.accessOwner == RemoteOwnership.USB)
    }
}
