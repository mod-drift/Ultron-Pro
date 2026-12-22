package com.wangzan101.ultronpro.plugin

import com.wangzan101.ultronpro.core.tool.ScriptRunner
import java.io.File

/**
 * Prompt word hook: Pass the spelled system prompt words through each plug-in script with `promptTransform` enabled in sequence (stdin enters the original prompt word, and stdout comes out after rewriting).
 * If a single script times out in 3 seconds or exits non-zero, use the original prompt word to continue; `ULTRONPRO_MODEL` enters the script environment and presses the model scope. Results are cached by (content + model).
 */
class PluginPromptHook(
    private val registry: PluginRegistry,
    private val runner: ScriptRunner,
    private val modelName: () -> String,
    private val env: () -> Map<String, String> = { emptyMap() },
    private val timeoutMs: Long = 3000,
) {
    private val cache = mutableMapOf<String, String>()

    suspend fun transform(prompt: String): String {
        val key = "$prompt\u0000${modelName()}"
        cache[key]?.let { return it }
        var out = prompt
        for (record in registry.enabledPlugins()) {
            val m = registry.manifest(record.id) ?: continue
            val scriptPath = m.promptTransform ?: continue
            val dir = registry.pluginDir(record.id) ?: continue
            val result = runner.runStdin(File(dir, scriptPath), out, env() + ("ULTRONPRO_MODEL" to modelName()), timeoutMs)
            if (!result.timedOut && result.exitCode == 0) out = result.stdout
        }
        cache[key] = out
        return out
    }
}
