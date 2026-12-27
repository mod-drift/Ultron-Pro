package com.wangzan101.ultronpro.core.learn.memory

import java.util.Locale
import kotlin.math.ln
import kotlin.math.max

/**
 * Lexical and phonetic words in this machine: Chinese characters are taken from adjacent two characters (individual characters are retained when forming a single character), and other characters (Latin, Cyrillic, Arabic, Korean,
 * Text with compound diacritics, etc.) and numbers by word and lowercase. Chinese characters do not follow word branches, and when mixed, they are not merged into adjacent words.
 * [withUnigrams] Additionally, provide the word for each Chinese character (for query purposes, so that word search terms like "Spicy" can match).
 */
object Tokenize {
    // Chinese characters are handled by the han branch above; Han is excluded here to avoid the whole paragraph being treated as a single word for a mixed lineup like "taking a taxi with DiDi."
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}&&[^\\p{IsHan}]]+")

    fun terms(text: String, withUnigrams: Boolean = false): List<String> {
        val out = mutableListOf<String>()
        val han = StringBuilder()
        fun flushHan() {
            if (han.length == 1) out += han.toString()
            else {
                for (i in 0 until han.length - 1) out += han.substring(i, i + 2)
                if (withUnigrams) han.forEach { out += it.toString() }
            }
            han.clear()
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (isHan(c)) {
                han.append(c); i++; continue
            }
            flushHan()
            val m = WORD.matchAt(text, i)
            if (m != null) { out += m.value.lowercase(Locale.ROOT); i = m.range.last + 1 } else i++
        }
        flushHan()
        return out
    }

    internal fun isHan(c: Char) = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN

    internal fun isUnigram(term: String) = term.length == 1 && isHan(term[0])
}

/**
 * content + keywords to create inverted order, BM25 scoring (k1=1.2, b=0.75; The search term TF is twice as much).
 * When the number of memory entries is low, the IDF smooths by at least [MIN_CORPUS] entries; otherwise, after one or two entries, nothing will pass the threshold.
 * [search] Only returns "related" entries: the search term matches, or at least two different query terms (two characters/words) are correct,
 * Or the only word that can be hit is this one that exists and is its search term.
 * Individual characters only participate in scoring and do not count toward these three judgments.
 * [lookup] is a user-active search: content or search terms containing the query term count, and the same term is listed across multiple entries as usual.
 */
class MemoryIndex(private val items: List<MemoryItem>) {
    private val docs: List<Map<String, Int>> = items.map { item ->
        val counts = HashMap<String, Int>()
        Tokenize.terms(item.content).forEach { counts.merge(it, 1, Int::plus) }
        // The single-character search term ("Spicy") is itself cut into single words; Multi-character search terms are not split into single characters, so that single-character noise can overwhelm two-character hits
        item.keywords.flatMap { Tokenize.terms(it) }.forEach { counts.merge(it, KEYWORD_TF, Int::plus) }
        counts
    }
    private val lengths = docs.map { d -> d.values.sum() }
    private val keywordTerms: List<Set<String>> = items.map { it.keywords.flatMap { k -> Tokenize.terms(k.lowercase(Locale.ROOT)) }.toSet() }

    /** Ranked from highest to lowest. */
    fun search(query: String, limit: Int, includePending: Boolean = false): List<Pair<MemoryItem, Double>> =
        rank(query, limit, includePending, literal = false)

    /**
     * User actively searches (setting the page's search box, searching according to the user's description for the item to be changed or deleted): based on [search]],
     * Returns also if the content or search terms contain the query term—if the same term appears in several entries or one entry is not listed as a search term, it does not matter.
     * Queries are segmented by space, and each word must be matched to a location in the content or a specific search term.
     * Ranked by score from highest to lowest; Words that do not match or are contained in the text (such as English word inflections) score 0 and are listed at the bottom.
     */
    fun lookup(query: String, limit: Int, includePending: Boolean = false): List<Pair<MemoryItem, Double>> =
        rank(query, limit, includePending, literal = true)

    private fun rank(query: String, limit: Int, includePending: Boolean, literal: Boolean): List<Pair<MemoryItem, Double>> {
        val eligible = items.indices.filter { includePending || items[it].status == MemoryStatus.active }
        if (eligible.isEmpty() || limit <= 0) return emptyList()
        val q = query.lowercase(Locale.ROOT)
        val words = if (literal) q.split(SPACE).filter { it.isNotEmpty() }.distinct() else emptyList()
        val terms = Tokenize.terms(q, withUnigrams = true).distinct().filter { it !in STOP_TERMS }
        if (words.isEmpty() && terms.isEmpty()) return emptyList()
        val termSet = terms.toSet()
        val corpus = max(eligible.size, MIN_CORPUS).toDouble()
        val avgLen = eligible.sumOf { lengths[it] }.toDouble() / eligible.size
        val df = terms.associateWith { t -> eligible.count { t in docs[it] } }
        val idf = df.mapValues { (_, n) -> ln(1 + (corpus - n + 0.5) / (n + 0.5)) }

        return eligible.mapNotNull { i ->
            val item = items[i]
            val doc = docs[i]
            val matched = terms.filter { it in doc }
            val multi = matched.filterNot(Tokenize::isUnigram)
            val keywordHit = item.keywords.any { kw ->
                val k = kw.lowercase(Locale.ROOT)
                val kt = Tokenize.terms(k)
                q.contains(k) || (kt.isNotEmpty() && kt.all { it in termSet })
            }
            // Only collide with one word: This term must exist only once, and it should be a search term for that entry (common words like "afterward" do not count).
            val relevant = keywordHit || multi.size >= 2 ||
                (multi.size == 1 && df.getValue(multi.single()) == 1 && multi.single() in keywordTerms[i])
            // When actively searching, the content or search terms containing the search term are also listed, regardless of whether the term is rare or not
            val contains = words.isNotEmpty() && words.all { w ->
                item.content.contains(w, ignoreCase = true) || item.keywords.any { it.contains(w, ignoreCase = true) }
            }
            if (!contains && !(matched.isNotEmpty() && relevant)) return@mapNotNull null
            val norm = K1 * (1 - B + B * lengths[i] / avgLen.coerceAtLeast(1.0))
            val score = matched.sumOf { t ->
                val tf = doc.getValue(t)
                idf.getValue(t) * tf * (K1 + 1) / (tf + norm)
            }
            item to score
        }.sortedByDescending { it.second }.take(limit)
    }

    private companion object {
        const val K1 = 1.2
        const val B = 0.75
        const val KEYWORD_TF = 2
        const val MIN_CORPUS = 50
        // Query segmentation by space: full-width spaces and pasted NBSP in Chinese input methods are also considered separators
        val SPACE = Regex("[\\s\\u3000\\u00A0]+")
        // Only used for search words: the combination of two words in spoken function words is present in almost every sentence, so they cannot be considered relevant
        val STOP_TERMS = setOf(
            "\u5e2e\u6211", "\u7ed9\u6211", "\u4e00\u4e0b", "\u6211\u7684", "\u4e0d\u8981", "\u8fd9\u4e2a", "\u90a3\u4e2a", "\u53ef\u4ee5", "\u4e00\u4e2a", "\u7528\u6237",
            "\u4eca\u5929", "\u8fd9\u6b21", "\u73b0\u5728", "\u4ec0\u4e48", "\u600e\u4e48", "\u6211\u4eec", "\u4e00\u4e9b", "\u770b\u770b",
        )
    }
}
