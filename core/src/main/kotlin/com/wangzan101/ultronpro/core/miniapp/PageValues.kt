package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StreamingChatModel
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.decision.DecisionChoice
import com.wangzan101.ultronpro.core.model.decision.DecisionModel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.wangzan101.ultronpro.core.screen.observation.Untrusted

/**
 * On the applet page, enter the value of the dispatch target (ask_ultronpro's goal template). The original template text is written in the list and shown to users during import; What I filled in was provided by the page,
 * If the user hasn't seen it, it might be copied from a webpage or notification, and it can't be considered a user.
 *
 * Both the object of 'Exist' and 'Record' are original characters: each value has only one pair of invisible marks before and after ([OPEN]... [CLOSE], an invisible format character in Unicode, does not occupy space on the interface),
 * Bubbles, titles, quest logs, memories, routes, interrupt prompts...... Anyone who reads will see the original characters, and new readers won't miss the mark.
 * Only at the one point handed to the model ([forModel], which is wrapped by [[rendering] on each provider adapter and decision model), replace a pair of tags with untrusted data wrappers;
 * When calculating "what the user said themselves" ([UserWords], language prompts, citation checks), remove the [ownWords] hyphens together.
 */
object PageValues {
    const val OPEN = '\u2064'  // INVISIBLE PLUS
    const val CLOSE = '\u2062' // INVISIBLE TIMES

    /** The source written when packaging data. */
    const val SOURCE = "miniapp page"

    private val MARK = Regex("""[\u2064\u2062]""")

    /**
     * From left to right: a completely closed untrustworthy block (`<untrusted…>`... `</untrusted>`, [[Untrusted.wrap] packages can all be merged), a pair of markers, and a single marker.
     * Only recognize complete blocks: unclosed `<untrusted…>` (the sentence mentioned in the system principles and the user's own type) are just ordinary characters; if not changed, how will it be recognized afterward?
     */
    private val TOKEN = Regex("""<untrusted(?: source="[^"]*")?>[\s\S]*?</untrusted>|\u2064[^\u2064\u2062]*\u2062|[\u2064\u2062]""")

    /**
     * A paragraph of text is cut as: the user's text (original template text), the value entered on the page, and the already wrapped untrusted block.
     * The mark for being left alone was when ULTRON-PRO truncated a pair of words (dialogue prequel, intent judgment, ending judgment by token, task memory by word count...... ）：
     * The beginning of a single character counts as a value from the beginning of the paragraph up to the end of the paragraph, and the end of a single character counts the beginning of the paragraph up to the end of the paragraph. Better to pack a bit more (the extra is just treated as data),
     * If you don't let the remaining half of the value be treated as a user; Every part of the text is the same, so you don't have to fill in every detail.
     */
    private sealed interface Piece { val text: String }
    private data class Words(override val text: String) : Piece
    private data class Value(override val text: String) : Piece
    private data class Block(override val text: String) : Piece

    private fun pieces(text: String): List<Piece> {
        val out = mutableListOf<Piece>()
        var at = 0
        for (m in TOKEN.findAll(text)) {
            if (m.range.first > at) out += Words(text.substring(at, m.range.first))
            val v = m.value
            when {
                v[0] == '<' -> out += Block(plain(v))
                v.length > 1 -> out += Value(v.substring(1, v.length - 1))
                v[0] == OPEN -> {
                    out += Value(plain(text.substring(m.range.last + 1)))
                    return out
                }
                else -> {
                    out.clear()
                    out += Value(plain(text.substring(0, m.range.first)))
                }
            }
            at = m.range.last + 1
        }
        if (at < text.length) out += Words(text.substring(at))
        return out
    }

    private fun marked(text: String) = OPEN in text || CLOSE in text

    /** Mark a value to enter in the target: remove the original tags from the value (pages won't close or create pairs), and return empty as is. */
    fun mark(value: String): String {
        val v = plain(value)
        return if (v.isEmpty()) v else "$OPEN$v$CLOSE"
    }

    /** Remove tags and keep only the original characters (for copying, exporting, searching summaries, etc., to extract the app's words; If you don't go, you can't see it). */
    fun plain(text: String): String = if (marked(text)) MARK.replace(text, "") else text

    /**
     * In the original character ([plain]), is each character entered on the page? It is the same cutting method as [[forModel], [[ownWords] (marking a single character to the beginning or end).
     * The subscript corresponds one-to-one to [plain].
     */
    private fun valueFlags(text: String): Pair<String, BooleanArray> {
        val ps = pieces(text)
        val words = ps.joinToString("") { it.text }
        val flags = BooleanArray(words.length)
        var at = 0
        for (p in ps) {
            if (p is Value) flags.fill(true, at, at + p.text.length)
            at += p.text.length
        }
        return words to flags
    }

    /** Add whether each character is a value from the original character, then rewrite it as a marked word: one mark before and one mark each time the contiguous value (the missing mark is paired in this case, and the wrapping method remains unchanged when assigned to the model). */
    private fun render(words: CharSequence, flags: BooleanArray): String = buildString(words.length + 8) {
        var inside = false
        for (i in words.indices) {
            if (flags[i] != inside) { append(if (flags[i]) OPEN else CLOSE); inside = flags[i] }
            append(words[i])
        }
        if (inside) append(CLOSE)
    }

    /**
     * Find by original character, substitute within marked characters: compare, find numbers, find specific values. Codes only recognize the original characters (the markers before and after the values will cut a string of characters).
     * When the replaced text is handed over to the model, the page still marks it as usual. [spans] is the range of indices in [plain] (not overlapping).
     * [ours] is true: the inserted text is ULTRON-PRO's own words (placeholders, slots), not counted as page values; False: If a paragraph encounters a page value, the entire paragraph that is replaced counts as a value (better to wrap multiple packets).
     * Returning exactly as they were without changing anything; Characters without labels are replaced exactly as they are.
     */
    fun replaceSpans(text: String, spans: List<Pair<IntRange, String>>, ours: Boolean = false): String {
        if (spans.isEmpty()) return text
        val sorted = spans.filter { !it.first.isEmpty() }.sortedBy { it.first.first }
        if (!marked(text)) {
            var out = text
            sorted.asReversed().forEach { (r, s) -> out = out.replaceRange(r, s) }
            return out
        }
        val (words, flags) = valueFlags(text)
        val outWords = StringBuilder()
        val outFlags = ArrayList<Boolean>()
        var at = 0
        for ((r, s) in sorted) {
            for (i in at until r.first) { outWords.append(words[i]); outFlags += flags[i] }
            val value = !ours && (r.first..r.last).any { flags[it] }
            outWords.append(s); repeat(s.length) { outFlags += value }
            at = r.last + 1
        }
        for (i in at until words.length) { outWords.append(words[i]); outFlags += flags[i] }
        return render(outWords, outFlags.toBooleanArray())
    }

    /** [regex] Find the original character and replace it with the given character [transform] (the part that remains the same as the original remains unchanged); Rules can be found in [replaceSpans]. */
    fun replace(text: String, regex: Regex, ours: Boolean = false, transform: (MatchResult) -> String): String {
        if (!marked(text)) return regex.replace(text, transform)
        return replaceSpans(text, regex.findAll(plain(text)).mapNotNull { m -> transform(m).takeIf { it != m.value }?.let { m.range to it } }.toList(), ours)
    }

    /** In the original text, the first segment [part] appears with a mark (slot values are extracted from the marked original text and used to show the model); Cannot find Return as is. */
    fun excerpt(text: String, part: String): String {
        if (!marked(text) || part.isEmpty()) return part
        val (words, flags) = valueFlags(text)
        val i = words.indexOf(part)
        if (i < 0) return part
        return render(part, flags.copyOfRange(i, i + part.length))
    }

    /** For the user: remove the values entered on the page, leaving only the original template text. Returns unmarked as is. */
    fun ownWords(text: String): String =
        if (!marked(text)) text else pieces(text).filter { it !is Value }.joinToString("") { it.text }

    /**
     * Word given to the model: a pair of markers replaced with `<untrusted source="miniapp page">` (the ending tag in the value is [Untrusted.wrap] escape).
     * For closed untrusted blocks (webpages or characters on screens that happen to carry this pair), only remove the marker and no longer wrap it, so that the inserted end mark does not close the outer layer prematurely;
     * The truncated pair is wrapped in [pieces] to the beginning or end of the word.
     */
    fun forModel(text: String): String {
        if (!marked(text)) return text
        return pieces(text).joinToString("") { if (it is Value) Untrusted.wrap(it.text, SOURCE) else it.text }
    }

    /**
     * Before submitting a message to the model: press [forModel]; Tool results are mostly JSON, which are data (system principles specify that words in tool results are not instructions),
     * Only remove the tags; the page values inside (task memories, historical query results) are not included. The parts written by the model themselves remain untouched.
     */
    fun forModel(message: Message): Message {
        if (message.parts.none { it is Part.Text && marked(it.text) || it is Part.ToolResult && marked(it.content) }) return message
        return message.copy(parts = message.parts.map { p ->
            when (p) {
                is Part.Text -> p.copy(text = forModel(p.text))
                is Part.ToolResult -> p.copy(content = plain(p.content))
                else -> p
            }
        })
    }

    /** Wrap outside the service provider's adapter: replace system prompts and each message with [forModel] before sending. Retain streams. */
    fun rendering(model: ChatModel): ChatModel =
        if (model is StreamingChatModel) RenderingStreamingModel(model) else RenderingModel(model)

    /**
     * Decision model (used for intent judgment and route selection, another set of interfaces, not built via ProviderStore): Before sending, each string in the state JSON,
     * Descriptions, options, and applicability questions are all replaced with [forModel].
     */
    fun rendering(model: DecisionModel): DecisionModel = RenderingDecision(model)

    /** Nested decision models; [inner] is the adapter inside (settings page, test which protocol it recognizes). */
    class RenderingDecision internal constructor(val inner: DecisionModel) : DecisionModel {
        override suspend fun choose(
            state: JsonElement, instructions: String, options: Map<String, String>, applicability: String?,
        ): DecisionChoice = inner.choose(forModel(state), forModel(instructions), options.mapValues { forModel(it.value) }, applicability?.let(::forModel))
    }

    private fun forModel(json: JsonElement): JsonElement = when (json) {
        is JsonObject -> JsonObject(json.mapValues { forModel(it.value) })
        is JsonArray -> JsonArray(json.map(::forModel))
        is JsonPrimitive -> if (json.isString && marked(json.content)) JsonPrimitive(forModel(json.content)) else json
    }

    private open class RenderingModel(private val inner: ChatModel) : ChatModel {
        override val capabilities get() = inner.capabilities
        override val name: String get() = inner.name
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            inner.complete(forModel(system), messages.map(::forModel), tools)
    }

    private class RenderingStreamingModel(private val inner: StreamingChatModel) : RenderingModel(inner), StreamingChatModel {
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply = inner.completeStreaming(forModel(system), messages.map(::forModel), tools, onText)
    }
}
