package com.wangzan101.ultronpro.core.proactive

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Types of topics (fixed types; The model is completely ignored. */
@Serializable
enum class TopicKind(val wire: String) {
    /** Topics that seem interesting. */
    @SerialName("interest") Interest("interest"),
    /** Accounts, authors, and channels you follow. */
    @SerialName("follow") Follow("follow"),
    /** Looking at things you want to buy. */
    @SerialName("shopping") Shopping("shopping"),
    /** Services and subscriptions in use. */
    @SerialName("service") Service("service"),
    /** Recurring personal matters (express delivery, commuting, bills) are categorized only without amount, tracking number, or address. */
    @SerialName("routine") Routine("routine");

    companion object {
        fun ofWire(s: String?): TopicKind? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * A topic that has been gathered together. [label] is a phrase (cleaned, validated) summarized from untrusted notification text, and is only displayed as ordinary text.
 * [evidence]: App package name → On which days (local date epoch day, ascending) this app verified it; Evidence is calculated as "App × days," not by item.
 * The app is always the package name we give ourselves, not from the model. [opened], [[dismissed] are notifications that users have clicked or crossed out that were assigned to this category.
 * No original text of the notice is kept.
 */
@Serializable
data class ObservedTopic(
    val id: String,
    val kind: TopicKind,
    val label: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val evidence: Map<String, List<Long>> = emptyMap(),
    val opened: Int = 0,
    val dismissed: Int = 0,
    /** Sensitive inferences (health, finance, religion, politics, sexual orientation): only available when users enable "sensitive inferences." */
    val sensitive: Boolean = false,
) {
    /** There are several different "App × days." */
    val evidenceCount: Int get() = evidence.values.sumOf { it.size }

    /** It appeared on several different days (regardless of the app). */
    val days: Int get() = evidence.values.flatten().toSet().size

    /** Several apps have confirmed this. */
    val apps: Int get() = evidence.size

    /** It is considered established only if it appears on [LearnTuning.ESTABLISHED_DAYS] different days; It's still uncertain if it only appears in one day. */
    val established: Boolean get() = days >= LearnTuning.ESTABLISHED_DAYS

    /** Strength: Number of pieces of evidence, add one point for opening, deduct one point for crossed out, not less than 0. */
    val strength: Double
        get() = (evidenceCount + LearnTuning.OPENED_BONUS * opened - LearnTuning.DISMISSED_PENALTY * dismissed).coerceAtLeast(0.0)

    /** Retention: exp(-Δt / S), where Δt is how long it has been since the last occurrence, S = [LearnTuning.STABILITY_DAYS] days × (1 + intensity). */
    fun retention(nowMs: Long): Double {
        val dtDays = (nowMs - lastSeenMs).coerceAtLeast(0L).toDouble() / LearnTuning.DAY_MS
        return exp(-dtDays / (LearnTuning.STABILITY_DAYS * (1 + strength)))
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

/**
 * The topic pool looks like a transaction: only the topic name, type, count, and time. [blocked] is the fingerprint of the user's deleted topic name that is "no longer recorded."
 * (See [TopicPool.fingerprint]: fingerprints only, no names). [merged] is the fingerprint of the topic name merged by the user→ the ID of the topic merged in
 * (See [TopicPool.merge]; Again, only fingerprints).
 */
@Serializable
data class TopicPoolData(
    val version: Int = 1,
    val topics: List<ObservedTopic> = emptyList(),
    val blocked: List<String> = emptyList(),
    val merged: Map<String, String> = emptyMap(),
)

/** A checked summary: Reference an existing topic ([topicId]), or create a new one ([newKind] + [[newLabel]). [events] is the subscript in this batch. There is no such item. */
data class LearnSignal(
    val events: List<Int>,
    val topicId: String? = null,
    val newKind: TopicKind? = null,
    val newLabel: String? = null,
    /** The model marks sensitive new topics. */
    val sensitive: Boolean = false,
)

/**
 * Topic pool: pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine).
 * The model can only "add a topic" or "cite a topic"; renaming, merging, and deleting can only be done by the user. The only exception is intentional retention: new topics raised by the model are marked as sensitive,
 * When sharing the same name as an existing one, the existing one is also marked as sensitive (it only gets stricter, not relaxed; Earlier missed bids can be made up like this).
 * Occasional organization: Organize every time you use the summary results or open a page ([maintain]).
 *
 * Topics deleted by users are no longer learned: fingerprints are recorded by the user's name, and new topics with the same name (regardless of which type) are not accepted.
 * Recognizing only by name: no one can stop the other way of saying it. "Clear everything," "delete a certain app," "delete sensitive ones," and what you forget over time are all different things—don't remember them.
 *
 * After merging a topic into another ([merge]), the merged name is recorded as an alias: after the model, a new topic with this name is created, counting as the referenced and merged topic.
 * "No longer recorded" and aliases are two decisions made under the same name; the subsequent arithmetic: when merging a name, remove it from "no longer recorded"; When deleting a topic,
 * Its name and the name that was added to it are recorded as "no longer recorded" (the user deleted the merged one; those names should not be relearned by using aliases).
 *
 * The topic ID is random ([randomId]), not a sequence number: the number will be changed after "a new topic started but not saved" or "the pool can't read it, so start over from empty."
 * Send again, and the topics linked to the contact and the topics remembered in the event will only recognize the ID, linking to unrelated topics.
 */
class TopicPool(data: TopicPoolData = TopicPoolData(), private val newId: () -> String = ::randomId) {
    private val topics = LinkedHashMap<String, ObservedTopic>().apply { data.topics.forEach { put(it.id, it) } }
    private val blocked = LinkedHashSet(data.blocked)
    /** The fingerprint of the topic name merged → the ID of the topic being merged in. Topics that are missing (forgotten, cleared) don't count; when saving or recognizing names, only look at those still there. */
    private val aliases = LinkedHashMap(data.merged)
    /** The topic ID merged in this process → the ID merged in: at the moment of merging, the request in progress references the merged one. No disk placement (requests do not cross processes). */
    private val moved = HashMap<String, String>()

    fun data(): TopicPoolData =
        TopicPoolData(topics = topics.values.toList(), blocked = blocked.toList(), merged = aliases.filterValues { it in topics })

    /** There are several topics that users delete and no longer record. */
    val blockedCount: Int get() = blocked.size

    fun all(): List<ObservedTopic> = topics.values.toList()

    operator fun get(id: String): ObservedTopic? = topics[id]

    /**
     * The existing topics shown to the model number [limit] and are retained by intensity × from highest to lowest: first, those verified by [packageName] (this batch of apps), accounting for up to two-thirds of the total;
     * The remaining slots go to the strongest among the rest (regardless of the app; If it doesn't occupy its own spot, it also belongs to this side).
     * The model can only reference what it can see: when the pool has far more topics than [limit], and you only select by strength, the topics previously launched by the app are probably not included.
     * If it pushes the same thing again, the model can only come up with a similar explanation. Most of the same app still promotes those themes, so first give it its own;
     * But not all of them: apps with lots of topics (like chat apps) shouldn't squeeze out all the strong topics from other apps—the same topic will come from other apps.
     */
    fun strongest(
        nowMs: Long,
        limit: Int = LearnTuning.EXISTING_MAX,
        includeSensitive: Boolean = false,
        packageName: String? = null,
    ): List<ObservedTopic> {
        val byScore = topics.values.filter { includeSensitive || !it.sensitive }.sortedByDescending { it.score(nowMs) }
        val own = if (packageName == null) emptyList() else byScore.filter { packageName in it.evidence }.take(limit * 2 / 3)
        val ownIds = own.mapTo(HashSet()) { it.id }
        return own + byScore.filter { it.id !in ownIds }.take(limit - own.size)
    }

    /** Use statistics after the last result. [byEvent]: The topic ID to which the subscript → of this batch is assigned. [[blocked]: Some newly created topics were deleted by users, and a few were confiscated. */
    data class Applied(val byEvent: Map<Int, Set<String>>, val applied: Int, val missing: Int, val blocked: Int = 0)

    /**
     * Summarize a batch and apply it to Chishang. [packageName] is the app for this batch (a batch we divided ourselves), and the evidence is only recorded under its name.
     * If the cited topic is deleted by the user during the request, it will be discarded and not revived; If the user merges it into another, it counts as the reference one.
     * New topics and existing ones of the same type or name (capitalization, full half-width, spaces not counted) are considered citations; If there is no duplicate name, and the name has been merged by the user (regardless of the type), it counts as the reference merged in;
     * None of these are accepted, but the name was deleted by the user (regardless of which one it was originally).
     * The same notification counts as opening or crossing out the same topic only once.
     *
     * Evidence that a single reply to a topic can be remembered for at most a day: when several summaries fall on the same topic, they are grouped together and recorded in the notification they referenced on the day the latest one was posted.
     * So the group that crossed midnight (unlocked in the morning and received last night and this morning) can't let a single judgment make the topic "established." The date the notice is issued, not the day the judgment is made.
     */
    fun apply(
        packageName: String,
        events: List<LearnEvent>,
        signals: List<LearnSignal>,
        nowMs: Long,
        zone: ZoneId,
        allowSensitive: Boolean = false,
    ): Applied {
        // This time, each topic is referenced in the notification (subscript), and whether any are marked as sensitive
        val cites = LinkedHashMap<String, LinkedHashSet<Int>>()
        val flagged = HashSet<String>()
        var applied = 0
        var missing = 0
        var refused = 0
        for (s in signals) {
            val cited = s.events.distinct().filter { it in events.indices }
            if (cited.isEmpty()) continue
            // When "Sensitive Inference" is turned off: new topics marked as sensitive are not accepted, and existing sensitive topics are not supported by evidence (using the switch that uses the result at the moment).
            if (!allowSensitive && s.sensitive) { missing++; continue }
            val id = when {
                s.topicId != null -> (moved[s.topicId] ?: s.topicId).takeIf { it in topics }
                // First, recognize existing topics with the same name (keep them as usual), then recognize users and names that have been dropped; Only when creating a new name can you see if the user has deleted it
                s.newKind != null && s.newLabel != null -> findSame(s.newKind, s.newLabel)?.id
                    ?: aliases[fingerprint(s.newLabel)]?.takeIf { it in topics }
                    ?: if (fingerprint(s.newLabel) in blocked) { refused++; continue } else create(s.newKind, s.newLabel, s.sensitive, nowMs)
                else -> null
            }
            if (id == null || (!allowSensitive && topics.getValue(id).sensitive)) { missing++; continue }
            cites.getOrPut(id) { LinkedHashSet() } += cited
            if (s.sensitive) flagged += id
            applied++
        }
        val byEvent = HashMap<Int, MutableSet<String>>()
        for ((id, cited) in cites) {
            val t = topics.getValue(id)
            val seen = cited.maxOf { events[it].postedAtMs }.coerceAtMost(nowMs)
            topics[id] = t.copy(
                evidence = addDays(t.evidence, packageName, listOf(dayOf(seen, zone))),
                lastSeenMs = maxOf(t.lastSeenMs, seen),
                opened = t.opened + cited.count { events[it].outcome == LearnOutcome.Opened },
                dismissed = t.dismissed + cited.count { events[it].outcome == LearnOutcome.Dismissed },
                sensitive = t.sensitive || id in flagged,
            )
            cited.forEach { byEvent.getOrPut(it) { HashSet() } += id }
        }
        maintain(nowMs)
        // No more pointing to topics discarded during organization
        return Applied(byEvent.mapValues { (_, ids) -> ids.filterTo(HashSet()) { it in topics } }, applied, missing, refused)
    }

    /**
     * Notifications that have been summarized are only clicked or crossed out later: added to the topic they are assigned to. Returns true with changes.
     * "Sensitive Inference" means that when closed ([allowSensitive] is false), the sensitive topic remains unchanged: closed means no more additions are added.
     */
    fun addOutcome(ids: Set<String>, outcome: LearnOutcome, allowSensitive: Boolean = false): Boolean {
        var changed = false
        for (id in ids) {
            val t = topics[id] ?: continue
            if (t.sensitive && !allowSensitive) continue
            topics[id] = when (outcome) {
                LearnOutcome.Opened -> t.copy(opened = t.opened + 1)
                LearnOutcome.Dismissed -> t.copy(dismissed = t.dismissed + 1)
                LearnOutcome.None -> continue
            }
            changed = true
        }
        return changed
    }

    /** Sort: Keep items below [[0]]] and discard them; When exceeding [[LearnTuning.POOL_CAP] times, lose the lowest strength × retain the lowest. Returns the lost ID. */
    fun maintain(nowMs: Long): Set<String> {
        val dropped = HashSet<String>()
        topics.values.filter { it.retention(nowMs) < LearnTuning.FORGET_BELOW }.forEach { dropped += it.id }
        dropped.forEach(topics::remove)
        if (topics.size > LearnTuning.POOL_CAP) {
            topics.values.sortedBy { it.score(nowMs) }.take(topics.size - LearnTuning.POOL_CAP).forEach {
                dropped += it.id
                topics.remove(it.id)
            }
        }
        return dropped
    }

    /** User deletes one: Topics with the same name are no longer remembered (only the fingerprint of the name); The names that have entered it are the same. */
    fun delete(id: String): Boolean {
        val t = topics.remove(id) ?: return false
        // Its own name is placed last (when the list is full, the earliest one is dropped first).
        val names = aliases.filterValues { it == id }.keys + fingerprint(t.label)
        for (f in names) {
            // This name is no longer someone's alias (the same applies to other topics that have been merged before: decisions made later count).
            aliases.remove(f)
            blocked.remove(f)
            blocked += f
        }
        while (blocked.size > LearnTuning.TOPIC_BLOCKED_CAP) blocked.remove(blocked.first())
        return true
    }

    /**
     * The user adds [fromId] to [intoId]: the two are actually the same thing (the model is rephrased and started anew). After merging, only [intoId] remains, with names and types using it:
     * Evidence is grouped together under "App × days" (only one copy counts if both apps appear on the same day and both sides), and the number of times you have clicked and crossed out adds up (if both sides have counted for the same notification, you will count one more time).
     * If you can't tell them apart, don't pay attention), and if one is sensitive, even if it's sensitive (it only gets stricter), take the earliest and the most recent times each to take the opposite side.
     * [fromId] is recorded as an alias (see class notes); The name of the previously parallel [fromId] then changed to refer to [intoId].
     * If two are the same or one is no longer present (the page shows how it was earlier), doing nothing returns false. Can't separate: There is no reverse operation.
     */
    fun merge(fromId: String, intoId: String): Boolean {
        if (fromId == intoId) return false
        val from = topics[fromId] ?: return false
        val into = topics[intoId] ?: return false
        topics.remove(fromId)
        val union = LinkedHashMap<String, List<Long>>()
        for (pkg in into.evidence.keys + from.evidence.keys) {
            union[pkg] = (into.evidence[pkg].orEmpty() + from.evidence[pkg].orEmpty()).toSortedSet().toList().takeLast(LearnTuning.DAYS_PER_APP)
        }
        // Apps have added to those that have appeared recently
        val kept = union.entries.sortedByDescending { it.value.lastOrNull() ?: Long.MIN_VALUE }.take(LearnTuning.APPS_PER_TOPIC).map { it.key }.toSet()
        topics[intoId] = into.copy(
            firstSeenMs = minOf(into.firstSeenMs, from.firstSeenMs),
            lastSeenMs = maxOf(into.lastSeenMs, from.lastSeenMs),
            evidence = union.filterKeys { it in kept },
            opened = into.opened + from.opened,
            dismissed = into.dismissed + from.dismissed,
            sensitive = into.sensitive || from.sensitive,
        )
        // Delete aliases that are already missing the topic at this moment; Previously, the 'from from combination' was changed to 'into'
        aliases.values.removeAll { it != fromId && it !in topics }
        aliases.replaceAll { _, id -> if (id == fromId) intoId else id }
        val f = fingerprint(from.label)
        aliases.remove(f)
        aliases[f] = intoId
        blocked.remove(f)
        while (aliases.size > LearnTuning.TOPIC_MERGED_CAP) aliases.remove(aliases.keys.first())
        moved.replaceAll { _, id -> if (id == fromId) intoId else id }
        moved[fromId] = intoId
        return true
    }

    /** Re-allow deleted topics (all at once). */
    fun allowAgain(): Boolean {
        if (blocked.isEmpty()) return false
        blocked.clear()
        return true
    }

    /** Clear all: means starting over, without recording 'no longer recorded' (keep what is already remembered); And the names that have fallen are no longer remembered. */
    fun clear() {
        topics.clear()
        aliases.clear()
        moved.clear()
    }

    /** Delete all sensitive topics (the user turned off "Sensitive Class Inference" and selected delete). Returns the deleted ID. */
    fun deleteSensitive(): Set<String> {
        val ids = topics.values.filter { it.sensitive }.map { it.id }.toSet()
        ids.forEach(topics::remove)
        return ids
    }

    /** Remove all evidence from an app; Therefore, the topic without evidence is deleted. Returns the deleted topic ID. */
    fun clearApp(packageName: String): Set<String> {
        val dropped = HashSet<String>()
        for (t in topics.values.toList()) {
            if (packageName !in t.evidence) continue
            val left = t.evidence - packageName
            if (left.isEmpty()) {
                topics.remove(t.id)
                dropped += t.id
            } else {
                topics[t.id] = t.copy(evidence = left)
            }
        }
        return dropped
    }

    private fun findSame(kind: TopicKind, label: String): ObservedTopic? {
        val n = normalize(label)
        return topics.values.firstOrNull { it.kind == kind && normalize(it.label) == n }
    }

    private fun create(kind: TopicKind, label: String, sensitive: Boolean, nowMs: Long): String {
        var id = newId()
        while (id in topics) id = newId()
        topics[id] = ObservedTopic(id, kind, label, firstSeenMs = nowMs, lastSeenMs = nowMs, sensitive = sensitive)
        return id
    }

    companion object {
        /** The new topic's ID:`k` plus 12 random hexadecimal digits. */
        fun randomId(): String = "k" + UUID.randomUUID().toString().replace("-", "").take(12)

        private val SPACES = Regex("[\\s\\p{Z}\\u200B\\uFEFF]+")

        /** Topic name fingerprint: counted by the name after [normalize], regardless of type. Keep it but not the name: Things deleted by users shouldn't be left as is. */
        fun fingerprint(label: String): String = NoticeDedup.idOf("topic:" + normalize(label))

        /**
         * When "merging," list other topics for users to choose from: names that look like [of] are placed first (the more of the same two adjacent characters, the more they come forward; Most of the people who want to merge are those with similar statements,
         * When there are many topics, you shouldn't have to start over; other topics should be retained × strength in order of high to low.
         */
        fun mergeCandidates(of: ObservedTopic, all: List<ObservedTopic>, nowMs: Long): List<ObservedTopic> {
            val pairs = pairsOf(of.label)
            return all.filter { it.id != of.id }
                .sortedWith(compareByDescending<ObservedTopic> { t -> pairsOf(t.label).count { it in pairs } }.thenByDescending { it.score(nowMs) })
        }

        private fun pairsOf(label: String): Set<String> = normalize(label).windowed(2).toSet()

        /** Compare topic names as: full half-width, compatible with unified characters, case-indiscriminate, and no spaces. */
        fun normalize(label: String): String =
            SPACES.replace(Normalizer.normalize(label, Normalizer.Form.NFKC).lowercase(Locale.ROOT), "")

        fun dayOf(ms: Long, zone: ZoneId): Long = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay()

        /** Add the number of days for this app (deduplicated, ascending, keep only the most recent [LearnTuning.DAYS_PER_APP]); There are many apps, and the ones that haven't appeared in the longest time have been lost. */
        internal fun addDays(evidence: Map<String, List<Long>>, packageName: String, days: List<Long>): Map<String, List<Long>> {
            val merged = (evidence[packageName].orEmpty() + days).toSortedSet().toList().takeLast(LearnTuning.DAYS_PER_APP)
            val out = LinkedHashMap(evidence)
            out[packageName] = merged
            while (out.size > LearnTuning.APPS_PER_TOPIC) {
                val stalest = out.entries.filter { it.key != packageName }.minByOrNull { it.value.lastOrNull() ?: Long.MIN_VALUE } ?: break
                out.remove(stalest.key)
            }
            return out
        }
    }
}
