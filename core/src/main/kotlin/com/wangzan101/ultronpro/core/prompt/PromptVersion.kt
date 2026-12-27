package com.wangzan101.ultronpro.core.prompt

import com.wangzan101.ultronpro.core.model.ToolSpec
import java.security.MessageDigest

/** Version of the prompt for this task: system prompt plus a summary defined by the tool, written into the runtime log; This is used to distinguish prompt versions during comparison and evaluation. */
object PromptVersion {
    fun of(system: String, tools: List<ToolSpec>): String {
        val text = system + tools.joinToString("") { "\n\n" + it.name + "\n" + it.description + "\n" + it.parametersJsonSchema }
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(6).joinToString("") { "%02x".format(it) }
    }
}
