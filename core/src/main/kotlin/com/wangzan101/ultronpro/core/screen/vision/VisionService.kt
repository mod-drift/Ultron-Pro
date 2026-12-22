package com.wangzan101.ultronpro.core.screen.vision

import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role

/**
 * Let the visual model answer a question by looking at the picture. Only build it if there is a model that can be viewed in the settings;
 * The caller is responsible not to pass in the protected page or payment page.
 *
 * Now supports universal multi-level waterfall backup (Waterfall Chain):
 * When the main visual model encounters 429, 503, timeout or quota exhaustion, it will automatically and smoothly switch to the backup visual model to ensure that tasks are not interrupted or blinded.
 */
class VisionService(
    private val model: ChatModel,
    val ops: ImageOps,
    private val fallbacks: List<ChatModel> = emptyList(),
    private val onModelSwitch: ((from: ChatModel, to: ChatModel, error: ModelError) -> Unit)? = null,
) {
    /** Construct a complete visual waterfall flow linked list */
    constructor(
        models: List<ChatModel>,
        ops: ImageOps,
        onModelSwitch: ((from: ChatModel, to: ChatModel, error: ModelError) -> Unit)? = null,
    ) : this(models.first(), ops, models.drop(1), onModelSwitch)

    /** Visual model chain: main model + all backup models */
    val chain: List<ChatModel> = listOf(model) + fallbacks

    /** When the actual response model is not distinguished, the positioning can only be trusted if the entire chain has been verified. */
    val groundingVerified: Boolean get() = chain.all { it.capabilities.groundingVerified }

    data class Answer(val text: String, val groundingVerified: Boolean)

    /**
     * One call without tools.
     * When the main visual model throws [ModelError], if there is a backup model on the link, it will automatically switch and continue execution.
     */
    suspend fun ask(system: String, text: String, images: List<ByteArray>): String =
        askWithGrounding(system, text, images).text

    /** The credibility is returned with this answer. Concurrent or subsequent re-viewing cannot change the attributes of the model to which the coordinates belong. */
    suspend fun askWithGrounding(system: String, text: String, images: List<ByteArray>): Answer {
        val parts = listOf(Part.Text(text)) + images.map { ModelImage.part(it, ops) }
        val messages = listOf(Message(Role.User, parts, Author.UltronPro))
        var lastError: ModelError? = null

        for (i in chain.indices) {
            val candidate = chain[i]
            try {
                val reply = candidate.complete(system, messages, emptyList())
                val answer = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                if (answer.isBlank()) throw ModelError.BadResponse("The visual model didn't answer")
                return Answer(answer, candidate.capabilities.groundingVerified)
            } catch (e: ModelError) {
                lastError = e
                val next = chain.getOrNull(i + 1)
                if (next != null) {
                    onModelSwitch?.invoke(candidate, next, e)
                    continue
                }
            }
        }
        throw lastError ?: ModelError.BadResponse("The visual model didn't answer")
    }
}
