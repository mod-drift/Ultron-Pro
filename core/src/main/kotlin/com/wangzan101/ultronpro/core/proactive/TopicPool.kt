package com.wangzan101.ultronpro.core.proactive

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Types of topics (fixed types; models will not recognize others). */
@Serializable
enum class TopicKind(val wire: String) {
    /** Topics that seem interesting. */
    @SerialName("interest") Interest("interest"),
    /** Followed accounts, authors, channels. */
    @SerialName("follow") Follow("follow"),
    /** What you are looking at and want to buy. */
    @SerialName("shopping") Shopping("shopping"),
    /** Services and subscriptions in use. */
    @SerialName("service") Service("service"),
    /** Recurring personal matters (express delivery, commuting, bills), only by category, excluding amount, order number, and address. */
    @SerialName("routine") Routine("routine");

    companion object {
        fun ofWire(s: String?): TopicKind? = entries.firstOrNull { it.wire == s }
    }
}

/**
 *A topic saved up. [label] is a phrase summarized by the model from the untrusted notification text (cleaned and verified), and is only displayed as ordinary text.
 * [evidence]: App package name This App has been certified on a few days (the local date's calendar, ascending order); the evidence is based on App x days, not a bar.
 * App is always the package name of the batch given by ourselves, not from the model. [opened] and [dismissed] are the notifications that the user has clicked or crossed out and are classified here.
 * No original notification text is saved.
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
    /** Sensitive types of inference (health, finance, religion, politics, sexual orientation): Only if the user opens the "sensitive category of inference" is there? */
    val sensitive: Boolean = false,
) {
    /** There are several different "App x Days" */
    val evidenceCount: Int get() = evidence.values.sumOf { it.size }

    /** Appeared on several different days (regardless of which app). */
    val days: Int get() = evidence.values.flatten().toSet().size

    /** Several apps have verified this. */
    val apps: Int get() = evidence.size

    /** It is considered established if it appears on at least [LearnTuning.ESTABLISHED_DAYS] different days; it is not certain if it appears on only one day. */
    val established: Boolean get() = days >= LearnTuning.ESTABLISHED_DAYS

    /** Strength: The number of evidence copies, add one point if you click on it, and subtract one point if you cross it out, not less than 0. */
    val strength: Double
        get() = (evidenceCount + LearnTuning.OPENED_BONUS * opened - LearnTuning.DISMISSED_PENALTY * dismissed).coerceAtLeast(0.0)

    /** Retention: exp(-Δt / S), Δt is how long it has been since the last occurrence, S = [LearnTuning.STABILITY_DAYS] days × (1 + intensity). */
    fun retention(nowMs: Long): Double {
        val dtDays = (nowMs - lastSeenMs).coerceAtLeast(0L).toDouble() / LearnTuning.DAY_MS
        return exp(-dtDays / (LearnTuning.STABILITY_DAYS * (1 + strength)))
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

/**
 * The way the topic pool is dropped: only the subject name, type, count and time. [blocked] is the fingerprint of the topic name "No more recorded" after the user has deleted it
 * (See [TopicPool.fingerprint]: only fingerprint, no name). [merged] is the fingerprint of the topic name that the user merged → the id of the merged topic
 * (see [TopicPool.merge]; also fingerprint only).
 */
@Serializable
data class TopicPoolData(
    val version: Int = 1,
    val topics: List<ObservedTopic> = emptyList(),
    val blocked: List<String> = emptyList(),
    val merged: Map<String, String> = emptyMap(),
)

/** A verified summary: reference an existing topic ([topicId]), or create a new one ([newKind] + [newLabel]). [events] is the subscript in this batch. There is no App. */
data class LearnSignal(
    val events: List<Int>,
    val topicId: String? = null,
    val newKind: TopicKind? = null,
    val newLabel: String? = null,
    /** The model is marked with a new sensitive topic. */
    val sensitive: Boolean = false,
)

/**
 * Topic pool: pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine).
 * The only exception is to add a new topic to the model, or to quote a topic, and to change, merge, delete it
 * When it has the same name as an existing one, the existing one will also be marked as sensitive (it will only become stricter, not relaxed; the ones that were missed earlier can be made up in this way).
 * Occasional sorting: Sort it out every time you use the summary results or open that page ([maintain]).
 *
 * Topics deleted by the user alone will no longer be learned back: write down the fingerprint of its name, and new topics with the same name (no matter which category it is classified into) will not be accepted after the model is created.
 * The only way to say it is by name: it's not enough to say it. It's different to "clean up" "clean up some TK-0KT" "leave sensitive" and forget it for a long time.
 *
 * After the user merges one topic into another ([merge]), the merged name is recorded as an alias: if the model creates a new topic with this name later, it will be counted as the one that is referenced and incorporated.
 * The two decisions on "no more records" and aliases are the same name, and the calculations are: when you drop a name, you take it out of "no more records" and when you delete a topic, you can see the name in the next page
 * Its name, and the names that it has entered, are all written in "no more records" (the user deletes the one that is good, and those names should not be taken back by another name).
 *
 * The subject of id is random, not a serial number that follows: the serial number will be added after "new subject, but not left on" "the pool can't read it, it's empty"
 * Send it again, but the topics connected to the contact and the topics recorded in the event only recognize the ID, and will be connected to irrelevant topics.
 */
class TopicPool(data: TopicPoolData = TopicPoolData(), private val newId: () -> String = ::randomId) {
    private val topics = LinkedHashMap<String, ObservedTopic>().apply { data.topics.forEach { put(it.id, it) } }
    private val blocked = LinkedHashSet(data.blocked)
    /** Fingerprint of merged topic name → ID of merged topic. If the topic pointed at has disappeared (forgotten, cleared), it will not count. When saving or recognizing names, only the ones that are still there will be looked at. */
    private val aliases = LinkedHashMap(data.merged)
    /** The merged topic id in this process → the merged id: the request in progress at the moment of merging still refers to the merged one. Not placed on disk (requests will not cross processes). */
    private val moved = HashMap<String, String>()

    fun data(): TopicPoolData =
        TopicPoolData(topics = topics.values.toList(), blocked = blocked.toList(), merged = aliases.filterValues { it in topics })

    /** There are several topics that are no longer recorded after the user deletes them. */
    val blockedCount: Int get() = blocked.size

    fun all(): List<ObservedTopic> = topics.values.toList()

    operator fun get(id: String): ObservedTopic? = topics[id]

    /**
     * There are [limit] existing topics for the model to see, and they are selected from high to low according to intensity × retention: first, those verified by [packageName] (this batch of Apps) account for up to two-thirds of the positions;
     * The remaining positions will be given to the strongest among the others (no matter which App; even if its own position is not full), it will go here.
     * The model can only reference what it can see: when there are many more topics in the pool than [limit], if you select only by intensity, the topic previously launched by this App is probably not in it.
     * If it pushes the same thing again, the model will have to give a similar explanation. The same App will mostly promote those themes, so give it its own first;
     * But don’t give it all: Apps with many topics (such as chat apps) should not squeeze out all the strong topics of other apps - the same topic will also come from other apps.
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

    /** Use statistics since the last result. [byEvent]: The subscript of this batch → the topic id to which it belongs. [blocked]: The newly created topics have been deleted by the user, and several items have been confiscated. */
    data class Applied(val byEvent: Map<Int, Set<String>>, val applied: Int, val missing: Int, val blocked: Int = 0)

    /**
     * Use the summary of a batch on the pool. [packageName] is the App of this batch (the batch we divided ourselves), and the evidence is only recorded in its name.
     * If the referenced topic is deleted by the user during the request, it will be discarded and will not be revived; if the topic is merged into another one by the user, that one will be counted as referenced.
     * If a new topic is of the same type as an existing topic and has the same name (uppercase and lowercase, full width, and blanks are not counted), it will be regarded as a reference; if there is no same name, and the name has been deleted by the user (no matter what kind), the one that has been quoted and entered will be counted;
     * None, but the name was deleted by the user (regardless of the original name), so it will not be accepted.
     * The same notification will only be counted as clicked/crossed out once for the same topic.
     *
     * Evidence that a reply can be remembered for a maximum of one day on a topic: When several summaries fall on the same topic and are combined together, the day on which the latest one in the notifications they reference is sent is recorded.
     * So the midnight batch (which was released in the morning and received last night and this morning) cannot be judged by a single "established" issue. The day the notice was sent, not the day of the judgment.
     */
    fun apply(
        packageName: String,
        events: List<LearnEvent>,
        signals: List<LearnSignal>,
        nowMs: Long,
        zone: ZoneId,
        allowSensitive: Boolean = false,
    ): Applied {
        // The notice that was quoted on each topic this time, and whether there was any sensitive one
        val cites = LinkedHashMap<String, LinkedHashSet<Int>>()
        val flagged = HashSet<String>()
        var applied = 0
        var missing = 0
        var refused = 0
        for (s in signals) {
            val cited = s.events.distinct().filter { it in events.indices }
            if (cited.isEmpty()) continue
            // "Sensitivity inference" closed: new and existing sensitive topics were not included in evidence (using a switch at this point in the outcome)
            if (!allowSensitive && s.sensitive) { missing++; continue }
            val id = when {
                s.topicId != null -> (moved[s.topicId] ?: s.topicId).takeIf { it in topics }
                // First identify the existing topics with the same name (retain them as usual), then identify the name that the user has deleted; only when starting a new one does it check whether the name has been deleted by the user.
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
        // The topic that was thrown away while cleaning up is no longer pointed
        return Applied(byEvent.mapValues { (_, ids) -> ids.filterTo(HashSet()) { it in topics } }, applied, missing, refused)
    }

    /**
     * The summarized notification is clicked/crossed out later: it is added to the topic it belongs to. Returns true if there are changes.
     * The sensitive topic was kept intact when the "sensitive inference" was closed: it was closed to no longer adding anything up.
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

    /** Organizing: retain the discards that are lower than [LearnTuning.FORGET_BELOW]; exceed [LearnTuning.POOL_CAP] when the discard intensity × retain the lowest. Return the missing id. */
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

    /** The user deletes one: the topic with the same name will not be remembered in the future (only the fingerprint of the name will be remembered); the same will be true for the names that have been merged into it. */
    fun delete(id: String): Boolean {
        val t = topics.remove(id) ?: return false
        // It's got its own name on the last
        val names = aliases.filterValues { it == id }.keys + fingerprint(t.label)
        for (f in names) {
            // The name is no longer another name for anyone
            aliases.remove(f)
            blocked.remove(f)
            blocked += f
        }
        while (blocked.size > LearnTuning.TOPIC_BLOCKED_CAP) blocked.remove(blocked.first())
        return true
    }

    /**
     * The user merged [fromId] into [intoId]: the two are actually the same thing (the model was renamed in a different way). All that is left is [intoId], which is used for name and type:
     * The evidence is based on "App x days" and is combined (one App on both sides of the same day), adding the number of times it is opened and crossed (the same notification is counted more than once) and the number of times it is counted on the other side of the circular is calculated
     * One is sensitive, even if it is. It is only more serious. It is the earliest and most recent appearance of the two.
     * The name of [fromId] is marked as an alias (see class annotation); the name that was previously combined with [fromId] is changed to [intoId].
     * If the two are the same, or one of them is no longer there (the page looked like it was earlier), do nothing and return false. Inseparable: There is no reverse operation.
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
        // If there are too many apps, keep the ones that have appeared recently
        val kept = union.entries.sortedByDescending { it.value.lastOrNull() ?: Long.MIN_VALUE }.take(LearnTuning.APPS_PER_TOPIC).map { it.key }.toSet()
        topics[intoId] = into.copy(
            firstSeenMs = minOf(into.firstSeenMs, from.firstSeenMs),
            lastSeenMs = maxOf(into.lastSeenMs, from.lastSeenMs),
            evidence = union.filterKeys { it in kept },
            opened = into.opened + from.opened,
            dismissed = into.dismissed + from.dismissed,
            sensitive = into.sensitive || from.sensitive,
        )
        // The name that's pointed out is removed from the list; the previous from is changed to into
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

    /** Quit it: it's a re-entry, not a "no more record" (which is already in the record); and no more names that have been dropped. */
    fun clear() {
        topics.clear()
        aliases.clear()
        moved.clear()
    }

    /** Delete all sensitive topics (user closes "sensitive extrapolations" and deletes). Returns deleted id. */
    fun deleteSensitive(): Set<String> {
        val ids = topics.values.filter { it.sensitive }.map { it.id }.toSet()
        ids.forEach(topics::remove)
        return ids
    }

    /** Remove all evidence of an App; therefore, topics with no evidence are deleted. Returns the deleted topic id. */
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
        /** New topic id:`k` plus 12 random hexadecimal digits. */
        fun randomId(): String = "k" + UUID.randomUUID().toString().replace("-", "").take(12)

        private val SPACES = Regex("[\\s\\p{Z}\\u200B\\uFEFF]+")

        /** Fingerprint of topic name: calculated according to the name after [normalize], regardless of the type. Save it without a name: Things deleted by the user should not be left intact. */
        fun fingerprint(label: String): String = NoticeDedup.idOf("topic:" + normalize(label))

        /**
         * Other topics that you pick up when you "join" are in front of the user: names and [of] images are in front of you (the more the same neighbours are in front of you; most of them are the same ones, and the more the same ones are in front of you, the more the same ones are in front of you, the more the more you are in front of you, the more you are in front of you, the more you are in front of you, the more you are in front of you, the more you are in front of you, the more you are in front of you, the more you are in front of you, the more you are in front of you are in front of you are in front of you are in front of you are in front of you are in front of you are in front of you are in front of you are in front of you are in front of you are in front of you are in the same side of you are in front, the more you are in the same
         * When there are many topics, people should not read them from scratch), and the rest are kept in order of intensity × retention from high to low.
         */
        fun mergeCandidates(of: ObservedTopic, all: List<ObservedTopic>, nowMs: Long): List<ObservedTopic> {
            val pairs = pairsOf(of.label)
            return all.filter { it.id != of.id }
                .sortedWith(compareByDescending<ObservedTopic> { t -> pairsOf(t.label).count { it in pairs } }.thenByDescending { it.score(nowMs) })
        }

        private fun pairsOf(label: String): Set<String> = normalize(label).windowed(2).toSet()

        /** Comparing topic names uses: full half-width, compatible characters are consistent, regardless of case, and does not count spaces. */
        fun normalize(label: String): String =
            SPACES.replace(Normalizer.normalize(label, Normalizer.Form.NFKC).lowercase(Locale.ROOT), "")

        fun dayOf(ms: Long, zone: ZoneId): Long = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay()

        /** Add the days of this App (remove duplicates, sort in ascending order, keep only the most recent [LearnTuning.DAYS_PER_APP] days); if there are too many Apps, the ones that have not appeared for the longest time will be lost. */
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
