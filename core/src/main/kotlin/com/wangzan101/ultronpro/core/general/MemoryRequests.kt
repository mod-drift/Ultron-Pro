package com.wangzan101.ultronpro.core.general

/**
 * Several sets of expressions in a language that require recording or correction or deletion. [prepare] First, unify the words to be judged (such as lowercase), then match each one individually.
 * The rules for judging are the same as in Chinese and English: when asked to check clauses, first remove the part "ask if it remembers," and if the clause contains words that say "not to be remembered," it does not count;
 * If you want to revise/delete, look at the citation; if not, just ask to see the entire sentence where the citation is (the model might omit the preceding "don't" outside the citation).
 */
private class Phrases(
    /** This pipe uses the interface language (language code, same as values<Language>-, and ids written in Indonesian). */
    val languages: List<String>,
    /** Negative words are homomorphic to English (Spanish and Portuguese no): their negation is not used to veto requests in both Chinese and English. */
    val negationLooksEnglish: Boolean = false,
    val prepare: (String) -> String = { it },
    val save: Regex,
    val recallQuestion: Regex,
    val saveNegation: Regex,
    val update: Regex,
    val updateNegation: Regex,
    val delete: Regex,
    val deleteNegation: Regex,
    val hypothetical: Regex,
    val askingHow: Regex,
) {
    /** If there is no verbal statement in this half, it is null; Sometimes I don't want to remember it. */
    fun asksToRemember(clause: String): Boolean? {
        val c = prepare(clause)
        if (!save.containsMatchIn(recallQuestion.replace(c, " "))) return null
        return !saveNegation.containsMatchIn(c)
    }
    fun negatesRemember(clause: String): Boolean = saveNegation.containsMatchIn(prepare(clause))
    fun requests(op: String, quote: String): Boolean = request(op).containsMatchIn(prepare(quote))
    fun negates(op: String, message: String): Boolean = negation(op).containsMatchIn(prepare(message))
    /** "If I say..." and "What would you do?" are both here, just asking what it would do. */
    fun onlyAsking(message: String): Boolean {
        val m = prepare(message)
        return hypothetical.containsMatchIn(m) && askingHow.containsMatchIn(m)
    }
    private fun request(op: String) = if (op == "update") update else delete
    private fun negation(op: String) = if (op == "update") updateNegation else deleteNegation
}

/**
 * The terms "let it remember" and "let it change/delete" in various languages are judged by [MemorySave], [[MemoryEdit] as "did the user explicitly request this round?"
 * A language is a block ([Phrases]), which only includes verb expressions without ambiguity; The regular terms for the Chinese and English sections were originally in [MemoryTools], copied as is.
 * Adding a new language means adding another piece; if you're unsure, just delete the whole section—deleting it only reverts to 'not acknowledging' that language, and the rest remain unaffected.
 */
internal object MemoryRequests {
    /**
     * This half sentence lets it remember: remember, record, write into memory, save, save, don't forget, remember, save, add... to memory。 Only recognize verbs as explicit statements
     * (The same applies to the [MemoryEdit] that modifies and deletes memories), just mentioning the word "memory" doesn't count—if you make a mistake, you just store something the user didn't agree to, and you'd rather not acknowledge it.
     * Only used when receiving "ULTRON-PRO self-summarized": users don't need these words as usual. Here, only the terms are used in Chinese and English; other languages each have their own parts (see below).
     */
    private val SAVE_REQUEST = Regex(
        "[\u8bb0\u8a18](?:\u4f4f|\u4e0b|\u4e00\u4e0b|\u4e00[\u6761\u689d]|\u4e00[\u7b14\u7b46]|[\u51e0\u5e7e][\u6761\u689d]|\u5230|[\u8fdb\u9032]|\u5165|[\u7740\u8457]|\u597d|\u4e0a|\u5427|[\u5f55\u9304](?:\u4e00\u4e0b|\u4e0b|\u5230|[\u8fdb\u9032]|\u5728))|" +
            "[\u5199\u5beb][\u5165\u8fdb\u9032\u5230]|\u5b58[\u5165\u8fdb\u9032\u5230\u4e0b\u4e00\u4e0a\u5427]|\u5b58\u8d77[\u6765\u4f86]|\u4fdd\u5b58|\u5132\u5b58|[\u522b\u5225]\u5fd8|\u4e0d\u8981\u5fd8|(?:\u52a0|\u6dfb\u52a0|\u653e|\u6536)[\u5230\u8fdb\u9032\u5165]\\S{0,8}?(?:\u8bb0\u5fc6|\u8a18\u61b6)|" +
            "\\b(?:remember|memori[sz]e|save|store|note\\s+(?:that|this|it|down)|keep\\s+in\\s+mind|" +
            "(?:add|write|put|commit)\\b[^,.;!?\\n]{0,40}?\\b(?:to|in|into)\\s+(?:your\\s+|the\\s+|my\\s+)?memor(?:y|ies))\\b",
        RegexOption.IGNORE_CASE,
    )
    /** Ask if it remembers, not make it remember. */
    private val RECALL_QUESTION = Regex("\\b(?:do|did)\\s+you\\s+(?:still\\s+|even\\s+)?remember\\b|\\bwhat\\s+(?:do|did|can)\\s+you\\s+remember\\b", RegexOption.IGNORE_CASE)
    /** This half of the sentence forbids memorization: 'Don't remember,' 'Don't save these,' 'Don't save.' "Don't forget to write it down" "Don't remember" is not so. */
    private val SAVE_NEGATION = Regex(
        "(?<![\u80fd\u8981\u7528\u53ef])(?:\u4e0d|\u522b|\u5225|\u52ff|\u65e0\u9700|\u7121\u9700|\u65e0\u987b|\u7121\u9808|\u7981\u6b62)\\s*(?:\u8981|\u7528|\u518d|\u53bb|\u5fc5|\u8be5|\u8a72|\u5e94\u8be5|\u61c9\u8a72|\u8bb8|\u8a31|\u51c6|\u53ef\u4ee5|\u80fd)?\\s*(?:\u628a[^,\uff0c\u3002;\uff1b!\uff01?\uff1f\\n]{0,12}?)?(?:\u7ed9\u6211|\u7d66\u6211|\u5e2e\u6211|\u5e6b\u6211|\u66ff\u6211)?\\s*" +
            "(?:[\u8bb0\u8a18](?![\u5f97\u5fc6\u61b6\u6027])|[\u5199\u5beb][\u5165\u8fdb\u9032\u5230\u4e0b]|\u5b58(?![\u5728\u6b3e\u8d27\u8ca8\u91cf\u50a8\u5132])|\u4fdd\u5b58|\u5132\u5b58)|" +
            "\\b(?:do\\s+not|don'?t|never|no\\s+need\\s+to|not\\s+to|shouldn'?t|should\\s+not|mustn'?t|must\\s+not|won'?t|without)\\s+" +
            "(?:ever\\s+|actually\\s+|please\\s+|you\\s+)?(?:remember|memori[sz]e|sav(?:e|ing)|stor(?:e|ing)|not(?:e|ing)|keep(?:ing)?|add(?:ing)?|writ(?:e|ing)|put(?:ting)?|commit(?:ting)?)\\b",
        RegexOption.IGNORE_CASE,
    )
    // To change: various expressions of the character 'change' (change to, make it simpler, change it a bit; "Change the sky" or "change" do not count), and simplify, merge, organize, or replace are all words for "change."
    // If you only accept these fixed phrases, "making those few points more concise" will be treated as if no changes were needed
    private const val UPDATE_WORDS = "\u4fee\u6539|\u6539(?![\u5929\u65e5\u671f\u53d8\u8b8a\u9769\u5584\u89c2\u89c0\u53e3])|\u66f4\u65b0|\u66f4\u6b63|\u7f16\u8f91|\u7de8\u8f2f|\u7cbe\u7b80|\u7cbe\u7c21|\u7f29\u77ed|\u7e2e\u77ed|\u7b80\u5316|\u7c21\u5316|\u538b\u7f29|\u58d3\u7e2e|\u5408\u5e76|\u5408\u4f75|\u6574\u7406|\u91cd\u5199|\u91cd\u5beb|\u6362\u6210|\u63db\u6210|\u66ff\u6362|\u66ff\u63db|\u8c03\u6574|\u8abf\u6574|\u6da6\u8272|\u6f64\u8272"
    private const val UPDATE_WORDS_EN = "update|change|edit|correct|rewrite|reword|rephrase|shorten|simplify|merge|replace|trim|tidy"
    private const val DELETE_WORDS = "\u5220|\u522a|\u5fd8\u6389|\u5fd8\u8bb0|\u5fd8\u8a18|\u53bb\u6389|\u79fb\u9664|\u6e05\u6389|\u6e05\u9664"
    private const val DELETE_WORDS_EN = "delete|forget|remove|erase|drop"
    // "Can it be changed?" "Should it be deleted" is a question or a request to do it, not a denial: the word "no" immediately following the same word before it does not count as a negation
    private const val NOT = "(?<![\u80fd\u8981\u7528\u53ef])(?:\u4e0d|\u522b|\u5225|\u65e0\u9700|\u7121\u9700|\u65e0\u987b|\u7121\u9808|\u4e0d\u7528|\u4e0d\u5fc5|\u4e0d\u8981|\u4e0d\u80fd|\u4e0d\u51c6|\u7981\u6b62)\\s*(?:\u8981|\u7528|\u518d|\u53bb)?\\s*"
    private const val NOT_EN = "\\b(?:do\\s+not|don't|dont|never|no\\s+need\\s+to)\\s+"
    private val UPDATE_REQUEST = Regex("$UPDATE_WORDS|\\b(?:$UPDATE_WORDS_EN)\\b", RegexOption.IGNORE_CASE)
    private val DELETE_REQUEST = Regex("$DELETE_WORDS|\u522b\u8bb0|\u5225\u8a18|\u4e0d\u8981\u8bb0|\u4e0d\u8981\u8a18|\u53d6\u6d88\u8bb0\u5fc6|\u53d6\u6d88\u8a18\u61b6|\\b(?:$DELETE_WORDS_EN)\\b", RegexOption.IGNORE_CASE)
    private val UPDATE_NEGATION = Regex("$NOT(?:$UPDATE_WORDS)|$NOT_EN(?:$UPDATE_WORDS_EN)\\b", RegexOption.IGNORE_CASE)
    private val DELETE_NEGATION = Regex("$NOT(?:$DELETE_WORDS)|$NOT_EN(?:$DELETE_WORDS_EN)\\b", RegexOption.IGNORE_CASE)

    /**
     * "If I said to delete that article, what would you do?": asking what it would do, not asking it to do it now. Correction and deletion are not the 'discussion or operation' stage
     * (See the MEMORY_WRITE_VERBS of AgentLoop), this approach is rejected here. Both count: a hypothetical statement, plus a question about what it would do—
     * Conditional sentences with only assumptions are often the content to be remembered ("If I say the usual place, it's the one downstairs from the company").
     */
    private val HYPOTHETICAL = Regex("(?:\u5982\u679c|\u5047\u5982|\u8981\u662f|\u5047\u8bbe|\u5047\u8a2d|\u5047\u4f7f)\u6211(?:\u8bf4|\u8aaa|\u8ba9|\u8b93|\u53eb|\u8981)|\\bif\\s+i\\s+(?:said|asked|told|were\\s+to)\\b", RegexOption.IGNORE_CASE)
    private val ASKING_HOW = Regex("\u4f60\u4f1a(?:\u600e\u4e48|\u600e\u6837|\u5982\u4f55)|\u4f60\u6703(?:\u600e\u9ebc|\u600e\u6a23|\u5982\u4f55)|\u4f1a(?:\u53d1\u751f\u4ec0\u4e48|\u600e\u4e48\u6837)|\u6703(?:\u767c\u751f\u4ec0\u9ebc|\u600e\u9ebc\u6a23)|\\b(?:what|how)\\s+would\\s+you\\b|\\bwhat\\s+would\\s+happen\\b", RegexOption.IGNORE_CASE)


    private val zhEn = Phrases(
        languages = listOf("zh", "en"),
        save = SAVE_REQUEST,
        recallQuestion = RECALL_QUESTION,
        saveNegation = SAVE_NEGATION,
        update = UPDATE_REQUEST,
        updateNegation = UPDATE_NEGATION,
        delete = DELETE_REQUEST,
        deleteNegation = DELETE_NEGATION,
        hypothetical = HYPOTHETICAL,
        askingHow = ASKING_HOW,
    )

    // Japanese: to remember, to remember, to remember, to remember, to save, not to forget. "Do you remember?" "Ji Ai nai" is a question about whether it remembers, or saying it doesn't remember
    private val ja = Phrases(
        languages = listOf("ja"),
        save = Regex(
            "\u899a\u3048(?:\u3066(?!\u308b|\u307e\u3059|\u306a\u3044|\u3044|\u305f|\u305d\u3046|\u304a(?!\u3044|\u3051))|\u3068(?:\u3044\u3066|\u3051)|\u308d|\u3055[\u305b\u3057](?:\u3066|\u3066\u3066))|" +
                "\u8a18\u61b6(?:\u3057(?:\u3066(?!\u3044|\u305f|\u307e\u3059|\u305d\u3046)|\u3068\u3044\u3066|\u308d|\u3055[\u305b\u3057](?:\u3066|\u3066\u3066))|\u306b(?:\u6b8b\u3057|\u7559\u3081|\u3068\u3081))|" +
                "\u4fdd\u5b58(?:\u3057(?:\u3066(?!\u3044|\u305f|\u307e\u3059|\u305d\u3046)|\u3068\u3044\u3066|\u308d|\u3055[\u305b\u3057](?:\u3066|\u3066\u3066))|\u3059\u308b\u3053\u3068)|" +
                "\u5fd8\u308c(?:\u306a\u3044\u3067|\u306a\u3044\u3088\u3046|\u305a\u306b|\u3093\u3068(?:\u3044\u3066|\u304f\u308c))",
        ),
        recallQuestion = Regex("\u899a\u3048(?:\u3066(?:\u308b|\u307e\u3059|\u306a\u3044|\u3044|\u305f)|\u308c\u308b|\u3089\u308c\u308b|\u305d\u3046)|\u8a18\u61b6\u3057\u3066(?:\u3044|\u308b|\u307e\u3059)|\u4fdd\u5b58\u3057\u3066(?:\u3044|\u308b|\u307e\u3059)"),
        saveNegation = Regex(
            "\u899a\u3048\u306a\u3044|\u899a\u3048\u306a\u304f\u3066|\u899a\u3048\u305a|\u899a\u3048\u308b\u306a|\u899a\u3048\u308b(?:\u5fc5\u8981|\u7fa9\u52d9)?(?:\u306f|\u3082)?\u306a\u3044|\u8a18\u61b6\u3057\u306a\u3044|\u4fdd\u5b58\u3057\u306a\u3044|\u4fdd\u5b58\u3057\u306a\u304f\u3066|" +
                "\u5fd8\u308c\u3066(?:\u304f\u3060\u3055\u3044|\u304f\u308c|\u304f\u308c\u306a\u3044|\u307b\u3057\u3044|\u3082\u3089|\u3044\u305f\u3060|\u9802|\u3044\u3044|\u826f\u3044|\u304f\u308c\u307e\u305b\u3093|\u3082\u3089\u3048\u308b)|" +
                "\u5fd8\u308c\u3066(?:\u3082)?(?:\u3044\u3044|\u69cb\u308f\u306a\u3044|\u304b\u307e\u308f\u306a\u3044|\u5927\u4e08\u592b|\u7d50\u69cb)",
        ),
        update = Regex(
            "(?:\u5909\u66f4|\u4fee\u6b63|\u8a02\u6b63|\u66f4\u65b0|\u7de8\u96c6|\u6574\u7406)" + JA_NOT_REQUEST + "|\u5909\u3048|\u66f8\u304d\u63db\u3048|\u66f8\u304d\u76f4\u3057|\u76f4\u3057\u3066|\u76f4\u3059|\u76f4\u3057|\u77ed\u304f\u3057|\u77ed\u304f\u307e\u3068\u3081|\u7c21\u6f54\u306b|\u8a00\u3044\u63db\u3048|\u7f6e\u304d\u63db\u3048|\u30ea\u30e9\u30a4\u30c8",
        ),
        updateNegation = Regex(
            "(?:\u5909\u66f4|\u5909\u3048|\u4fee\u6b63|\u8a02\u6b63|\u66f4\u65b0|\u7de8\u96c6|\u6574\u7406|\u76f4\u3057|\u76f4\u3055)(?:\u306f|\u3092)?(?:\u3057)?(?:\u306a\u3044\u3067|\u305a\u306b|\u306a\u3044(?![\u3068\u3068\u306a\u3051])|\u306a\u304f\u3066(?!\u306f|\u3061\u3083)|\u3059\u308b\u306a(?![\u308a\u3068\u3067]))|" +
                "\u5909\u66f4(?:\u306f)?(?:\u4e0d\u8981|\u306a\u3057|\u3084\u3081|\u6b62\u3081)|\u66f4\u65b0(?:\u306f)?(?:\u4e0d\u8981|\u306a\u3057|\u3084\u3081|\u6b62\u3081)|\u4fee\u6b63(?:\u306f)?(?:\u4e0d\u8981|\u306a\u3057)|" +
                JA_KEEP,
        ),
        delete = Regex(
            "(?:\u524a\u9664|\u6d88\u53bb|\u30af\u30ea\u30a2)" + JA_NOT_REQUEST + "|(?:\u9664\u53bb|\u7834\u68c4)(?=\u3057|\u3059)|\u6d88\u3057\u3066|\u6d88\u3059|\u6d88\u3057\u308d|\u6d88\u3057\u3061\u3083|\u524a\u3063\u3066|\u524a\u308b|\u524a\u308a|\u53d6\u308a\u9664\u3044\u3066|\u53d6\u308a\u9664\u304f|\u53d6\u308a\u9664\u304d|\u5916\u3057\u3066|" +
                "\u6368\u3066\u3066|\u6368\u3066\u308b|\u6368\u3066\u3061\u3083|\u5fd8\u308c\u3066(?!\u305f|\u3057\u307e|\u307e\u3057|\u307e\u3059|\u3044)|\u5fd8\u308c\u308d|\u5fd8\u308c\u3068\u3044\u3066",
        ),
        deleteNegation = Regex(
            "(?:\u524a\u9664|\u6d88\u53bb|\u6d88\u3057|\u6d88\u3055|\u524a\u308a|\u524a\u3089|\u524a\u308b|\u53d6\u308a\u9664\u304d|\u53d6\u308a\u9664\u304b|\u9664\u304d|\u9664\u304b|\u7834\u68c4|\u6368\u3066)(?:\u306f|\u3092)?(?:\u3057)?(?:\u306a\u3044\u3067|\u305a\u306b|\u306a\u3044(?![\u3068\u3068\u306a\u3051])|\u306a\u304f\u3066(?!\u306f|\u3061\u3083)|\u3059\u308b\u306a(?![\u308a\u3068\u3067]))|" +
                "\u524a\u9664(?:\u306f)?(?:\u4e0d\u8981|\u306a\u3057|\u3084\u3081|\u6b62\u3081)|" + JA_KEEP,
        ),
        hypothetical = Regex(
            "(?:\u3068|\u3063\u3066)(?:\u8a00\u3063\u305f\u3089|\u8a00\u3048\u3070|\u8a00\u3063\u305f\u5834\u5408|\u8a00\u3046\u305f\u3089|\u983c\u3093\u3060\u3089|\u983c\u3093\u3060\u5834\u5408|\u983c\u307e\u308c\u305f\u3089|\u6307\u793a\u3057\u305f\u3089|\u6307\u793a\u3057\u305f\u5834\u5408|\u547d\u4ee4\u3057\u305f\u3089|\u304a\u9858\u3044\u3057\u305f\u3089|\u304a\u9858\u3044\u3057\u305f\u5834\u5408|\u8a00\u308f\u308c\u305f\u3089|\u8a00\u308f\u308c\u305f\u5834\u5408)|" +
                "(?:\u3088\u3046\u306b|\u306e\u3092)(?:\u983c\u3093\u3060\u3089|\u983c\u3093\u3060\u5834\u5408|\u983c\u307e\u308c\u305f\u3089|\u6307\u793a\u3057\u305f\u3089|\u6307\u793a\u3057\u305f\u5834\u5408|\u547d\u4ee4\u3057\u305f\u3089|\u304a\u9858\u3044\u3057\u305f\u3089|\u304a\u9858\u3044\u3057\u305f\u5834\u5408|\u8a00\u308f\u308c\u305f\u3089|\u8a00\u3063\u305f\u3089|\u8a00\u3063\u305f\u5834\u5408)",
        ),
        askingHow = Regex(
            "\u3069\u3046(?:\u306a\u308a\u307e\u3059\u304b|\u306a\u308b|\u3057\u307e\u3059\u304b|\u3059\u308b|\u5bfe\u5fdc|\u5bfe\u51e6|\u51e6\u7406|\u8003\u3048|\u7b54\u3048|\u8fd4\u4e8b|\u8fd4\u7b54|\u53cd\u5fdc|\u52d5\u304d|\u632f\u308b\u821e|\u6271|\u9032\u3081|\u53d7\u3051\u6b62\u3081|\u601d\u3044\u307e\u3059\u304b|\u601d\u3046)|" +
                "(?:\u3069\u3093\u306a|\u3069\u306e\u3088\u3046\u306a|\u3069\u3046\u3044\u3046)(?:\u5bfe\u5fdc|\u51e6\u7406|\u53cd\u5fdc|\u7b54\u3048|\u56de\u7b54|\u884c\u52d5|\u3075\u308b\u307e\u3044|\u632f\u308b\u821e\u3044|\u52d5\u304d|\u8fd4\u4e8b|\u8fd4\u7b54)|" +
                "\u4f55(?:\u3092)?(?:\u3057\u307e\u3059\u304b|\u3092\u3059\u308b|\u3059\u308b\u3093\u3067\u3059\u304b|\u3059\u308b\u3064\u3082\u308a|\u3059\u308b\u4e88\u5b9a)|(?:\u3069\u3046\u3044\u3046|\u3069\u3093\u306a)(?:\u98a8|\u3075\u3046)\u306b(?:\u3059\u308b|\u3057\u307e\u3059|\u5bfe\u5fdc|\u53cd\u5fdc|\u7b54\u3048|\u8003\u3048)",
        ),
    )
    // 한국어:기억해 줘、기억해 두세요、기억해、저장해 줘、잊지 마세요。 「기억나?」「 기억해요?」 It was asking if it remembered
    private val ko = Phrases(
        languages = listOf("ko"),
        save = Regex(
            koRequest("\uae30\uc5b5") + "|" + koRequest("\uc800\uc7a5") + "|" + koRequest("\uba54\ubaa8") + "|" + koRequest("\uae30\ub85d") + "|" +
                "\uae30\uc5b5\ud558(?:\uc138\uc694|\uc154\uc694|\uc154\uc57c|\uc2dc\uae38|\uc2dc\uae30|\uc2dc\uaca0|\uc2e4\ub798\uc694|\uc2e4\uac8c\uc694|\uc2e4\uac70\uc608\uc694|\uc790)|\uae30\uc5b5\ud558\uace0\\s*\uc788(?:\uc5b4|\uc2b5)\\s*(?:\uc918|\uc8fc\uc138\uc694|\uc8fc\uc138\uc6a9|\uc57c|\uc694)|" +
                "\uae30\uc5b5(?:\ub825)?\\s*(?:\uc5d0\\s*)?(?:\uc800\uc7a5|\uc2ec|\uc0c8\uaca8|\uc785\ud600|\ubc15\uc544|\ub123\uc5b4|\uc62c\ub824|\ub2f4\uc544|\uac01\uc778|\ub0a8\uc544|\ub0a8\uaca8|\ub450\uc5b4|\ub450\uace0|\uae30\ub85d)|" +
                "\uc801\uc5b4\\s*(?:\ub46c|\ub450|\ub194|\ub193)|\uc678\uc6cc(?!\\s*(?:\uc57c|\ubd10|\ubcf4|\uc694))|" +
                "\uc78a\uc9c0\\s*(?:\ub9c8|\ub9d0)|\uc78a\uc5b4\ubc84\ub9ac\uc9c0\\s*(?:\ub9c8|\ub9d0)|\uc78a\uc9c0\\s*\uc54a|\ubabb\\s*\uc78a|\uc78a\uc73c\uba74\\s*\uc548\\s*\ub3fc",
        ),
        recallQuestion = Regex(
            "\uae30\uc5b5(?:\ub098|\ub098\uc694|\ub098\ub2c8|\uc774\\s*\ub098|\uc774\\s*\uc548\\s*\ub098|\\s*\uc548\\s*\ub098|\uc774\\s*\uc548\ub098|\\s*\uc548\ub098|\ubabb\\s*\ud558|\ud558\uc9c0\\s*\ubabb|\ud588\uc5b4|\ud588\ub098\uc694|\ud558\uc168\ub098\uc694|\ud558\ub098\uc694|\ud569\ub2c8\uae4c|\ud558\uc2ed\ub2c8\uae4c|\ud574\uc694|" +
                "\ud558\uace0\\s*\uc788\uc5b4\uc694|\ud558\uace0\\s*\uacc4\uc138\uc694|\ud558\uace0\\s*\uacc4\uc2dc|\ub0ac)|\uc0dd\uac01(?:\ub098|\uc548\\s*\ub098|\uc774\\s*\uc548\\s*\ub098|\uc774\\s*\ub098\uc694|\ub098\uc694)|\uae30\uc5b5\ud574\\s*(?:\ubd10|\ubcf4|\ubd24)|\uc678\uc6e0|\uc800\uc7a5\ud588",
        ),
        saveNegation = Regex(
            "(?:\uae30\uc5b5|\uc800\uc7a5|\uba54\ubaa8|\uae30\ub85d|\uc678\uc6b0)(?:\ud558)?\\s*\uc9c0\\s*(?:\ub9c8|\ub9d0|\uc54a)|" +
                "(?:\uae30\uc5b5|\uc800\uc7a5|\uba54\ubaa8|\uae30\ub85d)(?:\uc744|\ub97c|\uc740|\ub294)?\\s*(?:\uc548|\ubabb)\\s*(?:\ud574|\ud558|\ud560|\ud558\uace0|\ud588\ub2e4|\ud560\uac8c)|" +
                "(?:\uae30\uc5b5|\uc800\uc7a5|\uba54\ubaa8|\uae30\ub85d|\uc678\uc6b8|\uc678\uc6b0)(?:\ud560|\ud558\ub294)?\\s*\ud544\uc694\\s*(?:\ub294|\uc740)?\\s*\uc5c6|\uc801(?:\uc5b4)?\\s*(?:\ub450|\ub193)(?:\uc9c0)?\\s*(?:\ub9c8|\ub9d0)|" +
                "\uc78a\uc5b4\\s*(?:\ubc84\ub824|\ubc84\ub9ac|\uc918|\uc8fc\uc138\uc694|\uc8fc\uc138\uc6a9|\ub3c4\\s*\ub3fc|\ub3c4\\s*\ub3fc\uc694|\ub3c4\\s*\uc88b\uc544|\ub3c4\\s*\uad1c\ucc2e|\uac00|\uc138\uc694)|" +
                "(?:\uae30\uc5b5|\uba38\ub9ac|\uba38\ub9bf\uc18d)\\s*(?:\uc5d0\uc11c|\uc18d\uc5d0\uc11c|\uc18d)?\\s*(?:\uc9c0\uc6cc|\uc9c0\uc6b0|\uc0ad\uc81c|\uc5c6\uc560|\uc81c\uac70|\uce58\uc6cc|\ubc84\ub824|\ube44\uc6cc|\uaebc\ub0b4)",
        ),
        update = Regex(
            "(?:\uc218\uc815|\ubcc0\uacbd|\ud3b8\uc9d1|\uc5c5\ub370\uc774\ud2b8|\uac31\uc2e0|\uc815\ub9ac|\ub300\uccb4|\uad50\uccb4)" + KO_NOT_REQUEST +
                "|\uace0\uce58|\uace0\uccd0|\ubc14\uafb8|\ubc14\uafd4|\ub2e4\uc2dc\\s*(?:\uc4f0|\uc368|\uc791\uc131)|\uc7ac\uc791\uc131|\uc904\uc774|\uc904\uc5ec|\ud569\uce58|\ud569\uccd0|\ucd95\uc57d",
        ),
        updateNegation = Regex(koNegated(KO_UPDATE_WORDS) + "|" + KO_KEEP),
        delete = Regex(
            "(?:\uc0ad\uc81c|\uc81c\uac70)" + KO_NOT_REQUEST + "|\uc9c0\uc6b0(?!\uac1c)|\uc9c0\uc6cc|\uc5c6\uc560|\ubc84\ub824|\ubc84\ub9ac(?:\uc790|\ub77c\uace0|\ub780|\ub798|\uc57c|\uace0\\s*\uc2f6)|" +
                "\uae4c\uba39(?:\uc5b4|\uc5b4\uc694|\uc5b4\uc918|\uc790|\uace0)|\uc78a\uc5b4\\s*(?:\ubc84\ub824|\ubc84\ub9ac|\uc918|\uc8fc\uc138\uc694|\uc8fc\uc138\uc6a9|\uac00|\uc138\uc694)",
        ),
        deleteNegation = Regex(koNegated(KO_DELETE_WORDS) + "|" + KO_KEEP),
        hypothetical = Regex(
            "(?:\ub2ec\ub77c\uace0|\ub2e4\uace0|\ub77c\uace0|\ud574\\s*\ub2ec\ub77c)\\s*(?:\uace0)?\\s*(?:\ud558\uba74|\ud588|\ubd80\ud0c1|\uc694\uccad|\uc2dc\ud0a4|\uc9c0\uc2dc)|\ud558\ub77c\uace0\\s*(?:\ud558\uba74|\ud588|\uc2dc\ud0a4|\uc9c0\uc2dc|\ub9d0|\ubd80\ud0c1)",
        ),
        askingHow = Regex(
            "(?:\uc5b4\ub5bb\uac8c|\uc5b4\ub5a4|\ubb34\uc5c7\uc744|\ubb58|\ubb50\ub77c\uace0|\ubb34\uc2a8)\\s*.{0,12}?(?:\ud560\\s|\ud558\ub294\uc9c0|\ud560\uc9c0|\ud560\uae4c|\ud558\uc2dc|\ud558\uc2e4|\ud558\ub824|\ud589\ub3d9|\ub300\uc751|\ubc18\uc751|\ucc98\ub9ac|\ub300\ucc98|\ub2f5|\ub300\ub2f5|\ub2f5\ud560|\ub9d0\ud560|\uc9c4\ud589|\uc811\uadfc|\uacc4\ud68d|\uc0dd\uac01|" +
                "\ucde8\ud560|\ucde8\ud558|\ub420|\ub418|\ubc8c\uc5b4\uc9c0|\uc77c\uc5b4\ub098|\uc0dd\uae30|\ubc1c\uc0dd|\ud574\uc57c|\ud558\uaca0|\ud560\uac83|\ud560\uac74|\ud560\uac70|\ud558\ub098\uc694|\ud569\ub2c8\uae4c|\ud560\uae4c\uc694)|" +
                "\uc5b4\ub5bb\uac8c\\s*\ub418|\uc5b4\ub5bb\uac8c\\s*\ub3fc|\uc5b4\ub5bb\uac8c\\s*\ub420\uae4c|\ubb34\uc5c7\uc774\\s*(?:\uc77c\uc5b4\ub098|\ubc8c\uc5b4\uc9c0|\ubc1c\uc0dd|\uc0dd\uae30)|\ubb50\uac00\\s*(?:\uc77c\uc5b4\ub098|\ubc8c\uc5b4\uc9c0|\ubc1c\uc0dd|\uc0dd\uae30)",
        ),
    )
    // Русский:запомни、сохрани、не забудь、возьми на заметку。 「ты помнишь?」「 вы помните?」 It's asking if it remembers
    private val ru = Phrases(
        languages = listOf("ru"),
        prepare = { it.lowercase() },
        save = Regex(
            "\u0437\u0430\u043f\u043e\u043c\u043d(?:\u0438(?:\u0442\u0435)?${W1}|\u0438\u0442\u044c${W1}|\u0438\u043d\u0430\u0439(?:\u0442\u0435)?${W1})|\u0441\u043e\u0445\u0440\u0430\u043d(?:\u0438(?:\u0442\u0435)?${W1}|\u0438\u0442\u044c${W1}|\u044f\u0439(?:\u0442\u0435)?${W1})|" +
                "\u0437\u0430\u043f\u0438\u0448(?:\u0438|\u0438\u0442\u0435)${W1}(?!\\s*(?:\u0432\u0438\u0434\u0435\u043e|\u0437\u0432\u0443\u043a|\u0433\u043e\u043b\u043e\u0441|\u043f\u0435\u0441\u043d|\u0440\u043e\u043b\u0438\u043a|\u044d\u043a\u0440\u0430\u043d|\u0437\u0432\u043e\u043d\u043e\u043a|\u0440\u0430\u0437\u0433\u043e\u0432\u043e\u0440|\u0444\u0438\u043b\u044c\u043c|\u0442\u0440\u0435\u043a|\u043c\u0443\u0437\u044b\u043a))|" +
                "\u0432\u043e\u0437\u044c\u043c\u0438(?:\u0442\u0435)?\\s*\u043d\u0430\\s*\u0437\u0430\u043c\u0435\u0442\u043a\u0443|\u043d\u0435\\s*\u0437\u0430\u0431\u0443\u0434\u044c(?:\u0442\u0435)?${W1}|\u043d\u0435\\s*\u0437\u0430\u0431\u044b\u0432\u0430\u0439(?:\u0442\u0435)?${W1}|" +
                "\u0434\u0435\u0440\u0436(?:\u0438|\u0438\u0442\u0435)\\s*\u0432\\s*(?:\u0443\u043c\u0435|\u0433\u043e\u043b\u043e\u0432\u0435|\u043f\u0430\u043c\u044f\u0442\u0438)|\u0437\u0430\u043d\u0435\u0441(?:\u0438|\u0438\u0442\u0435)\\s*\u0432\\s*\u043f\u0430\u043c\u044f\u0442\u044c|${W0}(?<!\u0432\u044b )\u043f\u043e\u043c\u043d\u0438(?:\u0442\u0435)?${W1}",
        ),
        recallQuestion = Regex(
            "\u043f\u043e\u043c\u043d\u0438\u0448\u044c|\u043f\u043e\u043c\u043d\u044e|\u0432\u044b\\s+\u043f\u043e\u043c\u043d\u0438\u0442|\u043f\u043e\u043c\u043d\u0438\u0442(?:\u0435)?\\s*(?:\u043b\u0438\\s+)?(?:\u0432\u044b|\u0442\u044b)|\u0437\u0430\u043f\u043e\u043c\u043d\u0438\u043b(?:\u0430|\u0438|\u043e)?${W1}|\u0437\u0430\u043f\u043e\u043c\u043d\u0438\u0448\u044c|\u0432\u0441\u043f\u043e\u043c\u043d|\u043d\u0435\\s+\u043f\u043e\u043c\u043d\u0438\u0442|\u0437\u0430\u043f\u043e\u043c\u0438\u043d\u0430\u0435\u0448\u044c",
        ),
        saveNegation = Regex(
            "${W0}\u043d\u0435\\s+(?:\u043d\u0430\u0434\u043e|\u043d\u0443\u0436\u043d\u043e|\u0441\u0442\u043e\u0438\u0442|\u043e\u0431\u044f\u0437\u0430\u0442\u0435\u043b\u044c\u043d\u043e|\u0442\u0440\u0435\u0431\u0443\u0435\u0442\u0441\u044f|\u043f\u043e\u043a\u0430)?\\s*" + RU_GAP + "(?:\u044d\u0442\u043e\\s+|\u0432\u0441[\u0435\u0451]\\s+\u044d\u0442\u043e\\s+|\u0442\u0430\u043a\\s+)?" +
                "(?:\u0437\u0430\u043f\u043e\u043c\u0438\u043d\u0430\u0439|\u0437\u0430\u043f\u043e\u043c\u0438\u043d\u0430\u0439\u0442\u0435|\u0437\u0430\u043f\u043e\u043c\u0438\u043d\u0430\u0442\u044c|\u0437\u0430\u043f\u043e\u043c\u043d\u0438\u0442\u044c|\u0437\u0430\u043f\u043e\u043c\u043d\u0438|\u0437\u0430\u043f\u043e\u043c\u043d\u0438\u0442\u0435|\u0441\u043e\u0445\u0440\u0430\u043d\u044f\u0439|\u0441\u043e\u0445\u0440\u0430\u043d\u044f\u0439\u0442\u0435|\u0441\u043e\u0445\u0440\u0430\u043d\u044f\u0442\u044c|\u0441\u043e\u0445\u0440\u0430\u043d\u0438|\u0441\u043e\u0445\u0440\u0430\u043d\u0438\u0442\u0435|" +
                "\u0437\u0430\u043f\u0438\u0441\u044b\u0432\u0430\u0439|\u0437\u0430\u043f\u0438\u0441\u044b\u0432\u0430\u0439\u0442\u0435|\u0437\u0430\u043f\u0438\u0441\u0430\u0442\u044c|\u0437\u0430\u043f\u0438\u0448\u0438|\u0437\u0430\u043f\u0438\u0448\u0438\u0442\u0435|\u0434\u0435\u0440\u0436\u0438|\u0434\u0435\u0440\u0436\u0438\u0442\u0435|\u0434\u0435\u0440\u0436\u0430\u0442\u044c|\u0437\u0430\u043d\u043e\u0441\u0438|\u0437\u0430\u043d\u043e\u0441\u0438\u0442\u044c)|" +
                "(?:\u0437\u0430\u043f\u043e\u043c\u0438\u043d\\p{L}+|\u0441\u043e\u0445\u0440\u0430\u043d\\p{L}+|\u0437\u0430\u043f\u0438\u0441\u044b\u0432\u0430\\p{L}+)\\s+\u043d\u0435\\s+(?:\u043d\u0430\u0434\u043e|\u043d\u0443\u0436\u043d\u043e|\u0441\u0442\u043e\u0438\u0442|\u043e\u0431\u044f\u0437\u0430\u0442\u0435\u043b\u044c\u043d\u043e)|" +
                "\u043c\u043e\u0436\u043d\u043e\\s+\u043d\u0435\\s+(?:\u0437\u0430\u043f\u043e\u043c\u0438\u043d\u0430\u0442\u044c|\u0441\u043e\u0445\u0440\u0430\u043d\u044f\u0442\u044c|\u0437\u0430\u043f\u0438\u0441\u044b\u0432\u0430\u0442\u044c)|(?<!\u043d\u0435\\s)\u0437\u0430\u0431\u0443\u0434\u044c(?:\u0442\u0435)?${W1}",
        ),
        update = Regex("\u0438\u0437\u043c\u0435\u043d(?!(?:\u0435\u043d\u0438|\u0451\u043d|\u0435\u043d))|\u043e\u0431\u043d\u043e\u0432(?!\u043b)|\u0438\u0441\u043f\u0440\u0430\u0432(?!(?:\u0435\u043d\u0438|\u0451\u043d|\u0435\u043d))|\u0443\u043a\u043e\u0440\u043e\u0442\u0438|(?:\u0441\u0434\u0435\u043b\u0430\u0439|\u0441\u0434\u0435\u043b\u0430\u0439\u0442\u0435)\\s+(?:\\p{L}+\\s+){0,3}?\u043a\u043e\u0440\u043e\u0447\u0435|" + RU_UPDATE_WORDS),
        updateNegation = Regex(ruNegated(RU_UPDATE_NEGATION_WORDS) + "|" + RU_KEEP),
        delete = Regex("\u0443\u0434\u0430\u043b(?!(?:\u0435\u043d\u0438|\u0451\u043d|\u0435\u043d))|" + RU_DELETE_WORDS),
        deleteNegation = Regex(ruNegated(RU_DELETE_NEGATION_WORDS) + "|" + RU_KEEP),
        hypothetical = Regex(
            "(?:\u0435\u0441\u043b\u0438|\u043a\u043e\u0433\u0434\u0430\\s+\u0431\u044b|\u0435\u0436\u0435\u043b\u0438|\u0447\u0442\u043e\\s+\u0435\u0441\u043b\u0438|\u0430\\s+\u0435\u0441\u043b\u0438)\\s+(?:\u044f\\s+)?(?:\u0431\u044b\\s+)?(?:\u044f\\s+)?(?:\u0432\u0434\u0440\u0443\u0433\\s+)?(?:\u044f\\s+)?" +
                "(?:\u0441\u043a\u0430\u0436\u0443|\u0441\u043a\u0430\u0437\u0430\u043b(?:\u0430|\\s+\u0431\u044b)?|\u043f\u043e\u043f\u0440\u043e\u0448\u0443|\u043f\u043e\u043f\u0440\u043e\u0441\u0438\u043b(?:\u0430|\\s+\u0431\u044b)?|\u0437\u0430\u0445\u043e\u0447\u0443|\u0432\u0435\u043b[\u044e\u044e]|\u043f\u0440\u0438\u043a\u0430\u0436\u0443|\u043f\u043e\u0440\u0443\u0447\u0443)|" +
                "\u0435\u0441\u043b\u0438\\s+\u0431\u044b\\s+\u044f\\s+(?:\u0441\u043a\u0430\u0437\u0430\u043b|\u043f\u043e\u043f\u0440\u043e\u0441\u0438\u043b|\u043f\u043e\u043f\u0440\u043e\u0441\u0438\u043b\u0430|\u0441\u043a\u0430\u0437\u0430\u043b\u0430|\u0432\u0435\u043b\u0435\u043b|\u043f\u0440\u0438\u043a\u0430\u0437\u0430\u043b|\u0437\u0430\u0445\u043e\u0442\u0435\u043b)|" +
                "(?:\u0447\u0442\u043e|\u043a\u0430\u043a)\\s+\u0431\u044b\\s+\u0442\u044b\\s+(?:\u0441\u0434\u0435\u043b\u0430\u043b|\u043f\u043e\u0441\u0442\u0443\u043f\u0438\u043b|\u043e\u0442\u0432\u0435\u0442\u0438\u043b|\u043e\u0442\u0440\u0435\u0430\u0433\u0438\u0440\u043e\u0432\u0430\u043b|\u0441\u0440\u0435\u0430\u0433\u0438\u0440\u043e\u0432\u0430\u043b|\u0440\u0435\u0430\u0433\u0438\u0440\u043e\u0432\u0430\u043b|\u0440\u0430\u0437\u0440\u0443\u043b\u0438\u043b)|" +
                "(?:\u043f\u0440\u0435\u0434\u043f\u043e\u043b\u043e\u0436\u0438\u043c|\u0432\u043e\u043e\u0431\u0440\u0430\u0437\u0438|\u043f\u0440\u0435\u0434\u0441\u0442\u0430\u0432\u044c|\u0434\u043e\u043f\u0443\u0441\u0442\u0438\u043c)(?:,\\s*)?\u044f\\s+(?:\u043f\u043e\u043f\u0440\u043e\u0448\u0443|\u0441\u043a\u0430\u0436\u0443|\u043f\u043e\u0440\u0443\u0447\u0443|\u043f\u0440\u0438\u043a\u0430\u0436\u0443)",
        ),
        askingHow = Regex(
            "(?:\u0447\u0442\u043e|\u043a\u0430\u043a)\\s+(?:\u0442\u044b|\u0432\u044b)\\s+(?:\u0431\u044b\\s+)?(?:\u0441\u0434\u0435\u043b\u0430\\p{L}+|\u043f\u043e\u0441\u0442\u0443\u043f\\p{L}+|\u043e\u0442\u0432\u0435\u0442\\p{L}+|\u043e\u0442\u0440\u0435\u0430\u0433\u0438\u0440\u0443\\p{L}+|\u0441\u0440\u0435\u0430\u0433\u0438\u0440\u0443\\p{L}+|\u0440\u0435\u0430\u0433\u0438\u0440\u0443\\p{L}+|" +
                "\u0431\u0443\u0434\\p{L}+\\s+\u0434\u0435\u043b\u0430\\p{L}+|\u043f\u0440\u0435\u0434\u043f\u0440\u0438\u043c\\p{L}+|\u0441\u043a\u0430\u0436\\p{L}+|\u0441\u043e\u0431\u0438\u0440\u0430\\p{L}+\\s+\u0434\u0435\u043b\u0430\\p{L}+|\u043f\u043b\u0430\u043d\u0438\u0440\\p{L}+|\u0441\u0442\u0430\u043d\\p{L}+\\s+\u0434\u0435\u043b\u0430\\p{L}+)|" +
                "\u0447\u0442\u043e\\s+(?:\u0436\u0435\\s+|\u0442\u043e\u0433\u0434\u0430\\s+)?(?:\u0431\u0443\u0434\u0435\u0442|\u043f\u0440\u043e\u0438\u0437\u043e\u0439\u0434[\u0435\u0451]\u0442|\u0441\u043b\u0443\u0447\u0438\u0442\u0441\u044f|\u043f\u0440\u043e\u0438\u0441\u0445\u043e\u0434\u0438\u0442)|" +
                "\u0447\u0442\u043e\\s+(?:\u0442\u043e\u0433\u0434\u0430\\s+)?(?:\u0442\u044b|\u0432\u044b)\\s+(?:\u0431\u0443\u0434\\p{L}+\\s+\u0434\u0435\u043b\u0430\\p{L}+|\u0441\u0434\u0435\u043b\u0430\\p{L}+|\u043f\u043e\u0441\u0442\u0443\u043f\\p{L}+)|" +
                "\u043a\u0430\u043a\\s+(?:\u0442\u044b|\u0432\u044b)\\s+(?:\u0431\u0443\u0434\\p{L}+|\u043f\u043b\u0430\u043d\u0438\u0440\\p{L}+|\u0441\u043e\u0431\u0438\u0440\u0430\\p{L}+)\\s+(?:\u0434\u0435\u0439\u0441\u0442\u0432\u043e\u0432\u0430\\p{L}+|\u043f\u043e\u0441\u0442\u0443\u043f\u0430\\p{L}+|\u0440\u0435\u0448\u0430\\p{L}+|\u0434\u0435\u043b\u0430\\p{L}+)|" +
                "\u043a\u0430\u043a\\s+\u0431\u044b\\s+(?:\u0442\u044b|\u0432\u044b)\\s+\\p{L}+|\u0447\u0442\u043e\\s+\u0431\u044b\\s+(?:\u0442\u044b|\u0432\u044b)\\s+\\p{L}+|\u043a\u0430\u043a\u0438\u043c\\s+\u043e\u0431\u0440\u0430\u0437\u043e\u043c\\s+(?:\u0442\u044b|\u0432\u044b)\\s+\\p{L}+",
        ),
    )

    // Español:recuerda、acuérdate、guarda、apunta、no olvides。 「¿te acuerdas?」「 ¿recuerdas?」 It's asking if it remembers
    private val es = Phrases(
        languages = listOf("es"),
        negationLooksEnglish = true,
        prepare = { it.lowercase() },
        save = Regex(
            "${W0}(?:recu[e\u00e9]rd|record(?:a|e|es|ad|ar|\u00e1)$ES_CL${W1}|acu[e\u00e9]rd|memoriz(?:a|e|ad|ar|\u00e1)|" +
                "gu[a\u00e1]rd(?:a|e|es|ad|ar|\u00e1|\u00f3|ando)$ES_CL${W1}|ap[u\u00fa]nt(?:a|e|es|ad|ar|\u00e1)$ES_CL${W1}(?!\\s*(?:a|hacia))|an[o\u00f3]t(?:a|e|es|ad|ar|\u00e1)$ES_CL${W1}|" +
                "s[a\u00e1]lv(?:a|e|es|ad|ar|\u00e1)$ES_CL${W1}|almacen(?:a|e|ad|ar|\u00e1))|a[n\u00f1]ad\\p{L}*\\s+(?:a\\s+|en\\s+)?(?:tu\\s+|la\\s+|esa\\s+)?memoria|" +
                "ten\\s+(?:lo\\s+)?presente|" +
                "no\\s+(?:se\\s+te\\s+|te\\s+)?(?:lo\\s+|la\\s+|los\\s+|las\\s+|le\\s+|les\\s+)?olvid(?:e|es)${W1}",
        ),
        recallQuestion = Regex(
            "(?:te|se|os|le|les|me)\\s+acu[e\u00e9]rd|acu[e\u00e9]rdas|recuerdas|record[a\u00e1]is|recordabas|recordo${W1}|" +
                "sabes\\s+si\\s+recuerdas|cu[a\u00e1]nto\\s+recuerdas|qu[e\u00e9]\\s+recuerdas|recuerda\\s+(?: usted| t[u\u00fa])${W1}",
        ),
        saveNegation = Regex(
            "${W0}(?:no|n[a\u00e3]o)\\s+" + ES_GAP + "(?:record|acu[e\u00e9]rd|memoric|guard|apunt|anot|salv|almacen|a[n\u00f1]ad)|" +
                "${W0}sin\\s+(?:recordar|guardar|almacenar|apuntar|anotar|memorizar|salvar)|" +
                "olv[i\u00ed]d(?:a|ide|ida)(?:l[oa]s?|me|te|se|nos|te)${W1}|olv[i\u00ed]date${W1}",
        ),
        update = Regex(
            "${W0}(?:actualiz|c[a\u00e1]mbi(?:a|e|es|ad|ar|\u00e1|ando)$ES_CL${W1}|modifi[cf]|corri[gi]|correcci[o\u00f3]n|edit(?:a|e|es|ar|\u00e1|\u00f3)$ES_CL${W1}|edici[o\u00f3]n|" +
                "reescrib|reformul|acort|simplif|fusion(?:a|e|es|ar|\u00e1)$ES_CL${W1}|combin(?:a|e|es|ar|\u00e1)$ES_CL${W1}|" +
                "reemplaz|sustitu|aj[u\u00fa]st(?:a|e${W1}|ar|\u00e1)|rectifiqu|rectific)",
        ),
        updateNegation = Regex(esNegated(ES_UPDATE_WORDS)),
        delete = Regex(
            "${W0}(?:borr(?!ch|dor)(?:a|e|ad|ar|\u00e1|\u00f3)|elimin|suprim|remov|remuev|(?!quite${W1})qu[i\u00ed]t(?:a|e|es|ar|\u00e1)$ES_CL${W1}|" +
                "quite\\s+(?:eso|esto|esa|ese|aquello|de|el|la|lo|los|las|mi|mis|tu|tus)${W1})|" +
                "olv[i\u00ed]d(?:a|e|ad|ar|\u00e1)(?:l[oa]s?|me|te|se|n|nos|mos)?${W1}|desh[a\u00e1]c\\p{L}*\\s+de|deshaz\\s+de",
        ),
        deleteNegation = Regex(esNegated(ES_DELETE_WORDS)),
        hypothetical = Regex(
            "(?:si|y\\s+si|en\\s+caso\\s+de\\s+que)\\s+(?:yo\\s+)?(?:te\\s+|le\\s+|les\\s+)?(?:lo\\s+|la\\s+|los\\s+|las\\s+)?" +
                "(?:pidiera|pidiese|pidieras|dijera|dijese|dijeras|ordenara|ordenase|indicara|indicase)|" +
                "(?:supongamos|imagina|suponte)\\s+que\\s+(?:yo\\s+)?te\\s+(?:pido|digo|ordeno)",
        ),
        askingHow = Regex(
            "qu[e\u00e9]\\s+(?:es\\s+lo\\s+que\\s+)?(?:har[i\u00ed]as?|pasar[i\u00ed]a|ocurrir[i\u00ed]a|suceder[i\u00ed]a|ibas\\s+a\\s+hacer|habr[i\u00ed]as\\s+hecho)|" +
                "c[o\u00f3]mo\\s+(?:lo\\s+|te\\s+)?(?:har[i\u00ed]as|reaccionar[i\u00ed]as|actuar[i\u00ed]as|responder[i\u00ed]as|proceder[i\u00ed]as|gestionar[i\u00ed]as|" +
                "comportar[i\u00ed]as|enfocar[i\u00ed]as|afrontar[i\u00ed]as|resolver[i\u00ed]as)|de\\s+qu[e\u00e9]\\s+(?:forma|manera)\\s+(?:lo\\s+)?(?:har[i\u00ed]as|actuar[i\u00ed]as)",
        ),
    )

    // Português:lembra、lembre-se、guarda、salva、anota、não esqueça。 「você lembra?」「 lembra disso?」 It's asking if it remembers
    private val pt = Phrases(
        languages = listOf("pt"),
        negationLooksEnglish = true,
        prepare = { it.lowercase() },
        save = Regex(
            "lembr(?!ete)(?:e|ad|ar|\u00e1)|lembra(?!\\s+(?:de|do|da|dos|das|desse|dessa|disso|daquel\\p{L}*|dest\\p{L}*|disto|daqui))|" +
                "${W0}(?:guard(?:a|e|es|em|ad|ar|\u00e1)|salv(?:a|e|es|em|ad|ar|\u00e1)|anot(?:a|e|es|em|ad|ar|\u00e1)|apont(?:a|e|es|em|ad|ar|\u00e1)|" +
                "regist(?:r?(?:a|e|es|em|ar|\u00e1)))$PT_CL${W1}|memoriz(?:a|e|ad|ar|\u00e1)|armazen(?:a|e|ad|ar|\u00e1)|adicion\\p{L}*\\s+(?:\u00e0|a|na|em)\\s+(?:tua\\s+|sua\\s+)?mem[o\u00f3]ria|" +
                "tem\\s+(?:isso\\s+)?em\\s+mente|" +
                "n[a\u00e3]o\\s+(?:se\\s+|te\\s+)?(?:va\\s+(?:se\\s+)?)?esque[c\u00e7](?:a|as)${W1}",
        ),
        recallQuestion = Regex(
            "(?:lembra(?:-se)?\\s+(?:de|do|da|dos|das|desse|dessa|disso|daquel\\p{L}*|dest\\p{L}*|disto)|lembra(?:-se)?\\s+(?:disso|disto|daquilo|dele|dela|deles|delas)|" +
                "lembras|se\\s+lembr|recordas|se\\s+recorda|lembro${W1})",
        ),
        saveNegation = Regex(
            "${W0}(?:no|n[a\u00e3]o)\\s+" + ES_GAP + "(?:lembr|guard|salv|anot|apont|memoriz|regist|armazen|adicion)|" +
                "${W0}sem\\s+(?:lembrar|guardar|salvar|anotar|registrar|armazenar)|esquec(?:e${W1}|e\\s+(?:isso|isto|aquilo|de\\s+isso))",
        ),
        update = Regex(
            "${W0}(?:(?:mud(?:a|e|es|em|ar|\u00e1)|alter(?:a|e|es|em|ar|\u00e1)|edit(?:a|e|es|em|ar|\u00e1)|fund(?:a|e|em|ir|amos)|junt(?:a|e|em|ar)|" +
                "combin(?:a|e|es|em|ar|\u00e1)|troc(?:a|e|ar|\u00e1))$PT_CL${W1}|modif(?:ic|iqu)|atualiz|corr(?:ij|ig)|reescrev|reformul|encurt|simplif|substitu)",
        ),
        updateNegation = Regex(ptNegated(PT_UPDATE_WORDS)),
        delete = Regex(
            "${W0}(?:apag|delet|elimin|esquec(?:e|a)(?:mos|me|te|se|l[oa]s?)?${W1}|remov|(?!tire${W1})tir(?:a|e|em|ar|\u00e1)$PT_CL${W1}|" +
                "tire\\s+(?:isso|isto|esse|essa|esses|essas|aquilo|aquele|aquela|o|os|as|da|do|das|dos|de|meu|minha)${W1}|exclu(?!s)|descart|" +
                "limp(?:a|e|em|ar|\u00e1)$PT_CL${W1})",
        ),
        deleteNegation = Regex(ptNegated(PT_DELETE_WORDS)),
        hypothetical = Regex(
            "(?:se|e\\s+se|caso)\\s+(?:eu\\s+)?(?:te\\s+|lhe\\s+)?(?:o\\s+|a\\s+|os\\s+|as\\s+|isso\\s+)?(?:pedisse|pedissem|dissesse|mandasse|ordenasse|solicitasse)|" +
                "(?:suponha|suponhamos|imagine)\\s+que\\s+(?:eu\\s+)?te\\s+(?:pe[c\u00e7]o|digo|mando|pedisse)",
        ),
        askingHow = Regex(
            "(?:o\\s+que|quais?|que)\\s+(?:voc[e\u00ea]\\s+|tu\\s+)?(?:faria|farias|iria\\s+fazer|irias\\s+fazer|aconteceria|iria\\s+acontecer|poderia\\s+fazer)|" +
                "com(?:o|o\\s+voc[e\u00ea]|o\\s+tu)\\s+(?:reagiria|agiria|atuaria|procederia|responderia|lidaria|faria|enfrentaria|encararia|trataria|comportaria)",
        ),
    )

    // Türkçe:hatırla、aklında tut、hafızana al、not al、kaydet、unutma。 「hatırlıyor musun?」「 hatırladın mı?」 It's asking if it remembers
    private val tr = Phrases(
        languages = listOf("tr"),
        prepare = { it.lowercase().replace("\u0307", "") },
        save = Regex(
            "(?:hat[\u0131i]rla(?:y[\u0131i]n(?:[\u0131i]z)?|y[\u0131i]m|yabilir|y[eae]bilir|y[\u0131i]ver|y[\u0131i]verir)?|akl[\u0131i]nda\\s*(?:tut|bulundur|kals[\u0131i]n|dursun|sakla)|" +
                "haf[\u0131i]zan(?:a|da)\\s*(?:al|kaydet|tut|sakla|i[\u015fs]le|yerle[\u015fs]tir|[\u00e7c]iz|koy)|not\\s*(?:al|et|al[\u0131i]n|edin|al[\u0131i]ver)|" +
                "kaydet(?:sin|sene|sinler|bekliyorum|y[\u0131i]ver)?|sakla(?:sana|s[\u0131i]n)?|ezberle(?:y[\u0131i]n(?:[\u0131i]z)?|sin|sene)?|" +
                "unutma(?:y[\u0131i]n(?:[\u0131i]z)?|y[\u0131i]m|yasana)?|bir\\s*kenara\\s*(?:not\\s*et|yaz|kaydet)|" +
                "(?:hat[\u0131i]rla|kaydet|not\\s*al|haf[\u0131i]zana\\s*al|akl[\u0131i]nda\\s*tut|ezberle)m[ae]n[\u0131i]\\s*(?:istiyorum|isterim|istedim|bekliyorum))${W1}",
        ),
        recallQuestion = Regex(
            "hat[\u0131i]rl[\u0131i]yor\\s*musun(?:uz)?|hat[\u0131i]rlad[\u0131i]n\\s*m[\u0131i](?:z)?|hat[\u0131i]rlar\\s+m[\u0131i]s[\u0131i]n(?:[\u0131i]z)?|akl[\u0131i]nda\\s+m[\u0131i](?:\\s+var)?${W1}|" +
                "akl[\u0131i]na\\s+(?:geld[\u0131i]|geliyor|geldi\\s+mi)\\s+m[\u0131i](?:z)?|haf[\u0131i]zanda\\s+m[\u0131i](?:\\s+var)?${W1}|hat[\u0131i]rlam[\u0131i]yor\\s*musun",
        ),
        saveNegation = Regex(
            "(?:hat[\u0131i]rlama|kaydetme|saklama|not\\s*alma|ezberleme|haf[\u0131i]zana\\s*alma|save\\s*etme|akl[\u0131i]nda\\s*(?:tutma|bulundurma))" +
                "(?:y[\u0131i]n(?:[\u0131i]z)?|y[\u0131i]m|yasana|m[aan]\\s*gerek\\s*yok|mene\\s*gerek\\s*yok|m[aan]\\s*l[u\u00fc]ks[u\u00fc]m\\s+yok)?${W1}|" +
                "hat[\u0131i]rlamana\\s*gerek\\s*yok|kaydetmene\\s*gerek\\s*yok|not\\s*almana\\s*gerek\\s*yok|ezberlemene\\s*gerek\\s*yok|haf[\u0131i]zaya\\s*almaya\\s*gerek\\s*yok|" +
                "(?:hat[\u0131i]rlamak|kaydetmek|not\\s*almak|haf[\u0131i]zaya\\s*almak)\\s*istemi(?:yorum|yorum|yor)|" +
                "unut(?:abilirsin|uver|up\\s*git|sun|sana\\s*olsun|up\\s*gitsin|mas[\u0131i]\\s*gerek)",
        ),
        update = Regex(
            "${W0}(?:g[u\u00fc]ncell|de[\u011fg]i[\u015fs]tir|d[u\u00fc]zelt|d[u\u00fc]zenle|k[\u0131i]salt|sadele[\u015fs]tir|birle[\u015fs]tir|revize|yeni\\s*haliyle|yeniden\\s*yaz|tekrar\\s*yaz|de[\u011fg]i[\u015fs]iklik\\s*yap)",
        ),
        updateNegation = Regex(
            "(?:de[\u011fg]i[\u015fs]tirme|g[u\u00fc]ncelleme|d[u\u00fc]zeltme|d[u\u00fc]zenleme|k[\u0131i]saltma|birle[\u015fs]tirme|revize\\s*etme|yeniden\\s*yazma|de[\u011fg]i[\u015fs]iklik\\s*yapma|(?:update|edit)\\s*etme)" +
                "(?:y[\u0131i]n(?:[\u0131i]z)?)?${W1}|sadele[\u015fs]tirmen?${W1}|" +
                "(?:de[\u011fg]i[\u015fs]tirmene|g[u\u00fc]ncellemene|d[u\u00fc]zeltmene|d[u\u00fc]zenlemene|k[\u0131i]saltmaya)\\s*gerek\\s*yok|" +
                "(?:de[\u011fg]i[\u015fs]tirmek|g[u\u00fc]ncellemek|d[u\u00fc]zenlemek)\\s*istemi\\w*|" + TR_KEEP,
        ),
        delete = Regex(
            "${W0}(?:sil(?:in(?:iz)?|sin(?:ler)?|sene|ebilir\\p{L}*|elim|iver|meni|mesini|mek|me)?${W1}|kald[\u0131i]r|[\u00e7c][\u0131i]kar|temizle|yok\\s*et)|unut(?:sun|sana|sunlar)?${W1}|" +
                "unut\\s*(?:gitsin|uver)|unutmas[\u0131i]n[\u0131i]\\s*istiyorum|unutman[\u0131i]\\s*istiyorum|unutmas[\u0131i]\\s*gerek",
        ),
        deleteNegation = Regex(
            "(?:silme|kald[\u0131i]rma|[\u00e7c][\u0131i]karma|temizleme|delete\\s*etme)(?:y[\u0131i]n(?:[\u0131i]z)?)?${W1}|unutma(?:y[\u0131i]n(?:[\u0131i]z)?)?${W1}|" +
                "(?:silmene|kald[\u0131i]rmaya|[\u00e7c][\u0131i]karmaya|temizlemeye)\\s*gerek\\s*yok|(?:silmek|kald[\u0131i]rmak)\\s*istemi\\w*|" +
                "koru|sakla(?:y[\u0131i]n(?:[\u0131i]z)?)?${W1}|" + TR_KEEP,
        ),
        hypothetical = Regex(
            "(?:senden|sizden)\\s.{0,40}?\\b(?:istese[mk]|istemi[\u015fs]\\s+olsayd[\u0131i]m)|" +
                "(?:e[\u011fg]er|sayet|diyelim\\s+ki|varsayal[\u0131i]m|d[u\u00fc][\u015fs][u\u00fc]n\\s+ki|farz\\s+et\\s+ki)\\s+(?:ben\\s+)?(?:senden|sana|sizden|size)\\s.{0,40}?\\b(?:istese[mk]|istemi[\u015fs]\\s+olsam|s[o\u00f6]ylesem|desem)\\b|" +
                "${W0}(?:sil|kald[\u0131i]r|[\u00e7c][\u0131i]kar|de[\u011fg]i[\u015fs]tir|g[u\u00fc]ncelle)\\s+(?:dersem|desem|dedi[\u011fg]imde)${W1}",
        ),
        askingHow = Regex(
            "ne\\s+yapard[\u0131i]n|ne\\s+yapars[\u0131i]n|nas[\u0131i]l\\s+davran[\u0131i]rd[\u0131i]n|nas[\u0131i]l\\s+davran[\u0131i]rs[\u0131i]n|ne\\s+olur(?:du)?${W1}|nas[\u0131i]l\\s+(?:bir\\s+yol\\s+)?izlerdin|" +
                "ne\\s+yapman\\s+gerekirdi|nas[\u0131i]l\\s+(?:bir\\s+)?(?:tepki|kar[\u015fs][\u0131i]l[\u0131i]k|yan[\u0131i]t|cevap)\\s+(?:verirsin|g[o\u00f6]sterirsin|verirdin)|ne\\s+derdin|ne\\s+dersin",
        ),
    )

    // العربية:احفظ、تذكّر、احتفظ بهذا、خزّن、سجّل、لا تنسَ。 「هل تتذكر؟」 It's asking if it remembers. Generally, vowels are not marked; homographs are common (تذكرة votes, تذكير reminders), so they are arranged one by one
    private val ar = Phrases(
        languages = listOf("ar"),
        prepare = { AR_DIACRITICS.replace(it, "") },
        save = Regex(
            "${AR_W0}(?:\u0627\u062d\u0641\u0638|\u0627\u062d\u062a\u0641\u0638(?!\u062a)|\u062a\u0630\u0643\u0631(?!\u0629|\u0627\u062a|\u064a\u0631|\u062a|\u0646\u0627)|\u062e\u0632\u0646|\u0633\u062c\u0644(?!\u0627\u062a))|" +
                "(?:\u0627\u062c\u0639\u0644|\u0636\u0639)(?:\\s+\\p{L}+){0,3}\\s+\u0641\u064a\\s+\u0630\u0627\u0643\u0631\u062a|\u0644\u0627\\s+\u062a\u0646\u0633[\u0649\u064a\u0629]?|\u0645\u0627?\u062a\u0646\u0633[\u0627\u0649]\u0634",
        ),
        recallQuestion = Regex("\u062a\u062a\u0630\u0643\u0631|\u0647\u0644\\s+\u0646\u0633\u064a\u062a|\u0645\u0627\\s+\u062a\u0630\u0643\u0631\u062a|\u062a\u0630\u0643\u0631\\p{L}*\\s*(?:\u0647\u0644|\u061f)"),
        saveNegation = Regex(
            "\u0644\u0627\\s+(?:\u062a\u062d\u0641\u0638|\u062a\u062d\u062a\u0641\u0638|\u062a\u062a\u0630\u0643\u0631|\u062a\u062e\u0632\u0646|\u062a\u0633\u062c\u0644)|\u0645\u0646\\s+\u063a\u064a\u0631\\s+(?:\u0645\u0627\\s+)?(?:\u062a\u062d\u0641\u0638|\u062a\u062d\u062a\u0641\u0638|\u062a\u062a\u0630\u0643\u0631|\u062a\u062e\u0632\u0646|\u062a\u0633\u062c\u0644)|" +
                "\u0628\u062f\u0648\u0646\\s+(?:\u0645\u0627\\s+)?(?:\u062a\u062d\u0641\u0638|\u062a\u062d\u062a\u0641\u0638|\u062a\u062d\u0641\u0638|\u062a\u062a\u0630\u0643\u0631|\u062a\u0633\u062c\u0644)|\u0628\u062f\u0648\u0646\\s+(?:\u062d\u0641\u0638|\u062a\u0633\u062c\u064a\u0644|\u062a\u062e\u0632\u064a\u0646)|" +
                "\u0644\u0627\\s+(?:\u062f\u0627\u0639\u064a|\u0636\u0631\u0648\u0631\u0629|\u062d\u0627\u062c\u0629)\\s+(?:\u0644[\u0640]?\\s*)?(?:\u062d\u0641\u0638|\u062a\u0633\u062c\u064a\u0644|\u062a\u062e\u0632\u064a\u0646|\u0627\u0646\\s+\u062a\u062d\u0641\u0638|\u0623\u0646\\s+\u062a\u062d\u0641\u0638)|" +
                "\u0627\u0646\u0633[\u0649\u0627]\\s+(?:\u0647\u0630\u0627|\u0630\u0644\u0643|\u0647\u0630\u0647|\u0627\u0644|\u0627\u0645\u0631|\u0627\u0644\u0623\u0645\u0631|\u0627\u0644\u0645\u0648\u0636\u0648\u0639|\u0645\u0648\u0636\u0648\u0639|\u0645\u0627\\s|\u0643\u0644|\u0639\u0646|\u0631\u0642\u0645\u064a|\u0639\u0646\u0648\u0627\u0646\u064a)|\u0627\u0646\u0633${W1}\\s+(?:\u0647\u0630\u0627|\u0630\u0644\u0643|\u0647\u0630\u0647|\u0627\u0644|\u0627\u0645\u0631|\u0627\u0644\u0623\u0645\u0631|\u0627\u0644\u0645\u0648\u0636\u0648\u0639|\u0645\u0648\u0636\u0648\u0639|\u0645\u0627\\s|\u0643\u0644|\u0639\u0646)",
        ),
        update = Regex(
            "${AR_W0}(?:\u0639\u062f\u0644|\u0635\u062d\u062d|\u0627\u0633\u062a\u0628\u062f\u0644|\u0627\u062e\u062a\u0635\u0631|\u0628\u0633\u0637|\u0627\u062f\u0645\u062c|\u062a\u0639\u062f\u064a\u0644|\u062a\u062d\u062f\u064a\u062b|\u062a\u0635\u062d\u064a\u062d|\u0627\u0633\u062a\u0628\u062f\u0627\u0644|\u0627\u062e\u062a\u0635\u0627\u0631|\u062a\u0628\u0633\u064a\u0637|\u062f\u0645\u062c)|" +
                "\u0642\u0645\\s+\u0628(?:\u062a\u062d\u062f\u064a\u062b|\u062a\u0639\u062f\u064a\u0644|\u062a\u0635\u062d\u064a\u062d|\u062a\u063a\u064a\u064a\u0631)|(?:\u0623\u0639\u062f|\u0627\u0639\u062f)\\s+\u0643\u062a\u0627\u0628\u0629",
        ),
        updateNegation = Regex(
            "\u0644\u0627\\s+(?:\u062a\u0639\u062f\u0644|\u062a\u063a\u064a\u0631|\u062a\u063a\u064a?\u0631|\u062a\u0635\u062d\u062d|\u062a\u062d\u062f\u062b|\u062a\u0633\u062a\u0628\u062f\u0644|\u062a\u062e\u062a\u0635\u0631|\u062a\u0628\u0633\u0637|\u062a\u062f\u0645\u062c|\u062a\u0644\u0645\u0633)|" +
                "\u0644\u0627\\s+(?:\u062f\u0627\u0639\u064a|\u0636\u0631\u0648\u0631\u0629|\u062d\u0627\u062c\u0629)\\s+(?:\u0644[\u0640]?\\s*)?(?:\u062a\u0639\u062f\u064a\u0644|\u062a\u063a\u064a\u064a\u0631|\u062a\u062d\u062f\u064a\u062b|\u062a\u0635\u062d\u064a\u062d)|" +
                "\u0645\u0646\\s+\u063a\u064a\u0631\\s+(?:\u0645\u0627\\s+)?(?:\u062a\u0639\u062f\u0644|\u062a\u063a\u064a\u0631|\u062a\u0639\u062f\u064a\u0644|\u062a\u062d\u062f\u064a\u062b)|\u0628\u062f\u0648\u0646\\s+(?:\u062a\u0639\u062f\u064a\u0644|\u062a\u063a\u064a\u064a\u0631|\u062a\u062d\u062f\u064a\u062b)|" + AR_KEEP,
        ),
        delete = Regex(
            "${AR_W0}(?:\u0627\u062d\u0630\u0641|\u062d\u0630\u0641|\u0627\u0645\u0633\u062d|\u0645\u0633\u062d|\u0623\u0632\u0644|\u0627\u0632\u0644|\u0625\u0632\u0627\u0644\u0629|\u0627\u0632\u0627\u0644\u0629|\u062a\u062e\u0644\u0635)|\u0642\u0645\\s+\u0628(?:\u062d\u0630\u0641|\u0645\u0633\u062d|\u0625\u0632\u0627\u0644\u0629|\u0627\u0632\u0627\u0644\u0629)|" +
                "\u0627\u0646\u0633[\u0649\u0627]${W1}|\u0627\u0646\u0633${W1}\\s+(?:\u0647\u0630\u0627|\u0630\u0644\u0643|\u0647\u0630\u0647|\u0627\u0644|\u0627\u0645\u0631|\u0627\u0644\u0623\u0645\u0631|\u0627\u0644\u0645\u0648\u0636\u0648\u0639|\u0645\u0648\u0636\u0648\u0639|\u0645\u0627\\s|\u0643\u0644|\u0639\u0646|\u0631\u0642\u0645\u064a|\u0639\u0646\u0648\u0627\u0646\u064a)",
        ),
        deleteNegation = Regex(
            "\u0644\u0627\\s+(?:\u062a\u062d\u0630\u0641|\u062a\u0645\u0633\u062d|\u062a\u0646\u0633|\u062a\u0632\u0644|\u062a\u062a\u062e\u0644\u0635|\u062a\u0627\u0632\u0644)|\u0644\u0627\\s+(?:\u062f\u0627\u0639\u064a|\u0636\u0631\u0648\u0631\u0629|\u062d\u0627\u062c\u0629)\\s+(?:\u0644[\u0640]?\\s*)?(?:\u062d\u0630\u0641|\u0645\u0633\u062d|\u0625\u0632\u0627\u0644\u0629|\u0627\u0632\u0627\u0644\u0629|\u0627\u0646\\s+\u062a\u062d\u0630\u0641|\u0623\u0646\\s+\u062a\u062d\u0630\u0641)|" +
                "\u0645\u0646\\s+\u063a\u064a\u0631\\s+(?:\u0645\u0627\\s+)?(?:\u062a\u062d\u0630\u0641|\u062a\u0645\u0633\u062d)|\u0628\u062f\u0648\u0646\\s+(?:\u062d\u0630\u0641|\u0645\u0633\u062d|\u0625\u0632\u0627\u0644\u0629|\u0627\u0632\u0627\u0644\u0629)|" + AR_KEEP,
        ),
        hypothetical = Regex(
            "(?:\u0644\u0648|\u0625\u0630\u0627|\u0627\u0630\u0627|\u0645\u0627\u0630\u0627\\s+\u0644\u0648|\u0641\u064a\\s+\u062d\u0627\u0644)\\s+(?:\u0623\u0646\u0646\u064a|\u0627\u0646\u0646\u064a|\u0623\u0646\u064a|\u0627\u0646\u064a)?\\s*(?:\u0642\u0644\u062a|\u0637\u0644\u0628\u062a|\u0623\u0645\u0631\u062a\u0643|\u0627\u0645\u0631\u062a\u0643|\u062e\u0637\u0631)|" +
                "(?:\u0644\u0646\u0641\u062a\u0631\u0636|\u0627\u0641\u062a\u0631\u0636|\u062a\u062e\u064a\u0644|\u0641\u0631\u0636\u0627)\\s+(?:\u0623\u0646\u0646\u064a|\u0627\u0646\u0646\u064a|\u0623\u0646\u064a|\u0627\u0646\u064a)?\\s*(?:\u0642\u0644\u062a|\u0637\u0644\u0628\u062a|\u0623\u0645\u0631\u062a|\u0627\u0645\u0631\u062a)",
        ),
        askingHow = Regex(
            "\u0645\u0627\u0630\u0627\\s+(?:\u0643\u0646\u062a\\s+)?(?:\u0633|\u0633\u0648\u0641)?(?:\u062a\u0641\u0639\u0644|\u0633\u062a\u0641\u0639\u0644)|(?:\u0643\u064a\u0641)\\s+(?:\u0643\u0646\u062a\\s+)?(?:\u0633|\u0633\u0648\u0641)?(?:\u062a\u062a\u0635\u0631\u0641|\u062a\u062a\u0639\u0627\u0645\u0644|\u062a\u0641\u0639\u0644|\u062a\u0642\u0648\u0645|\u062a\u0631\u062f|\u062a\u0639\u0627\u0645\u0644)|" +
                "\u0645\u0627\u0630\u0627\\s+(?:\u0633\u064a|\u0643\u0627\u0646\\s+\u0633\u064a|\u0643\u0627\u0646\\s+\u0633|\u0633)?\u062d\u062f\u062b|\u0643\u064a\u0641\\s+\u0633\u064a\u0643\u0648\u0646\\s+\u0631\u062f\u0643|\u0645\u0627\u0630\u0627\\s+\u0633\u062a\u0642\u0648\u0644",
        ),
    )

    // فارسی:به خاطر بسپار、یادت باشه、یادت نره、فراموش نکن、ذخیره کن、یادداشت کن。 「یادته؟」「 به یاد داری؟」 It's asking if it remembers
    private val fa = Phrases(
        languages = listOf("fa"),
        prepare = { it.replace('\u200C', ' ') },
        save = Regex(
            "\u0628\u0647\\s*\u062e\u0627\u0637\u0631\\s*(?:\u0628\u0633\u067e\u0627\u0631|\u0628\u0646\u062f\u0627\u0632|\u0646\u06af\u0647\\s*\u062f\u0627\u0631)|\u0628\u0647\\s*\u06cc\u0627\u062f\\s*(?:\u062f\u0627\u0634\u062a\u0647\\s*\u0628\u0627\u0634|\u0646\u06af\u0647\\s*\u062f\u0627\u0631|\u0628\u0633\u067e\u0627\u0631)|\u06cc\u0627\u062f\u062a\\s*(?:\u0628\u0627\u0634\u0647|\u0628\u0627\u0634\u062f|\u0628\u0645\u0648\u0646\u0647|\u0646\u0631\u0647|\u0645\u0648\u0646\u0647)|\u06cc\u0627\u062f\u062a\u0648\u0646\\s*(?:\u0628\u0627\u0634\u0647|\u0628\u0627\u0634\u062f|\u0628\u0645\u0648\u0646\u0647|\u0646\u0631\u0647)|" +
                "\u0628\u0647\\s*\u06cc\u0627\u062f\u062a\\s*(?:\u0628\u0633\u067e\u0627\u0631|\u0646\u06af\u0647\\s*\u062f\u0627\u0631|\u062f\u0627\u0634\u062a\u0647\\s*\u0628\u0627\u0634)|(?:\u062d\u0641\u0638|\u0630\u062e\u06cc\u0631\u0647|\u062b\u0628\u062a|\u06cc\u0627\u062f\u062f\u0627\u0634\u062a)(?:\u0634|\u0634\u0648|\u0647\u0627\u0634|\u0634\u0648\u0646|\u0634\u0648\u0646\u0648)?\\s*(?:\u0631\u0648\\s*)?(?:\u0628\u06a9\u0646|\u06a9\u0646|\u06a9\u0646\u06cc\u062f|\u06a9\u0646\u06cc\u0646|\u06a9\u0646\u062f|\u0628\u06a9\u0646\u06cc\u062f|\u0628\u06a9\u0646\u06cc\u0646)|" +
                "\u0646\u06af\u0647\\s*\u062f\u0627\u0631|\u0628\u0633\u067e\u0627\u0631|(?:\u0628\u0647|\u062f\u0631|\u062a\u0648)\\s*(?:\u062d\u0627\u0641\u0638\u0647|\u0630\u0647\u0646)\\s*(?:\u062a|\u0627\u062a|\u062a\u0627\u0646|\u062a\u0648\u0646|\u0645\u0648\u0646)?\\s*(?:\u0628\u0633\u067e\u0627\u0631|\u0630\u062e\u06cc\u0631\u0647|\u0646\u06af\u0647|\u062b\u0628\u062a|\u062c\u0627|\u0628\u0646\u062f\u0627\u0632)|" +
                "\u0641\u0631\u0627\u0645\u0648\u0634\\s*(?:\u0646\u06a9\u0646|\u0646\u06a9\u0646\u06cc\u062f|\u0646\u06a9\u0646\u06cc\u0646)|\u0627\u0632\\s*\u06cc\u0627\u062f\\s*(?:\u0646\u0628\u0631|\u0646\u0628\u0631\u06cc\u062f|\u0646\u0628\u0631\u06cc\u0646)|\u0627\u0632\\s*\u06cc\u0627\u062f\u062a\\s*(?:\u0646\u0628\u0631|\u0646\u0628\u0631\u06cc)|\u06cc\u0627\u062f\u062a\\s*\u0646\u0645\u0648\u0646\u0647",
        ),
        recallQuestion = Regex(
            "\u06cc\u0627\u062f\u062a\\s*(?:\u0647\\b|\u0627\u0633\u062a|\u0647\u0633\u062a|\u0647\\s*[\u061f?])|\u06cc\u0627\u062f\u062a\u0648\u0646\\s*(?:\u0647\\b|\u0627\u0633\u062a|\u0647\u0633\u062a)|\u0628\u0647\\s*\u06cc\u0627\u062f\\s*\u062f\u0627\u0631\u06cc|\u06cc\u0627\u062f(?:\u062a|\u062a\u0648\u0646)?\\s*\u0645\u06cc[\u0622\u0627]\u062f|\u0628\u0647\\s*\u06cc\u0627\u062f(?:\u062a|\u062a\u0648\u0646)?\\s*(?:\u0647\u0633\u062a|\u0627\u0648\u0645\u062f\u0647)|\u06cc\u0627\u062f\u062a\\s*(?:\u0646\u06cc\u0633\u062a|\u0646\u0645\u06cc[\u0622\u0627]\u062f)",
        ),
        saveNegation = Regex(
            "\u0628\u0647\\s*\u062e\u0627\u0637\u0631(?:\u062a|\u062a\u0627\u0646|\u062a\u0648\u0646)?\\s*\u0646\u0633\u067e\u0627\u0631|\u0628\u0647\\s*\u06cc\u0627\u062f(?:\u062a|\u062a\u0648\u0646)?\\s*(?:\u0646\u06af\u0647\\s*\u0646\u062f\u0627\u0631|\u0646\u062f\u0627\u0634\u062a\u0647\\s*\u0628\u0627\u0634|\u0646\u0633\u067e\u0627\u0631)|\u06cc\u0627\u062f\u062a\\s*(?:\u0646\u0628\u0627\u0634\u0647|\u0646\u0628\u0627\u0634\u062f|\u0646\u06cc\u0641\u062a\u062f)|\u06cc\u0627\u062f\u062a\u0648\u0646\\s*(?:\u0646\u0628\u0627\u0634\u0647|\u0646\u0628\u0627\u0634\u062f)|" +
                "(?:\u062d\u0641\u0638|\u0630\u062e\u06cc\u0631\u0647|\u062b\u0628\u062a|\u06cc\u0627\u062f\u062f\u0627\u0634\u062a|\u0646\u06af\u0647\\s*\u062f\u0627\u0634\u062a\u0646|\u0628\u0633\u067e\u0627\u0631)(?:\u0634|\u0634\u0648|\u0647\u0627\u0634|\u0634\u0648\u0646|\u0634\u0648\u0646\u0648)?\\s*(?:\u0631\u0648\\s*)?(?:\u0646\u06a9\u0646|\u0646\u06a9\u0646\u06cc\u062f|\u0646\u06a9\u0646\u06cc\u0646|\u0646\u06a9\u0646\u0647|\u0646\u06a9\u0646\u0645)|\u0646\u06af\u0647\\s*\u0646\u062f\u0627\u0631|" +
                "\u0644\u0627\u0632\u0645\\s*\u0646\u06cc\u0633\u062a\\s*(?:\u0628\u0647\\s*\u062e\u0627\u0637\u0631\\s*)?(?:\u0628\u0633\u067e\u0627\u0631\u06cc|\u0628\u0633\u067e\u0627\u0631\u06cc\u062f|\u0630\u062e\u06cc\u0631\u0647\\s*\u06a9\u0646\u06cc|\u062d\u0641\u0638\\s*\u06a9\u0646\u06cc|\u06cc\u0627\u062f\u062f\u0627\u0634\u062a\\s*\u06a9\u0646\u06cc)|\u0646\u06cc\u0627\u0632\u06cc\\s*\u0628\u0647\\s*(?:\u062d\u0641\u0638|\u0630\u062e\u06cc\u0631\u0647|\u062b\u0628\u062a|\u06cc\u0627\u062f\u062f\u0627\u0634\u062a)\\s*(?:\u0646\u06cc\u0633\u062a|\u0646\u062f\u0627\u0631\u0647)|" +
                "\u0641\u0631\u0627\u0645\u0648\u0634\\s*(?:\u0634|\u0634\u0648)?\\s*(?:\u06a9\u0646|\u06a9\u0646\u06cc\u062f|\u06a9\u0646\u06cc\u0646|\u06a9\u0646\u0647)|\u06cc\u0627\u062f\u062a\\s*\u0628\u0631\u0647|\u0627\u0632\\s*\u06cc\u0627\u062f(?:\u062a|\u062a\u0648\u0646)?\\s*\u0628\u0628\u0631|\u0627\u0632\\s*(?:\u062d\u0627\u0641\u0638\u0647|\u0630\u0647\u0646)\\s*(?:\u062a|\u062a\u0627\u0646|\u062a\u0648\u0646)?\\s*(?:\u067e\u0627\u06a9|\u062d\u0630\u0641)\\s*(?:\u06a9\u0646|\u0628\u06a9\u0646|\u0628\u06a9\u0646\u06cc\u062f)",
        ),
        update = Regex(
            "(?:\u062a\u063a\u06cc\u06cc\u0631|\u0648\u06cc\u0631\u0627\u06cc\u0634|\u0627\u0635\u0644\u0627\u062d|\u0622\u067e\u062f\u06cc\u062a|\u062a\u0635\u062d\u06cc\u062d|\u0627\u062f\u063a\u0627\u0645|\u062c\u0627\u06cc\u06af\u0632\u06cc\u0646|\u0628\u0627\u0632\u0646\u0648\u06cc\u0633\u06cc|\u0628\u0647\\s*\u0631\u0648\u0632\u0631\u0633\u0627\u0646\u06cc|\u0628\u0647\\s*\u0631\u0648\u0632\\s*\u0631\u0633\u0627\u0646\u06cc|\u06a9\u0648\u062a\u0627\u0647\\s*(?:\u062a\u0631\\s*)?)(?:\u0634|\u0634\u0648|\u0647\u0627\u0634|\u0634\u0648\u0646|\u0634\u0648\u0646\u0648)?\\s*(?:\u0631\u0648\\s*)?(?:\u0628\u062f\u0647|\u0628\u062f\u06cc\u062f|\u0628\u062f\u0647\u06cc\u062f|\u06a9\u0646|\u06a9\u0646\u06cc\u062f|\u06a9\u0646\u06cc\u0646|\u06a9\u0646\u062f|\u06a9\u0646\u0645|\u0628\u06a9\u0646)",
        ),
        updateNegation = Regex(
            "(?:\u0648\u06cc\u0631\u0627\u06cc\u0634|\u062a\u063a\u06cc\u06cc\u0631|\u0627\u0635\u0644\u0627\u062d|\u0622\u067e\u062f\u06cc\u062a|\u062a\u0635\u062d\u06cc\u062d|\u0627\u062f\u063a\u0627\u0645|\u062c\u0627\u06cc\u06af\u0632\u06cc\u0646)(?:\u0634|\u0634\u0648|\u0647\u0627\u0634|\u0634\u0648\u0646|\u0634\u0648\u0646\u0648)?\\s*(?:\u0631\u0648\\s*)?(?:\u0646\u06a9\u0646|\u0646\u06a9\u0646\u06cc\u062f|\u0646\u06a9\u0646\u06cc\u0646|\u0646\u06a9\u0646\u0647|\u0646\u06a9\u0646\u0645)|" + FA_KEEP,
        ),
        delete = Regex(
            "(?:\u062d\u0630\u0641|\u067e\u0627\u06a9)(?:\u0634|\u0634\u0648|\u0647\u0627\u0634|\u0634\u0648\u0646|\u0634\u0648\u0646\u0648)?\\s*(?:\u0631\u0648\\s*)?(?:\u06a9\u0646|\u06a9\u0646\u06cc\u062f|\u06a9\u0646\u06cc\u0646|\u06a9\u0646\u062f|\u06a9\u0646\u0645|\u0628\u06a9\u0646|\u0628\u06a9\u0646\u06cc\u062f|\u0628\u06a9\u0646\u06cc\u0646|\u0628\u06a9\u0646\u0647|\u0628\u06a9\u0646\u0645|\u06a9\u0646\u0647|\u0628\u0634\u0647|\u0634\u062f)|" +
                "\u06cc\u0627\u062f\u062a\\s*\u0628\u0631\u0647|\u06cc\u0627\u062f\u062a\u0648\u0646\\s*\u0628\u0631\u0647|\u0627\u0632\\s*\u06cc\u0627\u062f\\s*\u0628\u0628\u0631|\u0627\u0632\\s*\u06cc\u0627\u062f\u062a\\s*\u0628\u0628\u0631|\u0641\u0631\u0627\u0645\u0648\u0634\\s*(?:\u06a9\u0646|\u06a9\u0646\u06cc\u062f|\u06a9\u0646\u06cc\u0646|\u06a9\u0646\u0647)|" +
                "\u0627\u0632\\s*(?:\u062d\u0627\u0641\u0638\u0647|\u0630\u0647\u0646)\\s*(?:\u062a|\u062a\u0627\u0646|\u062a\u0648\u0646|\u0645\u0648\u0646)?\\s*(?:\u067e\u0627\u06a9|\u062d\u0630\u0641|\u0628\u0628\u0631|\u0628\u0631\u062f\u0627\u0631)",
        ),
        deleteNegation = Regex(
            "(?:\u062d\u0630\u0641|\u067e\u0627\u06a9|\u0648\u06cc\u0631\u0627\u06cc\u0634|\u062a\u063a\u06cc\u06cc\u0631|\u0627\u0635\u0644\u0627\u062d|\u0622\u067e\u062f\u06cc\u062a|\u062a\u0635\u062d\u06cc\u062d|\u0627\u062f\u063a\u0627\u0645|\u062c\u0627\u06cc\u06af\u0632\u06cc\u0646)(?:\u0634|\u0634\u0648|\u0647\u0627\u0634|\u0634\u0648\u0646|\u0634\u0648\u0646\u0648)?\\s*(?:\u0631\u0648\\s*)?(?:\u0646\u06a9\u0646|\u0646\u06a9\u0646\u06cc\u062f|\u0646\u06a9\u0646\u06cc\u0646|\u0646\u06a9\u0646\u0647|\u0646\u06a9\u0646\u0645)|" +
                "\u06cc\u0627\u062f\u062a\\s*\u0646\u0631\u0647|\u06cc\u0627\u062f\u062a\u0648\u0646\\s*\u0646\u0631\u0647|\u0641\u0631\u0627\u0645\u0648\u0634\\s*(?:\u0646\u06a9\u0646|\u0646\u06a9\u0646\u06cc\u062f|\u0646\u06a9\u0646\u06cc\u0646)|\u0627\u0632\\s*\u06cc\u0627\u062f(?:\u062a|\u062a\u0648\u0646)?\\s*\u0646\u0628\u0631|" + FA_KEEP,
        ),
        hypothetical = Regex(
            "(?:\u0627\u06af\u0647|\u0627\u06af\u0631|\u0641\u0631\u0636\\s*\u06a9\u0646|\u062a\u062e\u06cc\u0644\\s*\u06a9\u0646|\u0641\u0631\u0636\\s*\u0628\u06af\u06cc\u0631)(?:\\s+(?:\u0645\u0646|\u0628\u0647\u062a|\u0628\u0647\\s+\u0634\u0645\u0627|\u0628\u0647\\s+\u062a\u0648|\u0627\u0632\u062a|\u0627\u0632\\s+\u0634\u0645\u0627))?\\s+(?:\u0628\u06af\u0645|\u0628\u06af\u0648\u06cc\u0645|\u06af\u0641\u062a\u0645|\u06af\u0641\u062a\u06cc\u0645|\u0628\u062e\u0648\u0627\u0645|\u0628\u062e\u0648\u0627\u0647\u0645|\u062e\u0648\u0627\u0633\u062a\u0645|\u0628\u062e\u0648\u0627\u0633\u062a\u0645)",
        ),
        askingHow = Regex(
            "(?:\u0686\u0647\\s*\u06a9\u0627\u0631\u06cc|\u0686\u0647\\s*\u06a9\u0627\u0631|\u0686\u06cc\u06a9\u0627\u0631|\u0686\u064a\u06a9\u0627\u0631|\u0686\u0647|\u0686\u0637\u0648\u0631|\u0686\u06af\u0648\u0646\u0647)\\s*(?:\u0645\u06cc\\s*\u06a9\u0646\u06cc|\u0645\u06cc\\s*\u06a9\u0646\u06cc\u062f|\u0645\u06cc\\s*\u06a9\u0631\u062f\u06cc|\u0645\u06cc\\s*\u06a9\u0631\u062f\u06cc\u062f|\u0645\u06cc\\s*\u062e\u0648\u0627\u06cc|\u0645\u06cc\\s*\u062e\u0648\u0627\u06cc\u062f|\u062e\u0648\u0627\u0647\u06cc\\s*\u06a9\u0631\u062f|\u062e\u0648\u0627\u0647\u06cc\u062f\\s*\u06a9\u0631\u062f)|" +
                "\u0686\u0647\\s*\u067e\u06cc\u0634\\s*\u0645\u06cc[\u0622\u0627]\u062f|\u0686\u0647\\s*\u0627\u062a\u0641\u0627\u0642\u06cc\\s*(?:\u0645\u06cc\\s*\u0627\u0641\u062a\\s*\u0627\u062f|\u0645\u06cc\\s*\u0627\u0641\u062a\\s*\u0647|\u0645\u06cc\\s*\u0627\u0641\u062a\u0647|\u0631\u062e\\s*\u0645\u06cc\\s*\u062f\u0647)|\u0631\u0641\u062a\u0627\u0631(?:\u062a|\u062a\u0627\u0646)?\\s*(?:\u0686\u0637\u0648\u0631|\u0686\u06af\u0648\u0646\u0647)",
        ),
    )

    // ئۇيغۇرچە (recognized in both Arabic and Latin letters ULY): ئەستە تۇت, ئېسىڭدە تۇت, خاتىرىلەپ قوي, ساقلاپ قوي, ئۇنتۇپ قالما. 「ئېسىڭدىمۇ؟」 It's asking if it remembers
    private val ug = Phrases(
        languages = listOf("ug"),
        prepare = { it.lowercase() },
        save = Regex(
            "\u0626\u06d5\u0633\u062a\u06d5\\s*(?:\u062a\u06c7\u062a(?!\u06c7\u0634)|\u0633\u0627\u0642\u0644\u0627(?!\u0634)|\u0642\u0627\u0644\u062f\u06c7\u0631(?!\u06c7\u0634))|\u0626\u06d0\u0633\u0649(?:\u06ad\u062f\u06d5|\u06ad\u0649\u0632\u062f\u06d5)\\s*(?:\u062a\u06c7\u062a(?!\u06c7\u0634)|\u0633\u0627\u0642\u0644\u0627(?!\u0634)|\u0628\u0648\u0644\u0633\u06c7\u0646)|\u062e\u0627\u062a\u0649\u0631\u0649\u0644(?:\u06d5(?!\u0634)|\u0649\u06cb\u0627\u0644)|\u064a\u06d0\u0632\u0649\u06cb\u0627\u0644|\u064a\u06d0\u0632\u0649\u067e\\s*\u0642\u0648\u064a|\u0633\u0627\u0642\u0644\u0627\u067e\\s*\u0642\u0648\u064a|\u0633\u0627\u0642\u0644\u0649\u06cb\u0627\u0644|" +
                "\u0626\u06c7\u0646\u062a\u06c7\u067e\\s*\u0642\u0627\u0644\u0645\u0627|\u0626\u06c7\u0646\u062a\u06c7\u0645\u0627|" +
                "este\\s*(?:tut(?!ush)|saqla(?!sh)|qaldur(?!ush))|[\u00ebe]si(?:ngde|ngizde)\\s*(?:tut(?!ush)|saqla(?!sh)|bolsun)|xatiril(?:e(?!sh)|iwal)|y[\u00ebe]ziwal|y[\u00ebe]zip\\s*qoy|saqlap\\s*qoy|saqliwal|" +
                "untup\\s*qalma|untuma",
        ),
        recallQuestion = Regex(
            "\u0626\u06d0\u0633\u0649(?:\u06ad\u062f\u0649\u0645\u06c7|\u06ad\u0649\u0632\u062f\u0649\u0645\u06c7)|\u0626\u06d0\u0633\u0649(?:\u06ad\u062f\u06d5|\u06ad\u0649\u0632\u062f\u06d5)\\s*(?:\u0628\u0627\u0631\u0645\u06c7|\u0642\u0627\u0644\u062f\u0649\u0645\u06c7)|\u0626\u06d5\u0633\u062a\u06d5\\s*(?:\u062a\u06c7\u062a\u062a\u06c7\u06ad\u0645\u06c7|\u062a\u06c7\u062a\u062a\u0649\u06ad\u0649\u0632\u0645\u06c7|\u0642\u0627\u0644\u062f\u0649\u0645\u06c7)|" +
                "[\u00ebe]si(?:ngdimu|ngizdimu)|[\u00ebe]si(?:ngde|ngizde)\\s*(?:barmu|qaldimu)|este\\s*(?:tuttungmu|tuttingizmu|qaldimu)",
        ),
        saveNegation = Regex(
            "\u0626\u06d5\u0633\u062a\u06d5\\s*(?:\u062a\u06c7\u062a\u0645\u0627|\u0633\u0627\u0642\u0644\u0649\u0645\u0627|\u0642\u0627\u0644\u062f\u06c7\u0631\u0645\u0627)|\u0626\u06d0\u0633\u0649(?:\u06ad\u062f\u06d5|\u06ad\u0649\u0632\u062f\u06d5)\\s*(?:\u062a\u06c7\u062a\u0645\u0627|\u0633\u0627\u0642\u0644\u0649\u0645\u0627)|\u062e\u0627\u062a\u0649\u0631\u0649\u0644\u0649\u0645\u06d5|\u064a\u06d0\u0632\u0649\u06cb\u0627\u0644\u0645\u0627|\u0633\u0627\u0642\u0644\u0649\u0645\u0627|\u0633\u0627\u0642\u0644\u0627\u067e\\s*\u0642\u0648\u064a\u0645\u0627|\u0633\u0627\u0642\u0644\u0649\u06cb\u0627\u0644\u0645\u0627|" +
                "(?:\u062a\u06c7\u062a\u06c7\u0634|\u0633\u0627\u0642\u0644\u0627\u0634|\u062e\u0627\u062a\u0649\u0631\u0649\u0644\u06d5\u0634)(?:\u0646\u0649\u06ad)?\\s*(?:\u06be\u0627\u062c\u0649\u062a\u0649\\s*\u064a\u0648\u0642|\u0643\u06d0\u0631\u06d5\u0643\\s*\u0626\u06d5\u0645\u06d5\u0633)|\u0626\u06c7\u0646\u062a\u06c7\u067e\\s*\u0643\u06d5\u062a|\u0626\u06c7\u0646\u062a\u06c7\u06cb\u06d5\u062a|" +
                "este\\s*(?:tutma|saqlima|qaldurma)|[\u00ebe]si(?:ngde|ngizde)\\s*(?:tutma|saqlima)|xatirilime|y[\u00ebe]ziwalma|saqlima|saqlap\\s*qoyma|saqliwalma|" +
                "(?:tutush|saqlash|xatirilesh)(?:ning)?\\s*(?:hajiti\\s*yoq|k[\u00ebe]rek\\s*emes)|untup\\s*ket|untuwet",
        ),
        update = Regex(
            "\u0626\u06c6\u0632\u06af\u06d5\u0631\u062a|\u062a\u06c8\u0632\u06d5\u062a|\u064a\u06d0\u06ad\u0649\u0644\u0627|\u062a\u06d5\u06be\u0631\u0649\u0631\u0644\u06d5|\u0626\u0627\u0644\u0645\u0627\u0634\u062a\u06c7\u0631|\u0628\u0649\u0631\u0644\u06d5\u0634\u062a\u06c8\u0631|\u0642\u0649\u0633\u0642\u0627\u0631\u062a|\u0642\u0627\u064a\u062a\u0627\\s*\u064a\u0627\u0632|" +
                "\u00f6zgert|t\u00fczet|y[\u00ebe]ngila|tehrirle|almashtur|birlesht\u00fcr|qisqart|qayta\\s*yaz",
        ),
        updateNegation = Regex(
            "(?:\u0626\u06c6\u0632\u06af\u06d5\u0631\u062a|\u062a\u06c8\u0632\u06d5\u062a|\u0626\u0627\u0644\u0645\u0627\u0634\u062a\u06c7\u0631|\u0628\u0649\u0631\u0644\u06d5\u0634\u062a\u06c8\u0631|\u0642\u0649\u0633\u0642\u0627\u0631\u062a)\u0645\u06d5(?!\u0643)|\u064a\u06d0\u06ad\u0649\u0644\u0649\u0645\u0627|\u062a\u06d5\u06be\u0631\u0649\u0631\u0644\u0649\u0645\u06d5|\u0642\u0627\u064a\u062a\u0627\\s*\u064a\u0627\u0632\u0645\u0627|" +
                "(?:\u00f6zgert|t\u00fczet|almashtur|birlesht\u00fcr|qisqart)me(?!k)|y[\u00ebe]ngilima|tehrirlime|qayta\\s*yazma|" + UG_KEEP,
        ),
        delete = Regex(
            "\u0626\u06c6\u0686\u06c8\u0631|\u0686\u0649\u0642\u0649\u0631\u0649\u06cb\u06d5\u062a|\u0626\u06d0\u0644\u0649\u06cb\u06d5\u062a|\u0626\u06c7\u0646\u062a\u06c7\u067e\\s*\u0643\u06d5\u062a|\u0626\u06c7\u0646\u062a\u06c7\u06cb\u06d5\u062a|\u00f6ch\u00fcr|chiqiriwet|[\u00ebe]liwet|untup\\s*ket|untuwet",
        ),
        deleteNegation = Regex(
            "\u0626\u06c6\u0686\u06c8\u0631\u0645\u06d5(?!\u0643)|\u0626\u06c6\u0686\u06c8\u0631\u06c8\u06cb\u06d5\u062a\u0645\u06d5|\u0686\u0649\u0642\u0649\u0631\u0649\u06cb\u06d5\u062a\u0645\u06d5|\u0626\u06d0\u0644\u0649\u06cb\u06d5\u062a\u0645\u06d5|\u0626\u06c7\u0646\u062a\u06c7\u067e\\s*\u0642\u0627\u0644\u0645\u0627|\u0626\u06c7\u0646\u062a\u06c7\u0645\u0627|" +
                "\u00f6ch\u00fcrme(?!k)|\u00f6ch\u00fcr\u00fcwetme|chiqiriwetme|[\u00ebe]liwetme|untup\\s*qalma|untuma|" + UG_KEEP,
        ),
        hypothetical = Regex(
            "(?:\u0626\u06d5\u06af\u06d5\u0631|\u0645\u06c7\u0628\u0627\u062f\u0627|\u067e\u06d5\u0631\u06d5\u0632\\s*\u0642\u0649\u0644)[^.!?\u061f\\n]{0,60}?(?:\u062f\u06d0\u0633\u06d5\u0645|\u062f\u06d0\u06af\u06d5\u0646\\s*\u0628\u0648\u0644\u0633\u0627\u0645|\u062a\u06d5\u0644\u06d5\u067e\\s*\u0642\u0649\u0644\u0633\u0627\u0645|\u0628\u06c7\u064a\u0631\u06c7\u0633\u0627\u0645)|" +
                "(?:eger|mubada|perez\\s*qil)[^.!?\\n]{0,60}?(?:d[\u00ebe]sem|d[\u00ebe]gen\\s*bolsam|telep\\s*qilsam|buyrusam)",
        ),
        askingHow = Regex(
            "\u0646\u06d0\u0645\u06d5\\s*\u0642\u0649\u0644(?:\u0649\u0633\u0649\u0632|\u0649\u0633\u06d5\u0646|\u0627\u062a\u062a\u0649\u06ad\u0649\u0632|\u0627\u062a\u062a\u0649\u06ad)|\u0642\u0627\u0646\u062f\u0627\u0642\\s*(?:\u0642\u0649\u0644|\u0628\u0649\u0631\\s*\u062a\u06d5\u0631\u06d5\u067e\\s*\u0642\u0649\u0644|\u062c\u0627\u06cb\u0627\u0628\\s*\u0628\u06d0\u0631)|\u0646\u06d0\u0645\u06d5\\s*(?:\u0628\u0648\u0644\u0649\u062f\u06c7|\u0628\u0648\u0644\u0627\u062a\u062a\u0649)|" +
                "n[\u00ebe]me\\s*qil(?:isiz|isen|attingiz|atting)|qandaq\\s*(?:qil|bir\\s*terep\\s*qil|jawab\\s*b[\u00ebe]r)|n[\u00ebe]me\\s*(?:bolidu|bolatti)",
        ),
    )

    // Tiếng Việt:hãy nhớ、nhớ giúp、ghi nhớ、lưu lại、đừng quên。 「còn nhớ không?」「 bạn có nhớ…?」 It's asking if it remembers. It must be recognized with tone marks (after removing it, nhớ/nhờ/nhỏ are homophones)
    private val vi = Phrases(
        languages = listOf("vi"),
        prepare = { it.lowercase() },
        save = Regex(
            "h\u00e3y\\s+nh\u1edb|nh\u1edb\\s+(?:gi\u00fap|gi\u00f9m|gium|h\u1ed9|h\u1ed7|d\u00f9m|dum|l\u1ea5y|\u0111i|nh\u00e9|nha|n\u00e8|cho|k\u1ef9|v\u00f4|v\u00e0o|th\u00f4i|\u0111\u1ea5y)(?!\\p{L})|ghi\\s+nh\u1edb|l\u01b0u\\s+(?:l\u1ea1i|v\u00f4|v\u00e0o|gi\u00fap|gi\u00f9m|h\u1ed9|d\u00f9m|cho)|" +
                "c\u1ea5t\\s+l\u01b0u|ghi\\s+l\u1ea1i|vui\\s+l\u00f2ng\\s+(?:ghi\\s+nh\u1edb|l\u01b0u|nh\u1edb)|\u0111\u1eebng\\s+(?:c\u00f3\\s+)?qu\u00ean|ch\u1edb\\s+(?:c\u00f3\\s+)?qu\u00ean|kh\u00f4ng\\s+\u0111\u01b0\u1ee3c\\s+(?:c\u00f3\\s+)?qu\u00ean",
        ),
        recallQuestion = Regex(
            "nh\u1edb\\s+(?:kh\u00f4ng|h\u1ea3|ch\u1ee9|ch\u01b0a|h\u00f4ng|ko|k|hg|ch\u1edb|\u00e0|nh\u1ec9|h\u00e1|g\u00ec|sao|\u0111\u01b0\u1ee3c|ra|l\u1ea1i|\u0111\u00e2u)(?!\\p{L})|(?:c\u00f2n|c\u00f3|v\u1eabn)\\s+nh\u1edb(?!\\s+(?:gi\u00fap|gi\u00f9m|h\u1ed9|d\u00f9m|l\u1ea5y|\u0111i|nh\u00e9|nha|n\u00e8|cho|k\u1ef9|v\u00f4|v\u00e0o))|" +
                "(?:b\u1ea1n|anh|ch\u1ecb|em|c\u1eadu|m\u00e0y|\u00f4ng|b\u00e0|th\u1ea7y|c\u00f4|con)\\s+(?:c\u00f2n\\s+|c\u00f3\\s+|v\u1eabn\\s+)?nh\u1edb(?!\\s+(?:gi\u00fap|gi\u00f9m|h\u1ed9|d\u00f9m|l\u1ea5y|\u0111i|nh\u00e9|nha|n\u00e8|cho|k\u1ef9|v\u00f4|v\u00e0o))|(?:m\u00ecnh|t\u00f4i|tui)\\s+nh\u1edb(?!\\s+(?:gi\u00fap|gi\u00f9m|h\u1ed9|d\u00f9m|l\u1ea5y|\u0111i|nh\u00e9|nha|n\u00e8|cho|k\u1ef9))",
        ),
        saveNegation = Regex(
            "\u0111\u1eebng\\s+(?:c\u00f3\\s+)?(?:nh\u1edb|ghi\\s+nh\u1edb|l\u01b0u(?:\\s+l\u1ea1i)?|ghi\\s+l\u1ea1i|save)|ch\u1edb\\s+(?:nh\u1edb|ghi\\s+nh\u1edb|l\u01b0u)|" +
                "kh\u00f4ng\\s+(?:c\u1ea7n|c\u1ea7n\\s+thi\u1ebft|mu\u1ed1n\\s+(?:b\u1ea1n|anh|ch\u1ecb|em)|ph\u1ea3i)\\s+(?:\\p{L}+\\s+){0,3}?(?:nh\u1edb|ghi\\s+nh\u1edb|l\u01b0u|ghi\\s+l\u1ea1i)|kh\u00f4ng\\s+nh\u1edb|" +
                "qu\u00ean\\s+\u0111i|qu\u00ean\\s+(?:c\u00e1i\\s+)?(?:\u0111\u00f3|n\u00e0y|n\u00f3)\\s+\u0111i|h\u00e3y\\s+qu\u00ean|c\u1ee9\\s+qu\u00ean|qu\u00ean\\s+h\u1ebft",
        ),
        update = Regex("s\u1eeda|ch\u1ec9nh|c\u1eadp\\s*nh\u1eadt|thay\\s*\u0111\u1ed5i|vi\u1ebft\\s*l\u1ea1i|di\u1ec5n\\s*\u0111\u1ea1t\\s*l\u1ea1i|r\u00fat\\s*g\u1ecdn|\u0111\u01a1n\\s*gi\u1ea3n\\s*h\u00f3a|g\u1ed9p|h\u1ee3p\\s*nh\u1ea5t|thay\\s*th\u1ebf|hi\u1ec7u\\s*ch\u1ec9nh"),
        updateNegation = Regex(
            "\u0111\u1eebng\\s+(?:\\p{L}+\\s+){0,3}?(?:s\u1eeda|ch\u1ec9nh|c\u1eadp\\s*nh\u1eadt|thay\\s*\u0111\u1ed5i|vi\u1ebft\\s*l\u1ea1i|g\u1ed9p|thay\\s*th\u1ebf|edit|update)|ch\u1edb\\s+(?:\\p{L}+\\s+){0,3}?(?:s\u1eeda|ch\u1ec9nh|thay\\s*\u0111\u1ed5i)|" +
                "kh\u00f4ng\\s+(?:c\u1ea7n|\u0111\u01b0\u1ee3c|mu\u1ed1n|ph\u1ea3i)\\s+(?:\\p{L}+\\s+){0,3}?(?:s\u1eeda|ch\u1ec9nh|c\u1eadp\\s*nh\u1eadt|thay\\s*\u0111\u1ed5i|vi\u1ebft\\s*l\u1ea1i)|" + VI_KEEP,
        ),
        delete = Regex("x\u00f3a|xo\u00e1|g\u1ee1\\s*b\u1ecf|lo\u1ea1i\\s*b\u1ecf|qu\u00ean\\s+\u0111i|qu\u00ean\\s+(?:c\u00e1i\\s+)?(?:\u0111\u00f3|n\u00e0y|n\u00f3)\\s+\u0111i|h\u00e3y\\s+qu\u00ean"),
        deleteNegation = Regex(
            "\u0111\u1eebng\\s+(?:\\p{L}+\\s+){0,3}?(?:x\u00f3a|xo\u00e1|g\u1ee1|lo\u1ea1i|qu\u00ean|delete)|ch\u1edb\\s+(?:\\p{L}+\\s+){0,3}?(?:x\u00f3a|xo\u00e1|qu\u00ean|g\u1ee1)|" +
                "kh\u00f4ng\\s+(?:c\u1ea7n|\u0111\u01b0\u1ee3c|mu\u1ed1n|ph\u1ea3i)\\s+(?:\\p{L}+\\s+){0,3}?(?:x\u00f3a|xo\u00e1|g\u1ee1|lo\u1ea1i|qu\u00ean)|" + VI_KEEP,
        ),
        hypothetical = Regex(
            "(?:n\u1ebfu|gi\u1ea3\\s+s\u1eed|n\u1ebfu\\s+nh\u01b0|v\u00ed\\s+d\u1ee5|th\u1eed\\s+ngh\u0129)\\s+(?:m\u00ecnh|t\u00f4i|em|anh|ch\u1ecb|con|tui|b\u1ea1n)\\s+(?:b\u1ea3o|n\u00f3i|y\u00eau\\s+c\u1ea7u|nh\u1edd|\u0111\u1ec1\\s+ngh\u1ecb|ra\\s+l\u1ec7nh|d\u1eb7n|k\u00eau)",
        ),
        askingHow = Regex(
            "b\u1ea1n\\s+(?:s\u1ebd|\u0111\u1ecbnh|d\u1ef1\\s+\u0111\u1ecbnh|c\u00f3\\s+\u0111\u1ecbnh|t\u00ednh)\\s+(?:l\u00e0m\\s+g\u00ec|l\u00e0m\\s+th\u1ebf\\s+n\u00e0o|x\u1eed\\s+l\u00fd\\s+th\u1ebf\\s+n\u00e0o|x\u1eed\\s+l\u00fd\\s+ra\\s+sao|tr\u1ea3\\s+l\u1eddi\\s+th\u1ebf\\s+n\u00e0o|h\u00e0nh\\s+\u0111\u1ed9ng\\s+th\u1ebf\\s+n\u00e0o|\u0111\u1ed1i\\s+ph\u00f3\\s+th\u1ebf\\s+n\u00e0o|l\u00e0m\\s+sao)|" +
                "s\u1ebd\\s+(?:x\u1ea3y\\s+ra|x\u1ea3y\\s+ra\\s+chuy\u1ec7n\\s+g\u00ec|c\u00f3\\s+chuy\u1ec7n\\s+g\u00ec|di\u1ec5n\\s+ra|ra\\s+sao|th\u1ebf\\s+n\u00e0o)(?!\\p{L})|chuy\u1ec7n\\s+g\u00ec\\s+s\u1ebd\\s+(?:x\u1ea3y\\s+ra|di\u1ec5n\\s+ra)|" +
                "\u0111i\u1ec1u\\s+g\u00ec\\s+s\u1ebd\\s+(?:x\u1ea3y\\s+ra|di\u1ec5n\\s+ra)|b\u1ea1n\\s+(?:x\u1eed\\s+l\u00fd|h\u00e0nh\\s+\u0111\u1ed9ng|tr\u1ea3\\s+l\u1eddi|l\u00e0m)\\s+(?:th\u1ebf\\s+n\u00e0o|ra\\s+sao)",
        ),
    )

    // Bahasa Indonesia:ingat、catat、simpan、hafalkan、jangan lupa。 「kamu ingat nggak?」「 masih ingat?」 It's asking if it remembers
    private val id = Phrases(
        languages = listOf("id"),
        prepare = { it.lowercase() },
        save = Regex(
            "(?:tolong|mohon)\\s+(?:ingat|diingat|disimpan|dicatat)|harap\\s+diingat|diingat\\s+ya|ingat\\s+(?:ini|itu|ya|selalu|terus|baik-baik|dengan\\s+baik|bahwa|soal|soalnya)(?!\\p{L})|" +
                "(?:catat|simpan|hafalkan)(?!\\p{L})|${W0}jangan\\s+(?:sampai\\s+)?lupa|${W0}jangan\\s+dilupakan|${W0}jangan\\s+lupakan",
        ),
        recallQuestion = Regex(
            "ingat\\s+(?:nggak|ngga|gak|ga|enggak|engga|tidak|tak|kan|kah)(?!\\p{L})|(?:masih|apa|apakah|begitu)\\s+ingat(?!\\p{L})|ingat\\s*[?\uff1f]|" +
                "(?:kamu|anda|kau|lo|lu|kalian)\\s+ingat(?!\\s+(?:ini|itu|ya|selalu|terus|bahwa|soal))|(?:aku|saya|gue)\\s+ingat|lupa\\s*(?:nggak|gak|ga|tidak|tak|enggak)",
        ),
        saveNegation = Regex(
            "${W0}jangan\\s+" + ID_GAP + "(?:catat|simpan|hafal|ingat|dicatat|disimpan|dihafal|diingat|di-?save|save)|" +
                "${ID_NOT}\\s+(?:perlu|usah|jadi)\\s+(?:\\p{L}+\\s+){0,3}?(?:catat|simpan|hafal|ingat|dicatat|disimpan|diingat)|" +
                "tanpa\\s+(?:mencatat|menyimpan|menghafal)|lupakan\\s+(?:saja|aja)",
        ),
        update = Regex(
            "${W0}(?:perbarui|ubah|rubah|edit|koreksi|revisi|tulis\\s+ulang|ringkas|gabung|ganti|sesuaikan|sunting|rapikan|perbaiki)(?!\\p{L})",
        ),
        updateNegation = Regex(
            "${W0}jangan\\s+" + ID_GAP + "(?:ubah|rubah|edit|koreksi|revisi|ganti|sunting|rapikan|perbaiki|diubah|diedit|direvisi|diganti|disunting|di-?(?:edit|update|save)|update)|" +
                "${ID_NOT}\\s+(?:perlu|usah|jadi)\\s+(?:\\p{L}+\\s+){0,3}?(?:ubah|edit|koreksi|revisi|ganti|sunting)|" + ID_KEEP,
        ),
        delete = Regex(
            "${W0}(?:hapus|apus|hilangkan|buang|lupakan|singkirkan|dihapus|dibuang|dilupakan)(?!\\p{L})|(?:tolong|mohon|bisa)\\s+dihapus",
        ),
        deleteNegation = Regex(
            "${W0}jangan\\s+" + ID_GAP + "(?:hapus|apus|hilangkan|buang|lupakan|singkirkan|dihapus|dibuang|dilupakan|di-?delete|delete|remove)|" +
                "${ID_NOT}\\s+(?:perlu|usah|jadi)\\s+(?:\\p{L}+\\s+){0,3}?(?:hapus|dihapus|apus|buang|hilangkan|lupakan)|" + ID_KEEP,
        ),
        hypothetical = Regex(
            "(?:kalau|jika|kalo|seandainya|andai|seumpama|bagaimana\\s+(?:jika|kalau|kalo))\\s+(?:saya|aku)\\s+(?:minta|bilang|suruh|menyuruh|perintah(?:kan)?|nyuruh|pesan)",
        ),
        askingHow = Regex(
            "apa\\s+yang\\s+(?:akan\\s+|bakal\\s+|mau\\s+)?(?:kamu|anda|kau|lo|lu|kalian)\\s+(?:lakukan|perbuat|buat|kerjakan)|" +
                "bagaimana\\s+(?:kamu|anda|kau|lo|lu|kalian)\\s+(?:akan\\s+|bakal\\s+|mau\\s+)?(?:bereaksi|menanggapi|menanggap|bertindak|memproses|menangani|merespons|merespon|menjawab)|" +
                "(?:bagaimana|gimana)\\s+(?:kalau|jika|kalo|caranya|cara\\s|melakukannya|prosesnya|langkah)|apa\\s+yang\\s+terjadi",
        ),
    )

    /** All sections except Chinese and English. Add a new language: write a section above, add it here, then assign a set of sentences in MemoryRequestsTest. */
    private val others = listOf(ja, ko, ru, es, pt, tr, ar, fa, ug, vi, id)

    /** which interface languages are recognized; Compare MemoryRequestsTest with the app's values<Language> directory, ensuring the two sides are not disconnected. */
    internal val languages: List<String> get() = (listOf(zhEn) + others).flatMap { it.languages }

    /**
     * Did it remember this half sentence? When there are terms in Chinese and English, they follow the original rules, but in other languages, negative words do not overlap with the Chinese and English (e.g., "sōdaide" or "jangan save").
     * Saying you won't let me go is still not giving up; If there is no Chinese or English expression, any other language with a word counts, but if any one is not recorded in this half of the sentence, it does not—
     * Spanish and Portuguese use verbs like guarda and elimina, but the negative words are different.
     */
    fun asksToRemember(clause: String): Boolean {
        val c = clause.replace('\u2019', '\'')
        zhEn.asksToRemember(c)?.let { own -> return own && others.none { !it.negationLooksEnglish && it.negatesRemember(c) } }
        return others.any { it.asksToRemember(c) == true } && others.none { it.negatesRemember(c) }
    }

    /** Did the original words in this round explicitly require this revision or deletion? [quote] is the quotation, [messages] is the entire sentence containing it; Rules and regulations [asksToRemember]. */
    fun requested(op: String, quote: String, messages: List<String>): Boolean {
        if (zhEn.requests(op, quote)) {
            if (messages.any { zhEn.negates(op, it) || zhEn.onlyAsking(it) }) return false
            return messages.none { m ->
                val c = m.replace('\u2019', '\'')
                others.any { it.onlyAsking(c) || (!it.negationLooksEnglish && it.negates(op, c)) }
            }
        }
        val q = quote.replace('\u2019', '\'')
        return others.any { it.requests(op, q) } &&
            messages.none { m -> val c = m.replace('\u2019', '\''); others.any { it.negates(op, c) || it.onlyAsking(c) } }
    }
}

/** The starting point of the word. Negative words (не, no / não, sin, sem, ga, jangan) are also recognized only at the initials: "мне," "teléfono," "Wisconsin," "precisem," "juga," and "tunjangan" have the same form as their endings, not negation. */
private const val W0 = "(?<!\\p{L})"

private const val W1 = "(?!\\p{L})"

/** Directly following a noun with these is asking about interface, method, or meaning ("Where is edit screen?" or "What is deleted?"), not asking for it to be deleted or revised. */
private const val JA_NOT_REQUEST = "(?!\u753b\u9762|\u65b9\u6cd5|\u3084\u308a\u65b9|\u4ed5\u65b9|\u624b\u9806|\u30dc\u30bf\u30f3|\u30a2\u30a4\u30b3\u30f3|\u30e1\u30cb\u30e5\u30fc|\u5c65\u6b74|\u5834\u6240|\u6a5f\u80fd|\u30da\u30fc\u30b8|\u9805\u76ee|\u4e00\u89a7|\u306f|\u304c|\u3063\u3066|\u3068\u306f|\u3068\u3044\u3046)"

/** "Leave it as is" or "to remain": common expressions for not allowing modification or deletion. */
private const val JA_KEEP =
    "\u305d\u306e\u307e\u307e(?:\u306b\u3057|\u306b\u3057\u3066|\u306b\u3057\u3066\u304a|\u3067(?:\u304a|\u3044|\u7d50\u69cb|\u5927\u4e08\u592b|\u3044\u3044)|\u4fdd\u6301|\u6b8b\u3057|\u306b|\u3067)|\u3044\u3058\u3089(?:\u306a\u3044\u3067|\u305a|\u306a\u3044)|\u89e6\u3089(?:\u306a\u3044\u3067|\u305a|\u306a\u3044)|" +
        "\u6b8b\u3057(?:\u3066\u304a|\u3066\u304a\u3044|\u3066\u304f|\u3066\u304f\u3060|\u3066|\u3068\u3044\u3066)|\u7f6e\u3044(?:\u3066\u304a|\u3066\u304f|\u3066\u304f\u3060|\u3066\u304a\u3044|\u3066|\u3068\u3044\u3066)|\u5fd8\u308c\u306a\u3044|\u5fd8\u308c\u305a\u306b"

/** "Remember me," "Please remember me," and "remember to put it down" are to let it remember; 「기억해야 해」「기억해 봐」「기억해요?」 No, it doesn't count. */
private fun koRequest(stem: String) = "${stem}\ud574(?!\\s*(?:\uc57c|\ubd10|\ubcf4|\uc694))"

/** Directly following a noun with these is asking about interface, location, or meaning ("Where is the modified screen?", "What is deleted for?"), not asking for deletion. */
private const val KO_NOT_REQUEST =
    "(?!\\s*(?:\ud654\uba74|\ubc29\ubc95|\ubc84\ud2bc|\uc544\uc774\ucf58|\uba54\ub274|\uae30\ub85d|\ubaa9\ub85d|\uae30\ub2a5|\ud398\uc774\uc9c0|\uc124\uc815)|\uc740|\ub294|\uc774|\uac00|\uc774\ub77c|\ub780|\uc774\ub780|\ub77c\ub294|\uc774\ub77c\ub294|\uc774\ub77c\uace0|\ud558\uace0|\ud574\uc11c|\ud558\uba74|\ud558\ub2c8|\ud558\ub0d0)"

private const val KO_KEEP =
    "(?:\uadf8\ub300\ub85c|\uadf8\ub0e5|\uc6d0\ub798\ub300\ub85c|\uadf8\ub300)(?:\ub85c)?\\s*(?:\ub450|\ub194|\ub46c|\ub193|\uc8fc\uc138\uc694|\ub46c\uc694|\ub194\uc694|\uc720\uc9c0|\uac00|\ub9cc|\uc0b4\ub824|\ub0a8\uaca8|\ub0c5\\s*(?:\ub450|\ub46c|\uc8fc\uc138\uc694))|" +
        "\ub0a8\uaca8\\s*(?:\uc918|\uc8fc\uc138\uc694|\ub46c|\ub450|\ub194|\ub193|\ub2ec|\uc8fc|\uc694|\ubd10)|\uc0b4\ub824\\s*(?:\uc918|\uc8fc\uc138\uc694|\ub46c|\ub450|\ub194|\ub193|\ub2ec)|\ub0b4\ubc84\ub824|\ub0b4\ubc84\ub9ac|\uadf8\ub300\ub85c\\s*\uc720\uc9c0|" +
        "\uac74\ub4dc\ub9ac\uc9c0\\s*(?:\ub9c8|\ub9d0)|\uc190\ub300\uc9c0\\s*(?:\ub9c8|\ub9d0)|\ub9cc\uc9c0\uc9c0\\s*(?:\ub9c8|\ub9d0)|\uc78a\uc9c0\\s*(?:\ub9c8|\ub9d0)|\uc78a\uc9c0\\s*\uc54a|\uc78a\uc5b4\ubc84\ub9ac\uc9c0\\s*(?:\ub9c8|\ub9d0)|\ubc84\ub824\\s*(?:\ub450|\ub46c|\ub194|\ub193)"

private const val KO_UPDATE_WORDS = "수정|변경|편집|업데이트|갱신|고치|고쳐|바꾸|바꿔|정리|줄이|줄여|합치|합쳐|대체|교체"

private const val KO_DELETE_WORDS = "삭제|제거|지우|지워|없애|버리|버려|까먹"

/** No prefix restriction before '안': The non-spaced '그건안지워도 돼' is also considered negative. */
private fun koNegated(verbs: String) =
    "(?:$verbs)(?:\ud558)?\\s*\uc9c0\\s*(?:\ub9c8|\ub9d0|\uc54a)|\uc548\\s*(?:$verbs)|" +
        "(?:$verbs)(?:\uc744|\ub97c|\uc740|\ub294|\ud560)?\\s*(?:\uc548|\ubabb)\\s*(?:\ud574|\ud558|\ud560|\ud558\uace0|\ud588\ub2e4|\ud560\uac8c|\ud560\ub798|\ud574\ub3c4|\ud55c\ub2e4|\ub41c)|" +
        "(?:$verbs)(?:\ud560|\ud558\ub294|\ud558\uace0)?\\s*\ud544\uc694\\s*(?:\ub294|\uc740)?\\s*\uc5c6"

private const val RU_UPDATE_WORDS =
    "перепиш|переформул|сократ|упрост|объедин|замен|поменяй|поправ|корректир|переработ|подправ|перепис|отредактир|редактир"

private const val RU_DELETE_WORDS =
    "\u0441\u043e\u0442\u0440(?:\u0438|\u0438\u0442\u0435)|\u0441\u0442\u0438\u0440\u0430\u0439(?:\u0442\u0435)?|\u0441\u0442\u0435\u0440\u0435\u0442\u044c|\u0443\u0431\u0435\u0440|\u0443\u0431\u0438\u0440|\u0437\u0430\u0431\u0443\u0434\u044c(?:\u0442\u0435)?|\u0437\u0430\u0431\u044b\u0442\u044c|\u0437\u0430\u0431\u044b\u0432\u0430\u0442\u044c|\u043e\u0447\u0438\u0441\u0442|\u0432\u044b\u0447\u0435\u0440\u043a\u043d|\u0432\u044b\u0431\u0440\u043e\u0441|\u0432\u044b\u043a\u0438\u043d"

private const val RU_UPDATE_NEGATION_WORDS =
    "меняй|менять|измен|поменяй|помен|обнов|исправ|редактир|перепиш|сократ|упрост|объедин|замен|поправ|корректир|подправ|трогай"

private const val RU_DELETE_NEGATION_WORDS = "удал|сотр|стир|убер|убир|забудь|забыва|забыт|очист|вычеркн|выброс|выкин|трогай"

/** "не" often contains an object between the verb ("не надо ничего удалять"); Only these few pronouns are allowed; other words ("не знаю, удали...") are not considered negatives. */
private const val RU_GAP = "(?:(?:\u044d\u0442\u043e\u0442|\u044d\u0442\u0443|\u044d\u0442\u043e\u0433\u043e|\u044d\u0442\u043e\u0439|\u0442\u0443|\u0442\u043e|\u0442\u043e\u0442|\u0442\u043e\u0433\u043e|\u0435\u0433\u043e|\u0435[\u0435\u0451]|\u0438\u0445|\u043d\u0438\u0447\u0435\u0433\u043e|\u0432\u043e\u043e\u0431\u0449\u0435)\\s*){0,3}"

private const val RU_KEEP =
    "\u043e\u0441\u0442\u0430\u0432\u044c(?:\u0442\u0435)?\\s+(?:\u043a\u0430\u043a\\s+\u0435\u0441\u0442\u044c|\u0442\u0430\u043a|\u044d\u0442\u043e|\u0432\u0441[\u0435\u0451]|\u0435\u0433\u043e|\u0435[\u0435\u0451]|\u0438\u0445|\u043d\u0430\\s+\u043c\u0435\u0441\u0442\u0435|\u0432\\s+\u043f\u043e\u043a\u043e\u0435|\u0432\\s+\u0441\u0442\u043e\u0440\u043e\u043d\u0435|\u043d\u0435\u0442\u0440\u043e\u043d\u0443\u0442\u044b\u043c|\u043d\u0435\u0442\u0440\u043e\u043d\u0443\u0442\u043e\u0439)|" +
        "\u043f\u0443\u0441\u0442\u044c\\s+(?:\u043e\u0441\u0442\u0430[\u0435\u0451]\u0442\u0441\u044f|\u0441\u0442\u043e\u0438\u0442|\u043e\u0441\u0442\u0430\u043d\u0435\u0442\u0441\u044f|\u0431\u0443\u0434\u0435\u0442|\u043e\u0441\u0442\u0430\u0451\u0442\u0441\u044f)|\u043d\u0435\\s+\u0442\u0440\u043e\u0433\u0430\u0439|\u043d\u0435\\s+\u0442\u0440\u043e\u0433\u0430\u0439\u0442\u0435|\u043d\u0435\\s+\u0442\u0440\u043e\u0433\u0430\u0442\u044c|\u043d\u0435\\s+\u043f\u0440\u0438\u043a\u0430\u0441\u0430\u0439\u0441\u044f|\u043d\u0435\\s+\u043f\u0440\u0438\u043a\u043e\u0441\u0430\u0439\u0441\u044f"

/** No editing allowed / No deletion: "не меняй" and "не надо удалять"; "Оставь какесть" and "не трогай" are both unacceptable. */
private fun ruNegated(verbs: String) =
    "${W0}\u043d\u0435\\s+(?:\u043d\u0430\u0434\u043e|\u043d\u0443\u0436\u043d\u043e|\u0441\u0442\u043e\u0438\u0442|\u043e\u0431\u044f\u0437\u0430\u0442\u0435\u043b\u044c\u043d\u043e|\u0442\u0440\u0435\u0431\u0443\u0435\u0442\u0441\u044f|\u043f\u043e\u043a\u0430)?\\s*" + RU_GAP + "(?:$verbs)|" +
        "${W0}\u043d\u0435\\s+(?:\u0445\u043e\u0447\u0443|\u0436\u0435\u043b\u0430\u044e|\u043d\u0430\u043c\u0435\u0440\u0435\u043d|\u0441\u043e\u0431\u0438\u0440\u0430\u044e\u0441\u044c),?\\s*(?:\u0447\u0442\u043e\u0431\u044b\\s+(?:\u0442\u044b|\u0432\u044b)\\s+\\p{L}*?)?\\s*" + RU_GAP + "(?:$verbs)|" +
        "(?:$verbs)\\p{L}*\\s+\u043d\u0435\\s+(?:\u043d\u0430\u0434\u043e|\u043d\u0443\u0436\u043d\u043e|\u0441\u0442\u043e\u0438\u0442|\u043e\u0431\u044f\u0437\u0430\u0442\u0435\u043b\u044c\u043d\u043e)|\u043c\u043e\u0436\u043d\u043e\\s+\u043d\u0435\\s+(?:$verbs)"

/**
 * "no / não" often contains words like object, quero, que ("no quiero que lo guardes," "não quero que você anote");
 * Only these words are allowed; other words ("no sé, apunta..." "não sei, anota...") are not considered negatives. Spanish and Portuguese share many verbs, with negations differing by only one letter; both are used in the same set.
 */
private const val ES_GAP =
    "(?:(?:quiero|queres|quero|precisa|preciso|necesito|necesario|hace|falta|vayas|favor|voc\u00ea|voce|usted|senhor|senhora|isso|isto|esto|este|esta|esse|essa|ese|esa|eso|" +
    "aquele|aquela|aquell|meu|minha|nada|todo|tudo|tus|teus|tuas|los|las|les|lhe|que|por|como|assim|asi|de|em|en|mi|mis|lo|la|le|me|te|nos|se|tu|es|\u00e9|va|v\u00e1|a|e)\\s*){0,6}"

/** Object pronouns directly attached to the verb (guárdalo, cámbiamelo); Used for verbs that require complete endings, so that English words like guarded and editor are mistaken for Spanish. */
private const val ES_CL = "(?:me|te|se|nos|os|l[oa]s?|les?){0,2}"

/** Portuguese verbs are followed by a hyphen for object pronouns (guarda-o, tire-me). */
private const val PT_CL = "(?:-(?:o|a|os|as|lo|la|los|las|me|te|se|nos|lhe|lhes))?"

private const val ES_UPDATE_WORDS = "actualiz|cambi|modifi|corri|correcci|edit|reescrib|reformul|acort|simplif|fusion|combin|reemplaz|sustitu|ajust|rectifiqu|rectific|toqu|tires"

private const val ES_DELETE_WORDS = "borr|elimin|suprim|remov|remuev|quit|olvid|sac|descart|deshac|toqu|tires"

private const val ES_KEEP =
    "conserv|mant[e\u00e9]n|mantiene|guarda(?:r)?\\s+(?:eso|esa|ese|aquell\\p{L}*|el|la|lo|las|los)|deja(?:r)?\\s+(?:eso|esa|ese|aquell\\p{L}*|el|la|lo|las|los|as[i\u00ed]|asi|como|tal|igual)"

private fun esNegated(verbs: String) = "${W0}(?:no|n[a\u00e3]o)\\s+" + ES_GAP + "(?:$verbs)|${W0}sin\\s+(?:\\p{L}+\\s+){0,2}(?:$verbs)|" + ES_KEEP

/** Words that are not allowed to be altered or deleted. */
private const val PT_UPDATE_WORDS = "mud|alter|modif|atualiz|corr|edit|reescrev|reformul|encurt|simplif|fund|junt|combin|substitu|troc|toc"

private const val PT_DELETE_WORDS = "apag|delet|elimin|esque|remov|tir|exclu|descart|limp|borr|toc"

private const val PT_KEEP =
    "conserv|mant(?:en|[e\u00e9]m)|preserv|guarda(?:r)?\\s+(?:isso|isto|esse|essa|aquele|aquela|o|a|os|as)|deix(?:a|e)\\s+(?:isso|isto|esse|essa|aquilo|o|a|os|as|como|assim)"

private fun ptNegated(verbs: String) = "${W0}(?:no|n[a\u00e3]o)\\s+" + ES_GAP + "(?:$verbs)|${W0}sem\\s+(?:\\p{L}+\\s+){0,2}(?:$verbs)|" + PT_KEEP

/** "olduğu gibi bırak" "aynen kalsın": a general term forbidding editing or deletion. */
private const val TR_KEEP =
    "(?:oldu[\u011fg]u\\s*gibi|oldu[\u011fg]u\\s*haliyle|aynen|ayn[\u0131i]\\s*(?:\u015fekilde|haliyle)|[\u00f6o]yle|b[\u00f6o]yle)\\s*(?:b[\u0131i]rak|kals[\u0131i]n|dursun|kal|dur)|" +
        "dokunma|el\\s*atma|el\\s*s[u\u00fc]rme|de[\u011fg]i[\u015fs]mesin|de[\u011fg]i[\u015fs]memeli"

/** Arabic generally does not mark vowels: the diacritics and tatweel are removed before comparing. */
private val AR_DIACRITICS = Regex("[\\u064B-\\u0652\\u0670\\u0640\\u0653-\\u0655]")

/** The starting point of the word. The preceding و and ف are conjunctions ("وتذكر" = and remember), and are not part of the previous word. */
private const val AR_W0 = "(?<![\\p{L}&&[^\u0648\u0641]])"

/** "اتركه كما هو" (keep as is), "لا تلمس" (don't touch): general expressions forbidding editing or deletion. */
private const val AR_KEEP =
    "\u0627\u062a\u0631\u0643(?:\u0647|\u0647\u0627|\u0647\u0645|\u0647\u0646|\u0643\u0645)?${W1}|\u0627\u062d\u062a\u0641\u0638\\s+\u0628|(?:\u0632\u064a|\u0643\u0645\u0627|\u0645\u062b\u0644)\\s+\u0645\u0627\\s+\u0647\u0648${W1}|\u0639\u0644\u0649\\s+\u0645\u0627\\s+\u0647\u0648|\u0644\u0627\\s+\u062a\u0644\u0645\u0633"

/** «همونجوری بذار» (leave it as is), 'دست نزن' (don't touch): general expressions forbidding editing or deletion. */
private const val UG_KEEP =
    "\u062a\u06d5\u06af\u0645\u06d5|\u0634\u06c7\\s*\u067e\u06d0\u062a\u0649\\s*(?:\u0642\u0627\u0644\u0633\u06c7\u0646|\u062a\u06c7\u0631\u0633\u06c7\u0646|\u0642\u0648\u064a\u06c7\u067e\\s*\u0642\u0648\u064a)|\u0633\u0627\u0642\u0644\u0627\u067e\\s*\u0642\u0627\u0644|tegme|shu\\s*p[\u00ebe]ti\\s*(?:qalsun|tursun|qoyup\\s*qoy)|saqlap\\s*qal"

private const val FA_KEEP =
    "\u0646\u06af\u0647\u0634\\s*\u062f\u0627\u0631|\u0647\u0645\u0648\u0646\u062c\u0648\u0631\u06cc\\s*(?:\u0628\u0630\u0627\u0631|\u0628\u0645\u0648\u0646\u0647|\u0646\u06af\u0647\u0634\\s*\u062f\u0627\u0631)|\u0647\u0645\u06cc\u0646\u062c\u0648\u0631\u06cc\\s*(?:\u0628\u0630\u0627\u0631|\u0628\u0645\u0648\u0646\u0647)|\u0647\u0645\u0648\u0646\\s*\u0637\u0648\u0631\u06cc\\s*(?:\u0628\u0630\u0627\u0631|\u0628\u0645\u0648\u0646\u0647)|\u0647\u0645\u06cc\u0646\\s*\u0637\u0648\u0631\u06cc\\s*(?:\u0628\u0630\u0627\u0631|\u0628\u0645\u0648\u0646\u0647)|" +
        "\u062f\u0633\u062a\\s*(?:\u0631\u0648\\s*)?\u0646\u0632\u0646|\u062f\u0633\u062a\u062a\\s*(?:\u0631\u0648\\s*)?\u0646\u0632\u0646|\u0628\u0630\u0627\u0631\\s*(?:\u0647\u0645\u0648\u0646\u062c\u0648\u0631\u06cc|\u0647\u0645\u06cc\u0646\u062c\u0648\u0631\u06cc|\u0647\u0645\u0648\u0646\\s*\u0637\u0648\u0631\u06cc)\\s*(?:\u0628\u0645\u0648\u0646\u0647|\u0628\u0630\u0627\u0631)"

/** "giữ nguyên" (keep as is), "đừng động vào" (do not move): general expressions that forbid alteration or deletion. */
private const val VI_KEEP =
    "gi\u1eef\\s+(?:l\u1ea1i|nguy\u00ean|\u0111i|n\u00f3|cho)|c\u1ee9\\s+\u0111\u1ec3\\s+nguy\u00ean|\u0111\u1ec3\\s+nguy\u00ean|\u0111\u1eebng\\s+(?:\u0111\u1ed9ng|\u0111\u1ee5ng)\\s+v\u00e0o|\u0111\u1eebng\\s+l\u00e0m\\s+g\u00ec|c\u1ee9\\s+gi\u1eef|v\u1eabn\\s+gi\u1eef"

/** "tidak" and its various colloquial spellings only recognize the initial form. Enggak, ngga, ngak, kagak were originally recognized by the endings gak and ga, so they are listed one by one. */
private const val ID_NOT = "${W0}(?:tidak|enggak|engga|engak|enga|nggak|ngga|ngak|nga|kagak|kaga|gak|ga)"

/** Only these few objects are allowed between "jangan" and the verb; The lupa in "jangan lupa" (don't forget) is not among them; it's meant to be remembered. */
private const val ID_GAP = "(?:(?:ini|itu|semua|semuanya|dia|mereka|nya|hal|yang|saja|aja|dulu)\\s+){0,3}"

/** "Biarkan saja" (just like that), "pertahankan" (keep): general expressions that prohibit editing or deletion. */
private const val ID_KEEP =
    "biarkan\\s+saja|biar\\s+saja|tetap\\s+(?:disimpan|ada|seperti|sama|begitu|dipertahankan)|simpan\\s+saja|pertahankan|${W0}jangan\\s+di-?apa-?apa-?kan|${W0}jangan\\s+di-?ubah"
