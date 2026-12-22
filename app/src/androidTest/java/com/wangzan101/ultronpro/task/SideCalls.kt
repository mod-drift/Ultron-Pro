package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.prompt.Prompts

/**
 * The test uses a model to identify "steps of the main process" and "one question from the backstage" (heading, stop, intent, verification, outcome determination, mission phase ...).
 *
 * Do not compare the entire paragraph of prompt words word for word: the bypass prompt words will be preceded or followed by language instructions, and the examples will be changed into other languages. If the word by word comparison is changed, it will not be recognized.
 * The unrecognizable question will eat up a step in the script for the main process, and the entire sequence behind it will be misaligned. Here is the structure:
 * - The system prompt words of the main process all start with the identity description ([com.wangzan101.ultronpro.core.agent.SystemPrompt.identity]),
 * The title can be changed, so take the paragraph after the title;
 * - A bypass request is recognized by the first sentence of its role prompt word (language instructions and examples are not in the first sentence).
 * When adding a new bypass request, there is no need to register it here: it is not the main process, [reply] gives it a reply that cannot get the result, and the caller returns to the default method as usual.
 */
object SideCalls {
    private val MAIN_MARK by lazy { Prompts.system("identity").substringAfter("{{assistant}}").lineSequence().first().trim() }

    /** One step in the main process of the task (the one to be fed by the script). */
    fun isMain(system: String): Boolean = MAIN_MARK in system

    /** Is it the role [role](prompts/roles/[role].md)? */
    fun isRole(system: String, role: String): Boolean = head(role) in system

    /** The fixed answer to the sideline request: each of the smallest answers that can be analyzed; the other to empty JSON, the caller presses "no results". */
    fun reply(system: String): String = when {
        isRole(system, "task_stages") -> "[]"
        isRole(system, "conversation_title") -> "Test Dialogue"
        isRole(system, "intent_gate") -> "ACT"
        isRole(system, "verifier") -> ScriptedModel.PASS
        else -> "{}"
    }

    private fun head(role: String) = Prompts.role(role).lineSequence().first { it.isNotBlank() }.trim()
}
