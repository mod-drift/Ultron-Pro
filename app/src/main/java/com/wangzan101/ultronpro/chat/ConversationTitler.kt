package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.agent.SystemPrompt
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelName
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The title of the dialogue: Please ask the model to mention it once when the first sentence is sent out, and do not change it after that. The model only gets the text of the first sentence (without the screen, history and other content);
 * If you can't get it out (no model, error, timeout, the response doesn't look like the title, see [clean]), just change to the next model. If it doesn't work, just remember nothing, and the interface will still use the first sentence.
 */
object ConversationTitler {
    const val TIMEOUT_MS = 8_000L
    private const val MAX_INPUT = 400

    /**
     * When the dialogue [id] does not have a title and has not saved any rounds, press [first] to start a note. [models] Try them in order (lightweight models first, main models as backup).
     * I can't afford it when I only send the screen and no text. Never throw (throw out as usual if cancelled).
     */
    suspend fun ensure(
        store: ConversationStore,
        id: String,
        first: String,
        models: () -> List<ChatModel>,
        language: String? = null,
    ) {
        if (store.title(id) != null || store.turns(id).isNotEmpty()) return
        val title = generate(models(), first, language = language) ?: return
        store.setTitle(id, title)
    }

    suspend fun generate(
        models: List<ChatModel>,
        first: String,
        timeoutMs: Long = TIMEOUT_MS,
        language: String? = null,
    ): String? {
        // The description of the webpage is not the first sentence; it only contains the selected word. When there is no words, press the selected word to start.
        val page = AttachedPage.parse(first)
        val said = page.words.ifBlank { page.page?.selection.orEmpty() }
        val words = UserScreenMessage.parse(said).words.take(MAX_INPUT)
        if (words.isBlank()) return null
        val input = "<message>\n" + words.replace(TAG, "") + "\n</message>"
        val messages = listOf(Message(Role.User, listOf(Part.Text(input)), Author.User))
        val systemPrompt = SystemPrompt.withLanguage(Prompts.role("conversation_title"), language)
        for (m in models.distinct()) {
            val title = try {
                withTimeoutOrNull(timeoutMs) {
                    val reply = m.complete(systemPrompt, messages, emptyList())
                    clean(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (title != null) return title
        }
        return null
    }

    private val TAG = Regex("</?\\s*message\\s*>", RegexOption.IGNORE_CASE)

    /** Whether to accept the reply title is as follows: rules [ModelName]: if the reply is too long (in answers, explanations, or rejections rather than the title), empty ones are null, and no clips are added to fill the quota. */
    fun clean(raw: String): String? = ModelName.accept(raw, ModelName.Title)
}
