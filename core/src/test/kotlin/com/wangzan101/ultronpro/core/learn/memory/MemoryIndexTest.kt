package com.wangzan101.ultronpro.core.learn.memory

import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryIndexTest {
    @Test fun tokenizeBigramsSingleHanAndWords() {
        assertEquals(listOf("Don't", "Smell good", "Quisine"), Tokenize.terms("No cilantro"))
        assertEquals(listOf("Hong"), Tokenize.terms("Hong"))
        assertEquals(listOf("Use", "didi", "Taxi!", "100"), Tokenize.terms("Take a taxi, 100"))
        assertEquals(listOf("Quisine", "Hong", "Cook", "Hot"), Tokenize.terms("Quilli, spicy", withUnigrams = true))
    }

    @Test fun singleSharedTermHitsWithOneItemAndWith499Distractors() {
        val target = mem("No cilantro for takeout", keywords = listOf("Out of the way"))
        assertEquals(target, MemoryIndex(listOf(target)).search("Takeout", 8).single().first)
        val big = MemoryIndex(distractors(499) + target).search("Takeout", 8)
        assertEquals(target, big.single().first)
        assertTrue(big.single().second >= MemoryContext.MIN_SCORE)
    }

    @Test fun singleRareTermWithoutKeywordNoHit() {
        // This one has a "later," but it's not a search word: it's not relevant
        val index = MemoryIndex(distractors(20) + mem("Users will pay for the treasure", keywords = listOf("Pay the treasure", "Payments")))
        assertTrue(index.search("We'll talk later", 8).isEmpty())
        assertTrue(MemoryIndex(listOf(mem("No cilantro for takeout"))).search("Takeout", 8).isEmpty())
    }

    @Test fun stopTermOnlyNoHit() {
        val index = MemoryIndex(distractors(499) + mem("No cilantro for takeout"))
        assertTrue(index.search("Don't put onions", 8).isEmpty())
    }

    @Test fun commonSingleTermNotRelevant() {
        val many = (1..60).map { mem("The delivery of the ${it} list") }
        assertTrue(MemoryIndex(many).search("Out of the way", 8).isEmpty())
    }

    @Test fun singleCharKeywordMatches() {
        val target = mem("It's a light order", keywords = listOf("Hot"))
        assertEquals(target, MemoryIndex(distractors(10) + target).search("Don't be spicy", 8).single().first)
    }

    @Test fun chineseBigramMatches() {
        val target = mem("No cilantro", keywords = listOf("Quisine"))
        val hits = MemoryIndex(distractors(10) + target).search("- A cilantro", limit = 3)
        assertEquals(target, hits.first().first)
        assertEquals(1, hits.size)
    }

    @Test fun keywordsBridgeSynonyms() {
        val target = mem("Don't order hot", keywords = listOf("Out of the way", "Taste"))
        val hits = MemoryIndex(distractors(10) + target).search("Takeout", limit = 3)
        assertEquals(target, hits.single().first)
    }

    @Test fun pendingExcludedByDefault() {
        val pending = mem("We'll have to make a deal", kind = MemoryKind.procedure, status = MemoryStatus.pending, keywords = listOf("Out of the way"))
        val index = MemoryIndex(distractors(5) + pending)
        assertTrue(index.search("Out of the way", limit = 8).isEmpty())
        assertEquals(pending, index.search("Out of the way", limit = 8, includePending = true).single().first)
    }

    @Test fun englishCaseInsensitive() {
        val target = mem("Use DiDi for rides", keywords = listOf("didi"))
        val hits = MemoryIndex(distractors(5) + target).search("didi", limit = 8)
        assertEquals(target, hits.single().first)
    }

    @Test fun tokenizeNonLatinWords() {
        assertEquals(listOf("не", "добавляй", "кинзу", "в", "суп"), Tokenize.terms("Не добавляй кинзу в суп"))
        // Vietnamese NFD: The combination of symbols to remain in the word cannot be considered as the word boundary
        val nfd = Normalizer.normalize("rau mùi", Normalizer.Form.NFD)
        assertEquals(listOf("rau", nfd.substringAfter(' ')), Tokenize.terms(nfd))
        // The Han characters are still two-worded and not integrated into the next Latin word
        assertEquals(listOf("Use", "didi", "Taxi!"), Tokenize.terms("DiDi for a cab"))
    }

    @Test fun russianQueryMatches() {
        val target = mem("Не добавляй кинзу в суп", keywords = listOf("кинза"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("кинзу в суп", limit = 8).single().first)
        assertTrue(index.search("москва погода", limit = 8).isEmpty())
    }

    @Test fun arabicQueryMatches() {
        val target = mem("لا تضف الكزبرة إلى الشوربة", keywords = listOf("كزبرة"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("الكزبرة الشوربة", limit = 8).single().first)
        assertTrue(index.search("الطقس في القاهرة", limit = 8).isEmpty())
    }

    @Test fun koreanQueryMatches() {
        val target = mem("김치찌개에 고수를 넣지 마", keywords = listOf("고수"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("고수를 넣지", limit = 8).single().first)
        assertTrue(index.search("서울 날씨", limit = 8).isEmpty())
    }

    @Test fun vietnameseDiacriticsQueryMatches() {
        val target = mem("Đừng cho rau mùi vào phở", keywords = listOf("rau mùi"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("rau mùi", limit = 8).single().first)
        assertTrue(index.search("thời tiết hôm nay", limit = 8).isEmpty())
    }

    @Test fun rankedByScoreAndLimited() {
        val strong = mem("No cilantro, no onions")
        val weak = mem("Noodles for the takeout")
        val hits = MemoryIndex(distractors(10) + weak + strong).search("No cilantro for takeout", limit = 1)
        assertEquals(listOf(strong), hits.map { it.first })
    }

    // Users search: the same word is in several articles and lists it (relevance recalls only the exclusive word, setting the page search is not the case)
    @Test fun lookupFindsEveryItemContainingTheSharedWord() {
        val home = mem("Users live in Shanghai")
        val food = mem("The users like Shanghai food")
        val index = MemoryIndex(listOf(home, food))
        assertTrue(index.search("Shanghai", 8).isEmpty())
        assertEquals(setOf(home, food), index.lookup("Shanghai", 8).map { it.first }.toSet())
    }

    @Test fun lookupMatchesKeywordsAndKeepsPendingOutByDefault() {
        val keyworded = mem("Users like to eat", keywords = listOf("Shanghai"))
        val pending = mem("Let's see if you can order Shanghai food first", kind = MemoryKind.procedure, status = MemoryStatus.pending)
        val index = MemoryIndex(distractors(10) + keyworded + pending)
        assertEquals(listOf(keyworded), index.lookup("Shanghai", 8).map { it.first })
        assertEquals(setOf(keyworded, pending), index.lookup("Shanghai", 8, includePending = true).map { it.first }.toSet())
    }

    @Test fun lookupNeedsEveryQueryWordAndKeepsCaseInsensitive() {
        val target = mem("Users live in Shanghai, they don't eat cilantro")
        val index = MemoryIndex(listOf(target) + distractors(10))
        assertEquals(listOf(target), index.lookup("Shanghai, fragrance", 8).map { it.first })
        assertTrue(index.lookup("Shanghai, onions", 8).isEmpty())
        val ride = mem("Use DiDi for rides")
        assertEquals(listOf(ride), MemoryIndex(listOf(ride)).lookup("didi", 8).map { it.first })
    }
}
