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

/** The reason why a summary in the reply was discarded (used for counting, does not contain content). */
enum class LearnDrop {
    /** More than [LearnTuning.SIGNALS_MAX]. */
    OverLimit,
    /** is not an object, or both topic and new have / neither. */
    Malformed,
    /** If there are any quoted notification IDs that are not in this batch: do not need all of them (one record will be recorded once). */
    UnknownId,
    /** There is no valid notification id. */
    NoIds,
    /** The referenced topic id is not given this time. */
    UnknownTopic,
    /** The type of new topic is unknown. */
    BadKind,
    /** The name of the new topic is empty. */
    BadLabel,
    /** The name cannot pass the sensitive information level. */
    Sensitive,
    /** The "sensitive inference" is closed, but the model gives the sensitive new subject. */
    SensitiveOff,
    /** Verified, but confiscated when used in the topic pool: the referenced topic was deleted on the way, or the sensitive class was closed when used (recorded by the caller). */
    NotApplied,
    /** The new topic is the name deleted by the user (recorded by the caller). */
    Blocked,
}

sealed interface LearnResult {
    /**
     * Understood; [signals] is verified (may be empty), [dropped] is the number of items that were dropped (according to reason).
     * [contacts] and [contactDropped] are the classification of contacts in the same reply (counted separately from the topic, if one side is broken, the other side will not be affected).
     */
    data class Learned(
        val signals: List<LearnSignal>,
        val dropped: Map<LearnDrop, Int>,
        val contacts: List<ContactSignal> = emptyList(),
        val contactDropped: Map<ContactDrop, Int> = emptyMap(),
    ) : LearnResult
    /**
     * Not summarized. [unreachable] is true: the model is not connected at all (the network is unreachable, the proxy is unreachable), and it has nothing to do with the content of this batch. This batch will be reserved for future release.
     * Otherwise, the model returned an error, timed out, or the reply could not be read: this batch will be discarded and will not be retried. In both cases, the caller stops for a while before sending the next batch.
     * [unreadable]: The model has responded, but the response cannot be read (not just JSON, the structure is wrong); it is only used for logging by the caller.
     */
    data class Failed(val unreachable: Boolean = false, val unreadable: Boolean = false) : LearnResult
    /** The active capacity budget has been used up today and no request has been sent: this batch is still waiting to be summarized. */
    data object BudgetExhausted : LearnResult
}

/** An existing topic for the model; [id] is the id in the pool (replaced with t1...t30 in the request). */
data class ExistingTopic(val id: String, val kind: TopicKind, val label: String)

/**
 * The short topics of interest, interest, interest, purchase and so forth are summarized in the same App notifications (up to [LearnTuning.BATCH_MAX]).
 * What the App recommends is based on its recommendation model’s judgment of the user: promotion and recommendation here are signals, not noise. Purely logical, the model is given by the caller.
 *
 * Anti-injection, same as [NoticeTriage]:
 * - Only requested once, the tool list is empty, timeout [LearnTuning.TIMEOUT_MS]; there is no retry here (the batch that is not connected to the model is retained by the caller, see [LearnResult.Failed]).
 * - The notification text and the name of the existing topic (which the model summarized from the untrusted text earlier) are all set in [Untrusted];
 *   The user's moves (on the light, off the cut) are what we see, written outside the untrustworthy piece.
 * - Strict reply verification ([parse]): only recognize this batch of notification IDs, the topic IDs given this time, and several fixed categories; new topic names are cleaned and truncated,
 * You need to pass [SensitiveFilter] (retain the website address and tracking number); the maximum number allowed is [LearnTuning.SIGNALS_MAX].
 * - Models can only quote or create new topics, and cannot be renamed, merged, or deleted; there is no App item in the reply. The name of the App under which the evidence is counted is determined by the caller.
 * App (or so on) is also summarized (the user does not want to choose it): the hint is only to take from the conversation what is talking about, and the message is not "what is talking about" 
 *   No one can use a name such as a private name or group of names as a reference to the fact that the user is not the right person to say, demand or order.
 * These two items cannot be checked by the machine (names are inseparable from common nouns) and only rely on prompt words; only those that can be checked literally (sensitive information such as login credentials) are blocked in [checkLabel].
 * - Contacts and relationships are also in the same request ([contactsAllowed]): the model can only give "the notifications are one person, /, a group of people, what is the relationship with the user"
 * No name is given; who and what a contact is called is calculated by [ContactIdentity] from the notification itself. Only certain types and relationships are recognized, with a maximum of [LearnTuning.CONTACTS_MAX].
 * Existing contacts and previous categories are not included in the request: each ticket is independent.
 */
class NoticeLearn(
    private val model: ChatModel,
    private val language: String,
    /** The "sensitive inference" is open: models can give health, finance, etc., but new topics are marked sensitive. All time-coded items are dropped. */
    private val sensitiveAllowed: Boolean = false,
    /** "Integration of contacts and relationships" is open: models can be classified for contact persons; requests when closed say no, and responses are dropped. */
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
            // Only when the caller was himself removed (lock, switch off); timeout within the model failed
            currentCoroutineContext().ensureActive()
            return LearnResult.Failed()
        } catch (e: Exception) {
            // When the caller is cancelled, the caller can also appear in another anomaly (such as broken connections): that is not the failure of this batch
            currentCoroutineContext().ensureActive()
            // Connections are not built (models are only on home networks, out of the house, etc.): requests are not there, the batch is fine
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

        /** Input sent to the model: the first line is the language used for the topic name, then the package name, existing topics, and various notifications; text from elsewhere is in untrusted. */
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
            // We'll write the pattern. It's outside the untrustworthy piece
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
                // Whether we're talking in private or in the form of a notice, it's written outside the untrustworthy piece
                e.group?.let { appendLine("chat: ${if (it) "group" else "private"}") }
                val title = NoticeFilter.clean(e.title, LearnTuning.TITLE_MAX)
                val text = NoticeFilter.clean(e.text, LearnTuning.TEXT_MAX)
                if (title.isNotEmpty()) appendLine("title: ${untrusted(title)}")
                if (text.isNotEmpty()) appendLine("text: ${untrusted(text)}")
            }
        }.trimEnd()

        /**
         * Strictly read the reply: the value last given by the model (see [itemsOf]; the model may think for a while before giving it).
         * Cannot be read as null (the entire batch fails). [eventCount] is the number of items in this batch (n1...); [topicIds] is the topic shown to the model this time (t1... corresponds to the id in the pool in sequence).
         * Each item is divided according to its fields: those with `topic` / `new` are topics, those with `type` / `relation` (without the first two) are contacts, regardless of which array it is in;
         * The upper limits on both sides are calculated separately. If the contact part is broken, you can still use the topic, and if the topic part is broken, you can still use the contact.
         */
        fun parse(
            raw: String,
            eventCount: Int,
            topicIds: List<String>,
            sensitiveAllowed: Boolean = false,
            contactsAllowed: Boolean = false,
        ): LearnResult.Learned? {
            val (signalItems, contactItems) = itemsOf(raw) ?: return null
            // Gives something, not one object (e.g. [1,2,3]): The structure of the response is not right, the whole batch cannot read it -- it cannot be taken as "nothing"
            if ((signalItems.isNotEmpty() || contactItems.isNotEmpty()) && (signalItems + contactItems).none { it is JsonObject }) return null
            val dropped = LinkedHashMap<LearnDrop, Int>()
            fun drop(d: LearnDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
            val out = ArrayList<LearnSignal>()
            signalItems.forEachIndexed { i, e ->
                if (i >= LearnTuning.SIGNALS_MAX) return@forEachIndexed drop(LearnDrop.OverLimit)
                val o = e as? JsonObject ?: return@forEachIndexed drop(LearnDrop.Malformed)
                // The subject and contact fields. They're not on any side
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
                    // The entire article, which is not known, cannot be taken as a non-plainted "sensitive" mark.
                    // It's in the new; it's on the outside floor, too. It's all marked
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

        /** Contact part: only recognize this batch of notification ids, fixed types (those you don’t know are discarded in their entirety) and relationships (those you don’t know are treated as uncertain); the names are not read at all. */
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
                // When the sensitive inferences are closed, the partner is not certain
                if (relation == ContactRelation.Partner && !sensitiveAllowed) relation = ContactRelation.Unknown
                out += ContactSignal(valid, type, relation)
            }
            return out to dropped
        }

        private fun wireOf(o: JsonObject, name: String): String? =
            (o.field(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase()

        /**
         * The subscripts of the notifications cited in this article and included in this batch (duplication removal). If there is an id that is not a string or is not in this batch, the entire id is omitted (returns null):
         * If there is one inconsistency in the basis, this conclusion cannot be believed - it is not just to discard the id that does not match and accept the conclusion. Sentences summarized in paragraphs are also not needed as whole sentences.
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
         * New topic name: Clean according to the notification text method; do not pass the sensitive information level (check the entire paragraph without truncation, truncation cannot be hidden);
         * Then cut to [LearnTuning.LABEL_MAX]; do not leave it empty.
         */
        fun checkLabel(raw: String): LabelCheck {
            val full = NoticeFilter.clean(raw, 1_000)
            if (full.isEmpty()) return LabelCheck.Bad(LearnDrop.BadLabel)
            if (LearnText.sensitive(full)) return LabelCheck.Bad(LearnDrop.Sensitive) // The main program, plus the login code, and all that other stuff
            val label = NoticeFilter.cap(full, LearnTuning.LABEL_MAX).trim()
            return if (label.isEmpty()) LabelCheck.Bad(LearnDrop.BadLabel) else LabelCheck.Ok(label)
        }

        private fun eventIndex(id: String, count: Int): Int? {
            if (!id.startsWith("n")) return null
            val n = id.substring(1).toIntOrNull() ?: return null
            // n1... nN is only standardised (n01 does not count)
            return (n - 1).takeIf { it in 0 until count && eventId(it) == id }
        }

        private fun present(o: JsonObject, name: String): Boolean = o.field(name).let { it != null && it !is JsonNull }

        /**
         * "Sensitivity" tag: does not write or write null is not marked; true / false acknowledges, and "true" / "false" is written as a string (this is done by models in some cases)
         * meaning is clear). Other writing methods (other strings, numbers, arrays, objects) are not recognized and null is returned.
         * On the strict side: true, written in string, if it's not marked, the sensitive type extrapolation is still unsensitive.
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

        /** With `topic` or `new` is the topic. */
        private fun signalShaped(o: JsonObject) = present(o, "topic") || present(o, "new")

        /** Those with `type` or `relation` and without `topic` / `new` are contacts. */
        private fun contactShaped(o: JsonObject) = !signalShaped(o) && (present(o, "type") || present(o, "relation"))

        /**
         * The items in the reply are divided into two piles: topics and contacts. Only recognize the last value given by the model ([ReplyJson.ending]):
         * - ends with an object: it must take `signals` and/or `contacts` arrays (neither can be read as arrays).
         * - Ending with an array: The same model sometimes omits the outer layer and directly gives `[{…},{…}]`; the inner layer is heaped by fields.
         * - The reply does not end with a JSON (whose batch failed): If this is the time to go back to the "last object with `signals`", the model says in the notification
         * When a piece of JSON is recited and followed by a sentence, the recited section will be regarded as the conclusion. The prompt word requirement is originally only for JSON.
         * Those exceeding [ReplyJson.MAX_CHARS] are not read. Several writing methods are divided into piles according to fields (see [signalShaped], [contactShaped]);
         * Those that do not look alike are left in the original pile and marked as bad by verification. Cannot be read as null.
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
