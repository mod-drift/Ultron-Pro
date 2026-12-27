package com.wangzan101.ultronpro.plugin

/**
 * Disclosure for users before installing a plug-in: what tools will be obtained (name → risk level) and whether the system prompt words will be rewritten.
 * The plug-in script runs as the App ([PluginScriptRunner]), and the UI uses this disclosure to truthfully tell the user that it can read conversations, memories, and model keys, and can change the App's data and settings;
 * Plug-ins with only skills (plain text) will not display this disclosure.
 */
data class PluginDisclosure(val tools: List<Pair<String, String>>, val rewritesPrompt: Boolean)

fun PluginManifest.disclosure(): PluginDisclosure = PluginDisclosure(
    tools = tools.map { it.name to (it.risk ?: "read") },
    rewritesPrompt = promptTransform != null,
)

/** The default prompt word rules of the plug-in (persona.conf): all are comments, which means that the prompt word is not changed; "Restore default" writes this back. */
val DEFAULT_PERSONA_CONF: String = """
    # \u63d0\u793a\u8bcd\u6539\u5199\u914d\u7f6e\u3002\u6539\u5b8c\u4e0b\u4e00\u6b21\u4efb\u52a1\u751f\u6548\u3002
    # prefix / suffix:\u6574\u6bb5\u5305\u5728\u7cfb\u7edf\u63d0\u793a\u8bcd\u5916\u9762(\u5404\u4e00\u884c)
    # replace:\u4e00\u884c\u4e00\u6761,\u683c\u5f0f  \u65e7\u6587\u5b57=>\u65b0\u6587\u5b57  (\u5b57\u9762\u5339\u914d,\u4e0d\u662f\u6b63\u5219)
    # \u884c\u9996\u52a0 [\u6a21\u578b\u540d\u7247\u6bb5] \u53ea\u5bf9\u90a3\u4e2a\u6a21\u578b\u751f\u6548,\u4f8b\u5982 [claude]prefix=\u2026
    #
    # \u4f8b:\u5148\u7ed9\u7ed3\u8bba
    # prefix=\u5148\u7ed9\u7ed3\u8bba,\u518d\u7ed9\u7406\u7531\u3002\u4e0d\u786e\u5b9a\u7684\u4e8b\u76f4\u63a5\u8bf4\u4e0d\u786e\u5b9a,\u4e0d\u8981\u7ed5\u3002
    #
    # \u4f8b:\u53bb\u6389\u67d0\u53e5\u56fa\u5b9a\u8bdd\u672f
    # replace=You are ULTRON-PRO, the user's personal assistant on their phone.=>You are ULTRON-PRO.
    #
    # \u4f8b:\u8ffd\u52a0\u4e00\u6761\u89c4\u77e9
    # suffix=\u56de\u7b54\u5c3d\u91cf\u63a7\u5236\u5728\u4e09\u53e5\u8bdd\u5185,\u9664\u975e\u7528\u6237\u8981\u7ec6\u8282\u3002
""".trimIndent()
