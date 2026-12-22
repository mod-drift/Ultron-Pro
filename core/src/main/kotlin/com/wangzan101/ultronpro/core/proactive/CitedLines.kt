package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.model.ModelJson.field
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The message of the day summarizes the readings shared at all levels: the model responded with a series of sentences, each of which must point to the entry on which it is based (id in this request), not to mention the one;
 * One of the quoted ids is not included in this request, so the entire sentence is omitted.
 * Only the JSON value ([ReplyJson]) that returns the end: `{"<key>":[…]}` or a single array; otherwise, too long to read.
 * The text of each sentence is cleaned according to the notification text method, and is cut to [maxLen] (the website address, order number, and phone number are left as they are);
 * Do not use the entire sentence that cannot pass the level of sensitive information ([LearnText.sensitive]: password, verification code, card number, etc., plus other names such as login code).
 */
internal object CitedLines {
    /**
     * [brief]: A summary given side by side with the sentence in the reply (only `{"<key>":[…],"brief":"…"}` is available; used to summarize the day, week, and month).
     * It does not point to any input, so it is only left when it says the accepted sentences: none of them are accepted, or there are sentences that cannot pass the sensitive information level because they cannot explain the basis.
     * And so it's lost. It's probably just too much. It's probably just missing in the summary. No, it's not.
     */
    class Parsed(val lines: List<NoteSignal>, val dropped: Map<NoteDrop, Int>, val brief: String? = null)

    /**
     * [idPrefix] plus the serial number is the id of the input item (`e1`..., `s1`...), a total of [count]; a maximum of [maxItems] sentences can be recognized at one time. Cannot be read as null.
     */
    fun parse(raw: String, key: String, idPrefix: String, count: Int, maxItems: Int, maxLen: Int): Parsed? {
        if (raw.length > ReplyJson.MAX_CHARS) return null
        var rawBrief: String? = null
        val items = when (val end = ReplyJson.ending(ReplyJson.normalise(raw))) {
            is ReplyJson.Ending.Value -> when (val v = end.element) {
                is JsonArray -> v
                is JsonObject -> {
                    rawBrief = (v.field("brief") as? JsonPrimitive)?.takeIf { it.isString }?.content
                    v.field(key) as? JsonArray ?: return null
                }
                else -> return null
            }
            else -> return null
        }
        // It gives something, but none of it is an object (e.g. [1,2,3]: The structure of the response is not right, it cannot be read -- it cannot be accepted as "not writing a single word"
        // (In the paragraph-by-section summary, those who haven’t written a single sentence will mark the original text as done)
        if (items.isNotEmpty() && items.none { it is JsonObject }) return null
        val dropped = LinkedHashMap<NoteDrop, Int>()
        fun drop(d: NoteDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
        val out = ArrayList<NoteSignal>()
        items.forEachIndexed { i, e ->
            if (i >= maxItems) return@forEachIndexed drop(NoteDrop.OverLimit)
            val o = e as? JsonObject ?: return@forEachIndexed drop(NoteDrop.Malformed)
            val ids = (o.field("ids") as? JsonArray).orEmpty()
                .map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.let { id -> index(id, idPrefix, count) } }
            // The whole sentence is not justified by quoting part of the id: that was not in the request
            if (ids.any { it == null }) return@forEachIndexed drop(NoteDrop.UnknownId)
            val valid = ids.filterNotNull().distinct()
            if (valid.isEmpty()) return@forEachIndexed drop(NoteDrop.NoIds)
            val rawText = (o.field("text") as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            val full = NoticeFilter.clean(rawText, 1_000)
            if (full.isEmpty()) return@forEachIndexed drop(NoteDrop.Malformed)
            if (LearnText.sensitive(full)) return@forEachIndexed drop(NoteDrop.Sensitive)
            val text = NoticeFilter.cap(full, maxLen).trim()
            if (text.isEmpty()) return@forEachIndexed drop(NoteDrop.Malformed)
            out += NoteSignal(valid, text)
        }
        val clean = out.isNotEmpty() && dropped.keys.all { it == NoteDrop.OverLimit }
        return Parsed(out, dropped, if (clean) rawBrief?.let(LearnText::brief) else null)
    }

    fun id(prefix: String, index: Int): String = "$prefix${index + 1}"

    private fun index(id: String, prefix: String, count: Int): Int? {
        if (!id.startsWith(prefix)) return null
        val n = id.substring(prefix.length).toIntOrNull() ?: return null
        return (n - 1).takeIf { it in 0 until count && id(prefix, it) == id }
    }
}
