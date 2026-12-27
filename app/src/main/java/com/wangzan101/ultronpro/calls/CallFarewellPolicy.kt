package com.wangzan101.ultronpro.calls

/**
 * Accepts only an unambiguous closing from a caller's or assistant's final utterance. No transcript is retained.
 *
 * Chinese and other languages are divided into two paths, each of which can be recognized separately. If you recognize either one, you will be fine: the rules and segmentation of the Chinese path are the same as the original word-for-word (only traditional Chinese fonts are recognized).
 * Vocabulary, negation, and paraphrase rules from other languages do not affect Chinese.
 */
internal object CallFarewellPolicy {
    // ---Chinese (Simplified, Traditional) ---
    private const val ZH_THANKS = "[\u8c22\u8b1d]{2}(?:\u4f60|\u60a8)?(?:\u554a|\u4e86)?|\u591a[\u8c22\u8b1d]|\u8f9b\u82e6\u4e86"
    private const val ZH_COURTESY = "\u597d(?:\u7684|\u5427|\u554a)?|\u884c(?:\u5427|\u554a)?|\u55ef{1,3}|\u90a3(?:\u597d\u5427?)?|$ZH_THANKS"
    private const val ZH_CLOSING_CONTEXT = "(?:\u90a3)?\u5c31(?:\u5148)?[\u8fd9\u9019][\u6837\u6a23]\u5427|(?:\u6211[\u8fd9\u9019][\u8fb9\u908a]|\u6211)?[\u6ca1\u6c92](?:\u6709)?[\u522b\u5225]\u7684\u4e8b\u4e86|\u4e0d\u6253[\u6270\u64fe]\u4e86|(?:\u6539\u5929|\u56de[\u5934\u982d])\u518d\u804a"
    private const val ZH_SEE_WHEN = "(?:[\u5468\u9031]|\u661f\u671f|[\u793c\u79ae]\u62dc)[\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u65e5\u5929]|\u660e\u5929|\u540e\u5929|\u5f8c\u5929|\u4eca\u665a|\u665a\u4e0a|\u4e0b\u5348|\u4e0a\u5348|\u4e2d\u5348|[\u5468\u9031]\u672b|\u5230[\u65f6\u6642]\u5019?|\u56de[\u5934\u982d]|\u6539\u5929|\u4e0b\u6b21|\u5f85[\u4f1a\u6703][\u513f\u5152]?|\u4e00[\u4f1a\u6703][\u513f\u5152]?"
    private const val ZH_GOODBYE = "(?:\u518d[\u89c1\u898b]|\u62dc\u62dc)(?:\u554a|\u5566|\u4e86)?"
    private const val ZH_SELF_HANGUP = "(?:\u6211(?:[\u4eec\u5011]|[\u8fd9\u9019][\u8fb9\u908a])?)(?:\u5c31)?(?:\u5148)?[\u6302\u639b](?:[\u65ad\u65b7])?(?:[\u7535\u96fb][\u8bdd\u8a71])?\u4e86(?:\u554a|\u5566|\u5427)?"
    private const val ZH_REQUEST_HANGUP = "(?:(?:\u9ebb[\u70e6\u7169]|[\u8bf7\u8acb])(?:\u4f60|\u60a8)?(?:[\u5e2e\u5e6b]\u6211)?(?:\u5148)?(?:[\u6302\u639b][\u65ad\u65b7](?:[\u7535\u96fb][\u8bdd\u8a71])?(?:\u5427|\u4e86|\u4e00\u4e0b)?|[\u6302\u639b](?:\u4e00\u4e0b)?[\u7535\u96fb][\u8bdd\u8a71](?:\u5427|\u4e86)?)|" +
        "(?:\u4f60|\u60a8)(?:\u53ef\u4ee5|\u5148)?[\u6302\u639b](?:[\u65ad\u65b7])?(?:[\u7535\u96fb][\u8bdd\u8a71])?(?:\u4e86|\u5427|\u4e86\u5427)|" +
        "(?:\u53ef\u4ee5|[\u8bf7\u8acb])(?:\u76f4\u63a5)?[\u7ed3\u7d50]\u675f(?:[\u8fd9\u9019]\u6b21)?\u901a[\u8bdd\u8a71](?:\u4e86|\u5427)?|" +
        "(?:\u53ef\u4ee5|[\u8bf7\u8acb])(?:\u76f4\u63a5)?[\u6302\u639b][\u65ad\u65b7](?:[\u7535\u96fb][\u8bdd\u8a71])?(?:\u4e86|\u5427)?|[\u6302\u639b](?:[\u65ad\u65b7])?[\u7535\u96fb][\u8bdd\u8a71]\u5427|[\u6302\u639b][\u65ad\u65b7]\u5427|\u53ef\u4ee5[\u6302\u639b]\u4e86)"

    // --- Multilingual courtesy / context / farewell / hangup patterns (lowercased) ---
    private const val MULTI_THANKS =
        "thank(?:s|\\s+you)(?:\\s+(?:so|very)\\s+much|\\s+a\\s+lot)?|many\\s+thanks|" +
            "muchas\\s+gracias|gracias|merci(?:\\s+beaucoup)?|danke(?:\\s+sch\u00f6n|\\s+sehr)?|vielen\\s+dank|" +
            "obrigad[oa]|muito\\s+obrigad[oa]|grazie(?:\\s+mille)?|\u0441\u043f\u0430\u0441\u0438\u0431\u043e|\u0431\u043e\u043b\u044c\u0448\u043e\u0435\\s+\u0441\u043f\u0430\u0441\u0438\u0431\u043e|" +
            "\u3042\u308a\u304c\u3068\u3046(?:\u3054\u3056\u3044\u307e(?:\u3059|\u3057\u305f))?|\uac10\uc0ac\ud569\ub2c8\ub2e4|\uace0\ub9d9\uc2b5\ub2c8\ub2e4|\uace0\ub9c8\uc6cc\uc694|" +
            "\u0927\u0928\u094d\u092f\u0935\u093e\u0926|\u0936\u0941\u0915\u094d\u0930\u093f\u092f\u093e|shukriya|dhanyavaad|terima\\s+kasih|te\u015fekk\u00fcr(?:ler|\\s+ederim)|" +
            "c\u1ea3m\\s+\u01a1n|\u0e02\u0e2d\u0e1a\u0e04\u0e38\u0e13(?:\u0e04\u0e23\u0e31\u0e1a|\u0e04\u0e48\u0e30)?|dank\\s+je|bedankt|dzi\u0119kuj\u0119|\u0634\u0643\u0631\u0627(?:\\s+\u062c\u0632\u064a\u0644\u0627)?|" +
            "(?:\u0643\u06c6\u067e\\s+)?\u0631\u06d5\u06be\u0645\u06d5\u062a(?:\\s+\u0633\u0649\u0632\u06af\u06d5)?|(?:k\u00f6p\\s+)?rehmet(?:\\s+sizge)?"

    private const val MULTI_COURTESY =
        "ok(?:ay)?|alright|all\\s+right|sure|got\\s+it|sounds\\s+good|perfect|great|wonderful|" +
            "no\\s+(?:problem|worries)|you(?:'re|\\s+are)\\s+welcome|" +
            "vale|de\\s+acuerdo|est\u00e1\\s+bien|d'accord|tr\u00e8s\\s+bien|alles\\s+klar|gut|in\\s+ordnung|" +
            "tudo\\s+bem|certo|va\\s+bene|perfetto|\u0445\u043e\u0440\u043e\u0448\u043e|\u043b\u0430\u0434\u043d\u043e|\u043f\u043e\u043d\u044f\u0442\u043d\u043e|" +
            "\u306f\u3044|\u308f\u304b\u308a\u307e\u3057\u305f|\u4e86\u89e3(?:\u3067\u3059)?|\ub124|\uc54c\uaca0\uc2b5\ub2c8\ub2e4|\uc88b\uc544\uc694|\u0920\u0940\u0915\\s+\u0939\u0948|\u0905\u091a\u094d\u091b\u093e|\u091c\u0940|" +
            "بولىدۇ|ماقۇل|بوپتۇ|bolidu|maqul|boptu|" +
            "baik|tamam|v\u00e2ng|\u0111\u01b0\u1ee3c\\s+r\u1ed3i|\u0e04\u0e23\u0e31\u0e1a|\u0e04\u0e48\u0e30|\u0e42\u0e2d\u0e40\u0e04|goed|dobrze|\u062d\u0633\u0646\u0627|\u062a\u0645\u0627\u0645|" +
            "$MULTI_THANKS"

    private const val MULTI_CLOSING_CONTEXT =
        "that(?:'s|\\s+is)\\s+(?:all|it|everything)(?:\\s+for\\s+(?:now|today))?|" +
            "(?:i\\s+)?(?:have\\s+)?nothing\\s+else|all\\s+(?:set|good|done)|" +
            "(?:i(?:'ve|\\s+have)\\s+)?got(?:ta|\\s+to)\\s+go|(?:i\\s+)?need\\s+to\\s+go|" +
            "we(?:'re|\\s+are)\\s+(?:all\\s+)?done|that\\s+will\\s+be\\s+all|" +
            "eso\\s+es\\s+todo|nada\\s+m\u00e1s|c'est\\s+tout|das\\s+w\u00e4r(?:'s|\\s+es)|alles\\s+erledigt|" +
            "\u00e9\\s+s\u00f3\\s+isso|\u00e8\\s+tutto|\u043d\u0430\\s+\u044d\u0442\u043e\u043c\\s+\u0432\u0441\u0451|\u0431\u043e\u043b\u044c\u0448\u0435\\s+\u043d\u0438\u0447\u0435\u0433\u043e|" +
            "\u4ee5\u4e0a\u3067\u3059|\u305d\u308c\u3060\u3051\u3067\u3059|\ub354\\s+\uc774\uc0c1\\s+\uc5c6\uc5b4\uc694|\u092c\u0938\\s+\u0907\u0924\u0928\u093e\\s+\u0939\u0940|\u0914\u0930\\s+\u0915\u0941\u091b\\s+\u0928\u0939\u0940\u0902"

    private const val MULTI_GOODBYE =
        "(?:good\\s*)?bye(?:\\s+bye)?|see\\s+(?:you|ya)(?:\\s+(?:later|soon|around))?|" +
            "talk\\s+(?:to\\s+you\\s+)?(?:later|soon)|ttyl|take\\s+care|" +
            "have\\s+a\\s+(?:good|great|nice|wonderful|lovely)\\s+(?:day|evening|night|weekend|one)|" +
            "catch\\s+you\\s+later|until\\s+next\\s+time|farewell|" +
            "adi\u00f3s|chao|chau|hasta\\s+(?:luego|pronto|ma\u00f1ana)|nos\\s+vemos|" +
            "au\\s+revoir|\u00e0\\s+(?:bient\u00f4t|plus(?:\\s+tard)?)|bonne\\s+(?:journ\u00e9e|soir\u00e9e)|" +
            "tsch\u00fcss|tschau|auf\\s+wieder(?:sehen|h\u00f6ren)|bis\\s+(?:bald|dann|sp\u00e4ter)|sch\u00f6nen\\s+(?:tag|abend)(?:\\s+noch)?|" +
            "tchau|adeus|at\u00e9\\s+(?:logo|mais|breve)|tenha\\s+um\\s+bom\\s+dia|" +
            "arrivederci|a\\s+presto|buona\\s+(?:giornata|serata)|" +
            "\u0434\u043e\\s+\u0441\u0432\u0438\u0434\u0430\u043d\u0438\u044f|\u0432\u0441\u0435\u0433\u043e\\s+(?:\u0434\u043e\u0431\u0440\u043e\u0433\u043e|\u0445\u043e\u0440\u043e\u0448\u0435\u0433\u043e)|\u0443\u0432\u0438\u0434\u0438\u043c\u0441\u044f|\u0445\u043e\u0440\u043e\u0448\u0435\u0433\u043e\\s+\u0434\u043d\u044f|" +
            "\u3055\u3088\u3046\u306a\u3089|\u3055\u3088\u306a\u3089|\u30d0\u30a4\u30d0\u30a4|\u3058\u3083\u3042\u306d|\u307e\u305f\u306d|\u304a\u5148\u306b\u5931\u793c(?:\u3057\u307e\u3059|\u3044\u305f\u3057\u307e\u3059)|\u5931\u793c\u3044\u305f\u3057\u307e\u3059|" +
            "\uc548\ub155\ud788\\s*(?:\uacc4\uc138\uc694|\uac00\uc138\uc694)|\ubc14\uc774\ubc14\uc774|\uc798\\s*\uac00|\uc218\uace0\ud558\uc138\uc694|\uc88b\uc740\\s*\ud558\ub8e8\\s*\ub418\uc138\uc694|" +
            "\u0905\u0932\u0935\u093f\u0926\u093e|\u092c\u093e\u092f(?:\\s+\u092c\u093e\u092f)?|\u092b\u093f\u0930\\s+\u092e\u093f\u0932\u0947\u0902\u0917\u0947|\u0916\u093c\u0941\u0926\u093e\\s+\u0939\u093e\u092b\u093c\u093f\u091c\u093c|\u0905\u0932\u094d\u0932\u093e\u0939\\s+\u0939\u093e\u092b\u093c\u093f\u091c\u093c|alvida|khuda\\s+hafiz|allah\\s+hafiz|phir\\s+milenge|" +
            "\u0645\u0639\\s+\u0627\u0644\u0633\u0644\u0627\u0645\u0629|\u0648\u062f\u0627\u0639\u0627|\u0625\u0644\u0649\\s+\u0627\u0644\u0644\u0642\u0627\u0621|\u0628\u0627\u064a|\u062e\u062f\u0627\u062d\u0627\u0641\u0638|\u0628\u062f\u0631\u0648\u062f|" +
            "sampai\\s+jumpa|dadah|selamat\\s+tinggal|" +
            "\u062e\u06d5\u064a\u0631\\s*\u062e\u0648\u0634|\u0643\u06c6\u0631\u06c8\u0634\u0643\u0649\u0686\u06d5|\u0643\u06d0\u064a\u0649\u0646\\s+\u0643\u06c6\u0631\u06c8\u0634\u06d5\u064a\u0644\u0649|\u0626\u0627\u0645\u0627\u0646\\s+\u0628\u0648\u0644\u06c7\u06ad|xeyr\\s*xosh|k\u00f6r\u00fcshkiche|k\u00ebyin\\s+k\u00f6r\u00fcsheyli|aman\\s+bolung|" +
            "ho\u015f\u00e7a\\s+kal(?:\u0131n)?|g\u00f6r\u00fc\u015f\u00fcr\u00fcz|g\u00fcle\\s+g\u00fcle|" +
            "t\u1ea1m\\s+bi\u1ec7t|ch\u00e0o\\s+t\u1ea1m\\s+bi\u1ec7t|h\u1eb9n\\s+g\u1eb7p\\s+l\u1ea1i|" +
            "\u0e25\u0e32\u0e01\u0e48\u0e2d\u0e19|\u0e1a\u0e4a\u0e32\u0e22\u0e1a\u0e32\u0e22|tot\\s+ziens|doei|do\\s+widzenia"

    // Hanging up only recognizes self-statement (I want to hang up) or asking the other party to hang up (you can hang up); just the verbs "colgar" and "hang up" may be asking or paraphrasing, but they do not count.
    private const val MULTI_HANGUP =
        "(?:i(?:'m|\\s+am)\\s+)?hanging\\s+up(?:\\s+now)?|" +
            "(?:i(?:'ll|\\s+will)|i(?:'m|\\s+am)\\s+going\\s+to|i(?:'m|\\s+am)\\s+gonna|let\\s+me|you\\s+can|you\\s+may|please|go\\s+ahead\\s+and)\\s+" +
            "(?:hang\\s+up|end\\s+(?:the|this)\\s+call)(?:\\s+(?:now|please))?|" +
            "(?:puedes|puede|ya\\s+puedes|ya\\s+puede)\\s+colgar|voy\\s+a\\s+colgar|te\\s+cuelgo|le\\s+cuelgo|ya\\s+cuelgo|" +
            "(?:tu\\s+peux|vous\\s+pouvez)\\s+raccrocher|je\\s+raccroche|" +
            "(?:du\\s+kannst|sie\\s+k\u00f6nnen)\\s+auflegen|ich\\s+lege\\s+auf|" +
            "(?:pode|podes|j\u00e1\\s+pode)\\s+desligar|vou\\s+desligar|" +
            "(?:puoi|pu\u00f2)\\s+riattaccare|riattacco|" +
            "(?:\u043c\u043e\u0436\u0435\u0448\u044c\\s+|\u043c\u043e\u0436\u0435\u0442\u0435\\s+)?\u043f\u043e\u043b\u043e\u0436\u0438\u0442\u044c\\s+\u0442\u0440\u0443\u0431\u043a\u0443|\u043a\u043b\u0430\u0434\u0438\\s+\u0442\u0440\u0443\u0431\u043a\u0443|\u0437\u0430\u0432\u0435\u0440\u0448\u0430\u0439\\s+\u0437\u0432\u043e\u043d\u043e\u043a|" +
            "(?:\u96fb\u8a71\u3092)?\u5207(?:\u308a\u307e\u3059|\u3063\u3066\u3044\u3044(?:\u3067\u3059)?)|" +
            "(?:\uc804\ud654\\s*)?\ub04a(?:\uc744\uac8c\uc694|\uc5b4\ub3c4\\s*\ub3fc\uc694|\uc5b4)|" +
            "(?:\u092b\u093c\u094b\u0928|\u0915\u0949\u0932)\\s*(?:\u0930\u0916\u094b|\u0930\u0916\\s+\u0926\u094b|\u0915\u093e\u091f\u094b|\u0915\u093e\u091f\\s+\u0926\u094b)|(?:phone|call)\\s+(?:rakho|kaat\\s+do)|" +
            "\u0623\u063a\u0644\u0642\\s+\u0627\u0644\u0645\u0643\u0627\u0644\u0645\u0629|\u064a\u0645\u0643\u0646\u0643\\s+\u0625\u0646\u0647\u0627\u0621\\s+\u0627\u0644\u0645\u0643\u0627\u0644\u0645\u0629|" +
            "\u062a\u06d0\u0644\u06d0\u0641\u0648\u0646\u0646\u0649\\s+(?:\u0642\u0648\u064a\u06c7\u06cb\u06d0\u062a\u06d5\u064a|\u0642\u0648\u064a\u06c7\u06cb\u06d5\u062a\u0633\u0649\u06ad\u0649\u0632\\s+\u0628\u0648\u0644\u0649\u062f\u06c7|\u0642\u0648\u064a\u06c7\u06cb\u06d0\u062a\u0649\u06ad)|t\u00ebl\u00ebfonni\\s+(?:qoyuw\u00ebtey|qoyuwetsingiz\\s+bolidu|qoyuw\u00ebting)|" +
            "tutup\\s+telepon|telefonu\\s+kapat|c\u00fap\\s+m\u00e1y|\u0e27\u0e32\u0e07\u0e2a\u0e32\u0e22\u0e44\u0e14\u0e49\u0e40\u0e25\u0e22|(?:je\\s+kunt|u\\s+kunt)\\s+ophangen|ik\\s+hang\\s+op|roz\u0142\u0105cz\\s+si\u0119"

    private val spaces = Regex("[ \\t\\r\\n\u3000]+")

    private val zhSplitClause = Regex("[,\uff0c\u3001\u3002.!\uff01\uff1b;]+")
    private val zhClosing = Regex("(?:$ZH_COURTESY){0,4}(?:(?:$ZH_GOODBYE){1,2}|$ZH_SELF_HANGUP|$ZH_REQUEST_HANGUP)(?:$ZH_THANKS)?")
    private val zhBefore = Regex("(?:$ZH_COURTESY)|(?:$ZH_CLOSING_CONTEXT)")
    private val zhAfter = Regex(ZH_THANKS)
    private val zhQuoteOrQuestion = "?\uff1f\"'\u201c\u201d\u2018\u2019\u300c\u300d\u300e\u300f\u300a\u300b\u3008\u3009\uff02\uff07"
    // "That's it" is the ending (see zhSettledEnding), not teaching the other party how to say it.
    private val zhReportedSpeech = Regex(
        "\u4f8b\u5982|\u6bd4\u5982|[\u4e3e\u8209]\u4f8b|\u793a\u4f8b|\u5047\u5982|\u5047[\u8bbe\u8a2d]|\u5047[\u8bbe\u8a2d][\u8bf4\u8aaa]|\u5f15\u7528|\u539f[\u8bdd\u8a71]|(?:\u7684|[\u8fd9\u9019])\u53e5(?:[\u8bdd\u8a71])?|" +
            "(?:\u53ef\u4ee5|\u53ef|\u5efa[\u8bae\u8b70]|\u4e0d\u59a8|\u5c31|[\u5e94\u61c9][\u8be5\u8a72]|[\u8bf7\u8acb]|\u8981|[\u8bd5\u8a66][\u7740\u8457]|\u7528[\u6765\u4f86])(?:\u5148|\u76f4\u63a5|\u8ddf\\S{1,8}|[\u5bf9\u5c0d]\\S{1,8}|[\u8fd9\u9019][\u4e48\u9ebc]|[\u8fd9\u9019][\u6837\u6a23])?(?:[\u8bf4\u8aaa](?!\u5230[\u8fd9\u9019][\u91cc\u88e1])|\u56de\u7b54|\u56de[\u590d\u8986\u5fa9]|\u5ff5)|" +
            "(?:\u4ed6[\u8bf4\u8aaa]|\u5979[\u8bf4\u8aaa]|[\u5bf9\u5c0d]\u65b9[\u8bf4\u8aaa]|\u4ed6[\u5f53\u7576][\u65f6\u6642][\u8bf4\u8aaa]|\u5979[\u5f53\u7576][\u65f6\u6642][\u8bf4\u8aaa]|[\u8f6c\u8f49]\u8ff0|[\u590d\u8907\u8986]\u8ff0)[\uff1a:]?",
    )
    private val zhSettledEnding = Regex(
        "(?:\u90a3|\u597d|\u884c)?(?:\u6211[\u4eec\u5011])?(?:\u5c31(?:\u5148)?[\u8fd9\u9019][\u6837\u6a23]|\u5148[\u8fd9\u9019][\u6837\u6a23]|(?:\u5c31|\u5148)(?:\u5230[\u8fd9\u9019][\u91cc\u88e1]|\u804a\u5230[\u8fd9\u9019][\u91cc\u88e1]|[\u8bf4\u8aaa]\u5230[\u8fd9\u9019][\u91cc\u88e1]))(?:\u5427|\u4e86)?|" +
            "(?:\u90a3)?(?:\u6211)?(?:\u5c31)?(?:\u5148)?\u4e0d\u6253[\u6270\u64fe](?:\u60a8|\u4f60)?\u4e86|\u795d\u60a8(?:[\u987a\u9806]\u5229|\u751f\u6d3b\u6109\u5feb)|" +
            // "I'll see you that Friday" and "I'll see you then" after making an appointment, as well as a single "goodbye" at the end of the sentence, which is also the end.
            "(?:\u90a3|\u597d|\u597d\u7684|\u597d\u5440|\u884c)?(?:\u54b1[\u4eec\u5011]|\u6211[\u4eec\u5011])?(?:\u5c31)?(?:$ZH_SEE_WHEN)[\u89c1\u898b](?:\u5566|\u4e86|\u54c8|\u5440)?|" +
            "(?:\u90a3|\u597d|\u597d\u7684|\u597d\u5440|\u884c)?(?:$ZH_GOODBYE){1,2}",
    )

    // ---Other languages: match in lowercase, retain spaces between words ---
    private val multiSplitClause = Regex("[,\uff0c\u3001\u3002.!\uff01\uff1b;\u0964\u060c\u00b7~\uff5e\u2026]+")
    private val boundaryQuote = Regex("(?:^|[\\s:\uff1a,\uff0c(\uff08])['\u2019]|['\u2019](?:$|[\\s,\uff0c.\u3002!\uff01)\uff09])")
    private val alwaysQuoteOrQuestion = "?\uff1f\u00bf\u061f\"\u201c\u201d\u300c\u300d\u300e\u300f\u300a\u300b\u3008\u3009\uff02"

    private val multiClosing = Regex(
        "(?:(?:$MULTI_COURTESY)\\s+){0,3}(?:(?:$MULTI_GOODBYE)(?:\\s+(?:$MULTI_GOODBYE))?|(?:$MULTI_HANGUP))(?:\\s+(?:$MULTI_THANKS))?",
    )
    private val multiBefore = Regex("(?:$MULTI_COURTESY)|(?:$MULTI_CLOSING_CONTEXT)")
    private val multiAfter = Regex("(?:$MULTI_THANKS)|(?:$MULTI_GOODBYE)")

    private val negationOrHold = Regex(
        "\\b(?:don't\\s+hang|do\\s+not\\s+hang|don't\\s+cut|do\\s+not\\s+cut|not\\s+hanging\\s+up|" +
            "not\\s+saying\\s+goodbye|didn't\\s+say\\s+goodbye|wait|hold\\s+on|one\\s+more\\s+(?:thing|question)|" +
            "another\\s+question|before\\s+(?:you|we)\\s+go|just\\s+kidding|joking|" +
            "for\\s+example|such\\s+as|write\\s+down|repeat\\s+after)\\b|" +
            "\\bno,?\\s*(?:wait|hold|don't|stop)\\b|" +
            "no\\s+cuelgues|espera|un\\s+momento|ne\\s+raccroche\\s+pas|attends|attendez|" +
            "nicht\\s+auflegen|warte|warten|\u043d\u0435\\s+\u043a\u043b\u0430\u0434\u0438|\u043f\u043e\u0434\u043e\u0436\u0434\u0438|\u043f\u043e\u0434\u043e\u0436\u0434\u0438\u0442\u0435|" +
            "\u5f85\u3063\u3066|\u5207\u3089\u306a\u3044\u3067|\uc7a0\uae50|\ub04a\uc9c0\\s*\ub9c8|\u092e\u0924\\s+\u0915\u093e\u091f\u094b|\u0930\u0941\u0915\u094b|\u0930\u0941\u0915\u093f\u090f|\u0644\u0627\\s+\u062a\u063a\u0644\u0642|\u0627\u0646\u062a\u0638\u0631|" +
            "\u0642\u0648\u064a\u06c7\u06cb\u06d5\u062a\u0645\u06d5|\u062a\u0648\u062e\u062a\u0627\u067e\\s+\u062a\u06c7\u0631|\u0633\u0627\u0642\u0644\u0627\u067e\\s+\u062a\u06c7\u0631|qoyuwetme|toxtap\\s+tur|saqlap\\s+tur",
        RegexOption.IGNORE_CASE,
    )

    private val reportedSpeech = Regex(
        "\\b(?:he|she|they)\\s+said\\b|\\bfor\\s+(?:example|instance)\\b|\\bremember\\s+the\\s+word\\b",
        RegexOption.IGNORE_CASE,
    )

    private val settledEnding = Regex(
        "(?:let(?:'s|\\s+us)|we(?:'ll|\\s+will))\\s+wrap\\s+up(?:\\s+here)?|" +
            "our\\s+time\\s+is\\s+(?:almost\\s+)?up|" +
            "(?:have\\s+a\\s+)?(?:good|great|nice|wonderful)\\s+(?:day|evening|night|weekend)|" +
            "wish\\s+you\\s+(?:all\\s+)?the\\s+best|take\\s+care|" +
            "goodbye|(?:good\\s*)?bye(?:\\s+bye)?|" +
            "adi\u00f3s|au\\s+revoir|auf\\s+wieder(?:sehen|h\u00f6ren)|tsch\u00fcss|tchau|arrivederci|\u0434\u043e\\s+\u0441\u0432\u0438\u0434\u0430\u043d\u0438\u044f|" +
            "\u3055\u3088\u3046\u306a\u3089|(?:\u3053\u306e\u3042\u305f\u308a\u3067|\u3053\u3053\u3067|\u3053\u308c\u3067|\u305d\u308c\u3067\u306f|\u3067\u306f)?(?:\u304a\u5148\u306b)?\u5931\u793c\u3044\u305f\u3057\u307e\u3059|(?:\u3053\u306e\u3042\u305f\u308a\u3067|\u3053\u3053\u3067|\u3053\u308c\u3067)\u5931\u793c\u3057\u307e\u3059|\uc548\ub155\ud788\\s*(?:\uacc4\uc138\uc694|\uac00\uc138\uc694)|\u0905\u0932\u0935\u093f\u0926\u093e|\u0645\u0639\\s+\u0627\u0644\u0633\u0644\u0627\u0645\u0629|\u062e\u062f\u0627\u062d\u0627\u0641\u0638|sampai\\s+jumpa|ho\u015f\u00e7a\\s+kal\u0131n|t\u1ea1m\\s+bi\u1ec7t|\u0e25\u0e32\u0e01\u0e48\u0e2d\u0e19|tot\\s+ziens|do\\s+widzenia",
        RegexOption.IGNORE_CASE,
    )

    /** A natural closing sentence, never a lone acknowledgement, a question or quoted words. */
    fun isAssistantClosing(text: String): Boolean = zhAssistantClosing(text) || multiAssistantClosing(text)

    fun isExplicitCallerFarewell(text: String): Boolean = zhCallerFarewell(text) || multiCallerFarewell(text)

    private fun zhAssistantClosing(text: String): Boolean {
        if (zhCallerFarewell(text)) return true
        if (text.length !in 1..180 || text.any { it in zhQuoteOrQuestion }) return false
        val normalized = text.replace(spaces, "")
        if (zhReportedSpeech.containsMatchIn(normalized)) return false
        val ending = normalized.split(zhSplitClause).lastOrNull(String::isNotEmpty) ?: return false
        return zhSettledEnding.matches(ending)
    }

    private fun zhCallerFarewell(text: String): Boolean {
        if (text.length !in 1..100 || text.any { it in zhQuoteOrQuestion }) return false
        val clauses = text.split(zhSplitClause).map { it.replace(spaces, "") }.filter(String::isNotEmpty)
        if (clauses.size !in 1..8) return false

        var foundClosing = false
        for (clause in clauses) {
            when {
                zhClosing.matches(clause) -> foundClosing = true
                !foundClosing && zhBefore.matches(clause) -> Unit
                foundClosing && zhAfter.matches(clause) -> Unit
                else -> return false
            }
        }
        return foundClosing
    }

    private fun hasDisqualifyingQuoteOrQuestion(text: String): Boolean =
        text.any { it in alwaysQuoteOrQuestion } || boundaryQuote.containsMatchIn(text)

    // "¡" only marks the beginning of the exclamation, so remove it first; if it is not used as a sentence break, if there are words before it, "se dice ¡adiós!" will not just say goodbye.
    private fun multiClauses(text: String): List<String> =
        text.replace("¡", "").split(multiSplitClause).map { it.replace(spaces, " ").trim().lowercase() }.filter(String::isNotEmpty)

    private fun multiAssistantClosing(text: String): Boolean {
        if (multiCallerFarewell(text)) return true
        if (text.length !in 1..220 || hasDisqualifyingQuoteOrQuestion(text)) return false
        if (negationOrHold.containsMatchIn(text) || reportedSpeech.containsMatchIn(text)) return false
        val ending = multiClauses(text).lastOrNull() ?: return false
        return settledEnding.matches(ending) || multiClosing.matches(ending)
    }

    private fun multiCallerFarewell(text: String): Boolean {
        if (text.length !in 1..140 || hasDisqualifyingQuoteOrQuestion(text)) return false
        if (negationOrHold.containsMatchIn(text) || reportedSpeech.containsMatchIn(text)) return false
        val clauses = multiClauses(text)
        if (clauses.size !in 1..8) return false

        var foundClosing = false
        for (clause in clauses) {
            when {
                multiClosing.matches(clause) -> foundClosing = true
                !foundClosing && multiBefore.matches(clause) -> Unit
                foundClosing && multiAfter.matches(clause) -> Unit
                else -> return false
            }
        }
        return foundClosing
    }
}
