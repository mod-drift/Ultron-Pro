package com.wangzan101.ultronpro.core.proactive

import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Deduplication: Each notification key records the time the message was sent and the most recent message seen, and the most recent key is used to keep [capacity] keys.
 * Regular notification press (key, sending time) to judge; Session-style notifications only count as newer messages than the last time they were seen.
 * Only recording the time, not the notification content; The key is also remembered as is: the key contains a custom tag for the notification app (possibly including session identifiers),
 * In memory, only the keys written to [encode] are SHA-256 (first [[ID_HEX]] hexadecimal ([[idOf]), and the disk cannot be reversed.
 *
 * The message time is entered by the notification app and cannot be fully trusted ([trusted]): if you only look at the time, fill in the future as it is, and after that, the new message will always be "older" than it;
 * Fill in 0, and several lines squeezed into the same millisecond; the next one is never considered new. So if you don't trust time, don't go into the water, and when you have previous content to compare, compare the content:
 * Is there anything in this message that you haven't seen before? Each message's fingerprint is only stored in memory (no trade: the one that was traded only has time).
 * So after the process restarted, the first time was incomparable; you could only look at the time—that time, you couldn't trust the time, but you could count on it.
 */
class NoticeDedup(private val capacity: Int = DEFAULT_CAPACITY) {
    /** [sigs] are the fingerprints of the messages I saw last time (only in memory, none were read). */
    private data class Seen(val postedAtMs: Long, val lastMessageAtMs: Long, val sigs: Set<Long>? = null)

    /** A message I just saw in a notice (from old to new); Non-session styles are empty. */
    class Admitted(val newMessages: List<NoticeMessage>)

    private val seen = object : LinkedHashMap<String, Seen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>) = size > capacity
    }

    /** [record] Is there any new content; If there are, note it down and return true. */
    fun accept(record: NoticeRecord): Boolean = admit(record) != null

    /** [record] If there is new content, record it and mention which messages were seen only this time; No new content is null. */
    @Synchronized fun admit(record: NoticeRecord): Admitted? {
        val id = idOf(record.key)
        val before = seen[id]
        if (!record.conversation || record.messages.isEmpty()) {
            val fresh = before == null || record.postedAtMs != before.postedAtMs
            // The fingerprint from the last message was kept: this time it was just that the message was missing (or all were empty), and next time it was brought with it, it would be even better
            if (fresh) seen[id] = Seen(record.postedAtMs, before?.lastMessageAtMs ?: Long.MIN_VALUE, before?.sigs)
            return if (fresh) Admitted(emptyList()) else null
        }
        // The recorded water level was later than the time this notice was issued: it can't be true, so pretend it didn't exist
        val mark = before?.lastMessageAtMs?.takeIf { trusted(it, record.postedAtMs) || it < 1 } ?: Long.MIN_VALUE
        val sigs = record.messages.map(::fingerprint)
        val known = before?.sigs
        val new = when {
            before == null -> record.messages
            // Compare with last time's content: this time, the message includes things you haven't seen before (the app just squeezes out the oldest items from the list and fills in the wrong time, so it won't be wrong).
            known != null -> record.messages.filterIndexed { i, _ -> sigs[i] !in known }
            // The first time after restarting: you can only look at the time, and only recognize the time you trust
            else -> record.messages.filter { trusted(it.atMs, record.postedAtMs) && it.atMs > mark }
        }
        val newest = record.messages.filter { trusted(it.atMs, record.postedAtMs) }.maxOfOrNull { it.atMs }
        val fresh = before == null || new.isNotEmpty()
        // Even if it's not new, I'll record the content of this episode: next time we'll compare
        seen[id] = Seen(if (fresh) record.postedAtMs else before!!.postedAtMs, maxOf(newest ?: Long.MIN_VALUE, mark), sigs.toSet())
        return if (fresh) Admitted(new) else null
    }

    @Synchronized fun clear() = seen.clear()

    @Synchronized fun size(): Int = seen.size

    /** '{"v":2,"seen":[[key id, send time, latest message time], ...]} `, from old to new. */
    @Synchronized fun encode(): String = JsonObject(mapOf(
        "v" to JsonPrimitive(FORMAT),
        "seen" to JsonArray(seen.map { (id, v) ->
            JsonArray(listOf(JsonPrimitive(id), JsonPrimitive(v.postedAtMs), JsonPrimitive(v.lastMessageAtMs)))
        }),
    )).toString()

    companion object {
        const val DEFAULT_CAPACITY = 500
        /** Saved format version; Not this version is just empty reading as soon as you read it. */
        const val FORMAT = 2
        const val ID_HEX = 16
        private const val HEX = "0123456789abcdef"

        /** Notification key id: SHA-256 in UTF-8, take the first [ID_HEX] lowercase hexadecimal. Handwritten hexadecimal, no need for HexFormat, which only comes with Android 34. */
        fun idOf(key: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            return buildString(ID_HEX) {
                for (i in 0 until ID_HEX / 2) {
                    val b = digest[i].toInt() and 0xff
                    append(HEX[b ushr 4]); append(HEX[b and 0x0f])
                }
            }
        }

        private fun isId(s: String) = s.length == ID_HEX && s.all { it in HEX }

        /** Message timing can be much later than the notification is sent: it's common for the server sending the message to clock a bit faster than the phone. */
        const val CLOCK_SKEW_MS = 2 * 60_000L

        /**
         * The time the message itself brings ([atMs], filled in by the notification app) Trust or not: it must be between 1 and the system-recorded sending time ([[postedAtMs]),
         * A little later ([CLOCK_SKEW_MS]) counts too. Anything left blank, filled in 0, or sent much later than the notification (incorrectly, deliberately postponed to the future) is untrustworthy.
         * The notification log also uses this entry to set the time.
         */
        fun trusted(atMs: Long, postedAtMs: Long): Boolean = atMs in 1..postedAtMs + CLOCK_SKEW_MS

        /** The fingerprint of a message (who said it, what was said, and what was said): the first 8 bytes of SHA-256. It's only used to compare memory with "Did you see you before?" */
        private fun fingerprint(m: NoticeMessage): Long {
            val d = MessageDigest.getInstance("SHA-256").digest((m.sender.orEmpty() + "\u0000" + m.text + "\u0000" + m.atMs).toByteArray(Charsets.UTF_8))
            var out = 0L
            for (i in 0 until 8) out = (out shl 8) or (d[i].toLong() and 0xff)
            return out
        }

        /** Read back the result of [encode]; Unreadable (corrupted, other format versions, IDs that don't look like ids) are empty. */
        fun decode(text: String?, capacity: Int = DEFAULT_CAPACITY): NoticeDedup {
            val d = NoticeDedup(capacity)
            if (text.isNullOrBlank()) return d
            runCatching {
                val o = Json.parseToJsonElement(text).jsonObject
                require(o.getValue("v").jsonPrimitive.int == FORMAT)
                val entries = o.getValue("seen").jsonArray.map { e ->
                    val a = e.jsonArray
                    val id = a[0].jsonPrimitive.content
                    require(a[0].jsonPrimitive.isString && isId(id))
                    id to Seen(a[1].jsonPrimitive.long, a[2].jsonPrimitive.long)
                }
                entries.forEach { (k, v) -> d.seen[k] = v }
            }.onFailure { d.seen.clear() }
            return d
        }
    }
}
