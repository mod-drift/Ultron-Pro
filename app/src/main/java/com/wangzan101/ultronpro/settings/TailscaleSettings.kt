package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Which type to use for remote connection (Tailscale / custom gateway) and whether Tailscale is enabled or not, save it as a small JSON file (no secret: Tailscale's login status is in its own directory).
 * [mode] is empty means no selection: for paired gateways, press gateway; for others, press tailscale. [enabled] Only true after clicking "Log in to Tailscale"; it is closed when exiting.
 */
@Serializable
data class TailscaleConfig(val mode: String? = null, val enabled: Boolean? = null) {
    val on get() = enabled == true
}

class TailscaleSettings(private val dir: File) {
    private val file = File(dir, "remote-tailscale.json")
    private val mutable = MutableStateFlow(runCatching { json.decodeFromString<TailscaleConfig>(file.readText()) }.getOrNull() ?: TailscaleConfig())
    val config: StateFlow<TailscaleConfig> = mutable.asStateFlow()

    @Synchronized fun setMode(mode: String) = save(config.value.copy(mode = mode))
    @Synchronized fun setEnabled(on: Boolean) = save(config.value.copy(enabled = on))

    private fun save(next: TailscaleConfig) {
        dir.mkdirs()
        check(AtomicFiles.write(file, json.encodeToString(TailscaleConfig.serializer(), next), durable = false)) { "Cannot save remote settings" }
        mutable.value = next
    }

    companion object {
        const val TAILSCALE = "tailscale"
        const val GATEWAY = "gateway"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
