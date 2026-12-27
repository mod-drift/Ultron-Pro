package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.remote.RemoteOwnership
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * Computer connection (MCP) settings: save the switch and port as a small JSON file (if unreadable, press to close it);
 * Access tokens are encrypted with [KeyCipher] and saved as a file, just like the provider's Key, and are generated the first time they need to be used.
 * Turned off by default.
 */
class McpSettings(
    private val dir: File, private val cipher: KeyCipher, private val random: SecureRandom = SecureRandom(),
    /** In the old version, task assignment was recorded by token summary: at startup, the current token's summary was handed over and moved to the network token slot (same as [McpUsbSettings]). */
    migrateTaskOwner: (String) -> Unit = {},
) {
    private val file = File(dir, "mcp.json")
    private val tokenFile = File(dir, "mcp-token.bin")
    private val _enabled: MutableStateFlow<Boolean>
    @Volatile private var cachedToken: String? = null

    /** Listening ports; If not written in the file, use [DEFAULT_PORT]. */
    val port: Int get() = portValue

    @Volatile private var portValue: Int

    init {
        val o = runCatching { Json.parseToJsonElement(file.readText()) as? JsonObject }.getOrNull()
        _enabled = MutableStateFlow((o?.get("enabled") as? JsonPrimitive)?.booleanOrNull ?: false)
        portValue = (o?.get("port") as? JsonPrimitive)?.intOrNull?.takeIf { it in PORT_RANGE } ?: DEFAULT_PORT
        if (tokenFile.isFile) runCatching { token() }.getOrNull()?.let { migrateTaskOwner(RemoteOwnership.of(it)) }
    }

    /** Switch to a listening port (when the computer connection is open, the caller rebinds and rewrites the connection information); [port] must be in [PORT_RANGE]. */
    @Synchronized fun setPort(port: Int) {
        require(port in PORT_RANGE) { "port must be in $PORT_RANGE" }
        if (port == portValue) return
        portValue = port
        save()
    }

    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    @Synchronized fun setEnabled(on: Boolean) {
        _enabled.value = on
        save()
    }

    /** Current access token; Generate a save before (or cannot read). */
    @Synchronized fun token(): String {
        cachedToken?.let { return it }
        val stored = runCatching { if (tokenFile.isFile) String(cipher.decrypt(tokenFile.readBytes()), Charsets.UTF_8) else null }.getOrNull()
        return stored?.takeIf { it.length >= MIN_TOKEN }?.also { cachedToken = it } ?: regenerate()
    }

    /** Replace with a new token: the old one becomes invalid immediately, and the connected computer must be replaced with a new one before it can be used again; Tasks that have been submitted still belong to the network token slot; new token templates are visible. */
    @Synchronized fun regenerate(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        dir.mkdirs()
        AtomicFiles.write(tokenFile, cipher.encrypt(token.toByteArray(Charsets.UTF_8)), durable = false)
        cachedToken = token
        return token
    }

    @Synchronized private fun save() {
        dir.mkdirs()
        AtomicFiles.write(file, buildJsonObject {
            put("enabled", _enabled.value); put("port", port)
        }.toString(), durable = false)
    }

    companion object {
        const val DEFAULT_PORT = 8765
        /** Allowed range of the port; Read and write to the same set. */
        val PORT_RANGE = 1024..65535
        private const val MIN_TOKEN = 32
    }
}
