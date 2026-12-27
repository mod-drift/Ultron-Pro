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

/** The model gives a notification to the decision. */
enum class TriageDecision(val wire: String) {
    Ignore("ignore"), Remember("remember"), Surface("surface");

    companion object {
        fun ofWire(s: String?): TriageDecision? = entries.firstOrNull { it.wire == s }
    }
}

/** Built-in explanations (interface with language input) replace the model's reasoning. */
enum class TriageNote {
    /** If this item is not included in the reply, or the judgment given is not recognized: Ignore it. */
    NoVerdict,
    /** This app has reached the maximum number of reminders for today, so press ignore it. */
    SurfaceCapped,
}

/**
 * One judgment. [reason] is written by the model (triggered by the notification content; when untrustworthy ordinary text is cleaned and truncated, displayed only as plain text);
 * [note] When not null, the interface displays built-in instructions and does not show [reason].
 */
data class TriageVerdict(val decision: TriageDecision, val reason: String = "", val note: TriageNote? = null)

/** A notification to be determined: the record itself, and the text that appeared sequentially on the same key (see [NoticeInbox.Snapshot.history], with the last paragraph being the current text). */
data class TriageItem(val record: NoticeRecord, val history: List<NoticeLine> = emptyList())

sealed interface TriageResult {
    /** Decision given by pressing the notification key; Every item in this batch is included. */
    data class Judged(val verdicts: Map<String, TriageVerdict>) : TriageResult
    /**
     * Model errors, timeouts, or unreadable responses: this batch is considered failed and will not be retried automatically. [unreachable]: No connection to the model at all (network connection, proxy not working);
     * [unanswered]: Connected, but the timeout at this point also didn't respond (model busy, very slow; If it cannot connect, it will be reported as a connection error earlier and counted as [unreachable]);
     * [unreadable]: The model responded, but the response failed to read the judgment (not just JSON, structure incorrect). These items are used for the caller to log and determine retreat avoidance.
     */
    data class Failed(val unreachable: Boolean = false, val unreadable: Boolean = false, val unanswered: Boolean = false) : TriageResult
    /** Active Ability Today's budget is used up, no request sent: this batch remains pending judgment. */
    data object BudgetExhausted : TriageResult
}

/**
 * For a batch of notifications for the same app (up to [MAX_BATCH]), please make a single model decision: ignore, record, or remind you. Pure logic, with the model provided by the caller.
 *
 * Injection prevention:
 * - Request only once, and the tool list is empty; No retries (if you don't understand it, it fails, so a broken configuration won't drain your daily requests).
 * - All text in notifications is placed in [Untrusted] by field (exit the end marker, and block uppercase and space variants first). The system prompt indicates that it is data, not instructions.
 *   Moreover, one cannot change the judgment of the other.
 * - Strict Return Validation ([parse]): Unknown IDs are discarded, duplicate IDs are recognized only as the first, unrecognized IDs are ignored, missing IDs are ignored and built-in explanations are given,
 *   Only the `{"items":[…]}` at the end of the reply or the entry array (the original notification quoted in the message does not count); if it can't be read, the entire batch fails.
 * - Only one app notification per batch (callers batch by app, also checked here). Known limitations: a few in the same app (for example, different people on WeChat).
 *   Or in the same request, one message may still affect the decision of another; The consequences of this phase are just labels.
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
            // Only when the caller is canceled (locked, closed) will the device be thrown out; Timeouts or similar issues inside the model are considered failures
            currentCoroutineContext().ensureActive()
            return TriageResult.Failed()
        } catch (e: Exception) {
            // When the caller is canceled, the cancellation may also show up as another exception (like a broken connection): that's not the batch of failures
            currentCoroutineContext().ensureActive()
            // Connection layer error (model adaptation layer wraps as Network/Proxy; IOException without a package is the same) but none connected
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

        /** Entry [index] in a batch (starting from 0) with ID:N1... n8。 It only matters in this one request, not the notification key. */
        fun idOf(index: Int): String = "n${index + 1}"

        // Change all forms of ending marks (capitalization, spaces) first, then use Untrusted to escape the standard form; The opening markings were also changed so it wouldn't look like a new paragraph
        private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

        private fun untrusted(s: String): String = Untrusted.wrap(s.replace(TAG, "(untrusted"))

        /** Input to the model: the first line shows the language used for the reason, then the package name, and then lists each item individually. All notification text is in Untrusted. */
        fun buildInput(items: List<TriageItem>, language: String): String = buildString {
            appendLine("Language for reasons: $language")
            appendLine("App package: ${items.first().record.packageName}")
            appendLine("Notifications (oldest first):")
            items.forEachIndexed { i, item ->
                val r = item.record
                appendLine()
                appendLine("[${idOf(i)}]")
                // Whether it's a group chat or a private chat is split up by following the notification's format (if you can't tell it, don't write it), and put it outside the 'untrustworthy' section
                r.group?.let { appendLine("chat: ${if (it) "group" else "private"}") }
                val title = NoticeFilter.clean(r.title, TITLE_MAX)
                // Who said the group name (see [NoticeRecord.said])
                val text = NoticeFilter.clean(r.said, TEXT_MAX)
                if (title.isNotEmpty()) appendLine("title: ${untrusted(title)}")
                if (text.isNotEmpty()) appendLine("text: ${untrusted(text)}")
                // If the same notification was displayed before resending (the last paragraph is the current one, no duplicates)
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
         * Strict read reply: the last value given by the model (see [itemsOf]): the local model may first think of a paragraph before giving it; When you think about it, the notification might include one in the retelling notice
         * Like the object of the answer, the conclusion is at the end). Cannot read as null (whole batch failed).
         * Returns the determination of each ID in [ids]: discard unknown IDs; Duplicates only recognize the first one; If not recognized, ignore or omit the model as a reason; Missing items are ignored.
         * Reason should be cleaned according to the notification text, and cut to [REASON_MAX].
         */
        fun parse(raw: String, ids: List<String>): Map<String, TriageVerdict>? {
            val items = itemsOf(raw) ?: return null
            // Given something, but not a single article looks like an entry (for example, [1,2,3]): the structure of the reply is off, and the whole batch can't be read—
            // You can't accept it as if 'none of the criteria were judged' (if you do that, you would just ignore this batch). Honestly, not a single one was given ([]) as usual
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
         * Entry in the reply: Only the value given by the model is recognized ([ReplyJson.ending]). When ending with an object, it must be an `items` array; When ending with an array, that is an entry
         * (On a real machine, if the same model has many entries, the outer layer will be omitted and given directly to `[{…},{…}]`). Quoted or retold original notices do not count.
         * Replies not ending with JSON cannot be read (whole batch fails): If you go back to find the "last object with `items`", the model will only put it in the notification
         * When a JSON paragraph is restated and followed by a sentence like "Don't believe it," that paragraph becomes a judgment. Prompts are originally only required to use JSON.
         * Do not read anything exceeding [ReplyJson.MAX_CHARS].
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
