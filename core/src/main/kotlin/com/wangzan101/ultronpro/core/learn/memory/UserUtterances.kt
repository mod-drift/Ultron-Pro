package com.wangzan101.ultronpro.core.learn.memory

import java.text.Normalizer

/**
 * Words from the user themselves: In this mission, the start, interjection, and follow-up questions contain his own words (excluding the screen, browser page descriptions, ULTRON-PRO responses, and attachment lines,
 * Words he says count as he will), and notes when handing over the control; Plus his own words from the previous rounds of the same conversation ([addEarlier]).
 * Memory and skill `quote` and specific values must come from these (uniform full-width and half-width comparison, with no blank at the beginning and end) — words in the screen, webpage, or tool results do not count.
 */
class UserUtterances {
    private val texts = mutableListOf<String>()
    /** In the previous rounds of the same conversation, the user's own words: "Remember the address just now" can be quoted; Do not enter [all]; automatic extraction and task summaries are not collected repeatedly. */
    private val earlier = mutableListOf<String>()
    /** The only original quote that can be referenced across rounds: The previous round user clearly confirmed the suggestions/questions from the previous round assistant. */
    private var previousConfirmation: String? = null

    @Synchronized fun add(text: String) {
        if (text.isNotBlank()) texts += text
    }

    @Synchronized fun addEarlier(text: String) {
        if (text.isNotBlank()) earlier += text
    }

    private fun said(): List<String> = texts + earlier

    /** For users in this round; Automatic extraction is also used exclusively; it doesn't treat previous rounds and previous confirmations as this one, repeating it again. */
    val all: List<String> @Synchronized get() = texts.toList()

    /**
     * The only exception to registration is the cross-wheel. [confirmation] is the user's own words from the previous round, and [proposal] is the assistant's response immediately following the previous round.
     * Suggestions/questions and clear affirmations should be reflected in the original text (see [MemoryConfirmations]], terms in various interface languages); Negatives, corrections, ordinary statements, and earlier rounds are not registered.
     */
    @Synchronized fun addPreviousConfirmation(confirmation: String, proposal: String, proposalStatus: String) {
        previousConfirmation = null
        if (proposalStatus != "succeeded" && proposalStatus != "unverified") return
        if (!MemoryConfirmations.isProposal(proposal)) return
        val text = confirmation.trim()
        if (text.isEmpty() || MemoryConfirmations.negates(text) || !MemoryConfirmations.confirms(text)) return
        previousConfirmation = text
    }

    /** Each time a task starts, clearing the area does not count as this time; cross-round confirmations must also be re-registered as previously stated in this mission. */
    @Synchronized fun clear() {
        texts.clear()
        earlier.clear()
        previousConfirmation = null
    }

    /**
     * The specific values in [content] are not found in [quote] or in what the user said this time: values copied from the screen during model paraphrasing.
     * Specific value = content inside quotation marks, numbers (Chinese numerals, separated numbers first unified into a string of Arabic numerals), English/serial numbers with 3 or more letters,
     * Address snippets (place name signs along with the first two characters, such as 'Zhangjiang Road' or 'Yipin Garden'; Only two characters are selected, and the model adds an extra area name to avoid mistaken rejection).
     * Those with individual characters in the logo (road, neighborhood, garden, city, number, etc.) It is also the end or beginning of many common words: "to know," "park," "city" are not addresses,
     * When paraphrasing, it is explained that they do not count as adding specific values ([ordinaryWord]).
     * Compare the first two sides by removing "user (the)" and "I (the)" to avoid misleading rejection in the third-person referencing itself.
     *
     * Limitations: Chinese personal names without quotation marks and place names without markers are unrecognizable ("Sent to Wang Xiaoming"); This type relies on prompts and result cards for users to review.
     */
    @Synchronized fun unsupportedSpecifics(content: String, quote: String): List<String> =
        unsupportedSpecifics(content, quote, said())

    /**
     * When changing a memory line, use [unsupportedSpecifics], and also count what is present in [known] (the original content and keywords of that entry)—
     * The exact values brought over as are not newly added. When "make that line simpler," users won't repeat the address or numbers.
     */
    @Synchronized fun unsupportedEditSpecifics(content: String, quote: String, known: List<String>): List<String> =
        unsupportedSpecifics(content, quote, said() + known)

    /** memory_save Only when the citation itself comes from the previous confirmation is that phrase allowed to participate in the specific value verification; The rest are verified according to what the user has said. */
    @Synchronized fun unsupportedMemorySpecifics(content: String, quote: String): List<String> {
        val base = said()
        val sources = if (matches(quote, base)) base else base + listOfNotNull(previousConfirmation)
        return unsupportedSpecifics(content, quote, sources)
    }

    private fun unsupportedSpecifics(content: String, quote: String, sources: List<String>): List<String> {
        val c = comparable(content)
        val said = (sources + quote).map(::comparable)
        val specifics = QUOTED.findAll(c).map { it.groupValues[1] } + DIGITS.findAll(c).map { it.value } +
            LATIN.findAll(c).map { it.value } + PLACE.findAll(c).filterNot { ordinaryWord(c, it) }.map { it.value }
        return specifics.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .filter { v -> said.none { it.contains(v, ignoreCase = true) } }.toList()
    }

    private fun comparable(s: String) = PERSON.replace(NumberText.collapse(s), "")

    /**
     * [PLACE] The section that hit is actually a common word, not an address: common words ending with a single logo ('Know', 'Park', 'Phone number'),
     * Or the logo character actually starts with the word behind ('The city' in 'city', 'Li' in 'inside').
     * The place where the name ends with these words ("Chaoyang Park") is therefore unrecognizable; The address usually includes the street name and house number, which you can check.
     */
    private fun ordinaryWord(text: String, m: MatchResult): Boolean {
        val v = m.value
        if (v.length != 3) return false
        if (v.substring(1) in ORDINARY_ENDINGS || v in ORDINARY_ENDINGS) return true
        val next = text.getOrNull(m.range.last + 1) ?: return false
        return "${v[2]}$next" in ORDINARY_STARTS
    }

    /** Citations with fewer than 2 words don't count: one or two words can be found in any sentence. Regular writing only recognizes the current round. */
    @Synchronized fun contains(quote: String): Boolean = matches(quote, said())

    /** When revising or deleting memories, use the full original words to check the context of the quote, such as negation before the quote. */
    @Synchronized internal fun matchingCurrentMessages(quote: String): List<String> =
        matchingMessages(quote, texts).toList()

    /**
     * Which sentence does the quotation fall into in this round, and which clauses are placed under it (cut by sentence reading): each sentence is set in a group; In this round, not a single sentence containing a quote is empty.
     * In 'Don't remember my address, remember I like to drink tea,' the phrase 'don't remember my address' is only used in the first half of the sentence—the second half of 'remember' cannot be lent to it.
     */
    @Synchronized internal fun quotedClauses(quote: String): List<List<String>> {
        val q = norm(quote)
        if (q.length < MIN_QUOTE) return emptyList()
        return said().map(::norm).mapNotNull { m ->
            val hits = generateSequence(m.indexOf(q)) { at -> m.indexOf(q, at + 1) }.takeWhile { it >= 0 }.toList()
            if (hits.isEmpty()) null
            else clauses(m).filter { c -> hits.any { at -> c.first < at + q.length && at <= c.last } }.map { m.substring(it.first, it.last + 1) }
        }
    }

    private fun clauses(m: String): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var start = 0
        for (end in CLAUSE_END.findAll(m)) {
            if (end.range.first > start) out += start until end.range.first
            start = end.range.last + 1
        }
        if (start < m.length) out += start until m.length
        return out
    }

    /** memory_save Recognize the previous round of clear confirmation as previously registered; The assistant's suggestions themselves are never quotable from the user's original words. */
    @Synchronized fun containsMemoryQuote(quote: String): Boolean =
        matches(quote, said() + listOfNotNull(previousConfirmation))

    private fun matches(quote: String, sources: List<String>): Boolean = matchingMessages(quote, sources).any()

    private fun matchingMessages(quote: String, sources: List<String>): Sequence<String> {
        val q = norm(quote)
        if (q.length < MIN_QUOTE) return emptySequence()
        return sources.asSequence().map(::norm).filter { it.contains(q) }
    }

    private fun norm(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).trim()

    private companion object {
        const val MIN_QUOTE = 2
        // Punctuation (including Japanese commas, Arabic commas, and question marks); English periods only count when the following is blank or at the end (dots in 3.5 and example.com do not count).
        val CLAUSE_END = Regex("[,\u060c\u3001\u3002;\uff1b!\uff01?\uff1f\u061f\\n]|\\.(?=\\s|$)")
        val QUOTED = Regex("[\u300c\u300e\u201c\"]([^\u300c\u300d\u300e\u300f\u201c\u201d\"\n]+)[\u300d\u300f\u201d\"]")
        val DIGITS = Regex("\\d+")
        val LATIN = Regex("[A-Za-z][A-Za-z0-9._-]{2,}")
        val PLACE = Regex("\\p{IsHan}{2}(?:\u5c0f\u533a|\u5927\u53a6|\u5e7f\u573a|\u516c\u5bd3|\u82b1\u56ed|\u5355\u5143|\u8def|\u8857|\u5df7|\u5f04|\u9547|\u6751|\u53f7|\u697c|\u680b|\u5ba4|\u533a|\u53bf|\u5e02|\u7701|\u56ed|\u82d1|\u57ce|\u9053|\u91cc|\u6e7e)")
        val PERSON = Regex("\u7528\u6237\u7684|\u7528\u6237|\u6211\u7684|\u6211")
        // Common words ending with a single marker in [PLACE] that are not place names. Only the logos clearly belong to the word itself: "Main Street," "Homeland," "Building Building," "Community"
        // These types of places that are also genuine place name suffixes (Chang'an Avenue, Happy Homeland) are not accepted; it's better to reject them occasionally. "Yilu," "Malu," and "Mountain Areas" are also not accepted:
        // "Keji 1st Road," "Second Road," and "Baoshan District" are all genuine place names
        val ORDINARY_ENDINGS = setOf(
            "\u77e5\u9053", "\u5473\u9053", "\u9891\u9053", "\u6e20\u9053", "\u901a\u9053", "\u5730\u9053", "\u62a5\u9053", "\u96be\u9053", "\u9053\u8def", "\u601d\u8def", "\u5957\u8def", "The way out", "Sales channels",
            "Here", "There", "Where", "At home", "In my heart", "In my hand", "At night", "Inside the house", "In the city", "kilometers",
            "City", "Supermarkets", "Cities", "Listed", "Store", "Night market", "Park", "Campus", "Paradise", "Orchards",
            "Account", "Account", "Model", "Number", "Signal", "Symbol", "Title", "Question mark", "Nickname", "Slogan", "Mobile phone number", "WeChat ID", "Official WeChat account", "Order number",
            "Region", "Urban area", "Suburbs", "Go upstairs", "Go downstairs", "Save", "Reflection",
            "Classroom", "Bedroom", "Bathroom", "Office", "Meeting room", "Laboratory", "Lounge", "Going to the streets", "Shopping", "Countryside", "Rural areas", "Town", "Township",
        )
        // Common words starting with a sign: the first two characters plus it are taken as place names by [PLACE]. Phrases like "On the road," "At the intersection," "On the street," or "In the village" follow the actual place name
        // Directions are not accepted (the 'Renmin Road' in 'Shops on Renmin Road' is real).
        // Anything starting with provincial, municipal, district, county, town, or village is not accepted: administrative divisions often follow directly with the institution name, such as "Nanjing Civil Affairs Bureau" or "Chaoyang District Branch."
        // When split down from 'Guangdong Provincial Public Institution' and 'Lijia Village Committee,' it would be 'citizen,' 'distinguish,' 'shengshi,' and 'villager,' so the real place name would be mistaken for common words and omitted
        val ORDINARY_STARTS = setOf(
            "City", "Reasoning", "Apologize", "Props", "Morality", "Inside", "Inside", "Inside",
            "Number", "and was renowned for his reputation", "A call to action", "Stairs", "Inside", "Outdoors", "A pillar of the state",
        )
    }
}
