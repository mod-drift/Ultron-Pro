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
 * Deduplication: Each notification key records the time it was sent and the time of the latest message it saw. Keep [capacity] keys according to the most recently used ones.
 * Ordinary notifications are judged by (key, sending time); conversation-style notifications are only considered new if they are newer than the last time they were seen.
 * Only the time is recorded, not the content of the notification; the key is not recorded as it is: the key contains the custom tag of the app that sent the notification (may include the session ID),
 * What is written in the memory and [encode] is just the SHA-256 of the key. The first [ID_HEX] digit hexadecimal ([idOf]) is taken. The original key cannot be deduced from what is written to the disk.
 *
 * The message is sent to App, which cannot be written in full: read only the time, and fill in the future as it is written, and then the real news is never "old" before it;
 * Fill in 0 for all. If there are several squeezed into the same millisecond, the following ones will never be considered new. So if you can’t believe it, don’t go into the water level, and when there is comparable content from the previous chapter, compare the content:
 * Is there anything in the news this time that I haven’t seen last time? The fingerprint of each message is only in the memory (it is not placed on the disk: the one that is placed on the disk only has time),
 * So the first time that the process has been restarted is no better than the time — the time that can't be trusted, the time that has been seen.
 */
class NoticeDedup(private val capacity: Int = DEFAULT_CAPACITY) {
    /** [sigs] are the fingerprints of the messages seen last time (only in memory, not read back). */
    private data class Seen(val postedAtMs: Long, val lastMessageAtMs: Long, val sigs: Set<Long>? = null)

    /** The messages you just saw this time in a received notification (from old to new); if it is not a conversation style, it is empty. */
    class Admitted(val newMessages: List<NoticeMessage>)

    private val seen = object : LinkedHashMap<String, Seen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>) = size > capacity
    }

    /** [record] Is there any new content? If so, record it and return true. */
    fun accept(record: NoticeRecord): Boolean = admit(record) != null

    /** [record] If there is new content, write it down and tell which messages in it you have just seen this time; if there is no new content, it is null. */
    @Synchronized fun admit(record: NoticeRecord): Admitted? {
        val id = idOf(record.key)
        val before = seen[id]
        if (!record.conversation || record.messages.isEmpty()) {
            val fresh = before == null || record.postedAtMs != before.postedAtMs
            // The fingerprint of the last message is retained: this time there is no message (or it is all empty), and it will be better if it is brought next time
            if (fresh) seen[id] = Seen(record.postedAtMs, before?.lastMessageAtMs ?: Long.MIN_VALUE, before?.sigs)
            return if (fresh) Admitted(emptyList()) else null
        }
        // The water level is still behind the notice: it can't be true, when it's not
        val mark = before?.lastMessageAtMs?.takeIf { trusted(it, record.postedAtMs) || it < 1 } ?: Long.MIN_VALUE
        val sigs = record.messages.map(::fingerprint)
        val known = before?.sigs
        val new = when {
            before == null -> record.messages
            // There's something comparable: something that we haven't seen in this time
            known != null -> record.messages.filterIndexed { i, _ -> sigs[i] !in known }
            // First time after restart: only time, only time to believe
            else -> record.messages.filter { trusted(it.atMs, record.postedAtMs) && it.atMs > mark }
        }
        val newest = record.messages.filter { trusted(it.atMs, record.postedAtMs) }.maxOfOrNull { it.atMs }
        val fresh = before == null || new.isNotEmpty()
        // Even if it’s not new, write down the content this time: it will be better next time
        seen[id] = Seen(if (fresh) record.postedAtMs else before!!.postedAtMs, maxOf(newest ?: Long.MIN_VALUE, mark), sigs.toSet())
        return if (fresh) Admitted(new) else null
    }

    @Synchronized fun clear() = seen.clear()

    @Synchronized fun size(): Int = seen.size

    /** `{"v":2,"seen":[[Key id, Send time, Update Time], …]}`,From old to new. */
    @Synchronized fun encode(): String = JsonObject(mapOf(
        "v" to JsonPrimitive(FORMAT),
        "seen" to JsonArray(seen.map { (id, v) ->
            JsonArray(listOf(JsonPrimitive(id), JsonPrimitive(v.postedAtMs), JsonPrimitive(v.lastMessageAtMs)))
        }),
    )).toString()

    companion object {
        const val DEFAULT_CAPACITY = 500
        /** The saved format version; if it is not read in this version, it will be regarded as empty. */
        const val FORMAT = 2
        const val ID_HEX = 16
        private const val HEX = "0123456789abcdef"

        /** Notification key id: SHA-256 of UTF-8 takes the first [ID_HEX] digits as lowercase hexadecimal. Handwrite hexadecimal without using the HexFormat that is only available in Android 34. */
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

        /** The time of the message can be much later than the time when the notification is sent: it is common for the clock of the server sending the message to be faster than that of the mobile phone. */
        const val CLOCK_SKEW_MS = 2 * 60_000L

        /**
         * The time of the message itself ([atMs], filled in by the app that sent the notification) is reliable or not: it must be between 1 and the sending time recorded by the system ([postedAtMs]).
         * A little later ([CLOCK_SKEW_MS]) also counts. Those who did not fill in the form, those who filled in 0, or those who filled in much later than the notice was issued (wrongly filled in, deliberately filled in until the future) will not be trusted.
         * Notification log also uses this one to time entries.
         */
        fun trusted(atMs: Long, postedAtMs: Long): Boolean = atMs in 1..postedAtMs + CLOCK_SKEW_MS

        /** The fingerprints of a message (who said, said, said, said, said): SHA-256's former 8 bytes. They are used only for memory "near seen" in the last time. */
        private fun fingerprint(m: NoticeMessage): Long {
            val d = MessageDigest.getInstance("SHA-256").digest((m.sender.orEmpty() + "\u0000" + m.text + "\u0000" + m.atMs).toByteArray(Charsets.UTF_8))
            var out = 0L
            for (i in 0 until 8) out = (out shl 8) or (d[i].toLong() and 0xff)
            return out
        }

        /** Read back the result of [encode]; if it cannot be read (damaged, other format version, id is not like id), leave it empty. */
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
