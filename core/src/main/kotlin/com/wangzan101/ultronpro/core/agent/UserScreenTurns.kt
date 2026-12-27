package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.screen.user.UserScreen
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage
import com.wangzan101.ultronpro.core.screen.user.UserScreenPrompt
import com.wangzan101.ultronpro.core.screen.user.UserScreenSource
import kotlinx.coroutines.CancellationException
import java.time.ZoneId

/**
 * In a task, the screen sent by the user: read out the description and screenshot, and replace the sentence with the screen with the model (see [UserScreenPrompt]).
 * The screen in this sentence (original opening remarks or inserts) is fully displayed: that sentence, screenshot (when [seesImages]), details; In the previous rounds, only one line remained.
 * When there is no [source] (this entry has no user screen), that line remains as is.
 */
internal class UserScreenTurns(
    private val source: UserScreenSource?,
    private val zone: ZoneId,
    private val seesImages: Boolean,
    /** If you can ask about the model (which has view_user_screen, or the main model but not the image), please mention in the details. */
    private val canAskVision: Boolean,
    private val image: (ByteArray) -> Part,
    /** This sentence gives Quan a screen (recorded in the evidence ledger). */
    private val seen: (UserScreen) -> Unit = {},
) {
    /**
     * The replaced sentence: [said] is the user's sentence (the exact words given to the model), [images] is followed by it, and [details] is the following detail (source → main text);
     * [words] is the handwriting typed by the user themselves (only look at the language check for memorizing quotes, intent judgments, language cues, and responses).
     */
    class Rendered(val said: String, val images: List<Part>, val details: List<Pair<String, String>>, val words: String)

    private val cache = HashMap<String, UserScreen?>()

    /** This sentence is changed to the model when wearing the screen; Null when not included. */
    suspend fun render(raw: String): Rendered? {
        val p = UserScreenMessage.parse(raw)
        if (!p.hasScreen) return null
        val screens = p.screens.map { it to load(it) }
        screens.forEach { (_, s) -> s?.let(seen) }
        val said = screens.mapIndexed { i, (id, s) -> UserScreenPrompt.said(id, s, if (i == screens.lastIndex) p.words else "", zone) }
            .joinToString("\n")
        val images = if (!seesImages) emptyList() else screens.mapNotNull { (id, s) ->
            if (s == null || s.blocked) null else read { source?.image(id) }?.let(image)
        }
        val details = screens.mapNotNull { (_, s) ->
            s?.let { "user's screen · ${it.app}" to UserScreenPrompt.detail(it, p.words.isEmpty(), canAskVision && !it.blocked, zone) }
        }
        return Rendered(said, images, details, p.words)
    }

    /** In previous rounds, users said (both original and interjected): each line on the screen was explained by line. */
    suspend fun collapse(turns: List<Turn>): List<Turn> {
        if (turns.none { t -> UserScreenMessage.has(t.userText) || t.steers.any(UserScreenMessage::has) }) return turns
        turns.flatMap { listOf(it.userText) + it.steers }.flatMap { UserScreenMessage.parse(it).screens }.distinct().forEach { load(it) }
        fun one(text: String) = UserScreenPrompt.collapse(text, { cache[it] }, zone)
        return turns.map { t -> t.copy(userText = one(t.userText), steers = t.steers.map(::one)) }
    }

    /** When the answer includes a screen (ULTRON-PRO double-tapped the capsule when asking): Convert it into a piece of text, and to take a screenshot, use the replay tool. */
    suspend fun asText(raw: String): String {
        val r = render(raw) ?: return raw
        return (listOf(r.said) + r.details.map { it.second }).joinToString("\n\n")
    }

    private suspend fun load(id: String): UserScreen? = cache.getOrPut(id) { read { source?.screen(id) } }

    private inline fun <T> read(block: () -> T?): T? =
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
}
