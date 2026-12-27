package com.wangzan101.ultronpro.core.prompt

import java.util.concurrent.ConcurrentHashMap

/**
 * Prompts published with the app are all under the resource directory prompts/, with the hierarchical prompts/README.md:
 * system/ Identity (L0), capabilities/ Section of each capability (L1), tools/ Description of each tool, Feedback/ Feedback from tools and the main loop to the model,
 * roles/ Internal roles (standard, verify, describe, position, ......).
 * The {{name}} in the text is filled in by the caller; Missing information directly causes errors and does not send placeholders to the model.
 */
object Prompts {
    private val cache = ConcurrentHashMap<String, String>()

    /** Original resource text (remove the beginning and end spaces). */
    fun read(path: String): String = cache.getOrPut(path) {
        checkNotNull(Prompts::class.java.getResourceAsStream("/prompts/$path")) { "missing prompts/$path" }
            .bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
    }

    fun system(name: String): String = read("system/$name.md")

    fun capability(name: String): String = read("capabilities/$name.md")

    fun role(name: String): String = read("roles/$name.md")

    /** Short notes when the entry tool set is closed (prompts/entries/<Tool name>.md). */
    fun entry(tool: String): String = read("entries/$tool.md")

    /** A tool sends a description to the model (prompts/tools/<file>.md), filled in placeholders. */
    fun tool(file: String, vararg vars: Pair<String, Any?>): String = fill(read("tools/$file.md"), vars.toMap())

    /** One-time replacement: Even if the entered value (text on the screen, user message) contains {{…}}, it remains unchanged. */
    fun fill(template: String, vars: Map<String, Any?>): String = PLACEHOLDER.replace(template) { m ->
        val k = m.groupValues[1]
        check(k in vars) { "unfilled placeholder {{$k}} in: ${template.take(80)}" }
        vars[k].toString()
    }

    private val PLACEHOLDER = Regex("\\{\\{([a-z0-9_]+)\\}\\}")
}
