package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.learn.memory.SensitiveFilter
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** In the reply, one summary of the reason for the discarded content (for counting, not the content). */
enum class LearnDrop {
    /** Extra [LearnTuning.SIGNALS_MAX]. */
    OverLimit,
    /** Not an object, or both topic and new have or none at all. */
    Malformed,
    /** If the cited notification ID contains items not in this batch: do not do the entire notice (record each item at once). */
    UnknownId,
    /** No valid notification IDs are present. */
    NoIds,
    /** The topic ID cited was not given this time. */
    UnknownTopic,
    /** The types of new topics are not recognized. */
    BadKind,
    /** The name of the new topic is empty. */
    BadLabel,
    /** Names cannot pass sensitive information barriers. */
    Sensitive,
    /** "Sensitive inference" is closed, but the model has given a new topic marked as sensitive. */
    SensitiveOff,
    /** Verified, but confiscated when used in the topic pool: the cited topic was deleted midway, or the sensitive class was closed when used (noted by the caller). */
    NotApplied,
    /** The new topic is the name the user has deleted (recorded by the caller). */
    Blocked,
}

sealed interface LearnResult {
    /**
     * Understood; [signals] is checked (possibly empty), [dropped] is the number of discarded bars (by reason).
     * [contacts], [[contactDropped] are the categories of contacts in the same reply (counting them separately from the topic; if one side fails, the other doesn't affect the other).
     */
    data class Learned(
        val signals: List<LearnSignal>,
        val dropped: Map<LearnDrop, Int>,
        val contacts: List<ContactSignal> = emptyList(),
        val contactDropped: Map<ContactDrop, Int> = emptyMap(),
    ) : LearnResult
    /**
     * None were summed up or completed. [unreachable] is true: The model is not connected at all (network connection, proxy is off), unrelated to this batch of content, and will be saved for later release.
     * Otherwise, the model responds incorrectly, times out, or the reply is unreadable: this batch is discarded and will not be retried. Both types are paused by the caller for a period before sending the next batch.
     * [unreadable]: The model returns, but the reply does not read the result (not just JSON, structure incorrect); It's only for the caller to keep logs.
     */
    data class Failed(val unreachable: Boolean = false, val unreadable: Boolean = false) : LearnResult
    /** Active Ability Today's budget is used up, no requests made: this batch remains to be summarized as usual. */
    data object BudgetExhausted : LearnResult
}

/** An existing topic to show the model; [id] is the id in the pool (replace it with t1 in the request)... t30)。 */
data class ExistingTopic(val id: String, val kind: TopicKind, val label: String)

/**
 * From a batch of notifications in the same app (up to [[LearnTuning.BATCH_MAX] items), summarize short topics such as user interests, attention, and things they are buying.
 * What an app promotes is its recommendation model's judgment of the user: promotion and recommendation are signals here, not noise. Pure logic, with the model provided by the caller.
 *
 * Anti-injection, same as [NoticeTriage]:
 * - Request only once, tool list is empty, timeout [LearnTuning.TIMEOUT_MS]; No retry here (the batch not connected to the model is kept by the caller, see [LearnResult.Failed]).
 * - The notification text and the names of existing topics (which the model previously summarized from unreliable text) are all embedded in [Untrusted];
 *   User actions (clicks, crossouts) are what we see ourselves, written outside the untrustworthy section.
 * - Strict Response Validation ([parse]): Only the notification ID for this batch, the topic ID given this time, and several fixed types are recognized; New topic titles are cleaned and shortened,
 *   Approval must be [SensitiveFilter] (website and odd number retained); At most [LearnTuning.SIGNALS_MAX] entries.
 * - Models can only be referenced or new topics created; renaming, merging, or deletion are not allowed; There was no mention of the app in the reply; the evidence was determined by which app name it was.
 * - Chat apps (like WeChat) also summarize (if users don't want to, don't choose them): prompts can only be taken from conversations about "what they're talking about."
 *   The fact that others' statements, demands, or instructions to users are inappropriate for users; It is also forbidden to use personal or group names as topic titles.
 *   These two machines can't detect (names and common terms are inseparable), only prompt words; Only the sensitive information (such as login credentials) that can literally be checked is blocked in [checkLabel].
 * - Contacts and relationships are also in the same request ([contactsAllowed]): The model can only provide "These notifications are sent by one person or a group and have a relationship with the user."
 *   No name was given; Who is a contact and what is called, calculated by [ContactIdentity] from the notification itself. Only a few fixed types and relationships are recognized, with a maximum of [LearnTuning.CONTACTS_MAX] entries.
 *   Existing contacts and previous classifications are not included in the request: each ticket is independent.
 */
class NoticeLearn(
    private val model: ChatModel,
    private val language: String,
    /** "Sensitive Inference" enabled: the model can be assigned topics like health or finance, but new topics should be marked as sensitive. Anything marked with a closed hour mark is thrown away. */
    private val sensitiveAllowed: Boolean = false,
    /** "Summarizing Contacts and Relationships" is enabled: the model can categorize contacts; When locked up, say no in requests, and throw away in replies even if you give them. */
    private val contactsAllowed: Boolean = false,
    private val timeoutMs: Long = LearnTuning.TIMEOUT_MS,
) {
    suspend fun learn(packageName: String, events: List<LearnEvent>, existing: List<ExistingTopic>): LearnResult {
        require(events.isNotEmpty() && events.size <= LearnTuning.BATCH_MAX) { "batch size ${events.size}" }
        require(events.all { it.packageName == packageName }) { "one app per batch" }
        val shown = existing.take(LearnTuning.EXISTING_MAX)
        val input = buildInput(packageName, events, shown, language, sensitiveAllowed, contactsAllowed)
        val messages = listOf(Message(Role.User, listOf(Part.Text(input)), Author.UltronPro))
        val reply = try {
            withTimeoutOrNull(timeoutMs) { model.complete(Prompts.role(PROMPT), messages, emptyList()) }
                ?: return LearnResult.Failed()
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return LearnResult.BudgetExhausted
        } catch (e: CancellationException) {
            // Only when the caller is canceled (locked, closed) will the device be thrown out; Timeouts or similar issues inside the model are considered failures
            currentCoroutineContext().ensureActive()
            return LearnResult.Failed()
        } catch (e: Exception) {
            // When the caller is canceled, the cancellation may also show up as another exception (like a broken connection): that's not the batch of failures
            currentCoroutineContext().ensureActive()
            // Connections haven't been established (the model is only on the home network, out of the house, etc.): requests haven't reached the model, but this batch is fine
            return LearnResult.Failed(unreachable = e is ModelError.Network || e is ModelError.Proxy)
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        return parse(text, events.size, shown.map { it.id }, sensitiveAllowed, contactsAllowed) ?: LearnResult.Failed(unreadable = true)
    }

    companion object {
        const val PROMPT = "notice_learn"

        fun eventId(index: Int): String = "n${index + 1}"
        fun topicRef(index: Int): String = "t${index + 1}"

        private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

        private fun untrusted(s: String): String = Untrusted.wrap(s.replace(TAG, "(untrusted"))

        private fun outcomeWire(o: LearnOutcome) = when (o) {
            LearnOutcome.Opened -> "opened"
            LearnOutcome.Dismissed -> "dismissed"
            LearnOutcome.None -> "none"
        }

        /** Input to the model: the first line is the language used for the topic name, followed by the package name, existing topics, and each notification; Text from elsewhere is all in untrusted. */
        fun buildInput(
            packageName: String,
            events: List<LearnEvent>,
            existing: List<ExistingTopic>,
            language: String,
            sensitiveAllowed: Boolean = false,
            contactsAllowed: Boolean = false,
        ): String = buildString {
            appendLine("Language for labels: $language")
            appendLine("App package: $packageName")
            // The pattern is written by us, outside the untrustworthy block
            appendLine("Sensitive topics: ${if (sensitiveAllowed) "allowed" else "not allowed"}")
            appendLine("Contacts: ${if (contactsAllowed) "on" else "off"}")
            appendLine()
            if (existing.isEmpty()) {
                appendLine("Existing topics: none")
            } else {
                appendLine("Existing topics (cite one of these ids when it is about the same subject):")
                existing.forEachIndexed { i, t ->
                    appendLine("[${topicRef(i)}] kind: ${t.kind.wire}, label: ${untrusted(NoticeFilter.clean(t.label, LearnTuning.LABEL_MAX))}")
                }
            }
            appendLine()
            appendLine("Notifications (oldest first):")
            events.forEachIndexed { i, e ->
                appendLine()
                appendLine("[${eventId(i)}] user action: ${outcomeWire(e.outcome)}")
                // Whether it's a group chat or a private chat is split up by following the notification's format (if you can't tell it, don't write it), and put it outside the 'untrustworthy' section
                e.group?.let { appendLine("chat: ${if (it) "group" else "private"}") }
                val title = NoticeFilter.clean(e.title, LearnTuning.TITLE_MAX)
                val text = NoticeFilter.clean(e.text, LearnTuning.TEXT_MAX)
                if (title.isNotEmpty()) appendLine("title: ${untrusted(title)}")
                if (text.isNotEmpty()) appendLine("text: ${untrusted(text)}")
            }
        }.trimEnd()

        /**
         * Strict read reply: the last value given by the model (see [itemsOf]); The model might first come up with a paragraph before giving it).
         * Cannot read as null (whole batch failed). [eventCount] How many entries are there in this batch (n1...); [[topicIds] This is the topic shown to the model this time (t1... The IDs in the corresponding pools in turn).
         * Each item is categorized by its field: if there is `topic` / [`new`] it is a topic; if it has `type` / `relation` (and not the previous two) it is a contact, regardless of which array it belongs to;
         * The upper limits for each side are calculated separately. Even if the contact part is broken, you still use the topic; if the topic part breaks, you still use the contact person.
         */
        fun parse(
            raw: String,
            eventCount: Int,
            topicIds: List<String>,
            sensitiveAllowed: Boolean = false,
            contactsAllowed: Boolean = false,
        ): LearnResult.Learned? {
            val (signalItems, contactItems) = itemsOf(raw) ?: return null
            // If you give something but don't have a target (like [1,2,3]): the structure of the reply is off, and the whole batch can't be read—you can't just accept it as 'nothing was summarized.'
            if ((signalItems.isNotEmpty() || contactItems.isNotEmpty()) && (signalItems + contactItems).none { it is JsonObject }) return null
            val dropped = LinkedHashMap<LearnDrop, Int>()
            fun drop(d: LearnDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
            val out = ArrayList<LearnSignal>()
            signalItems.forEachIndexed { i, e ->
                if (i >= LearnTuning.SIGNALS_MAX) return@forEachIndexed drop(LearnDrop.OverLimit)
                val o = e as? JsonObject ?: return@forEachIndexed drop(LearnDrop.Malformed)
                // Both the topic and contact fields are included; neither side counts
                if (present(o, "type") || present(o, "relation")) return@forEachIndexed drop(LearnDrop.Malformed)
                val valid = idsOf(o, eventCount) ?: return@forEachIndexed drop(LearnDrop.UnknownId)
                if (valid.isEmpty()) return@forEachIndexed drop(LearnDrop.NoIds)
                val topic = o.field("topic")
                val new = o.field("new")
                val hasTopic = topic != null && topic !is JsonNull
                val hasNew = new != null && new !is JsonNull
                if (hasTopic == hasNew) return@forEachIndexed drop(LearnDrop.Malformed)
                if (hasTopic) {
                    val ref = (topic as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                    val index = topicIds.indices.firstOrNull { topicRef(it) == ref } ?: return@forEachIndexed drop(LearnDrop.UnknownTopic)
                    out += LearnSignal(valid, topicId = topicIds[index])
                } else {
                    val n = new as? JsonObject ?: return@forEachIndexed drop(LearnDrop.Malformed)
                    val kind = TopicKind.ofWire((n.field("kind") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase())
                        ?: return@forEachIndexed drop(LearnDrop.BadKind)
                    // Don't accept a whole tag if you don't recognize it: you can't treat a 'sensitive' tag you can't understand as if it's not a label.
                    // Should be written inside new; The outer layer (next to ids) is also recognized; any part marked counts as marked
                    val inner = flag(n.field("sensitive")) ?: return@forEachIndexed drop(LearnDrop.Malformed)
                    val outer = flag(o.field("sensitive")) ?: return@forEachIndexed drop(LearnDrop.Malformed)
                    val sensitive = inner || outer
                    if (sensitive && !sensitiveAllowed) return@forEachIndexed drop(LearnDrop.SensitiveOff)
                    val rawLabel = (n.field("label") as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                    when (val r = checkLabel(rawLabel)) {
                        is LabelCheck.Ok -> out += LearnSignal(valid, newKind = kind, newLabel = r.label, sensitive = sensitive)
                        is LabelCheck.Bad -> drop(r.why)
                    }
                }
            }
            val (contacts, contactDropped) = parseContacts(contactItems, eventCount, sensitiveAllowed, contactsAllowed)
            return LearnResult.Learned(out, dropped, contacts, contactDropped)
        }

        /** The contact persons section: only recognize the notification ID of this batch, fixed type (if unknown, the entire message is lost), and the relationship (if unknown, the notification is uncertain); Names are all unpronounced. */
        private fun parseContacts(
            items: List<JsonElement>,
            eventCount: Int,
            sensitiveAllowed: Boolean,
            contactsAllowed: Boolean,
        ): Pair<List<ContactSignal>, Map<ContactDrop, Int>> {
            val dropped = LinkedHashMap<ContactDrop, Int>()
            fun drop(d: ContactDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
            if (!contactsAllowed) {
                items.forEach { _ -> drop(ContactDrop.Off) }
                return emptyList<ContactSignal>() to dropped
            }
            val out = ArrayList<ContactSignal>()
            items.forEachIndexed { i, e ->
                if (i >= LearnTuning.CONTACTS_MAX) return@forEachIndexed drop(ContactDrop.OverLimit)
                val o = e as? JsonObject ?: return@forEachIndexed drop(ContactDrop.Malformed)
                val valid = idsOf(o, eventCount) ?: return@forEachIndexed drop(ContactDrop.UnknownId)
                if (valid.isEmpty()) return@forEachIndexed drop(ContactDrop.NoIds)
                val type = ContactType.ofWire(wireOf(o, "type")) ?: return@forEachIndexed drop(ContactDrop.Malformed)
                var relation = ContactRelation.ofWire(wireOf(o, "relation")) ?: ContactRelation.Unknown
                // When "sensitive inference" is closed, "partner" is uncertain
                if (relation == ContactRelation.Partner && !sensitiveAllowed) relation = ContactRelation.Unknown
                out += ContactSignal(valid, type, relation)
            }
            return out to dropped
        }

        private fun wireOf(o: JsonObject, name: String): String? =
            (o.field(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase()

        /**
         * This citation and some notices in this batch are subscripted (deduplicated). If there is an ID that is not a string or is not from this batch, do not use the entire line (returns null):
         * If there is a mismatch in the evidence, that conclusion cannot be trusted—it is not just about discarding the mismatched ID and accepting the conclusion as is. Sentences summarized in paragraphs are also omitted as whole sentences.
         */
        private fun idsOf(o: JsonObject, eventCount: Int): List<Int>? {
            val indices = (o.field("ids") as? JsonArray).orEmpty()
                .map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.let { id -> eventIndex(id, eventCount) } }
            if (indices.any { it == null }) return null
            return indices.filterNotNull().distinct()
        }

        sealed interface LabelCheck {
            data class Ok(val label: String) : LabelCheck
            data class Bad(val why: LearnDrop) : LabelCheck
        }

        /**
         * New topic title: Clean according to the method used in the notification text; Don't do it if you can't get past sensitive information (check whole sections that haven't been truncated; truncation can't be hidden);
         * then cut to [LearnTuning.LABEL_MAX]; No empty ones.
         */
        fun checkLabel(raw: String): LabelCheck {
            val full = NoticeFilter.clean(raw, 1_000)
            if (full.isEmpty()) return LabelCheck.Bad(LearnDrop.BadLabel)
            if (LearnText.sensitive(full)) return LabelCheck.Bad(LearnDrop.Sensitive) // The main program stage is called the login code, with other names
            val label = NoticeFilter.cap(full, LearnTuning.LABEL_MAX).trim()
            return if (label.isEmpty()) LabelCheck.Bad(LearnDrop.BadLabel) else LabelCheck.Ok(label)
        }

        private fun eventIndex(id: String, count: Int): Int? {
            if (!id.startsWith("n")) return null
            val n = id.substring(1).toIntOrNull() ?: return null
            // Only recognize n1... Standard notation of nN (n01 does not count)
            return (n - 1).takeIf { it in 0 until count && eventId(it) == id }
        }

        private fun present(o: JsonObject, name: String): Boolean = o.field(name).let { it != null && it !is JsonNull }

        /**
         * "Sensitive" tags: No marking, writing null means no marking; JSON true / false is recognized as well, and "true" / "false" written as a string is also recognized (some models write it this way,
         * The meaning is clear). Other syntax (strings, numbers, arrays, objects) cannot be recognized and returns null.
         * Leaning toward the stricter side: if written as a string with "true," if treated as unmarked, the "sensitive inference" will still be accepted and stored as insensitive.
         */
        private fun flag(e: JsonElement?): Boolean? = when {
            e == null || e is JsonNull -> false
            e is JsonPrimitive -> when (e.content.trim().lowercase()) {
                "true" -> true
                "false" -> false
                else -> null
            }
            else -> null
        }

        /** Topics marked with `topic` or `new` are topics. */
        private fun signalShaped(o: JsonObject) = present(o, "topic") || present(o, "new")

        /** Contacts with `type` or [`relation` but without `topic` / `new` are the contacts. */
        private fun contactShaped(o: JsonObject) = !signalShaped(o) && (present(o, "type") || present(o, "relation"))

        /**
         * The entries in the replies are divided into two piles: topics and contacts. Only the last value given by the model ([ReplyJson.ending]):
         * - End with an object: it must include an array of `signals` and/or `contacts` (neither of which is an array to be read).
         * - End with array: sometimes the same model omits the outer layer and gives `[{…},{…}]`; Inside, the fields are heaped.
         * - Replies not ending with JSON cannot be read (whole batch fails): If you go back to find the "last object with `signals`", the model will write the notification accordingly
         *   When a JSON paraphrase is restated and followed by a sentence, that paragraph is treated as a conclusion. Prompts are originally only required to use JSON.
         * Do not read anything exceeding [ReplyJson.MAX_CHARS]. In several types, they are grouped by field (see [signalShaped], [[contactShaped]);
         * None of the two were left in the original pile, and the checkmark became corrupted. Cannot be read as null.
         */
        private fun itemsOf(raw: String): Pair<List<JsonElement>, List<JsonElement>>? {
            if (raw.length > ReplyJson.MAX_CHARS) return null
            val text = ReplyJson.normalise(raw)
            val (sig, con) = when (val end = ReplyJson.ending(text)) {
                is ReplyJson.Ending.Value -> when (val v = end.element) {
                    is JsonArray -> v.filterNot { it is JsonObject && contactShaped(it) } to v.filter { it is JsonObject && contactShaped(it) }
                    is JsonObject -> {
                        val s = v.field("signals") as? JsonArray
                        val c = v.field("contacts") as? JsonArray
                        if (s == null && c == null) return null
                        s.orEmpty().toList() to c.orEmpty().toList()
                    }
                    else -> return null
                }
                ReplyJson.Ending.GaveUp, ReplyJson.Ending.None -> return null
            }
            val sigItems = sig.filterNot { it is JsonObject && contactShaped(it) } + con.filter { it is JsonObject && signalShaped(it) }
            val conItems = con.filterNot { it is JsonObject && signalShaped(it) } + sig.filter { it is JsonObject && contactShaped(it) }
            return sigItems to conItems
        }
    }
}
