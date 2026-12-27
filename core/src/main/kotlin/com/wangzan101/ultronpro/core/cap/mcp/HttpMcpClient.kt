package com.wangzan101.ultronpro.core.cap.mcp

import com.wangzan101.ultronpro.core.net.awaitBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Failed to connect to external MCP server (network, HTTP, JSON-RPC, or protocol mismatch). The message does not contain tokens/request headers. */
class McpClientException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Minimum Streamable HTTP client for external MCP server (2025-03-26).
 *
 * [connect] completes initialize / notifications/initialized / tools/list, then [tools] returns the directory at startup,
 * [call] Only send tools/call. The directory is frozen on connection, consistent with the convention of [McpEndpoint].
 *
 * Do not automatically retry delivered tools/calls (results unknown, avoid repeated side effects); Session Failure (404) Throw [McpSessionLostException],
 * Resent after reshaking hands with [ResilientMcpEndpoint]. Network, HTTP non-2xx, and JSON-RPC errors are all converted to
 * [McpResult.isError] or [McpClientException], not thrown outside the task loop.
 * Custom headers like tokens are only placed in the request, without writing logs.
 */
class HttpMcpEndpoint private constructor(
    override val serverId: String,
    private val url: HttpUrl,
    private val http: OkHttpClient,
    private val headers: suspend () -> Map<String, String>,
    private val protocolVersion: String,
    private val sessionId: String?,
    private val ids: AtomicLong,
    private val tools: List<McpToolDescriptor>,
    private val resources: List<McpResourceDescriptor>,
    private val prompts: List<McpPromptDescriptor>,
    private val timeoutSec: Int,
    val serverName: String?,
    override val instructions: String?,
    @Volatile private var lastHeaders: Map<String, String>,
) : McpRpcEndpoint {
    private val json = Json { ignoreUnknownKeys = true }
    // MCP endpoints should not be redirected to redirects; Avoid redirecting to prevent requests (including authentication headers) from being taken to other hosts.
    // Read timeouts follow the server's timeoutSec and do not use the shared client's read timeouts; otherwise, the slow tool will fail prematurely
    private val client = http.newBuilder().readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val link = McpLinkState()

    override val alive: Boolean get() = link.alive
    override fun tools(): List<McpToolDescriptor> = tools
    override fun resources(): List<McpResourceDescriptor> = resources
    override fun prompts(): List<McpPromptDescriptor> = prompts

    /** Close the session (if the server has given the session number); Failure ignores. */
    override fun close() {
        link.markLost(IOException("MCP connection closed"))
        val sid = sessionId ?: return
        runCatching {
            val request = Request.Builder().url(url).delete()
                .apply { lastHeaders.forEach { (k, v) -> header(k, v) } }
                .header("MCP-Session-Id", sid)
                .header("MCP-Protocol-Version", protocolVersion)
                .build()
            // Disable non-blocking callers (settings page/task end); Failure ignores
            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) = response.close()
            })
        }
    }

    override suspend fun rpc(method: String, params: JsonObject): JsonObject {
        link.ensureAlive()
        val id = ids.incrementAndGet()
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        val response = post(body.toString())
        // Request with session number 404 = The server has abandoned this session, and the request was not processed; The mark is broken, handed over to the higher-ups for a reshake and reissue
        if (response.code == 404 && sessionId != null) {
            link.markLost(IOException("MCP session expired"))
            throw McpSessionLostException("MCP session expired (HTTP 404) for $method")
        }
        if (response.code !in 200..299) throw McpClientException("MCP server returned HTTP ${response.code} for $method")
        val message = parseMessages(response.body).firstOrNull { it.matchesId(id) }
            ?: throw McpClientException("MCP server returned no response for $method")
        val error = message["error"]
        if (error != null) {
            val msg = (error as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: "JSON-RPC error"
            throw McpClientException("MCP server rejected $method: $msg")
        }
        return message["result"] as? JsonObject ?: throw McpClientException("MCP server returned no result for $method")
    }

    private suspend fun post(body: String): RawResponse {
        val builder = Request.Builder().url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", protocolVersion)
        sessionId?.let { builder.header("MCP-Session-Id", it) }
        // Request header (including OAuth token) is fetched each time: If the task is very long, the token expires and is refreshed by the host according to existing logic
        val current = headers().also { lastHeaders = it }
        current.forEach { (k, v) -> if (!k.equals("Content-Type", true) && !k.equals("Accept", true)) builder.header(k, v) }
        val request = builder.post(body.toRequestBody(JSON_MEDIA)).build()
        return client.newCall(request).awaitBody(timeoutSec) { response ->
            RawResponse(response.code, response.header("Mcp-Session-Id"), response.body?.string().orEmpty())
        }
    }

    private fun sseMessages(body: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        val data = StringBuilder()
        fun flush() {
            if (data.isNotEmpty()) {
                runCatching { json.parseToJsonElement(data.toString()) as? JsonObject }.getOrNull()?.let(out::add)
                data.clear()
            }
        }
        for (line in body.lineSequence()) {
            when {
                line.isBlank() -> flush()
                line.startsWith("data:") -> data.append(line.removePrefix("data:").trimStart())
            }
        }
        flush()
        return out
    }

    private fun parseMessages(body: String): List<JsonObject> {
        if (body.trimStart().startsWith("{")) {
            return listOfNotNull(runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull())
        }
        return sseMessages(body)
    }

    // Requests with method are from the server, and their IDs and requests are independent of our request; There is neither result nor error, nor is it a reply
    private fun JsonObject.matchesId(id: Long): Boolean =
        "method" !in this && ("result" in this || "error" in this) &&
            (this["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() == id

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Connect and read the tool directory. The returned endpoint has been initialized; On failure, [Result.failure] is [McpClientException].
         * The name/version in [clientInfo] is only used for initialization and does not participate in authentication.
         */
        suspend fun connect(
            serverId: String,
            url: String,
            http: OkHttpClient = OkHttpClient(),
            headers: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "ULTRON-PRO",
            clientVersion: String = "1",
            protocolVersion: String = MCP_PROTOCOL_VERSION,
            headerSource: (suspend () -> Map<String, String>)? = null,
        ): Result<HttpMcpEndpoint> = runCatching {
            val parsed = url.toHttpUrlOrNull() ?: throw McpClientException("invalid MCP server URL")
            require(timeoutSec in 1..600) { "timeoutSec must be 1..600" }
            // Take the request header for each request; Handshake at this moment
            val source: suspend () -> Map<String, String> = headerSource ?: { headers }
            @Suppress("NAME_SHADOWING") val headers = source()
            val ids = AtomicLong(0)
            // initialize does not include session or version headers; Its reply provides the session number and the negotiated version, and then includes every subsequent request
            var session: String? = null
            var negotiated: String? = null
            val request: suspend (String, JsonObject) -> JsonObject = { method, params ->
                val id = ids.incrementAndGet()
                val body = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", params)
                }
                val response = postRaw(parsed, body.toString(), headers, timeoutSec, http, session, negotiated)
                if (response.code !in 200..299) throw McpClientException("MCP $method returned HTTP ${response.code}")
                val message = parseMessages(response.body).firstOrNull { it.matchesId(id) }
                    ?: throw McpClientException("MCP $method returned no response")
                message["error"]?.let { throw McpClientException("MCP $method rejected: ${mcpErrorMessage(it)}") }
                val result = message["result"] as? JsonObject ?: throw McpClientException("MCP $method returned no result")
                if (method == "initialize") {
                    session = response.sessionId
                    negotiated = (result["protocolVersion"] as? JsonPrimitive)?.contentOrNull ?: protocolVersion
                }
                result
            }
            val notify: suspend (String) -> Unit = { method ->
                val body = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", method)
                    putJsonObject("params") {}
                }
                runCatching { postRaw(parsed, body.toString(), headers, timeoutSec, http, session, negotiated) }
                    .onFailure { if (it is CancellationException) throw it }
            }
            val handshake = mcpHandshake(protocolVersion, clientName, clientVersion, request, notify)

            HttpMcpEndpoint(
                serverId = serverId,
                url = parsed,
                http = http,
                headers = source,
                protocolVersion = handshake.protocolVersion,
                sessionId = session,
                ids = ids,
                tools = handshake.tools,
                resources = handshake.resources,
                prompts = handshake.prompts,
                timeoutSec = timeoutSec,
                serverName = handshake.serverName,
                instructions = handshake.instructions,
                lastHeaders = headers,
            )
        }.onFailure { if (it is CancellationException) throw it }

        private fun JsonObject.matchesId(id: Long): Boolean =
            "method" !in this && ("result" in this || "error" in this) &&
                (this["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() == id

        private fun parseMessages(body: String): List<JsonObject> {
            if (body.trimStart().startsWith("{")) {
                return listOfNotNull(runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull())
            }
            val out = mutableListOf<JsonObject>()
            val data = StringBuilder()
            fun flush() {
                if (data.isNotEmpty()) {
                    runCatching { json.parseToJsonElement(data.toString()) as? JsonObject }.getOrNull()?.let(out::add)
                    data.clear()
                }
            }
            for (line in body.lineSequence()) {
                when {
                    line.isBlank() -> flush()
                    line.startsWith("data:") -> data.append(line.removePrefix("data:").trimStart())
                }
            }
            flush()
            return out
        }

        private suspend fun postRaw(
            url: HttpUrl,
            body: String,
            headers: Map<String, String>,
            timeoutSec: Int,
            http: OkHttpClient,
            session: String? = null,
            protocolVersion: String? = null,
        ): RawResponse {
            val builder = Request.Builder().url(url)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
            if (protocolVersion != null) builder.header("MCP-Protocol-Version", protocolVersion)
            if (session != null) builder.header("MCP-Session-Id", session)
            headers.forEach { (k, v) -> if (!k.equals("Content-Type", true) && !k.equals("Accept", true)) builder.header(k, v) }
            val request = builder.post(body.toRequestBody(JSON_MEDIA)).build()
            val client = http.newBuilder().callTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
                .readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
                .followRedirects(false).followSslRedirects(false).build()
            return client.newCall(request).awaitBody(timeoutSec) { response ->
                RawResponse(response.code, response.header("Mcp-Session-Id"), response.body?.string().orEmpty())
            }
        }

        private data class RawResponse(val code: Int, val sessionId: String?, val body: String)
    }
}

private val JSON_MEDIA = "application/json".toMediaType()

/** OkHttp asynchronous call packets are cancelable suspends; Cancel the underlying call when canceling. */
internal suspend fun Call.await(timeoutSec: Int): Response = suspendCancellableCoroutine { continuation ->
    timeout()?.timeout(timeoutSec.toLong(), TimeUnit.SECONDS)
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
}

/** SSE long connections cannot have a timeout for entire calls (the stream will be cut off after a certain period); Only wait for the response header; subsequent timeouts are controlled by the protocol layer. */
internal suspend fun Call.awaitStream(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
}
