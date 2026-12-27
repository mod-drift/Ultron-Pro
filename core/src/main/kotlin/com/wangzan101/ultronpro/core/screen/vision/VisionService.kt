package com.wangzan101.ultronpro.core.screen.vision

import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role

/**
 * Have the visual model look at a picture and answer a question. Only create if there is a model in the settings that can be viewed;
 * The caller is responsible for not transmitting images from protected pages or payment pages.
 *
 * Universal multi-level waterfall chain redundancy is now supported:
 * When the main visual model encounters 429, 503, timeout, or quota depletion, it automatically and smoothly switches to the backup visual model to ensure tasks are uninterrupted and unblinded.
 */
class VisionService(
    private val model: ChatModel,
    val ops: ImageOps,
    private val fallbacks: List<ChatModel> = emptyList(),
    private val onModelSwitch: ((from: ChatModel, to: ChatModel, error: ModelError) -> Unit)? = null,
) {
    /** Construct a complete visual waterfall flow list */
    constructor(
        models: List<ChatModel>,
        ops: ImageOps,
        onModelSwitch: ((from: ChatModel, to: ChatModel, error: ModelError) -> Unit)? = null,
    ) : this(models.first(), ops, models.drop(1), onModelSwitch)

    /** Visual model chain: main model + all redundant models */
    val chain: List<ChatModel> = listOf(model) + fallbacks

    /** If the actual response model is not distinguished, positioning can only be promised to be reliable if the entire chain has been verified. */
    val groundingVerified: Boolean get() = chain.all { it.capabilities.groundingVerified }

    data class Answer(val text: String, val groundingVerified: Boolean)

    /**
     * A single call without tools.
     * When the main visual model throws [ModelError], if there is a redundant model on the link, it automatically switches and continues execution.
     */
    suspend fun ask(system: String, text: String, images: List<ByteArray>): String =
        askWithGrounding(system, text, images).text

    /** Confidence is returned with the current answer; concurrent or subsequent revisits cannot change the attributes of the model to which the coordinates belong. */
    suspend fun askWithGrounding(system: String, text: String, images: List<ByteArray>): Answer {
        val parts = listOf(Part.Text(text)) + images.map { ModelImage.part(it, ops) }
        val messages = listOf(Message(Role.User, parts, Author.UltronPro))
        var lastError: ModelError? = null

        for (i in chain.indices) {
            val candidate = chain[i]
            try {
                val reply = candidate.complete(system, messages, emptyList())
                val answer = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                if (answer.isBlank()) throw ModelError.BadResponse("The visual model did not provide an answer")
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
        throw lastError ?: ModelError.BadResponse("The visual model did not provide an answer")
    }
}
