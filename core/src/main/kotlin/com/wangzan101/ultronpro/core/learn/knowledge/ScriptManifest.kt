package com.wangzan101.ultronpro.core.learn.knowledge

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import com.wangzan101.ultronpro.core.workspace.SandboxPaths

/**
 * An item in the skill script manifest (`scripts/manifest.json`); [file] is the relative path in the skill directory.
 * [interpreter] Only imported skills are available (depending on extension and shebang, see SkillDeps); in [needs], those starting with `apk:`, `py:`, `npm:`, imported skills will be reinstalled when running for the first time.
 */
@Serializable
data class ScriptEntry(
    val file: String, val runnable: Boolean, val needs: List<String> = emptyList(), val network: Boolean = false, val reason: String? = null,
    val interpreter: String? = null,
)

/**
 * `scripts/manifest.json` in the skills directory:`[{file, runnable, needs, network, reason?}]`,[ScriptEntry.file] is the relative path in the skills directory.
 * run_bundled_script, knowledge_read, and skill_read are all based on it.
 */
object ScriptManifest {
    const val NEEDS_NETWORK = "needs network access: the user can turn on \"Allow scripts to go online\" (Allow scripts to be connected) in UltronPro's settings"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun encode(entries: List<ScriptEntry>): String = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(ScriptEntry.serializer()), entries)
    private val INTERPRETERS = mapOf("py" to "/usr/bin/python3", "mjs" to "/usr/bin/node", "js" to "/usr/bin/node", "sh" to "/bin/sh", "bash" to "/bin/bash", "cjs" to "/usr/bin/node")

    /** Empty if unreadable; items whose paths are not relative paths in the skill directory are discarded. */
    fun parse(text: String): List<ScriptEntry> = try {
        json.decodeFromString<List<ScriptEntry>>(text).filter { safe(it.file) }
    } catch (e: SerializationException) {
        emptyList()
    } catch (e: IllegalArgumentException) {
        emptyList()
    }

    /** Use absolute path: not affected by files with the same name in the workspace or PATH. */
    fun interpreterFor(file: String): String? = INTERPRETERS[file.substringAfterLast('.', "").lowercase()]

    /** Whether it can run at this moment, and the reason will be given if it cannot run: if it is marked as inoperable, use its own reason; if it needs to be connected to the Internet and the network is turned off, it will prompt to open it in the settings. */
    fun effectiveRunnable(e: ScriptEntry, networkAllowed: Boolean): Pair<Boolean, String?> = when {
        !e.runnable -> false to (e.reason ?: "cannot be run for now")
        (e.interpreter ?: interpreterFor(e.file)) == null -> false to "unsupported script type"
        e.network && !networkAllowed -> false to NEEDS_NETWORK
        else -> true to null
    }

    private fun safe(rel: String): Boolean {
        if (rel.isBlank() || rel.startsWith("/")) return false
        val base = "${SandboxPaths.SKILLS}/x"
        return SandboxPaths.normalize(rel, base)?.startsWith("$base/") == true
    }
}
