package com.wangzan101.ultronpro.core.proactive

import java.time.ZoneId
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Contacts are either individuals or groups (members in the group are not individually recorded). */
@Serializable
enum class ContactType(val wire: String) {
    @SerialName("person") Person("person"),
    @SerialName("group") Group("group");

    companion object {
        fun ofWire(s: String?): ContactType? = entries.firstOrNull { it.wire == s }
    }
}

/** Relationship with users (fixed types); Groups are also used in these types (family groups, work groups, classmate groups). */
@Serializable
enum class ContactRelation(val wire: String) {
    @SerialName("family") Family("family"),
    /** Partner: Considered sensitive inference, only when the "sensitive inference" is enabled can the model provide it. */
    @SerialName("partner") Partner("partner"),
    @SerialName("friend") Friend("friend"),
    @SerialName("colleague") Colleague("colleague"),
    @SerialName("classmate") Classmate("classmate"),
    @SerialName("other") Other("other"),
    @SerialName("unknown") Unknown("unknown");

    companion object {
        fun ofWire(s: String?): ContactRelation? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * A single contact (a person or a group) you have accumulated. [id] is calculated by [[ContactIdentity], [name] is the most recent usable display name in the notification title,
 * None of these come from models; The model only votes on types and relationships. Votes by Heaven: [typeVotes], [[relationVotes] are the days on which each value was voted (the epoch day of the local date, ascending order).
 * The same value on the same day counts as one vote (ten messages in one day count as one vote). [days] On which days did it appear? No original messages are stored, nor are the daily numbers sent.
 * [topics] is the linked topic ID: we mechanically linked it by clicking "which topic the notification for this session is assigned to," not provided by the model.
 * [userRelation] was set by the user themselves and consistently outnumbered the votes.
 */
@Serializable
data class ObservedContact(
    val id: String,
    val packageName: String,
    val name: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val typeVotes: Map<ContactType, List<Long>> = emptyMap(),
    val relationVotes: Map<ContactRelation, List<Long>> = emptyMap(),
    val days: List<Long> = emptyList(),
    val topics: List<String> = emptyList(),
    val userRelation: ContactRelation? = null,
) {
    /** Sensitivity: Someone has voted for 'Companion,' or the user has set themselves as a Companion. */
    val sensitive: Boolean get() = userRelation == ContactRelation.Partner || ContactRelation.Partner in relationVotes

    /** Type: The most voted (if the same is the same, the most recent votes are used); Be an individual before you have a ticket. */
    val type: ContactType
        get() = typeVotes.entries.maxWithOrNull(compareBy({ it.value.size }, { it.value.lastOrNull() ?: Long.MIN_VALUE }))?.key
            ?: ContactType.Person

    /**
     * Displayed relationships: If the user has set it, use it; Otherwise, the type with the most votes is only the one that has been voted for on at least [LearnTuning.RELATION_MIN_DAYS] different days,
     * and only after more than half of all related votes (votes with "uncertainty" counted in the total) will they be displayed; otherwise, it will be [ContactRelation.Unknown].
     */
    val relation: ContactRelation
        get() {
            userRelation?.let { return it }
            val total = relationVotes.values.sumOf { it.size }
            val top = relationVotes.entries.maxByOrNull { it.value.size } ?: return ContactRelation.Unknown
            return if (top.value.size >= LearnTuning.RELATION_MIN_DAYS && top.value.size * 2 > total) top.key else ContactRelation.Unknown
        }

    /** Are the displayed relationships user-defined (if not, then guessed). */
    val userSet: Boolean get() = userRelation != null

    /** It is considered established only if it appears on [LearnTuning.CONTACT_ESTABLISHED_DAYS] different days. */
    val established: Boolean get() = days.size >= LearnTuning.CONTACT_ESTABLISHED_DAYS

    /** Intensity: The number of days it has appeared. */
    val strength: Double get() = days.size.toDouble()

    /** Retention: Same as topics, exp(-Δt / S), S = [LearnTuning.STABILITY_DAYS] days × (1 + strength). */
    fun retention(nowMs: Long): Double {
        val dtDays = (nowMs - lastSeenMs).coerceAtLeast(0L).toDouble() / LearnTuning.DAY_MS
        return exp(-dtDays / (LearnTuning.STABILITY_DAYS * (1 + strength)))
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

/** How contacts place bets: others' display names, types, and relationships, tickets, dates, and related topics; [blocked] is the identity ID (only the ID) that will be deleted and "no longer recorded". */
@Serializable
data class ContactPoolData(
    val version: Int = 1,
    val contacts: List<ObservedContact> = emptyList(),
    val blocked: List<String> = emptyList(),
)

/** A verified contact categorization: quote several notifications from this batch ([events] is the subscript), specify who sent them (type), and what relationship they have with the user. No name. */
data class ContactSignal(val events: List<Int>, val type: ContactType, val relation: ContactRelation)

/** Reasons for contact classification loss (for counting, excluding content). */
enum class ContactDrop {
    /** Extra [LearnTuning.CONTACTS_MAX]. */
    OverLimit,
    /** Not an object, or the type is written as unknown/none. */
    Malformed,
    /** If the cited notification ID contains items not in this batch: do not do the entire notice (record each item at once). */
    UnknownId,
    /** No valid notification IDs are present. */
    NoIds,
    /** "Summary of contacts and relationships" is related (at request or when used). */
    Off,
    /** The cited notification cannot determine the identity, or the title does not provide a usable display name when first seen. */
    NoIdentity,
    /** The user deleted this contact ("No longer recorded"). */
    Blocked,
}

/**
 * Contact pool: pure logical, not thread-safe (used on the ProactiveRuntime serial coroutine).
 * Who is a contact is determined by [ContactIdentity]; the model only votes for types and relationships; Relationships are always guessed unless the user sets them themselves.
 * When the type (person or group) is clearly stated in the notification ([LearnEvent.group], see [NoticeShapes]), the model vote is only used when it cannot be clearly explained.
 * Occasional organization: Summarize results or organize when opening a page ([maintain]).
 */
class ContactPool(data: ContactPoolData = ContactPoolData()) {
    private val contacts = LinkedHashMap<String, ObservedContact>().apply { data.contacts.forEach { put(it.id, it) } }
    private val blocked = LinkedHashSet(data.blocked)

    fun data(): ContactPoolData = ContactPoolData(contacts = contacts.values.toList(), blocked = blocked.toList())

    fun all(): List<ObservedContact> = contacts.values.toList()

    operator fun get(id: String): ObservedContact? = contacts[id]

    val blockedCount: Int get() = blocked.size

    data class Applied(val accepted: Int, val dropped: Map<ContactDrop, Int>, val changed: Boolean)

    /**
     * Classify a batch of contacts into the pool. [events] This is what this batch looks like now (the title is still there); Status is calculated as [strategy].
     * A categorized citation notice falls on several identities, each receiving a vote. When "Sensitive Inference" is turned off ([allowSensitive] is false), the "Partner" is considered uncertain.
     * [topicsByEvent] is the topic assigned to each notification in this batch: a notification belonging to a certain contact, and its topic links to that contact (mechanical, not provided by the model).
     *
     * Each reply can be recorded for a maximum of one day per contact, and at most one vote per type and relationship: when several categories fall under the same identity, they are recorded together in the notification they reference
     * The day the latest post was posted. So a batch that passed midnight couldn't be made up of the two days needed to show the relationship with just one judgment. The date the notice is issued, not the day the judgment is made.
     */
    fun apply(
        events: List<LearnEvent>,
        signals: List<ContactSignal>,
        topicsByEvent: Map<Int, Set<String>>,
        nowMs: Long,
        zone: ZoneId,
        allowSensitive: Boolean = false,
        strategy: ContactIdStrategy = LearnTuning.CONTACT_ID,
    ): Applied {
        // If the title is 'Speaker', not a session name (in group chats without a session name), you can't identify which conversation: don't remember
        val ids = events.map { if (it.titleIsSpeaker) null else ContactIdentity.of(it.packageName, it.key, it.title, strategy) }
        // The "No More Recorded" list might still be the ID recorded using the previous algorithm (with notification keys): this notification is exactly the same as the previous algorithm, so the current ID is also included.
        // Otherwise, if you change the algorithm, the contacts deleted by users will quietly return
        // The list has become longer and is also considered a change: it needs to be saved. Otherwise, if the process restarts and the notification key changes, the old ID doesn't match, and the deleted one comes back
        var carried = false
        if (strategy != ContactIdStrategy.KeyAndTitle) events.forEachIndexed { i, e ->
            val now = ids[i]?.id ?: return@forEachIndexed
            if (now in blocked) return@forEachIndexed
            // Now the ID already has a contact (the one the user kept was replaced, or the notification key was replaced and then restored): No. If you bring it, it's already on the list
            // Back in the list: it stays on the page but never moves again, with no explanation. If the user doesn't want it, it can be deleted again. This time, pressing the conversation name to record it can block the switch even if you change the key
            if (now in contacts) return@forEachIndexed
            val before = ContactIdentity.of(e.packageName, e.key, e.title, ContactIdStrategy.KeyAndTitle)?.id
            // If you switch to the current ID, don't add another one: the old one won't be needed in the future (the current ID can be blocked even after changing the notification button). If you keep both,
            // A single delete takes up two spots on the list; when the list is full, replace one and squeeze out another deleted one that hasn't been replaced yet
            if (before != null && before in blocked) { blocked.remove(before); block(now); carried = true }
        }
        // Display the name using the most recent session in this batch; If not, use the old one; If you can't give it at first meeting, don't remember it
        fun nameOf(id: String): String? = events.indices.filter { ids[it]?.id == id }.sortedBy { events[it].postedAtMs }
            .mapNotNull { ids[it]?.name }.lastOrNull()
        val dropped = LinkedHashMap<ContactDrop, Int>()
        fun drop(d: ContactDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
        // This time, each notification (subscript) referenced by an identity is related to the type and relationship that was submitted
        class Cite {
            val cited = LinkedHashSet<Int>()
            val types = LinkedHashSet<ContactType>()
            val relations = LinkedHashSet<ContactRelation>()
        }
        val cites = LinkedHashMap<String, Cite>()
        var accepted = 0
        for (s in signals) {
            val cited = s.events.distinct().filter { it in events.indices }
            val relation = if (!allowSensitive && s.relation == ContactRelation.Partner) ContactRelation.Unknown else s.relation
            var used = false
            for ((id, idx) in cited.groupBy { ids[it]?.id }) {
                if (id == null) { drop(ContactDrop.NoIdentity); continue }
                if (id in blocked) { drop(ContactDrop.Blocked); continue }
                if (id !in contacts && nameOf(id) == null) { drop(ContactDrop.NoIdentity); continue }
                val c = cites.getOrPut(id) { Cite() }
                c.cited += idx
                // Is it a group or a person: the notification's way of writing is clearly defined (all references are the same) are counted according to it, not following the model; Only those who can't explain clearly are given by models
                c.types += knownType(idx.map { events[it].group }) ?: s.type
                c.relations += relation
                used = true
            }
            if (used) accepted++
        }
        var changed = false
        for ((id, cite) in cites) {
            val name = nameOf(id)
            val first = cite.cited.minOf { events[it].postedAtMs }.coerceAtMost(nowMs)
            val seen = cite.cited.maxOf { events[it].postedAtMs }.coerceAtMost(nowMs)
            val day = listOf(TopicPool.dayOf(seen, zone))
            val c = contacts[id] ?: ObservedContact(id, events[cite.cited.first()].packageName, name!!, firstSeenMs = first, lastSeenMs = seen)
            contacts[id] = c.copy(
                name = name ?: c.name,
                firstSeenMs = minOf(c.firstSeenMs, first),
                lastSeenMs = maxOf(c.lastSeenMs, seen),
                days = addDays(c.days, day),
                typeVotes = cite.types.fold(c.typeVotes) { votes, type -> vote(votes, type, day) },
                relationVotes = cite.relations.fold(c.relationVotes) { votes, relation -> vote(votes, relation, day) },
            )
            changed = true
        }
        // Topic linked to contact: Notifications from contacts in this batch belong to (currently in the pool) and are assigned to topics
        for ((i, topicIds) in topicsByEvent) {
            val id = ids.getOrNull(i)?.id ?: continue
            val c = contacts[id] ?: continue
            val next = (c.topics - topicIds + topicIds).takeLast(LearnTuning.CONTACT_TOPICS)
            if (next != c.topics) { contacts[id] = c.copy(topics = next); changed = true }
        }
        return Applied(accepted, dropped, changed || carried)
    }

    /**
     * Cleanup: Remove links pointing to non-existent topics ([liveTopics] does not check when null: topic pool not read); Retain those below [LearnTuning.FORGET_BELOW] and discard them (do not discard relationships set by the user);
     * When exceeding [LearnTuning.CONTACT_CAP] times, the lowest retention strength × (also does not lose user-set relationships). Returns true with changes.
     */
    fun maintain(nowMs: Long, liveTopics: Set<String>?): Boolean {
        var changed = liveTopics != null && forgetTopicsWhere { it !in liveTopics }
        val auto = contacts.values.filter { it.userRelation == null }
        auto.filter { it.retention(nowMs) < LearnTuning.FORGET_BELOW }.forEach { contacts.remove(it.id); changed = true }
        if (contacts.size > LearnTuning.CONTACT_CAP) {
            contacts.values.filter { it.userRelation == null }.sortedBy { it.score(nowMs) }
                .take(contacts.size - LearnTuning.CONTACT_CAP).forEach { contacts.remove(it.id); changed = true }
        }
        return changed
    }

    /** Topic [from] merged by user [into]: Linked to it changed to linked to that one (left in the original position; If both are connected, only one is retained). Returns true with changes. */
    fun remapTopic(from: String, into: String): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (from !in c.topics) continue
            contacts[c.id] = c.copy(topics = c.topics.map { if (it == from) into else it }.distinct())
            changed = true
        }
        return changed
    }

    /** Topic deleted: No longer linked to the contact. Returns true with changes. */
    fun forgetTopics(ids: Set<String>): Boolean = ids.isNotEmpty() && forgetTopicsWhere { it in ids }

    private fun forgetTopicsWhere(gone: (String) -> Boolean): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (c.topics.none(gone)) continue
            contacts[c.id] = c.copy(topics = c.topics.filterNot(gone))
            changed = true
        }
        return changed
    }

    /** User relationship setup; Null means to hand it back and guess by vote. */
    fun setRelation(id: String, relation: ContactRelation?): Boolean {
        val c = contacts[id] ?: return false
        if (c.userRelation == relation) return false
        contacts[id] = c.copy(userRelation = relation)
        return true
    }

    /**
     * User deletes one: the same session will no longer be remembered (only the ID) will be remembered. Deleting is a deleted entry saved according to the previous algorithm (making up for deleted items that were not saved before),
     * It records the ID it should use according to the current algorithm as well—the entries with the same name will be merged into one ([adoptIdentities]), so it can't be reverted by switching algorithms.
     */
    fun delete(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        val c = contacts.remove(id) ?: return false
        block(id)
        if (fromAnOlderStrategy(id)) ContactIdentity.ofStored(c.packageName, c.name, strategy)?.let(::block)
        return true
    }

    /**
     * Make a note for deletion ([id] is the contact who deleted it at the time): If it's still there, delete as usual; If you are no longer here, record [id] in the 'No longer recorded' section.
     * If it doesn't go away, it will happen: after changing the previous article to the current identity ([adoptIdentities]), it didn't save, and the user deleted the replaced entry, but it still didn't save.
     * The process is gone—next time it will still be the previous file, but it doesn't have this ID. If you just skip it, then change your identity again, and the deleted version will come back.
     * Returns true with changes.
     */
    fun forget(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        if (delete(id, strategy)) return true
        if (id in blocked) return false
        block(id)
        return true
    }

    private fun block(id: String) {
        blocked.remove(id)
        blocked += id
        while (blocked.size > LearnTuning.CONTACT_BLOCKED_CAP) blocked.remove(blocked.first())
    }

    /**
     * Replace contacts saved using the previous algorithm (with notification keys) with the current identity ([strategy], only looking at session names): merge the same names in the same app into a single entry.
     * Previously, every time the notification key was changed in the same group, an extra message was saved. Here, merge them back. The identity that does not appear (the name is empty) is left as is, waiting for it to fade away.
     * When merging: the dates, types, and relationships that appeared were merged and combined; For names and user-defined relationships, use the most recent one; if it hasn't been established, use the other one;
     * Keep all the topics in connection (keep the closest if you exceed the limit). The current identity is in 'No Longer Recorded' and is not retained.
     * He was already doing nothing in his current status. Returns true with changes. Proceed after completing the recorded deletions (those deletes are recorded with previous IDs).
     */
    fun adoptIdentities(strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        if (strategy != ContactIdStrategy.Title || contacts.keys.none(::fromAnOlderStrategy)) return false
        val out = LinkedHashMap<String, ObservedContact>()
        for (c in contacts.values) {
            val id = if (fromAnOlderStrategy(c.id)) ContactIdentity.ofStored(c.packageName, c.name, strategy) ?: c.id else c.id
            if (id in blocked) continue
            val moved = if (id == c.id) c else c.copy(id = id)
            out[id] = out[id]?.let { merge(it, moved) } ?: moved
        }
        contacts.clear()
        contacts.putAll(out)
        return true
    }

    /** Re-allow deleted contacts (all at once). */
    fun allowAgain(): Boolean {
        if (blocked.isEmpty()) return false
        blocked.clear()
        return true
    }

    /** Clear all: restart, not recorded in "No longer recorded." */
    fun clear(): Boolean {
        if (contacts.isEmpty()) return false
        contacts.clear()
        return true
    }

    /** Clearing an app: also not recorded in "No more recorded." */
    fun clearApp(packageName: String): Boolean = contacts.values.removeAll { it.packageName == packageName }

    /**
     * Turn off "sensitive inference" and choose delete: remove the "partner" vote (if the user sets it as inactive, that's not inference). Returns true with changes.
     */
    fun deleteSensitive(): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (ContactRelation.Partner !in c.relationVotes) continue
            contacts[c.id] = c.copy(relationVotes = c.relationVotes - ContactRelation.Partner)
            changed = true
        }
        return changed
    }

    companion object {
        /** The type when several notifications all say it's a group chat (or a private chat); If there are unclear or inconsistent parts, it is null. */
        private fun knownType(groups: List<Boolean?>): ContactType? = when {
            groups.isEmpty() || groups.any { it == null } -> null
            groups.all { it == true } -> ContactType.Group
            groups.none { it == true } -> ContactType.Person
            else -> null
        }

        // The previous algorithm (key plus title, which was the only used in the sent version) gave an id: its letter followed by a hexadecimal hash. Compare character by character, no regular usage
        private fun fromAnOlderStrategy(id: String): Boolean {
            val prefix = ContactIdStrategy.KeyAndTitle.prefix
            return id.length == prefix.length + NoticeDedup.ID_HEX && id.startsWith(prefix) &&
                id.drop(prefix.length).all { it in '0'..'9' || it in 'a'..'f' }
        }

        /** Two entries are actually the same contact: merged into one (see rules [adoptIdentities]). id and app are set to [a]. */
        private fun merge(a: ObservedContact, b: ObservedContact): ObservedContact {
            val (older, newer) = if (b.lastSeenMs >= a.lastSeenMs) a to b else b to a
            fun <K> votes(x: Map<K, List<Long>>, y: Map<K, List<Long>>): Map<K, List<Long>> =
                (x.keys + y.keys).associateWith { addDays(x[it].orEmpty(), y[it].orEmpty()) }
            return a.copy(
                name = newer.name,
                firstSeenMs = minOf(a.firstSeenMs, b.firstSeenMs),
                lastSeenMs = maxOf(a.lastSeenMs, b.lastSeenMs),
                typeVotes = votes(a.typeVotes, b.typeVotes),
                relationVotes = votes(a.relationVotes, b.relationVotes),
                days = addDays(a.days, b.days),
                // If exceeding the limit, keep the closest one: For topics connected on both sides, count according to the position in the newer link (same rules as regular refresh).
                topics = (older.topics - newer.topics.toSet() + newer.topics).distinct().takeLast(LearnTuning.CONTACT_TOPICS),
                userRelation = newer.userRelation ?: older.userRelation,
            )
        }

        private fun addDays(old: List<Long>, days: List<Long>): List<Long> =
            (old + days).toSortedSet().toList().takeLast(LearnTuning.CONTACT_DAYS)

        /** One value per day counts as one vote: a vote is the day you voted. */
        private fun <T> vote(votes: Map<T, List<Long>>, value: T, days: List<Long>): Map<T, List<Long>> {
            val out = LinkedHashMap(votes)
            out[value] = addDays(votes[value].orEmpty(), days)
            return out
        }
    }
}
