package com.wangzan101.ultronpro.core.learn.memory

import java.text.Normalizer

/**
 * The user himself said: "The opening, interposition and follow-up answer to this mission does not count his own words (screens, page description of the browser page, the answers to the ULTRON-PRO and attachments, etc.) and the answers to the question
 * Quoting his own words counts), notes when taking over and returning; plus his own words in previous rounds of the same conversation ([addEarlier]).
 * The `quote` and specific value of memory and skills must come from them (unify all half-widths, and compare after removing the leading and trailing blanks) - the words in the screen, web page, and tool results are not counted.
 */
class UserUtterances {
    private val texts = mutableListOf<String>()
    /** The user's own words in the previous rounds of the same conversation, "Remember the address" can be quoted; no [all], automatic extraction and no duplicate of the task summary. */
    private val earlier = mutableListOf<String>()
    /** The only original words that can be quoted across rounds: the user in the previous round clearly confirmed the assistant’s suggestions/questions in the previous round. */
    private var previousConfirmation: String? = null

    @Synchronized fun add(text: String) {
        if (text.isNotBlank()) texts += text
    }

    @Synchronized fun addEarlier(text: String) {
        if (text.isNotBlank()) earlier += text
    }

    private fun said(): List<String> = texts + earlier

    /** For users in this round; only use it for automatic extraction, and do not regard the previous rounds and the previous round of confirmation as this round again. */
    val all: List<String> @Synchronized get() = texts.toList()

    /**
     * The only cross-cycle exception to registration. [confirmation] is the last round of user-specific words, and [proposal] is the answer of the assistant that was right next to it.
     * Suggestions/questions and clear affirmations must be read from the original text (see [MemoryConfirmations] for each interface language); negations, error corrections, ordinary statements and earlier rounds will not be registered.
     */
    @Synchronized fun addPreviousConfirmation(confirmation: String, proposal: String, proposalStatus: String) {
        previousConfirmation = null
        if (proposalStatus != "succeeded" && proposalStatus != "unverified") return
        if (!MemoryConfirmations.isProposal(proposal)) return
        val text = confirmation.trim()
        if (text.isEmpty() || MemoryConfirmations.negates(text) || !MemoryConfirmations.confirms(text)) return
        previousConfirmation = text
    }

    /** Cleared every time the task starts: What was said in the previous task does not count this time, and cross-round confirmation must be re-registered as above. */
    @Synchronized fun clear() {
        texts.clear()
        earlier.clear()
        previousConfirmation = null
    }

    /**
     * The specific values in [content] cannot be found in [quote] or what the user said this time: the values copied from the screen when the model is paraphrasing.
     * Specific value = content within quotation marks, numbers (Chinese numbers, separated numbers are first unified into a string of Arabic numerals), English/numbers with more than 3 letters,
     * Address clips (named place names with the first two words, such as "one platinum" for Zhang Jianglu; only two words, with the model not being rejected by mistake).
     * The words in the logo (dove, li, park, city, number...) are the end or the beginning of many common words: "know" "city" is not the address
     * When paraphrasing, changing the words to bring them out does not add up to the specific value ([ordinaryWord]).
     * The first two sides of the project were compared to the first two, which were to remove the word "user" and "me" in order not to allow a third person to claim that the transposition itself caused a false rejection.
     *
     * Limitations: Chinese names without quotation marks, unmarked names ( "to Wang Xiaoming"); such forms are viewed by users on the alert and result cards.
     */
    @Synchronized fun unsupportedSpecifics(content: String, quote: String): List<String> =
        unsupportedSpecifics(content, quote, said())

    /**
     * When modifying a memory, use: the same as [unsupportedSpecifics], in addition, the contents of [known] (the original content and keywords of the memory) also count——
     * The exact value that comes from the original is not new. Users will not repeat the address, number, if they "make it simpler."
     */
    @Synchronized fun unsupportedEditSpecifics(content: String, quote: String, known: List<String>): List<String> =
        unsupportedSpecifics(content, quote, said() + known)

    /** memory_save Only when the quotation itself comes from the previous round of confirmation, the passage will be included in the specific value check; the rest will be checked according to what the user said. */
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
     * This part of the [PLACE] mission is actually a common word, not an address: the common word ( "know") ending with a single sign ( "Park" "cell phone") is a very common word, but it is a very common word for a single symbol
     * The first one is the "city" in the "city" and "in" in the "in".
     * The place where the name ends with these words ( "Phaoyang Park") is therefore not recognized; the address is usually also marked with a road name, a sign number, and those that are checked.
     */
    private fun ordinaryWord(text: String, m: MatchResult): Boolean {
        val v = m.value
        if (v.length != 3) return false
        if (v.substring(1) in ORDINARY_ENDINGS || v in ORDINARY_ENDINGS) return true
        val next = text.getOrNull(m.range.last + 1) ?: return false
        return "${v[2]}$next" in ORDINARY_STARTS
    }

    /** Quotations of less than 2 words do not count: one or two words can be found in any sentence. Ordinary writing only recognizes this round. */
    @Synchronized fun contains(quote: String): Boolean = matches(quote, said())

    /** When modifying or deleting the memory, use the complete original words to check the context of the quotation, such as the negation before the quotation. */
    @Synchronized internal fun matchingCurrentMessages(quote: String): List<String> =
        matchingMessages(quote, texts).toList()

    /**
     * In which sentence of the current round the quotation falls, and which clauses are included in it (cut according to sentence reading): Each sentence is in one group; it is empty when there is no sentence in the current round that contains a quotation.
     * "Don't remember my address, remember my tea" with the quote "Don't remember my address" on the first sentence, which says "Remember" cannot be lent.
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

    /** memory_save also recognizes the last round of explicit acknowledgments that have been registered; assistant suggestions themselves are never quoteable user quotes. */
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
        // Word reading (including Japanese commas, Arabic commas and question marks); English period only counts when the latter is empty or ends (dots in 3.5, example.com)
        val CLAUSE_END = Regex("[,،、。;；!！?？؟\\n]|\\.(?=\\s|$)")
        val QUOTED = Regex("[「『“\"]([^「」『』“”\"\n]+)[」』”\"]")
        val DIGITS = Regex("\\d+")
        val LATIN = Regex("[A-Za-z][A-Za-z0-9._-]{2,}")
        val PLACE = Regex("\\p{IsHan}{2}(?:Sub-districts|Building|Square.|Apartment|Gardens.|Units|Road|Who?|The alley.|Do it.|Town|Village|No. No.|Building|Tong|Room|Sector|County|City|Province|Park|Zen|City|Dow|Lee.|Bay)")
        val PERSON = Regex("The user's hyenas are givin' me")
        // The word ends with a single sign in [PLACE], but not a place name. Only the symbol clearly belongs to the word itself
        // The "long road" "land" is not accepted either:
        // "Technology" "The Second Road" "Bow Mountain" is a real name
        val ORDINARY_ENDINGS = setOf(
            "know", "taste", "channel", "channel", "channel", "authentic", "report", "could it be", "road", "idea", "routine", "way out", "sales",
            "here", "there", "where", "home", "heart", "hand", "night", "house", "city", "kilometer",
            "city", "supermarket", "city", "listing", "store", "night market", "park", "campus", "paradise", "orchard",
            "Account", "Account number", "Model", "Numbering", "Signal", "Symbol", "Title", "Question mark", "- Alien", "Spell", "Cell phone number", "Micro-Communication", "Public ID", "Order number",
            "region", "urban", "suburban", "upstairs", "downstairs", "saving", "reflection",
            "Classroom", "Bedroom", "Bathroom", "Office", "Conference Room", "Laboratory", "Lounge", "Street", "Shopping", "Country", "Rural", "Town", "Township",
        )
        // The first two words and it was used as a place name by [PLACE]. The "roadway" "roadway" "town" and "village" etc
        // The "People's Road" in the "People's Road" is true.
        // None of the heads of provinces, cities, districts, towns, villages: the administrative divisions follow the name of the institution directly, the Nanjing City Civil Affairs Department, the Dynasty and the Sun Division
        // The Li's Villagers Committee, which is the department of Guangdong, is to open up and see the "civilian" and "exceptional" and "village" and the real names are to be taken out as ordinary words
        val ORDINARY_STARTS = setOf(
            "city", "reason", "apology", "props", "moral", "inside", "inside", "inside",
            "number", "title", "call", "stairs", "indoor", "outdoor", "pillar",
        )
    }
}
