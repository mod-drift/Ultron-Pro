package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.mcp.McpUsb
import com.wangzan101.ultronpro.core.remote.RemoteOwnership
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * Switches and tokens connected to a computer via USB (the kind opened by adb). and LAN ([McpSettings]) each manages their own tokens, and uses their own tokens.
 *
 * - Generates a new token when opened; If it's already running, then reopen it and continue using the original (the computer reruns the command, and the configured command doesn't expire).
 * - After listening, [publish] writes the connection information to [infoFile] (external file directory; from Android 11 onwards, only ULTRON-PRO and shell can read it).
 * - When turning off, forget the token (replace it next time), and delete the connection information file.
 * - No cross-restart: Remember which switch was turned on at startup ([bootId]), and after switching to a new boot, consider it off, and conveniently clear the files left from the previous one.
 *
 * The token is written in plaintext in the connection information file (which the computer needs to read), so the app's own private directory also stores plaintext without encryption.
 */
class McpUsbSettings(
    private val dir: File,
    private val bootId: () -> String,
    private val infoFile: () -> File?,
    private val random: SecureRandom = SecureRandom(),
    migrateTaskOwner: (String) -> Unit = {},
) {
    private val file = File(dir, "mcp-usb.json")
    private val _enabled = MutableStateFlow(false)
    @Volatile private var token: String? = null

    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    init {
        val o = runCatching { Json.parseToJsonElement(file.readText()) as? JsonObject }.getOrNull()
        val boot = (o?.get("boot") as? JsonPrimitive)?.content
        val t = (o?.get("token") as? JsonPrimitive)?.content?.takeIf { it.length >= MIN_TOKEN }
        // The old version uses token digests as the home and migrates tasks before clearing the last booted token.
        if (t != null) migrateTaskOwner(RemoteOwnership.of(t))
        if (boot != null && boot == bootId() && t != null) {
            token = t
            _enabled.value = true
        } else {
            file.delete()
            runCatching { infoFile()?.delete() }
        }
    }

    /** Token when open; Closed as null. */
    fun token(): String? = token

    /** Open; Once activated, the original token will be used. Return the token at this moment. */
    @Synchronized fun enable(): String {
        token?.let { return it }
        val t = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        dir.mkdirs()
        AtomicFiles.write(file, buildJsonObject { put("boot", bootId()); put("token", t) }.toString(), durable = false)
        token = t
        _enabled.value = true
        return t
    }

    /** Close: The token is invalidated on the spot, and the connection information file is deleted. */
    @Synchronized fun disable() {
        token = null
        _enabled.value = false
        file.delete()
        unpublish()
    }

    /** Listening is on: Write the connection information to the computer (first write a temporary file and then rename it; when the computer is reading, it won't be read halfway). Do nothing when locked up. */
    @Synchronized fun publish(port: Int) {
        val t = token ?: return
        val f = infoFile() ?: return
        f.parentFile?.mkdirs()
        val ok = AtomicFiles.write(f, McpUsb.info(port, t, bootId()), durable = false,
            move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)
        check(ok) { "rename failed" }
    }

    /** No monitoring (not enabled, closed): Delete the connection information file, and the script on the computer will know it didn't open. */
    @Synchronized fun unpublish() {
        runCatching { infoFile()?.delete() }
    }

    private companion object {
        const val MIN_TOKEN = 32
    }
}
