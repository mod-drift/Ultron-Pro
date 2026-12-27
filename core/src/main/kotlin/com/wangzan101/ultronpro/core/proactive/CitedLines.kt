package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.model.ModelJson.field
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The daily message summarizes the common reading methods at all levels: the model's response is a string of sentences, each pointing to the input entry it relies on (the ID in this request), and not pointing to the one it can't reach;
 * The cited ID contains one ID that isn't from this request, so the whole sentence is rejected.
 * Only the JSON value at the end of the reply ([ReplyJson]):`{"<key>":[…]}` or an array directly; Other writing styles or extremely long ones are hard to read.
 * Each sentence should be cleaned according to the notification text, and cut to [maxLen] (URL, tracking number, and phone number kept as is);
 * If you can't get past the sensitive information hurdle ([LearnText.sensitive]: password, verification code, card number, etc., plus login codes, etc.), don't use the whole sentence.
 */
internal object CitedLines {
    /**
     * [brief]: An overview given side by side in a reply (only this is written in the `{"<key>":[…],"brief":"…"}`; Used for day, week, and month summaries).
     * It does not point to any input, so it only stays when it says the sentences it accepts: not a single sentence is accepted, or some sentences cannot be passed because they cannot provide evidence or are sensitive information
     * and so on, which were discarded ([NoteDrop.OverLimit] doesn't count—that's just because I wrote too much), and the summary might still include the discarded content, so don't use it. None, fail is null.
     */
    class Parsed(val lines: List<NoteSignal>, val dropped: Map<NoteDrop, Int>, val brief: String? = null)

    /**
     * [idPrefix] plus the sequence number is the input entry ID(`e1`..., [`s1`...), totaling [count] entries; Recognize at most [maxItems] sentences at one time. Cannot be read as null.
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
        // If you give something but don't have a target (like [1,2,3]), the structure of the reply is off, you can't read it—you can't just accept it as 'not writing a single sentence.'
        // (Section summarization: a batch that didn't write a single sentence would mark the original as 'done')
        if (items.isNotEmpty() && items.none { it is JsonObject }) return null
        val dropped = LinkedHashMap<NoteDrop, Int>()
        fun drop(d: NoteDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
        val out = ArrayList<NoteSignal>()
        items.forEachIndexed { i, e ->
            if (i >= maxItems) return@forEachIndexed drop(NoteDrop.OverLimit)
            val o = e as? JsonObject ?: return@forEachIndexed drop(NoteDrop.Malformed)
            val ids = (o.field("ids") as? JsonArray).orEmpty()
                .map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.let { id -> index(id, idPrefix, count) } }
            // Cited an ID not in this request: Part of this sentence is unclear, so the whole sentence is 'no' (not just crossing out that ID)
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
