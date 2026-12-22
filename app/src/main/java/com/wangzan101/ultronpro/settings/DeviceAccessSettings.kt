package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.device.CredentialKind
import com.wangzan101.ultronpro.core.device.DeviceAccessStore
import com.wangzan101.ultronpro.core.device.DeviceCredential
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/**
 * [enabled]: "The › screen clears the lock when the phone is running" , a switch to all sources (interface, timing, computer and web version of AI, chat software), default on.
 * [virtualDisplayWhileLocked]: "Do it on virtual screen while locking" -- no matter what source the task is, it's only about ULTRON-PRO
 * Hide reading and writing on the virtual screen, keeping the phone locked and dark (returning to the practice before 0.1.62). It has no interaction with [enabled] and is enabled by default.
 * The two placeholders are still recorded separately: a failure of the local task and the remote source are not related to each other.
 */
data class DeviceAccessConfig(val enabled: Boolean = true,
    val virtualDisplayWhileLocked: Boolean = true,
    val kind: CredentialKind? = null, val blocked: Boolean = false, val localBlocked: Boolean = false,
    val revision: String = "")

/** All settings for encrypted atomic writes. Only non-secret state streams are retained and decrypted credentials are not cached. If it cannot be read, press Close. */
class DeviceAccessSettings(private val dir: File, private val cipher: KeyCipher) : DeviceAccessStore {
    private val file = File(dir, "device-access.bin")
    private val mutable = MutableStateFlow(runCatching { read()?.let(::configOf) ?: DeviceAccessConfig() }.getOrNull() ?: DeviceAccessConfig(enabled = false, virtualDisplayWhileLocked = false))
    val config = mutable.asStateFlow()
    override val enabled get() = config.value.enabled
    override val localEnabled get() = config.value.enabled
    override val credentialConfigured get() = config.value.kind != null
    override val attemptBlocked get() = config.value.blocked

    @Synchronized fun setEnabled(on: Boolean) {
        try { update(config.value.copy(enabled = on)) }
        catch (e: Exception) {
            // When the licence is withdrawn, even if the / key is not available, it is closed in the process; no valid old permission is left with the saving error.
            if (!on) { mutable.value = config.value.copy(enabled = false); file.delete() }
            throw e
        }
    }

    @Synchronized fun setVirtualDisplayWhileLocked(on: Boolean) {
        update(config.value.copy(virtualDisplayWhileLocked = on))
    }

    @Synchronized fun setCredential(kind: CredentialKind, value: String) {
        val chars = value.toCharArray()
        try { require(DeviceCredential.valid(kind, chars)) { "Unsupported credential format" } } finally { chars.fill('\u0000') }
        // Repossession certificate releases two positions at the same time: the new certificate allows a new attempt each
        save(config.value.copy(kind = kind, blocked = false, localBlocked = false, revision = UUID.randomUUID().toString()), value)
    }

    @Synchronized fun clearCredential() { save(config.value.copy(kind = null, blocked = false, localBlocked = false, revision = ""), null) }

    @Synchronized override fun credential(): DeviceCredential? = runCatching {
        val o = read() ?: return null
        val c = configOf(o)
        if (c != config.value) return null
        c.kind?.let { DeviceCredential(it, (o.getValue("credential") as JsonPrimitive).content.toCharArray(), c.revision) }
    }.getOrNull()

    @Synchronized override fun beginAttempt(credential: DeviceCredential): Boolean {
        if (!enabled || attemptBlocked || config.value.revision != credential.revision || config.value.kind != credential.kind) return false
        update(config.value.copy(blocked = true))
        return true
    }

    /** The keystroke was rejected by the system, and the credentials did not enter the lock screen: remove the placeholder that was dropped this time (it must be open before dropping the placeholder). */
    @Synchronized override fun releaseAttempt(local: Boolean) {
        update(if (local) config.value.copy(localBlocked = false) else config.value.copy(blocked = false))
    }

    /** Independent occupancy of the local task: It is incompatible with the occupancy of [beginAttempt]. It also falls before input and stops on failure. */
    @Synchronized override fun beginLocalAttempt(): Boolean {
        if (!localEnabled || config.value.localBlocked || config.value.kind == null) return false
        update(config.value.copy(localBlocked = true))
        return true
    }

    @Synchronized override fun completeAttempt(credential: DeviceCredential) {
        // Positioning is "possibly wrong"; verification of the amendment successfully falsely removed the two seats together
        if (config.value.revision == credential.revision) update(config.value.copy(blocked = false, localBlocked = false))
    }

    private fun read(): JsonObject? {
        if (!file.isFile) return null
        val bytes = cipher.decrypt(file.readBytes())
        return try { Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject } finally { bytes.fill(0) }
    }

    private fun configOf(o: JsonObject): DeviceAccessConfig {
        val kind = (o["kind"] as? JsonPrimitive)?.content?.let(CredentialKind::valueOf)
        val value = (o["credential"] as? JsonPrimitive)?.content
        val chars = value?.toCharArray()
        try { check(kind == null && value == null || kind != null && chars != null && DeviceCredential.valid(kind, chars)) }
        finally { chars?.fill('\u0000') }
        val revision = (o["revision"] as? JsonPrimitive)?.content.orEmpty()
        check(kind == null || revision.isNotEmpty())
        // The old file is remote, with two switches on the machine: either with the lock password on or off
        fun flag(key: String) = (o[key] as? JsonPrimitive)?.booleanOrNull == true
        val enabled = (o["unlock"] as? JsonPrimitive)?.booleanOrNull ?: (flag("enabled") || flag("local_enabled") || kind != null)
        // 0.1.66 used to turn "Clock on screen" on and write false into the file; now, all old files that have not been marked are pressed by default
        val vdlRaw = (o["virtual_display_while_locked"] as? JsonPrimitive)?.booleanOrNull
        val vdlMigrated = (o["vdl_migrated"] as? JsonPrimitive)?.booleanOrNull == true
        return DeviceAccessConfig(enabled = enabled,
            virtualDisplayWhileLocked = !vdlMigrated || vdlRaw != false,
            kind = kind,
            blocked = (o["blocked"] as? JsonPrimitive)?.booleanOrNull == true,
            localBlocked = (o["local_blocked"] as? JsonPrimitive)?.booleanOrNull == true, revision = revision)
    }

    private fun update(config: DeviceAccessConfig) {
        val c = credential()
        try {
            check(config.kind == null || c != null) { "Credential unavailable; configure it again on the phone" }
            save(config, c?.let { String(it.value) })
        } finally { c?.close() }
    }

    private fun save(config: DeviceAccessConfig, value: String?) {
        val bytes = buildJsonObject {
            put("unlock", config.enabled)
            put("virtual_display_while_locked", config.virtualDisplayWhileLocked)
            put("vdl_migrated", true)
            put("blocked", config.blocked); put("local_blocked", config.localBlocked); put("revision", config.revision)
            config.kind?.let { put("kind", it.name); put("credential", value) }
        }.toString().toByteArray(Charsets.UTF_8)
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        try {
            AtomicFiles.write(file, cipher.encrypt(bytes), durable = false, temp = tmp)
            mutable.value = config
        } finally { bytes.fill(0); tmp.delete() }
    }
}
