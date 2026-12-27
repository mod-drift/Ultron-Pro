package com.wangzan101.ultronpro.core.cap.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.Closeable
import java.io.IOException

/** Session invalid or connection disconnected, request not delivered to the server: reconnect handshake and can be safely resent once. */
class McpSessionLostException(message: String) : IOException(message)

/**
 * A connection is marked in a "disconnected" state, shared by three types of transport: when a read loop ends (SSE stream disconnects, stdio process exits) or session failure (HTTP 404).
 * Mark first and then make the pending request fail; After a new request is placed in the waiting table and before issuing, it checks once again. If it is interrupted, it will not be sent and will not wait until the time out.
 */
internal class McpLinkState {
    @Volatile var lost: Throwable? = null
        private set
    val alive: Boolean get() = lost == null

    fun markLost(cause: Throwable) {
        if (lost == null) lost = cause
    }

    fun ensureAlive() {
        lost?.let { throw McpSessionLostException("MCP connection lost: ${it.message ?: it.javaClass.simpleName}") }
    }
}

/** Directly send JSON-RPC transmissions to report whether the connection is still alive; [ResilientMcpEndpoint] Use it to determine when to reconnect. */
interface McpRpcEndpoint : McpEndpoint, Closeable {
    val alive: Boolean
    suspend fun rpc(method: String, params: JsonObject): JsonObject

    override suspend fun call(name: String, arguments: JsonObject): McpResult = mcpCallTool(tools(), name, arguments, ::rpc)
    override suspend fun readResource(uri: String): McpResult = mcpRpcResult({ rpc("resources/read", buildJsonObject { put("uri", uri) }) }, ::mcpResourceResult)
    override suspend fun getPrompt(name: String, arguments: JsonObject): McpResult = mcpRpcResult({
        rpc("prompts/get", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        })
    }, ::mcpPromptResult)
}

/**
 * Stay connected during tasks: If the current connection is disconnected (read loop ends, session invalidated), reconnect first to shake hands and then send again;
 * If the request finds the connection is broken ([McpSessionLostException]) before issuing it, reconnect and resend once.
 * Requests that have already been sent or disconnected while waiting for a reply fail directly and are not resent (result unknown, to avoid repeated side effects).
 * The directory (tools/resources/prompts) follows the convention from the first connection and matches the convention of [McpEndpoint].
 */
class ResilientMcpEndpoint(
    first: McpRpcEndpoint,
    private val reconnect: suspend () -> McpRpcEndpoint,
) : McpRpcEndpoint {
    override val serverId: String = first.serverId
    override val instructions: String? = first.instructions
    private val tools = first.tools()
    private val resources = first.resources()
    private val prompts = first.prompts()
    private val mutex = Mutex()
    @Volatile private var current: McpRpcEndpoint = first
    @Volatile private var closed = false

    override val alive: Boolean get() = !closed
    override fun tools(): List<McpToolDescriptor> = tools
    override fun resources(): List<McpResourceDescriptor> = resources
    override fun prompts(): List<McpPromptDescriptor> = prompts

    override suspend fun rpc(method: String, params: JsonObject): JsonObject {
        val endpoint = current.let { if (it.alive) it else renew(it) }
        return try {
            endpoint.rpc(method, params)
        } catch (e: McpSessionLostException) {
            renew(endpoint).rpc(method, params)
        }
    }

    private suspend fun renew(stale: McpRpcEndpoint): McpRpcEndpoint = mutex.withLock {
        if (closed) throw McpClientException("MCP connection closed")
        if (current !== stale) return@withLock current
        runCatching { stale.close() }
        val fresh = try {
            reconnect()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw McpClientException("MCP server reconnect failed: ${e.message ?: e.javaClass.simpleName}", e)
        }
        current = fresh
        fresh
    }

    override fun close() {
        closed = true
        current.close()
    }
}

/** tools/call: Three types of transmission shared with [ResilientMcpEndpoint]; Network or protocol errors become isError results and are not thrown into task loops. */
internal suspend fun mcpCallTool(
    tools: List<McpToolDescriptor>,
    name: String,
    arguments: JsonObject,
    rpc: suspend (String, JsonObject) -> JsonObject,
): McpResult {
    if (tools.none { it.name == name }) return McpResult("unknown MCP tool: $name", isError = true)
    return mcpRpcResult({
        rpc("tools/call", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        })
    }, ::mcpToolResult)
}

internal suspend fun mcpRpcResult(request: suspend () -> JsonObject, parse: (JsonObject) -> McpResult): McpResult {
    val result = try {
        request()
    } catch (e: McpClientException) {
        return McpResult(e.message.orEmpty(), isError = true)
    } catch (e: IOException) {
        return McpResult("MCP server request failed: ${e.message ?: e.javaClass.simpleName}", isError = true)
    }
    return try {
        parse(result)
    } catch (e: Exception) {
        McpResult("MCP server returned an unreadable result: ${e.message ?: e.javaClass.simpleName}", isError = true)
    }
}
