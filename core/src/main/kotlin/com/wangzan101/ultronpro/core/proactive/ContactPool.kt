package com.wangzan101.ultronpro.core.proactive

import java.time.ZoneId
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Is the contact a person or a group (members of the group are not recorded separately). */
@Serializable
enum class ContactType(val wire: String) {
    @SerialName("person") Person("person"),
    @SerialName("group") Group("group");

    companion object {
        fun ofWire(s: String?): ContactType? = entries.firstOrNull { it.wire == s }
    }
}

/** Relationship with users (fixed types); groups also use these types (family groups, work groups, classmate groups). */
@Serializable
enum class ContactRelation(val wire: String) {
    @SerialName("family") Family("family"),
    /** Partners: The sensitive type of inference is only given when the "sensitive category" is open. */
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
 * A saved contact (a person or a group). [id] is calculated by [ContactIdentity], [name] is the latest available display name in the notification title,
 Neither * comes from the model; the model only votes for types and relationships. Votes are recorded by day: [typeVotes], [relationVotes] are the days on which each value was voted (the epoch day of the local date, in ascending order),
 * Only one vote is counted for the same value on the same day (ten messages in one day are also one vote). [days] Indicates the days on which it occurred. The original text of the message is not saved, nor is the number of messages per day saved.
 * [topics] is a connected subject, and id: is a mechanically linked one, not a model, by "notification of which topic is attributed to this session."
 * [userRelation] is set by the user himself and has always exceeded the number of votes.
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
    /** Sensitivity: Someone has voted for "partner" or the user has set up a partner. */
    val sensitive: Boolean get() = userRelation == ContactRelation.Partner || ContactRelation.Partner in relationVotes

    /** Type: The one with the most votes (if there are the same number, the most recent vote will be taken); if there are no votes, it will be an individual. */
    val type: ContactType
        get() = typeVotes.entries.maxWithOrNull(compareBy({ it.value.size }, { it.value.lastOrNull() ?: Long.MIN_VALUE }))?.key
            ?: ContactType.Person

    /**
     * Displayed relationship: Use it if it has been set by the user; otherwise, the one with the most votes will only be voted for at least [LearnTuning.RELATION_MIN_DAYS] different days.
     * And more than half of all the relationship votes (the "uncertain" votes are also included in the total) are shown, otherwise [ContactRelation.Unknown].
     */
    val relation: ContactRelation
        get() {
            userRelation?.let { return it }
            val total = relationVotes.values.sumOf { it.size }
            val top = relationVotes.entries.maxByOrNull { it.value.size } ?: return ContactRelation.Unknown
            return if (top.value.size >= LearnTuning.RELATION_MIN_DAYS && top.value.size * 2 > total) top.key else ContactRelation.Unknown
        }

    /** Whether the displayed relationship is set by the user (if not, it is just a guess). */
    val userSet: Boolean get() = userRelation != null

    /** Established if it appears on at least [LearnTuning.CONTACT_ESTABLISHED_DAYS] different days. */
    val established: Boolean get() = days.size >= LearnTuning.CONTACT_ESTABLISHED_DAYS

    /** Intensity: The number of different days it has occurred. */
    val strength: Double get() = days.size.toDouble()

    /** Retention: Same as topic, exp(-Δt / S), S = [LearnTuning.STABILITY_DAYS] days × (1 + intensity). */
    fun retention(nowMs: Long): Double {
        val dtDays = (nowMs - lastSeenMs).coerceAtLeast(0L).toDouble() / LearnTuning.DAY_MS
        return exp(-dtDays / (LearnTuning.STABILITY_DAYS * (1 + strength)))
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

/** The contact person's appearance: the other's display name, type and relationship ticket, date, theme; [blocked] is the identity of id (id only) after it has been deleted. */
@Serializable
data class ContactPoolData(
    val version: Int = 1,
    val contacts: List<ObservedContact> = emptyList(),
    val blocked: List<String> = emptyList(),
)

/** Classification of a verified contact: quote several notifications in this batch ([events] is a subscript), tell who sent them (type), and what relationship they have to the user. No name. */
data class ContactSignal(val events: List<Int>, val type: ContactType, val relation: ContactRelation)

/** The reason why the contact classification was discarded (for counting purposes, without content). */
enum class ContactDrop {
    /** [LearnTuning.CONTACTS_MAX] more. */
    OverLimit,
    /** It is not an object, or the type is not recognized / does not exist. */
    Malformed,
    /** If there are any quoted notification IDs that are not in this batch: do not need all of them (one record will be recorded once). */
    UnknownId,
    /** There is no valid notification id. */
    NoIds,
    /** "In summation of contacts and relationships" is closed (requests or time used). */
    Off,
    /** The referenced notification cannot calculate the identity, or the title cannot give a usable display name when seeing it for the first time. */
    NoIdentity,
    /** The user deleted the contact ( "not recorded"). */
    Blocked,
}

/**
 * Contact pool: pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine).
 * Who is a contact is determined by [ContactIdentity]. The model only gives votes for type and relationship; relationships are always guessed unless the user sets them himself.
 * The type (person or group) is calculated according to the writing method when the notification is clear ([LearnEvent.group], see [NoticeShapes]), and the model vote is only used when it is unclear.
 * Occasional sorting: use the summary results, or sort it out when opening the page ([maintain]).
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
     * Categorize a batch of contacts and use them in the pool. [events] is what this batch looks like now (the title is still there); the identity is calculated according to [strategy].
     * A notification of a category reference falls on several identities,Each identity is counted. The sensitive inference is closed.([allowSensitive] Yes false)The "partner" is not sure.
     * [topicsByEvent] is the topic to which each notification in this batch is assigned: a notification belonging to a certain contact, and its topic is connected to this contact (mechanically, not given by the model).
     *
     * A reply can only be recorded for one contact at most for one day, and each type and relationship can be voted for at most one time: when several classifications fall on the same identity, they are combined together and recorded in the notifications they refer to.
     * The day the latest one was sent. Therefore, a group that crosses midnight cannot make up the two days required to show a relationship based on one judgment. The date is the day when the notice is issued, not the day of judgment.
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
        // The title is the speaker, not the name of the session
        val ids = events.map { if (it.titleIsSpeaker) null else ContactIdentity.of(it.packageName, it.key, it.title, strategy) }
        // The id: notice that was written in the list of "no more records" may be in the old algorithm (with a notice key) and it is in the old algorithm, and now id is recorded.
        // Otherwise, if the algorithm is changed, the contacts deleted by the user will quietly come back.
        // The list is therefore longer and changed: to save it. Otherwise, the process will be restarted, the notification key will be changed, the old id will not match, and the deleted will be back
        var carried = false
        if (strategy != ContactIdStrategy.KeyAndTitle) events.forEachIndexed { i, e ->
            val now = ids[i]?.id ?: return@forEachIndexed
            if (now in blocked) return@forEachIndexed
            // Now there are contacts on id
            // Also in the list: Stay on the page, and no more moves, no more instructions. Users do not want it to be deleted again. Press the session name this time, and change the key will block it
            if (now in contacts) return@forEachIndexed
            val before = ContactIdentity.of(e.packageName, e.key, e.title, ContactIdStrategy.KeyAndTitle)?.id
            // Now, instead of adding one: the old one won't be needed anymore (now the id changed the notice buttons, and it's not gonna be used anymore)
            // One deletion occupies two positions in the list. When the list is full, changing one will squeeze out another one. Delete the ones that have not been replaced.
            if (before != null && before in blocked) { blocked.remove(before); block(now); carried = true }
        }
        // Show the last one of this session in this batch; the old one if not; the first one you can't remember
        fun nameOf(id: String): String? = events.indices.filter { ids[it]?.id == id }.sortedBy { events[it].postedAtMs }
            .mapNotNull { ids[it]?.name }.lastOrNull()
        val dropped = LinkedHashMap<ContactDrop, Int>()
        fun drop(d: ContactDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
        // The notice (subscript) that each identity was cited in this time, and the type and relationship of the person who was voted on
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
                // Whether it's a group or a person: the notice is written in a clear way (all the same), it's based on it, it's not a model; it's made in a model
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
        // The topic is linked to the contact: this batch of contact notifications, it's the subject of the contact
        for ((i, topicIds) in topicsByEvent) {
            val id = ids.getOrNull(i)?.id ?: continue
            val c = contacts[id] ?: continue
            val next = (c.topics - topicIds + topicIds).takeLast(LearnTuning.CONTACT_TOPICS)
            if (next != c.topics) { contacts[id] = c.copy(topics = next); changed = true }
        }
        return Applied(accepted, dropped, changed || carried)
    }

    /**
     * Organizing: Remove links pointing to topics that no longer exist (do not check when [liveTopics] is null: the topic pool is not read out); retain and discard links below [LearnTuning.FORGET_BELOW] (those that have been set by the user will not be discarded);
     * For more than [LearnTuning.CONTACT_CAP] times, the one with the lowest strength × retention will be lost (the relationship that the user has set up will also not be lost). Returns true if there are changes.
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

    /** The topic [from] was merged into [into] by the user: the one connected to it is changed to the one connected to it (remaining in the original position; if both are connected, only one is left). Returns true if there are changes. */
    fun remapTopic(from: String, into: String): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (from !in c.topics) continue
            contacts[c.id] = c.copy(topics = c.topics.map { if (it == from) into else it }.distinct())
            changed = true
        }
        return changed
    }

    /** The topic was deleted: it is no longer connected to the contact. Returns true if there are changes. */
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

    /** The user sets the relationship; null is returned to guess based on the number of votes. */
    fun setRelation(id: String, relation: ContactRelation?): Boolean {
        val c = contacts[id] ?: return false
        if (c.userRelation == relation) return false
        contacts[id] = c.copy(userRelation = relation)
        return true
    }

    /**
     * If the user deletes one: the same session will not be remembered again (only the ID will be remembered). When what is deleted is an item saved according to the previous algorithm (make up for the deletions that were not saved before),
     * Which ID it should be according to the current algorithm is also recorded - the ones with the same name will be merged into one ([adoptIdentities]), and it cannot be returned through the conversion method.
     */
    fun delete(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        val c = contacts.remove(id) ?: return false
        block(id)
        if (fromAnOlderStrategy(id)) ContactIdentity.ofStored(c.packageName, c.name, strategy)?.let(::block)
        return true
    }

    /**
     * The last time I wrote about the deletion ([id] was the contact person that was deleted at the time): it was still deleted; it was also "not recorded" when it was gone.
     * There is a problem: after changing the previous entry to the current identity ([adoptIdentities]), it is not saved, and the user deletes the changed one and it is not saved.
     * The process is gone - the file read out next time will still be the previous file, which does not have this ID. If you just skip it, then change the identity again, and the deleted ones will be back.
     * Returns true if changed.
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
     * Change the contacts saved according to the previous algorithm (with notification button) to the current identity ([strategy], only look at the session name): merge the contacts with the same name in the same App into one.
     * In the past, one more notification button was saved for the same group every time the notification key was changed. Here they are combined. Those that do not reflect the current identity (the name is empty) are left as they are, waiting for them to be forgotten.
     * When merging: the union of the dates, types and relationships that have occurred; the name, the relationship specified by the user uses the one that has appeared recently, if it has not been determined, use the other one;
     * The topic is kept in the same place (the most recent when the ceiling is exceeded).
     * Do nothing when you are already in your current identity. Returns true if there are changes. It should be adjusted after completing the remembered deletions (those deletions remember the previous ID).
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

    /** Clear all: it's a re-entry, not a "no more record" entry. */
    fun clear(): Boolean {
        if (contacts.isEmpty()) return false
        contacts.clear()
        return true
    }

    /** Clears a App: Also not to write "no more records". */
    fun clearApp(packageName: String): Boolean = contacts.values.removeAll { it.packageName == packageName }

    /**
     * The user has set up a “partner” ticket (which is not an extrapolation). The change is back to true.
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
        /** Several notifications referred to groups (or both as private conversations); the vague and inconsistent were null. */
        private fun knownType(groups: List<Boolean?>): ContactType? = when {
            groups.isEmpty() || groups.any { it == null } -> null
            groups.all { it == true } -> ContactType.Group
            groups.none { it == true } -> ContactType.Person
            else -> null
        }

        // The previous algorithm (key plus title, only this one was used in the released version) gave the id: its letters plus a hexadecimal hash. Character by character comparison, no regularization required
        private fun fromAnOlderStrategy(id: String): Boolean {
            val prefix = ContactIdStrategy.KeyAndTitle.prefix
            return id.length == prefix.length + NoticeDedup.ID_HEX && id.startsWith(prefix) &&
                id.drop(prefix.length).all { it in '0'..'9' || it in 'a'..'f' }
        }

        /** The two are actually the same contact: merged into one (see [adoptIdentities] for rules). The id and App are [a]. */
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
                // Keep the most recent when the ceiling is exceeded: the topic that is connected to both sides is counted in the place of the newer one
                topics = (older.topics - newer.topics.toSet() + newer.topics).distinct().takeLast(LearnTuning.CONTACT_TOPICS),
                userRelation = newer.userRelation ?: older.userRelation,
            )
        }

        private fun addDays(old: List<Long>, days: List<Long>): List<Long> =
            (old + days).toSortedSet().toList().takeLast(LearnTuning.CONTACT_DAYS)

        /** Only one vote is counted for one value per day: the vote is the day on which the vote was cast. */
        private fun <T> vote(votes: Map<T, List<Long>>, value: T, days: List<Long>): Map<T, List<Long>> {
            val out = LinkedHashMap(votes)
            out[value] = addDays(votes[value].orEmpty(), days)
            return out
        }
    }
}
