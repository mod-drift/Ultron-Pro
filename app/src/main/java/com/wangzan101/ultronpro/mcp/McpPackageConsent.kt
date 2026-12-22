package com.wangzan101.ultronpro.mcp

import com.wangzan101.ultronpro.core.cap.mcp.McpPackageSpec
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * stdio package download confirmed: consent to bind "Packname + Exact Version + Source" (data class equal, ecological) and to reconfirm any change.
 * Confirm that it is a persistent user decision: write to disk when [file] is passed in, and it will still be valid after reinstalling the app; if not passed, it will be temporarily stored in the process (for testing).
 */
class McpPackageConsent(private val file: File? = null) {
    private val accepted = mutableSetOf<McpPackageSpec>()
    private val json = Json { ignoreUnknownKeys = true }

    init {
        file?.let { load(it) }
    }

    fun accepted(spec: McpPackageSpec): Boolean = spec in accepted

    fun accept(spec: McpPackageSpec) {
        accepted += spec
        file?.let { save(it) }
    }

    fun clear() {
        accepted.clear()
        file?.let { save(it) }
    }

    private fun load(f: File) {
        if (!f.isFile) return
        runCatching { json.decodeFromString<List<McpPackageSpec>>(f.readText()) }.getOrNull()
            ?.let { accepted += it }
    }

    private fun save(f: File) {
        f.parentFile?.mkdirs()
        AtomicFiles.write(f, json.encodeToString(accepted.toList()), durable = false)
    }
}
