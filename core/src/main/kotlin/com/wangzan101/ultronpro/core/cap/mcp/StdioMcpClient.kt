package com.wangzan101.ultronpro.core.cap.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.Reader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** A persistent stdio process; Started by the host (the phone's Linux sandbox), not by the app execing directly. */
interface McpStdioProcess : Closeable {
    val stdin: OutputStream
    val stdout: InputStream
    val stderr: InputStream
}

/** Start stdio server; [workspace] is the dialogue workspace in the sandbox, [environment] is the parsed explicit environment (secretly enter processes here, not argv). */
fun interface McpStdioLauncher {
    suspend fun launch(workspace: String, argv: List<String>, environment: Map<String, String>): McpStdioProcess
}

/**
 * MCP stdio transfer (new-separated JSON-RPC): stdin writes requests, stdout reads responses, stderr read-only without parsing.
 *
 * Processes must be started in the Linux sandbox, not directly exec: stdio server is a third-party program installed by the user,
 * You should not have access to the app's private directory (tokens, conversations). Here, [McpStdioLauncher] is implemented by the app's sandbox.
 *
 * Like other transfers: directories freeze on connection, delivered `tools/call` does not retry automatically, and shuts down kills the entire process tree.
 * After process output is closed, it is recorded as broken ([McpLinkState]), and subsequent requests are immediately dropped with [McpSessionLostException], reconnected by [[ResilientMcpEndpoint].
 */
class StdioMcpEndpoint private constructor(
    override val serverId: String,
    private val process: McpStdioProcess,
    private val pending: ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>,
    private val ids: AtomicLong,
    private val scope: CoroutineScope,
    private val link: McpLinkState,
    private val tools: List<McpToolDescriptor>,
    private val resources: List<McpResourceDescriptor>,
    private val prompts: List<McpPromptDescriptor>,
    private val timeoutSec: Int,
    val serverName: String?,
    override val instructions: String?,
) : McpRpcEndpoint {

    override val alive: Boolean get() = link.alive
    override fun tools(): List<McpToolDescriptor> = tools
    override fun resources(): List<McpResourceDescriptor> = resources
    override fun prompts(): List<McpPromptDescriptor> = prompts

    override suspend fun rpc(method: String, params: JsonObject): JsonObject {
        val id = ids.incrementAndGet()
        val deferred = CompletableDeferred<JsonObject>()
        pending[id] = deferred
        try {
            // If process output is closed (process exited), it won't be sent: replies will never come back, waiting will only reach full timeout
            link.ensureAlive()
            write(buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", method)
                put("params", params)
            }.toString())
            val message = withTimeoutOrNull(timeoutSec * 1000L) { deferred.await() }
                ?: throw McpClientException("MCP server did not answer $method in time")
            message["error"]?.let { throw McpClientException("MCP server rejected $method: ${mcpErrorMessage(it)}") }
            return message["result"] as? JsonObject ?: throw McpClientException("MCP server returned no result for $method")
        } finally {
            pending.remove(id)
        }
    }

    private fun write(text: String) {
        try {
            synchronized(process.stdin) {
                process.stdin.write((text + "\n").toByteArray(Charsets.UTF_8))
                process.stdin.flush()
            }
        } catch (e: IOException) {
            throw McpClientException("MCP stdio process is not accepting input: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    override fun close() {
        val error = IOException("MCP stdio connection closed")
        link.markLost(error)
        scope.cancel()
        runCatching { process.close() }
        pending.values.forEach { it.completeExceptionally(error) }
        pending.clear()
    }

    companion object {
        private const val MAX_LINE_CHARS = 4 * 1024 * 1024
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Start and complete handshakes like initialize /tools/list. Commands run directly with argv (without going through the shell),
         * Started in the sandbox by [launcher]; [workspace] is the conversation ID in the sandbox.
         */
        suspend fun connect(
            serverId: String,
            command: List<String>,
            launcher: McpStdioLauncher,
            workspace: String,
            environment: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "ULTRON-PRO",
            clientVersion: String = "1",
            protocolVersion: String = MCP_PROTOCOL_VERSION,
        ): Result<StdioMcpEndpoint> {
            require(command.isNotEmpty()) { "stdio command is empty" }
            require(timeoutSec in 1..3600) { "timeoutSec must be 1..3600" }
            return try {
                Result.success(connectUnsafe(serverId, command, launcher, workspace, environment, timeoutSec, clientName, clientVersion, protocolVersion))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        private suspend fun connectUnsafe(
            serverId: String,
            command: List<String>,
            launcher: McpStdioLauncher,
            workspace: String,
            environment: Map<String, String>,
            timeoutSec: Int,
            clientName: String,
            clientVersion: String,
            protocolVersion: String,
        ): StdioMcpEndpoint {
            val process = launcher.launch(workspace, command, environment)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
            val link = McpLinkState()
            scope.launch { readMessages(process.stdout, pending, link) }
            scope.launch { drainQuietly(process.stderr) }
            try {
                val ids = AtomicLong(0)
                suspend fun write(text: String) {
                    try {
                        synchronized(process.stdin) {
                            process.stdin.write((text + "\n").toByteArray(Charsets.UTF_8))
                            process.stdin.flush()
                        }
                    } catch (e: IOException) {
                        throw McpClientException("MCP stdio process is not accepting input: ${e.message ?: e.javaClass.simpleName}")
                    }
                }
                suspend fun request(method: String, params: JsonObject): JsonObject {
                    val id = ids.incrementAndGet()
                    val deferred = CompletableDeferred<JsonObject>()
                    pending[id] = deferred
                    try {
                        link.ensureAlive()
                        write(buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id)
                            put("method", method)
                            put("params", params)
                        }.toString())
                        val message = withTimeoutOrNull(timeoutSec * 1000L) { deferred.await() }
                            ?: throw McpClientException("MCP server did not answer $method in time")
                        message["error"]?.let { throw McpClientException("MCP server rejected $method: ${mcpErrorMessage(it)}") }
                        return message["result"] as? JsonObject
                            ?: throw McpClientException("MCP server returned no result for $method")
                    } finally {
                        pending.remove(id)
                    }
                }
                suspend fun notify(method: String) {
                    write(buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("method", method)
                        putJsonObject("params") {}
                    }.toString())
                }

                val handshake = mcpHandshake(
                    requestedProtocol = protocolVersion,
                    clientName = clientName,
                    clientVersion = clientVersion,
                    request = { method, params -> request(method, params) },
                    notify = { method -> notify(method) },
                )
                return StdioMcpEndpoint(
                    serverId = serverId,
                    process = process,
                    pending = pending,
                    ids = ids,
                    scope = scope,
                    link = link,
                    tools = handshake.tools,
                    resources = handshake.resources,
                    prompts = handshake.prompts,
                    timeoutSec = timeoutSec,
                    serverName = handshake.serverName,
                    instructions = handshake.instructions,
                )
            } catch (e: Throwable) {
                scope.cancel()
                runCatching { process.close() }
                throw e
            }
        }

        private suspend fun readMessages(
            input: InputStream,
            pending: ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>,
            link: McpLinkState,
        ) {
            try {
                val reader = input.bufferedReader(Charsets.UTF_8)
                while (true) {
                    val line = readLine(reader) ?: break
                    if (line.isBlank()) continue
                    val message = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: continue
                    // Requests with method may be from the server, and their ID may be the same as the request we are waiting to reply to; There is neither result nor error, nor is it a reply
                    if ("method" in message || ("result" !in message && "error" !in message)) continue
                    val id = (message["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: continue
                    pending.remove(id)?.complete(message)
                }
                throw McpClientException("MCP stdio server closed its output")
            } catch (e: Throwable) {
                // First, mark "Broken" before making the pending request fail: subsequent requests will not be pending again
                link.markLost(e)
                pending.values.forEach { it.completeExceptionally(e) }
                pending.clear()
            }
        }

        private suspend fun drainQuietly(input: InputStream) {
            runCatching {
                val reader = input.bufferedReader(Charsets.UTF_8)
                while (readLine(reader) != null) Unit
            }
        }

        /** Read one line at most [MAX_LINE_CHARS]; If it exceeds the limit, an error is triggered to prevent malicious servers from using a single extremely long line to fill up memory. */
        private fun readLine(reader: Reader): String? {
            val out = StringBuilder()
            var any = false
            while (true) {
                val c = reader.read()
                if (c < 0) return if (any) out.toString() else null
                any = true
                if (c == '\n'.code) return out.toString()
                if (c != '\r'.code) {
                    if (out.length >= MAX_LINE_CHARS) throw IOException("MCP stdio line too long")
                    out.append(c.toChar())
                }
            }
        }
    }
}

/**
 * Split the command string into argv: supports single/double quotes and backslash escape, without variable expansion or shelling.
 * Throw [McpClientException] when quotation marks are not closed.
 */
fun parseStdioCommand(line: String): List<String> {
    val out = mutableListOf<String>()
    val token = StringBuilder()
    var quote: Char? = null
    var escaped = false
    var started = false
    fun flush() {
        if (started || token.isNotEmpty()) {
            out += token.toString()
            token.clear()
            started = false
        }
    }
    for (c in line) {
        when {
            escaped -> {
                token.append(c)
                started = true
                escaped = false
            }
            c == '\\' && quote != '\'' -> {
                escaped = true
                started = true
            }
            quote != null -> {
                if (c == quote) quote = null else token.append(c)
                started = true
            }
            c == '\'' || c == '"' -> {
                quote = c
                started = true
            }
            c.isWhitespace() -> flush()
            else -> {
                token.append(c)
                started = true
            }
        }
    }
    if (escaped) token.append('\\')
    if (quote != null) throw McpClientException("unclosed quote in stdio command")
    flush()
    return out
}
