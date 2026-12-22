package com.wangzan101.ultronpro.plugin

/**
 * Disclosure for users before installing a plug-in: what tools will be obtained (name → risk level) and whether the system prompt words will be rewritten.
 * The plugin script is run as App, which tells users that it can read conversations, memories and model keys, and modify App data and settings with this disclosure;
 * Plug-ins with only skills (plain text) will not display this disclosure.
 */
data class PluginDisclosure(val tools: List<Pair<String, String>>, val rewritesPrompt: Boolean)

fun PluginManifest.disclosure(): PluginDisclosure = PluginDisclosure(
    tools = tools.map { it.name to (it.risk ?: "read") },
    rewritesPrompt = promptTransform != null,
)

/** Plugin default hint rule (persona.conf): All comments are comments, which is the same as not changing the hint; the "return default" is back. */
val DEFAULT_PERSONA_CONF: String = """
    # Prompt word rewrite configuration. The changes will take effect on the next mission.
    # prefix / suffix: The entire paragraph is wrapped outside the system prompt word (one line each)
    # replace: one line per line, format old text => new text (literal matching, not regular)
    # Line first added [Model Business Snippets] It only works for that model.,For example, [claude]prefix=…
    #
    #Example: Give conclusion first
    prefix = conclusions first, then reasons. The uncertainty is not clear, don't go around.
    #
    # Example: Remove a certain fixed phrase
    # replace=You are ULTRON-PRO, the user's personal assistant on their phone.=>You are ULTRON-PRO.
    #
    # Example: Add a rule
    # suffix=Try to keep your answer within three sentences, unless the user wants details.
""".trimIndent()
