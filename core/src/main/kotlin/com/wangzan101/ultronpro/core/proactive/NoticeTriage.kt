package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelJson.field
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import com.wangzan101.ultronpro.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The model determines whether to give a notification. */
enum class TriageDecision(val wire: String) {
    Ignore("ignore"), Remember("remember"), Surface("surface");

    companion object {
        fun ofWire(s: String?): TriageDecision? = entries.firstOrNull { it.wire == s }
    }
}

/** Built-in description (the interface gives words according to language), instead of the reason written by the model. */
enum class TriageNote {
    /** If there is no such article in the reply, or the judgment given is that the reply is unknown: it will be ignored. */
    NoVerdict,
    /** The number of reminders for this app today has reached the upper limit. Press Ignore. */
    SurfaceCapped,
}

/**
 * One judgment. [reason] is written by the model (derived from the notification content, as untrustworthy ordinary text: it has been cleaned, truncated, and only displayed as plain text);
 * When [note] is not null, the interface displays built-in instructions and does not display [reason].
 */
data class TriageVerdict(val decision: TriageDecision, val reason: String = "", val note: TriageNote? = null)

/** A notification to be determined: the record itself, and the text displayed successively by the same key (see [NoticeInbox.Snapshot.history], the last paragraph is the current text). */
data class TriageItem(val record: NoticeRecord, val history: List<NoticeLine> = emptyList())

sealed interface TriageResult {
    /** The judgment given by pressing the notification key; every item in this batch has it. */
    data class Judged(val verdicts: Map<String, TriageVerdict>) : TriageResult
    /**
     * Model error, timeout or unreadable reply: This batch will be considered a failure and will not be automatically retried. [unreachable]: The model is not connected at all (the network is unreachable and the agent is unreachable);
     * [unanswered]: Connected, but there was no response after the timeout here (the model is busy and very slow; if it cannot be connected, it will be reported as a connection error earlier, so it is considered [unreachable]);
     * [unreadable]: The model responded, but the response cannot be read (not just JSON, the structure is wrong). These are used for the caller to record logs and set backoffs.
     */
    data class Failed(val unreachable: Boolean = false, val unreadable: Boolean = false, val unanswered: Boolean = false) : TriageResult
    /** The active capacity budget has been used up today and no request has been sent: this batch is still pending. */
    data object BudgetExhausted : TriageResult
}

/**
 * For a batch of notifications (up to [MAX_BATCH]) for the same App, please make a model judgment: ignore, note, and worth reminding. Purely logical, the model is given by the caller.
 *
 * Anti-injection:
 * - Only once is the list of tools empty; no retest (reading is a failure, so that the broken configurations run out of requests every day).
 * - The text in the notification must be enclosed in [Untrusted] according to the field (the closing tag is escaped, and the uppercase and lowercase and space variants are blocked first). The system prompt word indicates that it is data, not an instruction.
 * And one cannot change the judgment of the other.
 * - Reply to strict verification ([parse]): discard the unknown id, only recognize the first duplicate id, ignore the unrecognized id, ignore the missing id and give a built-in explanation.
 * Only recognize the `{"items":[…]}` or item array at the end of the reply (the original text of the notification quoted in the reply is not counted). If it cannot be read out, the entire batch will fail.
 * - Notifications for only one App per batch (caller batches by App, also checked here). Known limitations: several messages in the same App (such as different people in WeChat)
 * Still in the same request, one message may still affect the determination of another; the consequence at this stage is just a label.
 *
 * [language] is the language used for the reason (the English name of the interface language), written on the first line of input.
 */
class NoticeTriage(
    private val model: ChatModel,
    private val language: String,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    suspend fun triage(items: List<TriageItem>): TriageResult {
        require(items.isNotEmpty() && items.size <= MAX_BATCH) { "batch size ${items.size}" }
        require(items.map { it.record.packageName }.distinct().size == 1) { "one app per batch" }
        val ids = items.indices.map(::idOf)
        val input = buildInput(items, language)
        val messages = listOf(Message(Role.User, listOf(Part.Text(input)), Author.UltronPro))
        val reply = try {
            withTimeoutOrNull(timeoutMs) { model.complete(Prompts.role(PROMPT), messages, emptyList()) }
                ?: return TriageResult.Failed(unanswered = true)
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return TriageResult.BudgetExhausted
        } catch (e: CancellationException) {
            // Only when the caller was himself removed (lock, switch off); timeout within the model failed
            currentCoroutineContext().ensureActive()
            return TriageResult.Failed()
        } catch (e: Exception) {
            // When the caller is cancelled, the caller can also appear in another anomaly (such as broken connections): that is not the failure of this batch
            currentCoroutineContext().ensureActive()
            // Errors in connecting layers (models adapt layer will be packaged with Network 1KT Proxy; also without package IOException)
            return TriageResult.Failed(unreachable = e is ModelError.Network || e is ModelError.Proxy || e is java.io.IOException)
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        val byId = parse(text, ids) ?: return TriageResult.Failed(unreadable = true)
        return TriageResult.Judged(items.indices.associate { i -> items[i].record.key to byId.getValue(ids[i]) })
    }

    companion object {
        const val PROMPT = "notice_triage"
        const val TIMEOUT_MS = 30_000L
        const val MAX_BATCH = 8
        const val TITLE_MAX = 120
        const val TEXT_MAX = 300
        const val LINES_MAX = 5
        const val LINE_MAX = 200
        const val REASON_MAX = 120

        /** The id of [index] item (from 0) in the batch: n1…n8. It is only meaningful in this request, not the notification key. */
        fun idOf(index: Int): String = "n${index + 1}"

        // The writings (case, spaces) of the ending mark are changed first, then the standard Untrusted is converted; the opening mark is changed to avoid looking like a new paragraph
        private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

        private fun untrusted(s: String): String = Untrusted.wrap(s.replace(TAG, "(untrusted"))

        /** Input sent to the model: the first line is the language used for the reason, then the package name, and then listed one by one. The text in the notification is all in untrusted. */
        fun buildInput(items: List<TriageItem>, language: String): String = buildString {
            appendLine("Language for reasons: $language")
            appendLine("App package: ${items.first().record.packageName}")
            appendLine("Notifications (oldest first):")
            items.forEachIndexed { i, item ->
                val r = item.record
                appendLine()
                appendLine("[${idOf(i)}]")
                // Whether we're talking in private or in the form of a notice, it's written outside the untrustworthy piece
                r.group?.let { appendLine("chat: ${if (it) "group" else "private"}") }
                val title = NoticeFilter.clean(r.title, TITLE_MAX)
                // Who said the band was wearing it?
                val text = NoticeFilter.clean(r.said, TEXT_MAX)
                if (title.isNotEmpty()) appendLine("title: ${untrusted(title)}")
                if (text.isNotEmpty()) appendLine("text: ${untrusted(text)}")
                // The same paragraph, as indicated before the notification was reissued (the last paragraph is now, not repeated)
                val earlier = item.history.dropLast(1).takeLast(LINES_MAX)
                    .map { line -> NoticeFilter.clean(listOf(line.title, line.text).filter { it.isNotBlank() }.joinToString(": "), LINE_MAX) }
                    .filter { it.isNotEmpty() }
                if (earlier.isNotEmpty()) appendLine("earlier: ${untrusted(earlier.joinToString("\n") { "- $it" })}")
                val messages = r.messages.takeLast(LINES_MAX)
                    .map { m -> NoticeFilter.clean(listOfNotNull(m.sender, m.text).joinToString(": "), LINE_MAX) }
                    .filter { it.isNotEmpty() }
                if (messages.isNotEmpty()) appendLine("messages: ${untrusted(messages.joinToString("\n") { "- $it" })}")
            }
        }.trimEnd()

        /**
         * Strictly read the reply: the value last given by the model (see [itemsOf]: the local model may think about it for a while before giving it; there may be one in the notification when thinking about it)
         * Like an answer object, the conclusion is at the end). If it cannot be read, it will be null (the entire batch fails).
         * Return the judgment of each id in [ids]: discard the unknown id; only recognize the first one if it is repeated; ignore the unknown id and the reason for not bringing the model; ignore the missing id.
         * The reason is cleaned according to the notification text, and ends at [REASON_MAX].
         */
        fun parse(raw: String, ids: List<String>): Map<String, TriageVerdict>? {
            val items = itemsOf(raw) ?: return null
            // It's like giving something, not one item (e.g. [1,2,3]: The structure of the response is not right, the whole batch cannot read it --
            // We can't take it as "no one has been judged." And then this batch is ignored
            if (items.isNotEmpty() && items.none { it is JsonObject }) return null
            val out = LinkedHashMap<String, TriageVerdict>()
            for (e in items) {
                val o = e as? JsonObject ?: continue
                val idValue = o.field("id") as? JsonPrimitive ?: continue
                if (!idValue.isString) continue
                val id = idValue.content.trim()
                if (id !in ids || id in out) continue
                val decision = TriageDecision.ofWire((o.field("decision") as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase())
                out[id] = if (decision == null) {
                    TriageVerdict(TriageDecision.Ignore, note = TriageNote.NoVerdict)
                } else {
                    TriageVerdict(decision, NoticeFilter.clean((o.field("reason") as? JsonPrimitive)?.contentOrNull.orEmpty(), REASON_MAX))
                }
            }
            return ids.associateWith { id -> out[id] ?: TriageVerdict(TriageDecision.Ignore, note = TriageNote.NoVerdict) }
        }

        /**
         * Entries in the reply: Only recognize the last value given by the model ([ReplyJson.ending]). When it ends with an object it has to take the `items` array; when it ends with an array it has to be the items
         * (When the same model on the real machine has a large number of items, the outer layer will be omitted and directly given to `[{…},{…}]`). Quotations and retellings of the original text of the notice do not count.
         * Reply does not end with JSON (total failure): If this is the time to return to the "last object with `items`", the model is only the notification
         * The paragraph that was repeated in the JSON paragraph, and then the phrase "do not believe in it" became the verdict. The hint was originally for JSON.
         * Those exceeding [ReplyJson.MAX_CHARS] are not read.
         */
        private fun itemsOf(raw: String): JsonArray? {
            if (raw.length > ReplyJson.MAX_CHARS) return null
            return when (val end = ReplyJson.ending(ReplyJson.normalise(raw))) {
                is ReplyJson.Ending.Value -> when (val v = end.element) {
                    is JsonArray -> v
                    is JsonObject -> v.field("items") as? JsonArray
                    else -> null
                }
                ReplyJson.Ending.GaveUp, ReplyJson.Ending.None -> null
            }
        }
    }
}
