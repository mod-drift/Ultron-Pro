package com.wangzan101.ultronpro.core.mcp

import com.wangzan101.ultronpro.core.remote.ExternalDesk
import com.wangzan101.ultronpro.core.remote.RemoteAccess
import com.wangzan101.ultronpro.core.remote.HttpResponse
import com.wangzan101.ultronpro.core.remote.HttpRequest
import com.wangzan101.ultronpro.core.remote.PhoneTools
import com.wangzan101.ultronpro.core.remote.ProtocolEndpoint
import com.wangzan101.ultronpro.core.remote.RemoteTaskService
import com.wangzan101.ultronpro.core.remote.RemoteToolError
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/**
 * MCP's JSON-RPC handling (Streamable HTTP transmission, only returns a single JSON, no SSE stream). Both generations of agreements recognize:
 * In the new generation, each request comes with its own version and client capability (`_meta` in `io.modelcontextprotocol/…`, and repeats this in the HTTP header, making sure both sides are consistent).
 * No handshakes or conversations; The older generation shook hands first `initialize`. The server does not send requests, notifications, or session numbers, so the older generation is also stateless.
 * The request entering here has passed [RemoteAccess] (token, source, throttling, path).
 */
class McpRpc(
    private val tools: McpTools,
    private val serverVersion: String,
    /** Every request that can be read after passing the door: the other party says which client they are (if not mentioned, it is empty). */
    private val onRequest: (remote: java.net.InetAddress, clientName: String?) -> Unit = { _, _ -> },
) {
    fun handle(req: HttpRequest): HttpResponse {
        if (req.method != "POST") return transportError(405, "Only POST is supported on this endpoint", mapOf("Allow" to "POST"))
        val type = req.header("content-type")?.substringBefore(';')?.trim()?.lowercase()
        if (type != "application/json") return transportError(415, "Content-Type must be application/json")
        req.header("accept")?.lowercase()?.let { a ->
            if ("application/json" !in a && "*/*" !in a && "application/*" !in a && "text/event-stream" !in a) {
                return transportError(406, "Accept must include application/json")
            }
        }
        val msg = runCatching { json.parseToJsonElement(req.body.toString(Charsets.UTF_8)) }.getOrNull()
            ?: return error(400, null, PARSE_ERROR, "Parse error")
        if (msg is JsonArray) return error(400, null, INVALID_REQUEST, "Batches are not supported")
        if (msg !is JsonObject || (msg["jsonrpc"] as? JsonPrimitive)?.contentOrNull != "2.0") return error(400, null, INVALID_REQUEST, "Not a JSON-RPC 2.0 message")
        val method = (msg["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val id = msg["id"]
        // Responses from the client (we don't send requests, so there won't be any) and notifications: Accept, no reply
        if (method == null) return if ("result" in msg || "error" in msg) HttpResponse.empty(202) else error(400, null, INVALID_REQUEST, "Missing method")
        if (id == null) {
            onRequest(req.remote, null)
            return HttpResponse.empty(202)
        }
        if (id !is JsonPrimitive || id is JsonNull || (!id.isString && id.content.toLongOrNull() == null && id.content.toDoubleOrNull() == null)) {
            return error(400, null, INVALID_REQUEST, "id must be a string or a number")
        }
        val params = when (val p = msg["params"]) {
            null, JsonNull -> JsonObject(emptyMap())
            is JsonObject -> p
            else -> return error(400, id, INVALID_PARAMS, "params must be an object")
        }
        val meta = params["_meta"] as? JsonObject
        val bodyVersion = (meta?.get(META_VERSION) as? JsonPrimitive)?.contentOrNull
        return if (bodyVersion != null && method != "initialize") modern(req, id, method, params, meta, bodyVersion)
        else legacy(req, id, method, params)
    }

    /** New generation: Write the version, method, and tool name in your head; reject if it doesn't match the main text; The non-recognized version lists the recognized version. */
    private fun modern(req: HttpRequest, id: JsonElement, method: String, params: JsonObject, meta: JsonObject, version: String): HttpResponse {
        val headerVersion = req.header("mcp-protocol-version")
        if (headerVersion == null) return error(400, id, HEADER_MISMATCH, "Missing MCP-Protocol-Version header")
        if (headerVersion != version) return error(400, id, HEADER_MISMATCH,
            "Header mismatch: MCP-Protocol-Version '$headerVersion' does not match body '$version'")
        if (version !in MODERN_VERSIONS) return unsupported(id, version)
        val headerMethod = req.header("mcp-method") ?: return error(400, id, HEADER_MISMATCH, "Missing Mcp-Method header")
        if (headerMethod != method) return error(400, id, HEADER_MISMATCH, "Header mismatch: Mcp-Method '$headerMethod' does not match body '$method'")
        if (method == "tools/call") {
            val bodyName = (params["name"] as? JsonPrimitive)?.contentOrNull
            val headerName = req.header("mcp-name")?.let(::decodeHeader) ?: return error(400, id, HEADER_MISMATCH, "Missing Mcp-Name header")
            if (headerName != bodyName) return error(400, id, HEADER_MISMATCH, "Header mismatch: Mcp-Name does not match body")
        }
        if (meta[META_CAPABILITIES] !is JsonObject) return error(400, id, INVALID_PARAMS, "Missing $META_CAPABILITIES in _meta")
        val client = clientName(meta[META_CLIENT])
        onRequest(req.remote, client)
        val result = when (method) {
            "server/discover" -> buildJsonObject {
                putJsonArray("supportedVersions") { (MODERN_VERSIONS + LEGACY_VERSIONS).forEach { add(it) } }
                put("capabilities", capabilities())
                put("instructions", tools.instructions)
            }
            "ping" -> JsonObject(emptyMap())
            "tools/list" -> buildJsonObject { put("tools", tools.definitions()) }
            "tools/call" -> when (val r = callTool(params, client)) {
                is Call.Done -> r.result
                is Call.Bad -> return error(400, id, INVALID_PARAMS, r.message)
            }
            else -> return error(404, id, METHOD_NOT_FOUND, "Method not found: $method")
        }
        val complete = buildJsonObject {
            put("resultType", "complete")
            result.forEach { (k, v) -> put(k, v) }
            if (method in CACHEABLE) {
                put("ttlMs", LIST_TTL_MS)
                put("cacheScope", "private")
            }
            putJsonObject("_meta") { put(META_SERVER, serverInfo()) }
        }
        return ok(id, complete)
    }

    /** Older generation: first shake hands (choose the version recognized by both sides), then call as usual; No session number is issued. */
    private fun legacy(req: HttpRequest, id: JsonElement, method: String, params: JsonObject): HttpResponse {
        val headerVersion = req.header("mcp-protocol-version")
        if (headerVersion != null && method != "initialize" && headerVersion !in LEGACY_VERSIONS) {
            // The headline says the new generation version, but the main text doesn't include the essential _meta of the new generation
            return if (headerVersion in MODERN_VERSIONS) error(400, id, INVALID_PARAMS, "Missing _meta.$META_VERSION")
            else unsupported(id, headerVersion)
        }
        val result = when (method) {
            "initialize" -> {
                onRequest(req.remote, clientName(params["clientInfo"]))
                val asked = (params["protocolVersion"] as? JsonPrimitive)?.contentOrNull
                buildJsonObject {
                    put("protocolVersion", if (asked in LEGACY_VERSIONS) asked!! else LEGACY_VERSIONS.first())
                    put("capabilities", capabilities())
                    put("serverInfo", serverInfo())
                    put("instructions", tools.instructions)
                }
            }
            "ping" -> { onRequest(req.remote, null); JsonObject(emptyMap()) }
            "tools/list" -> { onRequest(req.remote, null); buildJsonObject { put("tools", tools.definitions()) } }
            "tools/call" -> {
                onRequest(req.remote, null)
                when (val r = callTool(params, null)) {
                    is Call.Done -> r.result
                    is Call.Bad -> return error(200, id, INVALID_PARAMS, r.message)
                }
            }
            else -> return error(200, id, METHOD_NOT_FOUND, "Method not found: $method")
        }
        return ok(id, result)
    }

    private sealed interface Call {
        data class Done(val result: JsonObject) : Call
        data class Bad(val message: String) : Call
    }

    /** Tool name not recognized, parameter not object: protocol error. If the parameter content is incorrect or the task cannot be found: the tool execution error (isError) is handled by the opposing model to review and adjust. */
    private fun callTool(params: JsonObject, client: String?): Call {
        val name = (params["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return Call.Bad("params.name must be a string")
        if (!tools.has(name)) return Call.Bad("Unknown tool: $name")
        val args = when (val a = params["arguments"]) {
            null, JsonNull -> JsonObject(emptyMap())
            is JsonObject -> a
            else -> return Call.Bad("params.arguments must be an object")
        }
        val out = try {
            runBlocking { tools.call(name, args, client) }
        } catch (e: RemoteToolError) {
            return Call.Done(toolResult(McpToolOutput(null, e.message ?: "error"), isError = true))
        } catch (e: Exception) {
            return Call.Done(toolResult(McpToolOutput(null, "ULTRON-PRO could not do that: ${e.message ?: e::class.simpleName}"), isError = true))
        }
        return Call.Done(toolResult(out, isError = false))
    }

    private fun toolResult(out: McpToolOutput, isError: Boolean) = buildJsonObject {
        putJsonArray("content") {
            add(buildJsonObject { put("type", "text"); put("text", out.text) })
            out.image?.let { (mime, data) -> add(buildJsonObject { put("type", "image"); put("mimeType", mime); put("data", data) }) }
        }
        out.structured?.let { put("structuredContent", it) }
        put("isError", isError)
    }

    private fun capabilities() = buildJsonObject { putJsonObject("tools") { put("listChanged", false) } }
    private fun serverInfo() = buildJsonObject { put("name", "ultronpro"); put("title", "ULTRON-PRO"); put("version", serverVersion) }

    private fun clientName(info: JsonElement?): String? =
        ((info as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull?.take(64)

    private fun unsupported(id: JsonElement?, requested: String) = HttpResponse.json(400, buildJsonObject {
        put("jsonrpc", "2.0")
        id?.let { put("id", it) }
        putJsonObject("error") {
            put("code", UNSUPPORTED_VERSION)
            put("message", "Unsupported protocol version")
            putJsonObject("data") {
                putJsonArray("supported") { (MODERN_VERSIONS + LEGACY_VERSIONS).forEach { add(it) } }
                put("requested", requested)
            }
        }
    }.toString())

    private fun ok(id: JsonElement, result: JsonObject) =
        HttpResponse.json(200, buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("result", result) }.toString())

    companion object {
        const val PATH = "/mcp"
        const val MODERN = "2026-07-28"
        val MODERN_VERSIONS = listOf(MODERN)
        /** New ones come first; When shaking hands, if the other party refuses to acknowledge what they want, they give it first. */
        val LEGACY_VERSIONS = listOf("2025-11-25", "2025-06-18", "2025-03-26")

        /**
         * The new generation requires the full results of these methods to be cached (`ttlMs`, [`cacheScope`]), and without them, the client will reject the entire result.
         * The tool list depends on whether the phone can connect to devices; not everyone is the same, so only the same token is allowed to be reused (private). Fresh for 5 minutes.
         */
        val CACHEABLE = setOf("server/discover", "tools/list")
        const val LIST_TTL_MS = 300_000L

        const val PARSE_ERROR = -32700
        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602
        const val HEADER_MISMATCH = -32020
        const val UNSUPPORTED_VERSION = -32022

        const val META_VERSION = "io.modelcontextprotocol/protocolVersion"
        const val META_CLIENT = "io.modelcontextprotocol/clientInfo"
        const val META_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities"
        const val META_SERVER = "io.modelcontextprotocol/serverInfo"

        private val json = Json { ignoreUnknownKeys = true }

        private fun error(status: Int, id: JsonElement?, code: Int, message: String) = HttpResponse.json(status, buildJsonObject {
            put("jsonrpc", "2.0")
            if (id != null) put("id", id)
            putJsonObject("error") { put("code", code); put("message", message) }
        }.toString())

        /** Request blocked at the door: HTTP status code explanation, body text is a JSON-RPC error without an ID. */
        fun transportError(status: Int, message: String, headers: Map<String, String> = emptyMap()): HttpResponse =
            HttpResponse.json(status, buildJsonObject {
                put("jsonrpc", "2.0")
                putJsonObject("error") { put("code", INVALID_REQUEST); put("message", message) }
            }.toString(), headers)

        /** Values that cannot be placed in the head are written as `=?base64?…?=`, and unlocked before comparison. */
        fun decodeHeader(v: String): String? =
            if (v.startsWith("=?base64?") && v.endsWith("?=") && v.length >= 11) {
                runCatching { String(Base64.getDecoder().decode(v.substring(9, v.length - 2)), Charsets.UTF_8) }.getOrNull()
            } else v
    }
}

/**
 * A set of MCP tools: explanation, definition, and invocation. [call] is the client name reported by the other party this time (each new generation request will include The older generation is null).
 */
interface McpTools {
    val instructions: String
    fun definitions(): JsonArray
    fun has(name: String): Boolean
    suspend fun call(name: String, args: JsonObject, client: String?): McpToolOutput
}

/** The result of a single tool call: [text] reads to the other model, [structured] is the same structured version, and [image] is (mime, base64) with a separate diagram. */
class McpToolOutput(val structured: JsonObject?, val text: String = structured.toString(), val image: Pair<String, String>? = null)

/**
 * Attach the MCP to the door connected to the computer ([com.wangzan101.ultronpro.core.remote.RemoteEndpoints]): Attach one [McpRpc] for each request.
 * Externally, he only has three tools ([McpDeskTools]), and hands the conversation to the front desk of the conversation; When the phone is not connected to the foreend ([desk] is null), there is no tool at all, as clearly stated in the instructions.
 * The older protocol only announced the client name during handshakes, which were recorded here by pressing [HttpRequest.connection], and subsequent calls were used.
 */
object McpEndpoint : ProtocolEndpoint {
    override val path = McpRpc.PATH

    private val names = java.util.concurrent.ConcurrentHashMap<String, String>()

    override fun rejected(status: Int, message: String, headers: Map<String, String>) = McpRpc.transportError(status, message, headers)

    override fun handle(
        req: HttpRequest, service: RemoteTaskService, phone: PhoneTools, desk: ExternalDesk?, serverVersion: String, onClient: (String?) -> Unit,
    ): HttpResponse {
        val connection = req.connection
        val tools: McpTools = desk?.let { McpDeskTools(it, req.accessClient, req.watch, req.grantKey) { names[connection] } } ?: NoTools
        return McpRpc(tools, serverVersion) { _, name ->
            if (name != null) {
                names[connection] = name
                if (names.size > 256) names.keys.firstOrNull()?.let(names::remove)
            }
            onClient(name)
        }.handle(req)
    }
}

/** When the phone is not connected to the front end: the protocol responds as usual, no tools. */
private object NoTools : McpTools {
    override val instructions = "ULTRON-PRO on this phone cannot take messages right now. Ask the user to open ULTRON-PRO on the phone."
    override fun definitions() = JsonArray(emptyList())
    override fun has(name: String) = false
    override suspend fun call(name: String, args: JsonObject, client: String?): McpToolOutput = throw RemoteToolError("Unknown tool: $name")
}
