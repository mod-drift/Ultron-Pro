package com.wangzan101.ultronpro.core.learn.memory

import java.util.Locale
import kotlin.math.ln
import kotlin.math.max

/**
 * Native lexical word segmentation: Chinese characters are taken from two adjacent characters (single characters are retained when a single Chinese character is formed into a word), other characters (Latin, Cyrillic, Arabic, Korean,
 * Text with combined additional symbols, etc.) and numbers are word-wise, lowercase. Chinese characters do not branch into words, and they will not be merged into adjacent words when mixed.
 * [withUnigrams] also gives each Chinese word (for query, so that a word searcher like Spicy can be right on).
 */
object Tokenize {
    // The Han characters are from the top han Branch processing;It's off here. Han,"Put it on."DiDi"The whole row of taxis is used as a word."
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
 * Content + keywords are built in inversion, and BM25 is scored (k1=1.2, b=0.75; the search term tf counts twice).
 * When the number of memorized items is small, IDF will be smoothed by at least [MIN_CORPUS] items, otherwise nothing will pass the threshold when there are only one or two memorized items.
 * [search] Only return "related" entries:The search word is right.,Or at least two different search words.(Two words./Words)Hit.,
 * Or the only hit word is only this one and is its search word.
 * Single words only participate in scoring and do not count in these three judgments.
 * [lookup] is the user's active search: the search word is counted in the content or search word, and the same word is listed in several articles.
 */
class MemoryIndex(private val items: List<MemoryItem>) {
    private val docs: List<Map<String, Int>> = items.map { item ->
        val counts = HashMap<String, Int>()
        Tokenize.terms(item.content).forEach { counts.merge(it, 1, Int::plus) }
        // Word search words ( "spicy") are themselves cut into words; multiple search words are not removed from words, so that the word noise is over two words
        item.keywords.flatMap { Tokenize.terms(it) }.forEach { counts.merge(it, KEYWORD_TF, Int::plus) }
        counts
    }
    private val lengths = docs.map { d -> d.values.sum() }
    private val keywordTerms: List<Set<String>> = items.map { it.keywords.flatMap { k -> Tokenize.terms(k.lowercase(Locale.ROOT)) }.toSet() }

    /** Sort by score from high to low. */
    fun search(query: String, limit: Int, includePending: Boolean = false): List<Pair<MemoryItem, Double>> =
        rank(query, limit, includePending, literal = false)

    /**
     * Users search for the page (sets the search box, search the one that you want to delete by user): On a [search] basis, they can find a new article
     * Contents or search terms that contain the query term are also returned - the same term appears in several articles, or this article does not list it as a search term, it does not matter.
     * The query is divided into words by blanks, and each word must match the previous one in the content or a certain search term.
     * The order is from high to low; words that do not match the words and are only included in the text (such as changes in English word forms) have a score of 0 and are ranked at the bottom.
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
            // One word: it's only one word, and it's the search word for this
            val relevant = keywordHit || multi.size >= 2 ||
                (multi.size == 1 && df.getValue(multi.single()) == 1 && multi.single() in keywordTerms[i])
            // When actively searching, the content or search terms containing the search terms are also listed, regardless of whether the word is rare or not, and whether it is a search term or not.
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
        // Query by blank word: full-angle spaces for Chinese input method and pasted NBSP are also separated
        val SPACE = Regex("[\\s\\u3000\\u00A0]+")
        // It only works on query words: words that are spoken in two words, almost every word, cannot be counted as relevant by themselves
        val STOP_TERMS = setOf(
            "Help me", "Give it to me", "One second", "Mine", "Don't", "This", "That", "Yeah", "One", "User",
            "Today", "This time", "Now", "What?", "What?", "We..", "Some", "Look at that",
        )
    }
}
