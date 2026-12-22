package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.cap.mcp.HttpMcpEndpoint
import com.wangzan101.ultronpro.core.cap.mcp.LegacySseMcpEndpoint
import com.wangzan101.ultronpro.core.cap.mcp.McpCatalog
import com.wangzan101.ultronpro.core.cap.mcp.McpEndpoint
import com.wangzan101.ultronpro.core.cap.mcp.McpOAuth
import com.wangzan101.ultronpro.core.cap.mcp.McpRpcEndpoint
import com.wangzan101.ultronpro.core.cap.mcp.ResilientMcpEndpoint
import com.wangzan101.ultronpro.core.cap.mcp.McpOAuthException
import com.wangzan101.ultronpro.core.cap.mcp.McpOAuthTokens
import com.wangzan101.ultronpro.core.cap.mcp.McpPackageSpec
import com.wangzan101.ultronpro.core.cap.mcp.McpPreset
import com.wangzan101.ultronpro.core.cap.mcp.McpPresetResolver
import com.wangzan101.ultronpro.core.cap.mcp.McpStdioLauncher
import com.wangzan101.ultronpro.core.cap.mcp.StdioMcpEndpoint
import com.wangzan101.ultronpro.core.cap.mcp.parseStdioCommand
import com.wangzan101.ultronpro.core.cap.mcp.McpClientException
import com.wangzan101.ultronpro.core.cap.mcp.McpConnection
import com.wangzan101.ultronpro.core.cap.mcp.McpTrust
import com.wangzan101.ultronpro.core.net.LocalHosts
import com.wangzan101.ultronpro.core.net.NetProxy
import com.wangzan101.ultronpro.core.model.oauth.LoopbackCallback
import com.wangzan101.ultronpro.core.run.ResourceScope
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.core.workspace.SandboxError
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.mcp.McpPackageConsent
import com.wangzan101.ultronpro.mcp.McpPackageProvisioner
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.Closeable
import java.io.IOException
import java.nio.file.Files
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A configuration of the external MCP server; the token is not in this object and is stored separately and encrypted. */
@Serializable
data class McpServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    /** restricted | trust-annotations */
    val trust: String = "restricted",
    val timeoutSec: Int = 60,
    val previewChars: Int = 4000,
    val maxCostUnits: Long? = null,
    val allowLocalHttp: Boolean = false,
    /** streamable-http | http-sse (2024-11-05 old version) | stdio (local process in the sandbox) */
    val transport: String = "streamable-http",
    /** The command line of stdio; without going through the shell, press argv to execute directly. */
    val command: String = "",
    /** token | oauth (token is a manual Bearer/custom header; oauth uses OAuth 2.1 login) */
    val auth: String = "token",
    /** Expose only these tools; null means all. */
    val allowedTools: List<String>? = null,
    /** Unencrypted custom request header; Authorization is saved as a file. */
    val headers: Map<String, String> = emptyMap(),
    /** Default id (from directory); null indicates custom configuration. */
    val presetId: String? = null,
    /** Secretless connection snapshot; directory updates do not change existing configured addresses, transports, authentication destinations, or commands. */
    val presetSnapshot: McpPreset? = null,
    /** Only store non-secret field values; secret fields go to [McpFieldSecrets]. */
    val fieldValues: Map<String, String> = emptyMap(),
)

data class McpHealth(val ok: Boolean, val message: String?, val tools: List<String>, val atMs: Long)

data class McpConnections(
    val connections: List<McpConnection>,
    val close: () -> Unit,
    val failures: List<Pair<String, String>> = emptyList(),
)

data class McpTestResult(val serverName: String?, val instructions: String?, val tools: List<String>)

/**
 * External MCP server settings: The configuration is saved in `files/settings/mcp-servers.json`, and the token is encrypted with [KeyCipher] and saved.
 * [connectionsFor] Connect all enabled items at the beginning of the task (the entire period has a total time limit). Failure or timeout will not affect other tasks/other servers.
 */
class McpServerStore(
    private val dir: File,
    private val cipher: KeyCipher,
    private val http: OkHttpClient = NetProxy.shared.client(
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(70, TimeUnit.SECONDS),
    ),
    /** The stdio server can only be started by the sandbox; when it is null, the stdio configuration will be reported as unavailable. */
    private val stdio: McpStdioLauncher? = null,
    /** Built-in default directory; test injects temporary directory, App asset loading is wired elsewhere. The UI uses the same instance to retrieve the directory. */
    val catalog: McpCatalog = McpCatalog.Empty,
    /** The stdio default contains the installation/caching of packages; when it is null, this type of default is reported to be unavailable. */
    private val packageProvisioner: McpPackageProvisioner? = null,
    /** stdio package download confirmation; confirmed "package name + exact version + source" is persistent and is valid after reloading App without double confirmation. */
    val packageConsent: McpPackageConsent = McpPackageConsent(File(dir, "mcp-package-consent.json")),
) {
    private val file = File(dir, "mcp-servers.json")
    private val secretsFile = File(dir, "mcp-server-secrets.bin")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val _servers = MutableStateFlow(loadServers())
    val servers: StateFlow<List<McpServerConfig>> = _servers.asStateFlow()
    // Only the interface summary is taken on startup. The opening settings are not prevented by temporary reading, but the empty summary must not be retrieved.
    private val _savedTokenIds = MutableStateFlow(emptySet<String>())
    init {
        try { loadSecrets() } catch (_: IOException) { /* Next reader, take a summary */ }
    }
    /** The server id set of custom access tokens currently saved in local encrypted storage (excluding OAuth and default field secrets). */
    val savedTokenIds: StateFlow<Set<String>> = _savedTokenIds.asStateFlow()
    private val oauth = McpOAuth(http)
    private val tokenJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val fieldSecrets = McpFieldSecrets(::loadSecrets, ::saveSecrets)
    private val resolver = McpPresetResolver()
    private val _health = MutableStateFlow<Map<String, McpHealth>>(emptyMap())
    /** The result of the latest connection/test; only within the process, not saved to disk. */
    val health: StateFlow<Map<String, McpHealth>> = _health.asStateFlow()

    @Synchronized fun add(name: String, url: String, token: String? = null): Result<McpServerConfig> =
        add(McpServerConfig(name = name.trim(), url = url.trim()), token)

    @Synchronized fun add(config: McpServerConfig, token: String? = null): Result<McpServerConfig> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        if (_servers.value.any { it.id == config.id }) return Result.failure(IllegalArgumentException("duplicate server id"))
        val next = _servers.value + config
        return try {
            //Write the credentials first, and the configuration is placed last. Only after both copies are successful will the interface and tasks see the new server.
            if (token.isNullOrBlank()) {
                saveConfigs(next)
            } else {
                val previous = loadSecrets()
                val updated = previous + (config.id to token.trim())
                writeSecrets(updated)
                try {
                    saveConfigs(next)
                } catch (failure: Exception) {
                    // Backroll also failed to release configurations and to keep two errors for diagnosis.
                    try { writeSecrets(previous) } catch (rollback: Exception) { failure.addSuppressed(rollback) }
                    throw failure
                }
                _savedTokenIds.value = tokenIdsFrom(updated)
            }
            _servers.value = next
            Result.success(config)
        } catch (failure: Exception) {
            Result.failure(java.io.IOException("Could not save MCP server. Please retry.", failure))
        }
    }

    @Synchronized fun update(config: McpServerConfig): Result<McpServerConfig> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        val previous = _servers.value.firstOrNull { it.id == config.id }
        val next = _servers.value.map { if (it.id == config.id) config else it }
        saveConfigs(next)
        _servers.value = next
        if (previous != null && connectionChanged(previous, config)) {
            _health.update { it - config.id }
        }
        return Result.success(config)
    }

    private fun connectionChanged(old: McpServerConfig, new: McpServerConfig): Boolean =
        old.url != new.url || old.transport != new.transport || old.command != new.command ||
            old.auth != new.auth || old.headers != new.headers ||
            old.allowLocalHttp != new.allowLocalHttp || old.allowedTools != new.allowedTools ||
            old.fieldValues != new.fieldValues

    @Synchronized fun remove(id: String) {
        val secrets = loadSecrets()
        val next = _servers.value.filterNot { it.id == id }
        saveConfigs(next)
        _servers.value = next
        _health.update { it - id }
        val kept = secrets.filterKeys { it != id && it != "oauth:$id" && !it.startsWith("field:$id:") }
        if (kept.size != secrets.size) saveSecrets(kept)
    }

    @Synchronized fun setEnabled(id: String, enabled: Boolean) {
        val next = _servers.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveConfigs(next)
        _servers.value = next
    }

    @Synchronized fun token(id: String): String? = loadSecrets()[id]?.takeIf { it.isNotBlank() }

    @Synchronized fun hasToken(id: String): Boolean = id in _savedTokenIds.value

    @Synchronized fun setToken(id: String, token: String?) {
        val secrets = loadSecrets().toMutableMap()
        val normalized = token?.trim()?.takeIf { it.isNotEmpty() }
        val changed = if (normalized == null) {
            secrets.remove(id) != null
        } else {
            secrets.put(id, normalized) != normalized
        }
        if (changed) {
            saveSecrets(secrets)
            _health.update { it - id }
        }
    }

    /** Clear the saved access tokens of the specified external MCP server and clear the expired connection health cache. */
    @Synchronized fun clearToken(id: String) = setToken(id, null)

    @Synchronized fun secret(configId: String, fieldId: String): String? = fieldSecrets.get(configId, fieldId)

    @Synchronized fun setSecret(configId: String, fieldId: String, value: String?) = fieldSecrets.set(configId, fieldId, value)

    @Synchronized fun secrets(configId: String): Map<String, String> = fieldSecrets.all(configId)

    /** Build a config from a catalog preset and its non-secret field values. Secrets are supplied later. */
    fun presetConfig(presetId: String, values: Map<String, String>): Result<McpServerConfig> {
        val preset = catalog.presets.find { it.id == presetId }
            ?: return Result.failure(IllegalArgumentException("unknown MCP preset $presetId"))
        val secretIds = preset.fields.filter { it.secret }.map { it.id }.toSet()
        val leaked = secretIds.intersect(values.keys)
        if (leaked.isNotEmpty()) {
            return Result.failure(IllegalArgumentException("secret fields must be supplied separately: ${leaked.sorted().joinToString()}"))
        }
        val resolved = resolver.resolveStructure(preset, values)
        val nonSecret = preset.fields.filter { !it.secret }.map { it.id }.toSet()
        return Result.success(
            McpServerConfig(
                name = preset.name,
                url = resolved.url,
                transport = preset.transport,
                command = resolved.argv.joinToString(" "),
                auth = preset.auth,
                headers = preset.headers,
                presetId = preset.id,
                presetSnapshot = preset,
                fieldValues = values.filterKeys { it in nonSecret },
            ),
        )
    }

    /**
     * Add or replace by default id: reuse the existing configuration id when retrying/reauthorizing, and no duplicate entries will be generated (the secret still belongs to the same config id).
     * Reusing IDs also prevents multiple disabled copies from appearing after the same preset is added repeatedly.
     */
    @Synchronized fun savePreset(config: McpServerConfig): Result<McpServerConfig> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        val existing = config.presetId?.let { pid -> _servers.value.firstOrNull { it.presetId == pid } }
        val effective = if (existing != null) config.copy(id = existing.id) else config
        val next = if (existing != null) _servers.value.map { if (it.id == existing.id) effective else it } else _servers.value + effective
        saveConfigs(next)
        _servers.value = next
        if (existing != null) dropStaleSecrets(existing, effective)
        return Result.success(effective)
    }

    /**
     * After the default form in the directory is changed (such as local package → official remote OAuth), it is replaced by the same ID: fields that are not declared in the new snapshot are secretly deleted.
     * Otherwise, resolver will always report "unknown fields"; the connection target (the address of / transfers / authentication) has changed and the tokens given to the old target have been invalidated.
     */
    private fun dropStaleSecrets(old: McpServerConfig, new: McpServerConfig) {
        val declared = new.presetSnapshot?.fields?.map { it.id }?.toSet() ?: return
        (fieldSecrets.all(new.id).keys - declared).forEach { fieldSecrets.set(new.id, it, null) }
        val sameTarget = old.url == new.url && old.command == new.command &&
            old.transport == new.transport && old.auth == new.auth
        if (!sameTarget) {
            setToken(new.id, null)
            clearOAuth(new.id)
        }
    }

    /**
     * Connect a preset for the first time: save its config and secrets, then run the normal
     * connection test. On failure the config is kept but disabled, so the user can edit and retry.
     */
    suspend fun connectPreset(
        presetId: String,
        values: Map<String, String>,
        secrets: Map<String, String>,
    ): Result<McpTestResult> {
        val config = presetConfig(presetId, values).getOrElse { return Result.failure(it) }
        val saved = savePreset(config).getOrElse { return Result.failure(it) }
        // Only the secret field (not empty) of the pre-stated statement is written; the unknown field does not fall into encrypted storage to avoid resolver permanently reporting "unknown field " .
        val declared = saved.presetSnapshot?.fields?.filter { it.secret }?.map { it.id }?.toSet()
        secrets.forEach { (fieldId, value) ->
            if (value.isNotBlank() && (declared == null || fieldId in declared)) setSecret(saved.id, fieldId, value)
        }
        val result = test(saved)
        if (result.isFailure) setEnabled(saved.id, false)
        return result
    }

    /** Resolve a saved preset config from its snapshot plus current field secrets (never the live catalog). */
    private fun resolvedPreset(config: McpServerConfig): com.wangzan101.ultronpro.core.cap.mcp.ResolvedMcpPreset? {
        val snapshot = config.presetSnapshot ?: return null
        return resolver.resolve(snapshot, config.fieldValues + fieldSecrets.all(config.id))
    }

    /** Combine the executable directory prefix returned by provisioner and the argv of the default declaration (the first element is the executable name) to form the final argv. */
    private fun composeArgv(prefix: List<String>, command: List<String>): List<String> =
        if (prefix.isEmpty() || command.isEmpty()) command
        else listOf(prefix.first() + "/" + command.first()) + command.drop(1)

    /** UI is called after the user confirms the download; bind package name + precise version + source. */
    fun acceptPackage(spec: McpPackageSpec) = packageConsent.accept(spec)

    /** Whether the package (name + exact version + source) has been confirmed. */
    fun packageAccepted(spec: McpPackageSpec): Boolean = packageConsent.accepted(spec)

    fun validate(config: McpServerConfig): String? {
        if (config.name.isBlank()) return "name is required"
        if (config.previewChars <= 0) return "previewChars must be greater than zero"
        // Same client as the one that transferred: stdio longest 36002KT, HTTP/SSE longest 600 s
        val maxTimeoutSec = if (config.transport == "stdio") 3600 else 600
        if (config.timeoutSec !in 1..maxTimeoutSec) return "timeout must be 1..$maxTimeoutSec seconds"
        config.presetSnapshot?.let { snapshot ->
            val secretIds = snapshot.fields.filter { it.secret }.map { it.id }.toSet()
            val leaked = secretIds.intersect(config.fieldValues.keys)
            if (leaked.isNotEmpty()) return "secret fields must not be stored in plain field values: ${leaked.sorted().joinToString()}"
            val declared = snapshot.fields.map { it.id }.toSet()
            val undeclared = config.fieldValues.keys - declared
            if (undeclared.isNotEmpty()) return "undeclared field values: ${undeclared.sorted().joinToString()}"
        } ?: run {
            if (config.fieldValues.isNotEmpty()) return "field values require a preset snapshot"
        }
        if (config.transport == "stdio") {
            if (config.command.isBlank()) return "command is required"
            if (config.command.length > 4000) return "command is too long"
            if (config.command.any { it == '\n' || it == '\u0000' }) return "command must be one line"
            return null
        }
        val url = config.url.toHttpUrlOrNull() ?: return "invalid URL"
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return "URL must not contain user info"
        if (isBlockedHost(url.host)) return "this host is not allowed"
        if (url.scheme == "http") {
            if (!config.allowLocalHttp) return "HTTP is only allowed for local/private servers after enabling it"
            if (!isLocalHost(url.host)) return "HTTP is only allowed for local/private hosts"
        } else if (url.scheme != "https") {
            return "URL must be https (or http for a local server)"
        }
        return null
    }

    suspend fun test(config: McpServerConfig, workspace: String = SETTINGS_WORKSPACE): Result<McpTestResult> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        val endpoint = openOnce(config, workspace).getOrElse { e ->
            _health.update { it + (config.id to healthFailure(e)) }
            return Result.failure(e)
        }
        return try {
            val name = when (endpoint) {
                is HttpMcpEndpoint -> endpoint.serverName
                is LegacySseMcpEndpoint -> endpoint.serverName
                is StdioMcpEndpoint -> endpoint.serverName
                else -> null
            }
            val instructions = when (endpoint) {
                is HttpMcpEndpoint -> endpoint.instructions
                is LegacySseMcpEndpoint -> endpoint.instructions
                is StdioMcpEndpoint -> endpoint.instructions
                else -> null
            }
            val result = McpTestResult(name, instructions, endpoint.tools().map { it.name })
            _health.update { it + (config.id to McpHealth(true, null, result.tools, System.currentTimeMillis())) }
            Result.success(result)
        } finally {
            (endpoint as? Closeable)?.close()
        }
    }

    /** Refresh the status of all enabled servers (in parallel). */
    suspend fun testAll() = coroutineScope {
        _servers.value.filter { it.enabled }.map { config -> async { test(config) } }.awaitAll()
    }

    /**
     * At the beginning of the task, use: the connected owner [owner] ([ResourceScope] of the task), and when the task ends and closes the scope, it will be closed together;
     * It will not be missed even if the cancellation is in the middle of the connection or has just been connected and has not been handed back (the process and sandbox lease of the stdio server will be released accordingly).
     */
    suspend fun connectionsFor(
        owner: ResourceScope,
        resultStore: com.wangzan101.ultronpro.core.cap.mcp.McpResultStore? = null,
        workspace: String = SETTINGS_WORKSPACE,
        budgetMs: Long = CONNECT_BUDGET_MS,
    ): McpConnections = owner.acquire(Dispatchers.IO, { c: McpConnections -> c.close() }) { connections(resultStore, workspace, budgetMs) }

    /**
     * Connect all enabled items in parallel; a single failure is only logged, not thrown. Maximum wait for the entire segment [budgetMs]: If the connection is not connected at the end, we will not connect this time.
     * Record it as a failure (timeout is indicated in the health status), and do not delay the beginning of the task; if it is already connected, use it as usual. When canceled, the connected ones are also closed and thrown again.
     */
    suspend fun connections(
        resultStore: com.wangzan101.ultronpro.core.cap.mcp.McpResultStore? = null,
        workspace: String = SETTINGS_WORKSPACE,
        budgetMs: Long = CONNECT_BUDGET_MS,
    ): McpConnections {
        val enabled = _servers.value.filter { it.enabled }
        val done = ConcurrentHashMap<String, Result<McpConnection>>()
        try {
            withTimeoutOrNull(budgetMs) {
                coroutineScope {
                    enabled.map { config -> async { done[config.id] = attempt(config, resultStore, workspace) } }.awaitAll()
                }
            }
        } catch (e: Throwable) {
            done.values.forEach { r -> r.getOrNull()?.let { (it.endpoint as? Closeable)?.let { c -> runCatching { c.close() } } } }
            throw e
        }
        val late = "did not connect within ${(budgetMs + 999) / 1000} s; skipped for this task"
        val attempts = enabled.map { config ->
            config to (done[config.id] ?: Result.failure<McpConnection>(McpClientException(late)).also {
                _health.update { h -> h + (config.id to McpHealth(false, late, emptyList(), System.currentTimeMillis())) }
            })
        }
        val connected = attempts.mapNotNull { (c, r) -> r.getOrNull()?.let { c to it } }
        val failures = attempts.mapNotNull { (c, r) -> r.exceptionOrNull()?.let { c.id to (it.message ?: it.javaClass.simpleName) } }
        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        return McpConnections(
            connections = connected.map { it.second },
            // Both the task end and its ResourceScope will be closed; only close once
            close = {
                if (closed.compareAndSet(false, true)) connected.forEach { (it.second.endpoint as? Closeable)?.let { c -> runCatching { c.close() } } }
            },
            failures = failures,
        )
    }

    /** Connect to a server and note the health status. */
    private suspend fun attempt(
        config: McpServerConfig,
        resultStore: com.wangzan101.ultronpro.core.cap.mcp.McpResultStore?,
        workspace: String,
    ): Result<McpConnection> {
        val result = try {
            // The old configuration saved is also verified individually to avoid interrupting the whole group when connecting to the back-constructing McpConnection.
            validate(config)?.let { throw IllegalArgumentException(it) }
            open(config, workspace)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        val connection: Result<McpConnection> = result.map { endpoint ->
            McpConnection(
                endpoint = endpoint,
                resultStore = resultStore,
                maxCostUnits = config.maxCostUnits,
                previewChars = config.previewChars,
                trust = if (config.trust == "trust-annotations") McpTrust.TrustAnnotations else McpTrust.Restricted,
                allowedTools = config.allowedTools?.toSet(),
                displayName = config.name,
            )
        }
        _health.update {
            it + (config.id to connection.fold(
                onSuccess = { c -> McpHealth(true, null, c.endpoint.tools().map { t -> t.name }, System.currentTimeMillis()) },
                onFailure = { e -> McpHealth(false, e.message ?: e.javaClass.simpleName, emptyList(), System.currentTimeMillis()) },
            ))
        }
        return connection
    }

    /**
     * The connection used in the task: When the connection is interrupted midway (SSE stream interruption, stdio process exit, session 404), the next call will be reconnected and the handshake will be reconnected.
     * Prevent the timeout from waiting for each subsequent call.
     */
    private suspend fun open(config: McpServerConfig, workspace: String): Result<McpEndpoint> =
        openOnce(config, workspace).map { first ->
            ResilientMcpEndpoint(first) { openOnce(config, workspace).getOrThrow() }
        }

    /** Connect once; HTTP request headers for both transmissions (including OAuth tokens) are retrieved for each request, and are refreshed according to existing logic when expired. */
    private suspend fun openOnce(
        config: McpServerConfig,
        workspace: String,
    ): Result<McpRpcEndpoint> = try {
        when (config.transport) {
            "stdio" -> {
                val launcher = stdio ?: throw IllegalStateException("stdio MCP servers are not available on this build")
                val resolved = if (config.presetId != null) resolvedPreset(config) else null
                val spec = config.presetSnapshot?.packageSpec
                val argv = if (spec != null) {
                    val provisioner = packageProvisioner
                        ?: throw SandboxError("mcp_package_unavailable", "Package installation is not available on this device.", recoverable = true)
                    composeArgv(
                        provisioner.prepare(workspace, spec, packageConsent.accepted(spec)),
                        resolved?.argv ?: emptyList(),
                    )
                } else {
                    resolved?.argv ?: parseStdioCommand(config.command)
                }
                val environment = resolved?.environment ?: emptyMap()
                StdioMcpEndpoint.connect(
                    serverId = config.id, command = argv, launcher = launcher, workspace = workspace,
                    environment = environment, timeoutSec = config.timeoutSec,
                    clientName = "ULTRON-PRO", clientVersion = BuildConfig.VERSION_NAME,
                ).map { it as McpRpcEndpoint }
            }
            "http-sse" -> LegacySseMcpEndpoint.connect(
                serverId = config.id, url = config.url, http = http,
                timeoutSec = config.timeoutSec,
                clientName = "ULTRON-PRO", clientVersion = BuildConfig.VERSION_NAME,
                headerSource = { authHeaders(config) },
            ).map { it as McpRpcEndpoint }
            else -> HttpMcpEndpoint.connect(
                serverId = config.id, url = config.url, http = http,
                timeoutSec = config.timeoutSec,
                clientName = "ULTRON-PRO", clientVersion = BuildConfig.VERSION_NAME,
                headerSource = { authHeaders(config) },
            ).map { it as McpRpcEndpoint }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun authHeaders(config: McpServerConfig): Map<String, String> {
        if (config.transport == "stdio") return emptyMap()
        // Preset with declared fields: resolve Bearer, secret headers and non-secret headers from
        // the saved snapshot + current secrets, so no secret ever lives in the plain config.
        if (config.auth == "fields") {
            return resolvedPreset(config)?.headers ?: config.headers
        }
        return buildMap {
            putAll(config.headers)
            if (config.auth == "oauth") {
                var tokens = oauthTokens(config.id) ?: throw McpOAuthException("oauth_login_required")
                if (!tokens.isFresh()) {
                    tokens = oauth.refresh(tokens)
                    setOAuthTokens(config.id, tokens)
                }
                put("Authorization", "Bearer ${tokens.accessToken}")
            } else if (config.auth == "token") {
                token(config.id)?.let { put("Authorization", "Bearer $it") }
            }
        }
    }

    @Synchronized fun oauthTokens(id: String): McpOAuthTokens? =
        loadSecrets()["oauth:$id"]?.let { runCatching { tokenJson.decodeFromString<McpOAuthTokens>(it) }.getOrNull() }

    @Synchronized fun setOAuthTokens(id: String, tokens: McpOAuthTokens) {
        val secrets = loadSecrets().toMutableMap()
        secrets["oauth:$id"] = tokenJson.encodeToString(tokens)
        saveSecrets(secrets)
    }

    @Synchronized fun clearOAuth(id: String) {
        val secrets = loadSecrets().toMutableMap()
        if (secrets.remove("oauth:$id") != null) saveSecrets(secrets)
    }

    /**
     * OAuth 2.1 login: Discover the authorization server → Dynamically register the native callback → Open the browser → Wait for the callback to change the token.
     * [openBrowser] is called once at the beginning of login (the system browser is opened by the UI); the entire process can wait up to 5 minutes.
     */
    suspend fun authorize(config: McpServerConfig, openBrowser: (String) -> Unit): Result<McpOAuthTokens> {
        validate(config)?.let { return Result.failure(IllegalArgumentException(it)) }
        val serverUrl = config.url.toHttpUrlOrNull() ?: return Result.failure(IllegalArgumentException("invalid URL"))
        return try {
            val callback = withContext(Dispatchers.IO) { LoopbackCallback.open() }
            Result.success(callback.use { cb ->
                val server = oauth.discover(serverUrl)
                val redirect = cb.redirectUri(LoopbackCallback.HOST)
                val registration = oauth.register(server, redirect)
                val attempt = oauth.newAttempt(redirect)
                openBrowser(oauth.authorizeUrl(server, registration, attempt, server.resource))
                var tokens: McpOAuthTokens? = null
                var failure: Exception? = null
                cb.await(
                    timeoutMs = 5 * 60_000L,
                    accept = { it["state"] == attempt.state },
                ) { params ->
                    try {
                        val error = oauth.readCallbackError(params, attempt)
                        if (error != null) {
                            failure = error
                            oauthPage(false)
                        } else {
                            tokens = oauth.exchange(server, registration, oauth.readCode(params, attempt), attempt, server.resource)
                            tokens?.let { setOAuthTokens(config.id, it) }
                            oauthPage(true)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failure = e
                        oauthPage(false)
                    }
                } ?: throw McpOAuthException("oauth_timeout")
                failure?.let { throw it }
                tokens ?: throw McpOAuthException("oauth_no_token")
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun healthFailure(e: Throwable): McpHealth =
        McpHealth(false, e.message ?: e.javaClass.simpleName, emptyList(), System.currentTimeMillis())

    /** The page displayed in the browser after the callback is written according to the interface language. */
    internal fun oauthPage(ok: Boolean): String {
        val text = tr(if (ok) R.string.mcp_oauth_page_ok else R.string.mcp_oauth_page_failed)
        return "<html><body><h3>ULTRON-PRO</h3><p>$text</p></body></html>"
    }

    private fun loadServers(): List<McpServerConfig> = runCatching {
        if (!file.isFile) emptyList()
        else json.decodeFromString<List<McpServerConfig>>(file.readText())
    }.getOrDefault(emptyList())

    private fun saveConfigs(configs: List<McpServerConfig>) = atomicWrite(file) { json.encodeToString(configs) }

    /** Only start with an empty table if you confirm that the file does not exist. If the reading fails, this modification must be aborted and read again in the next operation. */
    private fun loadSecrets(): Map<String, String> {
        val secrets = try {
            if (Files.notExists(secretsFile.toPath())) emptyMap() else readSecrets()
        } catch (_: Exception) {
            // The resolution of anomalies may have original content and cannot be displayed to users.
            throw IOException("Could not read MCP credentials. Please retry.")
        }
        _savedTokenIds.value = tokenIdsFrom(secrets)
        return secrets
    }

    private fun readSecrets(): Map<String, String> {
        val text = cipher.decrypt(secretsFile.readBytes()).decodeToString(throwOnInvalidSequence = true)
        return Json.parseToJsonElement(text).jsonObject.mapValues { (_, value) ->
            require(value is JsonPrimitive && value.isString)
            value.content
        }
    }

    private fun writeSecrets(secrets: Map<String, String>) {
        val text = JsonObject(secrets.mapValues { JsonPrimitive(it.value) }).toString()
        atomicWriteBytes(secretsFile) { cipher.encrypt(text.toByteArray(Charsets.UTF_8)) }
    }

    private fun saveSecrets(secrets: Map<String, String>) {
        writeSecrets(secrets)
        _savedTokenIds.value = tokenIdsFrom(secrets)
    }

    private fun tokenIdsFrom(secrets: Map<String, String>): Set<String> =
        secrets.entries
            .filter { (k, v) -> !k.startsWith("oauth:") && !k.startsWith("field:") && v.isNotBlank() }
            .mapTo(mutableSetOf()) { it.key }

    private fun atomicWrite(target: File, text: () -> String) {
        atomicWriteBytes(target) { text().toByteArray(Charsets.UTF_8) }
    }

    private fun atomicWriteBytes(target: File, bytes: () -> ByteArray) {
        dir.mkdirs()
        AtomicFiles.write(target, bytes(), durable = false)
    }

    private fun isLocalHost(host: String): Boolean = LocalHosts.isPrivateOrMesh(host)

    companion object {
        /** Set up the sandbox workspace used when testing the stdio server on the page; use the session ID in the task. */
        const val SETTINGS_WORKSPACE = "mcp-settings"
        /**
         * The task begins with an external connection to server that can wait for up to this time (all servers together). The individual servers can last for a few minutes for their own timeout
         * That's for tools; it starts with handshakes, this slow break, so the mission does not stop in "preparation." stdio server in the sandbox is to be kept wide.
         */
        const val CONNECT_BUDGET_MS = 15_000L
    }

    private fun isBlockedHost(host: String): Boolean =
        host == "169.254.169.254" || host == "metadata.google.internal" ||
            host.startsWith("169.254.") || host == "0.0.0.0" || host == "::" || host == "[::]" ||
            host.startsWith("fd00:ec2:") || host.startsWith("fe80:")
}
