package com.wangzan101.ultronpro.core.remote

import com.wangzan101.ultronpro.core.device.DeviceAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Another protocol entry link behind the same gate as the task API (MCP for computers, implemented in core/mcp). Remote only transfers via [path], without recognizing the protocol itself;
 * The task service and mobile tools assigned to it use the same task API as the task API.
 */
interface ProtocolEndpoint {
    val path: String
    /** When the door ([RemoteAccess]) rejects requests on this path, an error is returned in this protocol format. */
    fun rejected(status: Int, message: String, headers: Map<String, String>): HttpResponse
    /** [desk]: The path where other AI users enter the conversation front end (null when the phone is not connected); [onClient]: The client name reported by the other party, recorded as a recent connection. */
    fun handle(
        req: HttpRequest, service: RemoteTaskService, phone: PhoneTools, desk: ExternalDesk?, serverVersion: String, onClient: (String?) -> Unit,
    ): HttpResponse
}

/**
 * HTTP and MCP construct task services from the same authenticated origin each time, preventing a protocol path from bypassing tasks, files, or export permissions.
 * The read-only web console ([RemoteCompanion]) is parallel to the task API, and you also use this authentication entry point.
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
    /** Remote Task Log: Record each task opened on the computer (which route to take, where to come from, what to do). */
    private val log: RemoteTaskLog? = null,
    /** Mini Application (Design Draft §13): Every time you request an instant retrieval, if the main switch is turned off, null will not appear, and the ultronpro_miniapp_* tool will not appear. */
    private val miniapps: () -> com.wangzan101.ultronpro.core.miniapp.MiniAppPort? = { null },
    /** Install a .ultronproapp (on the same route as the import page); No ultronpro_miniapp_import when null. */
    private val miniappInstall: (suspend (com.wangzan101.ultronpro.core.miniapp.PackageContent) -> com.wangzan101.ultronpro.core.miniapp.InstallResult)? = null,
    /** Parallel MCP entrances; When null, only task APIs exist. */
    private val protocol: ProtocolEndpoint? = null,
    /** Other AIs send messages through MCP into the conversation frontend; When null, MCP is an old task tool. */
    private val desk: ExternalDesk? = null,
    /** Record the AI connected with the access token here (have the AI list it on the ULTRON-PRO page); Do not remember when null. */
    private val tokenClients: TokenClients? = null,
) {
    private val companionApi = companion?.let(::CompanionApi)
    private val clients = LinkedHashMap<String, Long>()
    /** Each client ([HttpRequest.connection]) has recently reported the name: the older generation MCP only reports during handshakes, and subsequent requests are recognized by it. */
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
        // Screen Activation/Calls/Mini Apps: MCP tools and HTTP interfaces are used together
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

    /** Recent connections are recorded as [HttpRequest.connection]: priority is given to recognizing the independent token; otherwise, it is distinguished by source and user-agent. */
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
        // Tokens obtained (authorization for the web version of AI is recorded separately) are recorded as "connected AI": your token is recorded as a token;
        // Shared tokens and USB are recorded by name; if you don't know the name yet (after the phone restarts, the other party didn't shake hands), this time you don't remember it
        if (req.accessClient == null && req.accessOwner != null)
            // Its own token itself recognizes which AI it is: only the name it requested to report this time, not overwriting the name it recorded with the same source's guess
            tokenClients?.seen(if (req.accessGrant != null) name else known, RemoteTaskLog.origin(req).first, req.accessGrant,
                usb = req.accessOwner == RemoteOwnership.USB)
    }
}
