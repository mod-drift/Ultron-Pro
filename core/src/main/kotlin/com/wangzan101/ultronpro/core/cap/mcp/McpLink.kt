package com.wangzan101.ultronpro.core.cap.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.Closeable
import java.io.IOException

/** The session is invalid or the connection is disconnected, and the request is not sent to the server: it can be safely resent after the reconnection handshake. */
class McpSessionLostException(message: String) : IOException(message)

/**
 * A connected "disconnected" state,Three transmissions are shared:Read Cycle End(SSE The flow is cut.stdio Process exit)Or the session is invalid.(HTTP 404).
 * Mark the pending request first and then fail it; check the new request after it is placed in the waiting list and before sending it. If it is interrupted, it will not be sent, and it will not wait until timeout.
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

/** A transmission that can directly send JSON-RPC and report whether the connection is still alive; [ResilientMcpEndpoint] relies on it to determine when to reconnect. */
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
 * Keep the connection available during the task: when the current connection is disconnected (read cycle ends, session expires), reconnect and handshake before sending;
 * When the request is found to be disconnected before being sent ([McpSessionLostException]), it will be resent after reconnecting.
 * Requests that have been sent and are disconnected while waiting for a reply will fail directly and will not be resent (the result is unknown to avoid repeated side effects).
 * The directory (tools/resources/prompts) follows the first connection, consistent with the convention of [McpEndpoint].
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

/** tools/call: The three transmissions are shared with [ResilientMcpEndpoint]; network and protocol errors become isError results and are not thrown into the task loop. */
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
