package com.wangzan101.ultronpro.core.learn.memory

/**
 * In one language, there are three groups of expressions: 'clear affirmation,' 'denial or correction,' and 'assistant giving advice or asking questions.' [prepare] First, unify the sentences to be judged (lowercase, remove Arabic phonetic symbols, etc.), then match.
 * Definitely read the beginning of the whole sentence; if negative, read the whole sentence. I suggest reading the assistant's previous round of answers.
 */
private class Confirmations(
    /** The name of this section (language code, written as id in Indonesian); Testing is used for pinning checklists. */
    val name: String,
    val prepare: (String) -> String = { it },
    val yes: Regex,
    val no: Regex,
    val proposal: Regex,
)

/**
 * Recall the statement in the cross-round citation that 'the previous user explicitly affirmed the suggestion or question from the previous assistant' in various languages, and give it a [UserUtterances.addPreviousConfirmation] judgment.
 * A language is one block ([Confirmations]), only accepting terms without ambiguity; The regular terms for the Chinese and English sections were originally in [UserUtterances], copied as is.
 * No language testing: whichever language statement is correct; Any negation of any language is rejected.
 * Adding a new language means adding another piece; if you're unsure, just delete the whole section—deleting it only reverts to 'not acknowledging' that language, and the rest remain unaffected.
 */
internal object MemoryConfirmations {
    private val AR_DIACRITICS = Regex("[\\u064B-\\u0652\\u0670\\u0640\\u0653-\\u0655]")

    // Chinese, English: okay, okay, can, right, yes, sure, ok ... / no, don't, forget it, no, not, but ... / suggest, do or not, I can, shall I ...
    private val zhEn = Confirmations(
        name = "zh-en",
        yes = Regex("""^(?:(?:\u55ef+|\u6069+|\u5443|\u54e6|\u5662|\u554a)[\s,\uff0c\u3002.!\uff01~\uff5e]*)?(?:\u597d\u7684?|\u597d\u5440|\u597d\u561e|\u884c|\u53ef\u4ee5|\u5bf9\u7684?|\u662f\u7684?|\u6ca1\u9519|\u540c\u610f|\u5c31\u8fd9\u6837|\u5c31\u8fd9\u4e48|ok(?:ay)?|yes|yeah|yep|sure|correct|exactly|agreed|sounds\s+good|go\s+ahead)(?=$|[\s,\uff0c\u3002.!\uff01:\uff1a;\uff1b~\uff5e])""", RegexOption.IGNORE_CASE),
        no = Regex("""\u4e0d|\u522b|\u7b97\u4e86|\u53d6\u6d88|\u4f46\u662f|\u4e0d\u8fc7|\b(?:no|not|don't|do\s+not|stop|cancel|wrong|but)\b""", RegexOption.IGNORE_CASE),
        proposal = Regex("""\u5efa\u8bae|\u63a8\u8350|\u53ef\u4ee5\u53eb|\u53eb\u6211|\u547d\u540d\u4e3a|\u8d77\u540d|\u540d\u5b57|\u8981\u4e0d\u8981|\u4e0d\u5982|\u6211\u53ef\u4ee5|\u4f60\u89c9\u5f97|\u600e\u4e48\u6837|suggest|recommend|how\s+about|would\s+you\s+like|shall\s+(?:i|we)|you\s+can\s+call|i\s+(?:can|could)|let['\u2019]s""", RegexOption.IGNORE_CASE),
    )

    // Traditional Chinese: okay, can, right, correct, no problem / not to remember, but, still don't / suggest, to want, to need, can, can, you think
    private val zhHant = Confirmations(
        name = "zh-Hant",
        yes = Regex("""^(?:(?:\u55ef+|\u6069+|\u5443|\u54e6|\u5662|\u554a)[\s,\uff0c\u3002.!\uff01~\uff5e]*)?(?:\u597d(?:\u7684|\u5440|\u561e|\u54e6|\u5594|\u554a|\u5566)?|\u884c|\u53ef\u4ee5(?:\u5440|\u5594|\u554a|\u7684)?|\u5c0d(?:\u7684|\u5566|\u554a)?|\u662f(?:\u7684|\u554a)?|\u6c92\u932f|\u6c92\u554f\u984c|\u540c\u610f|\u5c31\u9019\u6a23|\u5c31\u9019\u9ebc|ok(?:ay)?)(?=$|[\s,\uff0c\u3002.!\uff01:\uff1a;\uff1b~\uff5e])""", RegexOption.IGNORE_CASE),
        no = Regex("""\u4e0d|\u5225(?:\u8a18|\u8a18\u4f4f|\u8a18\u8457|\u5b58|\u4fdd\u5b58|\u9019\u6a23|\u505a|\u6025|\u64d4\u5fc3)|\u7b97\u4e86|\u53d6\u6d88|\u4f46\u662f|\u4e0d\u904e|\u9084\u662f\u4e0d\u8981|\u9084\u662f\u4e0d\u7528"""),
        proposal = Regex("""\u5efa\u8b70|\u63a8\u85a6|\u8981\u4e0d\u8981|\u4e0d\u5982|\u9700\u4e0d\u9700\u8981|\u6211\u53ef\u4ee5|\u4f60\u89ba\u5f97|\u600e\u9ebc\u6a23|\u547d\u540d\u70ba|\u8d77\u540d|\u53ef\u4ee5\u53eb|\u53eb\u6211"""),
    )

    // Japanese: Yes, yes, yes, yes, please, please, please, yesu suyo / No, no, no, naidae, nai nai, bute / ka, kaka, kadoka, kata, kata
    private val ja = Confirmations(
        name = "ja",
        yes = Regex("""^(?:\u3042[\u3001\s]*)?(?:\u306f\u3044(?:[\u3001\s]*(?:\u305c\u3072)?(?:\u304a\u9858\u3044|\u304a\u306d\u304c\u3044)(?:\u3057\u307e\u3059|\u306d|\u3057\u307e\u3059\u306d)?)?|\u3048\u3048|\u3046\u3093|\u305c\u3072(?:\u304a\u9858\u3044|\u304a\u306d\u304c\u3044)(?:\u3057\u307e\u3059|\u306d|\u3057\u307e\u3059\u306d)?|\u305c\u3072(?=$|[\s\u3001\u3002\uff0c\uff0e!\uff01?\uff1f])|\u304a\u9858\u3044(?:\u3057\u307e\u3059|\u306d)?|\u304a\u306d\u304c\u3044(?:\u3057\u307e\u3059|\u306d)?|\u308f\u304b\u308a\u307e\u3057\u305f|\u5206\u304b\u308a\u307e\u3057\u305f|\u4e86\u89e3\u3067\u3059|\u4e86\u89e3\u3057\u307e\u3057\u305f|\u304b\u3057\u3053\u307e\u308a\u307e\u3057\u305f|\u3044\u3044\u3067\u3059\u3088|\u3044\u3044\u3067\u3059\u306d|\u3044\u3044\u3088|\u30aa\u30fc\u30b1\u30fc|\u304a\u3063\u3051\u30fc|\u30aa\u30c3\u30b1\u30fc|\u305d\u3046\u3057\u3066\u304f\u3060\u3055\u3044|\u305d\u3046\u3057\u307e\u3057\u3087\u3046)(?=$|[\s\u3001\u3002\uff0c\uff0e!\uff01?\uff1f])"""),
        no = Regex("""\u3044\u3044\u3048|(?:^|[\u3001\s])\u3044\u3048(?:[\u3001\u3002\s]|$)|\u3044\u3084|\u3061\u304c\u3044\u307e\u3059|\u9055\u3044\u307e\u3059|\u3061\u304c\u3046|\u9055\u3046|\u9055\u3044\u307e\u3059|\u306a\u304f\u3066(?:\u3044\u3044|\u7d50\u69cb|\u304b\u307e\u308f\u306a\u3044|\u304b\u307e\u3044\u307e\u305b\u3093)|\u306a\u3044\u3067(?:\u304f\u3060\u3055\u3044|\u306d|\u307b\u3057\u3044)|\u3057\u306a\u3044\u3067|\u3057\u306a\u304f\u3066|\u8981\u3089\u306a\u3044|\u3044\u3089\u306a\u3044|\u4e0d\u8981|\u7d50\u69cb\u3067\u3059|\u3084\u3081\u3066|\u3084\u3081\u306a\u3044\u3067|\u5fd8\u308c\u3066(?:\u304f\u3060\u3055\u3044|\u307b\u3057\u3044|\u304f\u308c)|\u3067\u3082|\u3051\u3069|\u3051\u308c\u3069|\u4eca\u306f"""),
        proposal = Regex("""\u3067\u3059\u304b|\u307e\u3059\u304b|\u307e\u3057\u3087\u3046\u304b|\u3067\u3057\u3087\u3046\u304b|\u3044\u304b\u304c\u3067\u3059\u304b|\u3044\u304b\u304c\u3067\u3057\u3087\u3046\u304b|\u304a\u3059\u3059\u3081\u3057\u307e\u3059|\u304a\u52e7\u3081\u3057\u307e\u3059|\u63d0\u6848\u3057\u307e\u3059|\u3054\u63d0\u6848\u3057\u307e\u3059|\u3067\u304d\u307e\u3059|\u53ef\u80fd\u3067\u3059|\u307e\u3057\u3087\u3046(?:\u304b)?|\u3057\u307e\u305b\u3093\u304b|\u3088\u308d\u3057\u3044\u3067\u3059\u304b|\u3044\u3044\u3067\u3059\u304b"""),
    )

    // 한국어:네、예、좋아요、그래요、부탁드려요、물론이죠 / 아니요、하지 마세요、그만둬요、필요 없어요、하지만 / ~할까요、제가、추천、원하세요
    private val ko = Confirmations(
        name = "ko",
        yes = Regex("""^(?:\ub124|\uc608|\uc751|\uadf8\ub798\uc694|\uadf8\ub798|\uc88b\uc544\uc694|\uc88b\uc2b5\ub2c8\ub2e4|\uc88b\uc544|\uc54c\uaca0\uc5b4\uc694|\uc54c\uaca0\uc2b5\ub2c8\ub2e4|\ubd80\ud0c1\ub4dc\ub824\uc694|\ubd80\ud0c1\ub4dc\ub9bd\ub2c8\ub2e4|\ubd80\ud0c1\ud574\uc694|\uc624\ucf00\uc774|\uc624\ucf00|okay|ok|\ub9de\uc544\uc694|\ub9de\uc2b5\ub2c8\ub2e4|\uadf8\ub807\uac8c \ud574 \uc8fc\uc138\uc694|\uadf8\ub807\uac8c \ud574\uc694|\ud574 \uc8fc\uc138\uc694|\uc9c4\ud589\ud574 \uc8fc\uc138\uc694|\uc9c4\ud589\ud558\uc138\uc694|\ub3d9\uc758\ud574\uc694|\ub3d9\uc758\ud569\ub2c8\ub2e4|\ub2f9\uc5f0\ud558\uc8e0|\ubb3c\ub860\uc774\uc8e0|\ubb3c\ub860\uc774\uc5d0\uc694|\ubb3c\ub860\uc785\ub2c8\ub2e4)(?=$|[\s,\uff0c.\u3002!\uff01?\uff1f])"""),
        no = Regex("""\uc544\ub2c8\uc694|\uc544\ub2c8\uc5d0\uc694|\uc544\ub2c8|\uc544\ub2d9\ub2c8\ub2e4|\ud558\uc9c0 \ub9c8\uc138\uc694|\ud558\uc9c0 \ub9c8|\ud558\uc9c0\ub9c8|\ud558\uc9c0 \ub9d0\uc544\uc694|\ud558\uc9c0 \uc54a\uc544\uc694|\ud558\uc9c0 \uc54a\uaca0\uc5b4\uc694|\ud558\uc9c0 \uc54a\uae30|\uadf8\ub9cc\ub450|\uadf8\ub9cc\ub46c|\uadf8\ub9cc\ud574|\uadf8\ub9cc \ud558|\ucde8\uc18c|\ud2c0\ub838|\ud2c0\ub9b0|\uc798\ubabb|\ud544\uc694 \uc5c6|\ud544\uc694\uc5c6|\uc548 \ud544\uc694|\uc9c0\uc6cc|\uc9c0\uc6b0\uc9c0|\uc78a\uc5b4\ubc84\ub9ac|\uc78a\uc5b4 \uc918|\uc78a\uc5b4\uc8fc\uc138\uc694|\uc2eb\uc5b4|\ub410\uc5b4\uc694|\ub410\uc5b4|\ub9d0\uace0|\uc548 \ud574\uc694|\uc548\ud574\uc694|\uc548 \ud560\ub798|\uc548 \ud560\uac8c|\ud558\uc9c0\ub9cc|\uadf8\ub7f0\ub370|\uadfc\ub370|\uadf8\ub807\uc9c0\ub9cc|\uc544\uc9c1\uc740|\uc544\uc9c1 \uc548"""),
        proposal = Regex("""\uae4c\uc694|\uc5b4\ub5a8\uae4c|\uc88b\uaca0\uc5b4\uc694|\uc88b\uc744 \uac83 \uac19|\ucd94\ucc9c|\uc81c\uc548|\uc81c\uac00|\uc800\ud76c\uac00|\ud574 \ub4dc\ub9b4\uac8c\uc694|\ub4dc\ub9b4\uac8c\uc694|\ud558\ub294 \uac8c \uc88b\uaca0|\ud558\uc2dc\uaca0\uc5b4\uc694|\uc6d0\ud558\uc2dc\ub098\uc694|\uc6d0\ud558\uc138\uc694|\ud558\uace0 \uc2f6\uc73c\uc138\uc694|\ud558\uc2e4\ub798\uc694|\ud574 \ubcfc\uae4c\uc694|\uae30\uc5b5\ud574 \ub450\uba74|\uc800\uc7a5\ud574 \ub450\uba74"""),
    )

    // Русский:да、конечно、давайте、хорошо、согласен / нет、не надо、стой、забудь、но / могу、хотите、предлагаю、стоит ли、как насчёт
    private val ru = Confirmations(
        name = "ru",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:\u0434\u0430(?!\s*\u043d\u0443(?![\p{L}]))|\u043a\u043e\u043d\u0435\u0447\u043d\u043e|\u0440\u0430\u0437\u0443\u043c\u0435\u0435\u0442\u0441\u044f|\u0431\u0435\u0437\u0443\u0441\u043b\u043e\u0432\u043d\u043e|\u0434\u0430\u0432\u0430\u0439(?:\u0442\u0435)?|\u0445\u043e\u0440\u043e\u0448\u043e|\u043b\u0430\u0434\u043d\u043e|\u043e\u043a|\u043e\u043a\u0435\u0439|\u043e\u043a\u044d\u0439|\u0441\u043e\u0433\u043b\u0430\u0441\u0435\u043d|\u0441\u043e\u0433\u043b\u0430\u0441\u043d\u0430|\u0441\u043e\u0433\u043b\u0430\u0441\u043d\u044b|\u0442\u043e\u0447\u043d\u043e|\u0432\u0435\u0440\u043d\u043e|\u0432\u0441\u0451 \u0432\u0435\u0440\u043d\u043e|\u0432\u0441\u0435 \u0432\u0435\u0440\u043d\u043e|\u0438\u043c\u0435\u043d\u043d\u043e|\u0433\u043e\u0434\u0438\u0442\u0441\u044f|\u043f\u043e\u0434\u0445\u043e\u0434\u0438\u0442|\u0438\u0434\u0438|\u0432\u0430\u043b\u044f\u0439|\u0432\u043f\u0435\u0440\u0451\u0434|\u0432\u043f\u0435\u0440\u0435\u0434|\u0431\u0435\u0437 \u043f\u0440\u043e\u0431\u043b\u0435\u043c)(?=$|[\s,;:!.?\u2026])"""),
        no = Regex("""(?:^|[\s,.;:!?])\u043d\u0435\u0442(?![\p{L}])|\u043d\u0435\u0430|\u043d\u0435 \u043d\u0430\u0434\u043e|\u043d\u0435 \u043d\u0443\u0436\u043d\u043e|\u043d\u0435 \u0441\u0442\u043e\u0438\u0442|\u043d\u0435 \u0442\u0440\u0435\u0431\u0443\u0435\u0442\u0441\u044f|\u043e\u0442\u043c\u0435\u043d|\u0441\u0442\u043e\u043f|\u0441\u0442\u043e\u0439(?:\u0442\u0435)?(?![\p{L}])|\u043d\u0435\u0432\u0435\u0440\u043d\u043e|\u043d\u0435\u043f\u0440\u0430\u0432\u0438\u043b\u044c\u043d\u043e|\u043d\u0435 \u0442\u0430\u043a|\u043e\u0448\u0438\u0431\u043a|\u0437\u0430\u0431\u0443\u0434\u044c|\u043b\u0443\u0447\u0448\u0435 \u043d\u0435|\u043d\u0438 \u0432 \u043a\u043e\u0435\u043c \u0441\u043b\u0443\u0447\u0430\u0435|(?<!\p{L})\u043d\u043e(?!\p{L})|(?<!\p{L})\u043e\u0434\u043d\u0430\u043a\u043e(?!\p{L})|\u0434\u0430 \u043d\u0443|\u0434\u0430 \u043b\u0430\u0434\u043d\u043e|\u043f\u043e\u043a\u0430 \u043d\u0435|\u043f\u043e\u043a\u0430 \u043d\u0435\u0442|\u0435\u0449\u0451 \u043d\u0435|\u0435\u0449\u0435 \u043d\u0435|\u043d\u0435 \u0441\u0435\u0439\u0447\u0430\u0441|\u0432\u0440\u044f\u0434 \u043b\u0438"""),
        proposal = Regex("""\u043c\u043e\u0433\u0443|\u043c\u043e\u0433 \u0431\u044b|\u043c\u043e\u0436\u0435\u0442 \u0431\u044b\u0442\u044c|\u0445\u043e\u0442\u0438\u0442\u0435|\u0436\u0435\u043b\u0430\u0435\u0442\u0435|\u043f\u0440\u0435\u0434\u043b\u0430\u0433\u0430\u044e|\u043f\u0440\u0435\u0434\u043b\u043e\u0436\u0438\u0442\u044c|\u0440\u0435\u043a\u043e\u043c\u0435\u043d\u0434\u0443\u044e|\u0441\u043e\u0432\u0435\u0442\u0443\u044e|\u0441\u0442\u043e\u0438\u0442 \u043b\u0438|\u043d\u0430\u0434\u043e \u043b\u0438|\u043a\u0430\u043a \u043d\u0430\u0441\u0447\u0451\u0442|\u043a\u0430\u043a \u043d\u0430\u0441\u0447\u0435\u0442|\u0447\u0442\u043e \u0435\u0441\u043b\u0438|\u0434\u0430\u0432\u0430\u0439\u0442\u0435 \u044f|\u0434\u0430\u0432\u0430\u0439 \u044f|\u043c\u043e\u0436\u0435\u0442,? \u043c\u043d\u0435|\u043c\u043e\u0436\u0435\u0442,? \u044f|\u0441\u0442\u043e\u0438\u0442 \u0437\u0430\u043f\u043e\u043c\u043d\u0438\u0442\u044c|\u0441\u0442\u043e\u0438\u0442 \u0441\u043e\u0445\u0440\u0430\u043d\u0438\u0442\u044c"""),
    )

    // Español:sí、vale、claro、de acuerdo、perfecto / no、pero、mejor no、todavía no、olvídalo / puedo、quieres que、te sugiero、qué te parece
    private val es = Confirmations(
        name = "es",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:s\u00ed(?![\p{L}])|si(?=$|[,.;:!?\u2026])|vale|ok(?:ay)?(?![\p{L}])|claro|por supuesto|desde luego|de acuerdo|est\u00e1 bien|esta bien|est\u00e1 perfecto|est\u00e1 perfecta|perfecto|perfecta|adelante|correcto|exacto|afirmativo|me parece bien|me parece perfecto|me parece buena idea|me parece perfect|buena idea|genial|venga)(?=$|[\s,;:!.?\u2026])"""),
        no = Regex("""(?<!\p{L})no(?![\p{L}])|pero|sin embargo|aunque|no lo hagas|no hace falta|no es necesario|cancela|cancelar|anula|anular|detente|espera|mal(?![\p{L}])|incorrect|err\u00f3ne|errone|equivocad|olv\u00eddalo|olvidalo|olv\u00edda(?![\p{L}])|olvida(?![\p{L}])|mejor no|todav\u00eda no|todavia no|a\u00fan no|aun no|ahora no|de momento no|en absoluto"""),
        proposal = Regex("""puedo|podr\u00eda|podria|quieres que|te gustar\u00eda|te gustaria|qu\u00e9 te parece|que te parece|te sugiero|sugiero|recomiendo|te recomiendo|te propongo|propongo|c\u00f3mo ser\u00eda|como seria|ser\u00eda (?:buena idea|bueno|\u00fatil|util)|seria (?:buena idea|bueno|util)|conviene|deber\u00edamos|deberiamos|lo hago|lo guardo|lo recuerdo|lo apunto|te lo guardo|te lo apunto"""),
    )

    // Português:sim、claro、com certeza、de acordo、tá bom / não、porém、melhor não、esquece、ainda não / posso、quer que、que tal、o que acha
    private val pt = Confirmations(
        name = "pt",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:sim(?=$|[,.;:!?\u2026])|claro|com certeza|de acordo|sem problema|sem problemas|t\u00e1 bom|ta bom|est\u00e1 bom|esta bom|est\u00e1 bem|esta bem|tudo certo|correto|exato|exacto|perfeito|pode fazer|pode guardar|pode salvar|pode anotar|tranquilo|ok(?:ay)?(?![\p{L}]))(?=$|[\s,;:!.?\u2026])"""),
        no = Regex("""n\u00e3o|mas (?:mais tarde|ainda n\u00e3o|n\u00e3o|por enquanto|depois|calma)|por\u00e9m|porem|contudo|todavia|n\u00e3o precisa|n\u00e3o \u00e9 preciso|n\u00e3o \u00e9 necess\u00e1rio|cancela|cancelar|anula|anular|pare(?![\p{L}])|espere|espera|errad|incorret|esquece|esque\u00e7a|esqueca|melhor n\u00e3o|melhor nao|ainda n\u00e3o|agora n\u00e3o|de jeito nenhum|de forma alguma|jamais"""),
        proposal = Regex("""posso|quer que|gostaria|gostarias|sugiro|recomendo|te sugiro|te recomendo|te proponho|proponho|que tal|o que acha|o que voc\u00ea acha|o que voc\u00ea acharia|seria (?:bom|boa|uma boa|\u00fatil|util)|conv\u00e9m|convi\u00e9m|aconselho|eu fa\u00e7o|eu lembro|eu guardo|eu anoto|vou lembrar|vou guardar|vou anotar"""),
    )

    // Türkçe:evet、tabii、tamam、olur、elbette / hayır、ama、yapma、gerek yok、unut / ~ayım mı、olur mu、ister misin、öneririm
    private val tr = Confirmations(
        name = "tr",
        prepare = { it.lowercase().replace("\u0307", "") },
        yes = Regex("""^(?:evet|tabii(?: ki)?|tabi(?: ki)?|tamam|olur(?!\s*(?:mu|m\u0131)(?![\p{L}]))(?![\p{L}])|elbette|kesinlikle|kesin(?![\p{L}])|do\u011fru|dogru|aynen|peki|hakl\u0131s\u0131n|hakl\u0131s\u0131n\u0131z|memnuniyetle)(?=$|[\s,;:!.?\u2026])"""),
        no = Regex("""(?<!\p{L})hay\u0131r(?!\p{L})|(?<!\p{L})hayir(?!\p{L})|(?<!\p{L})ama(?!\p{L})|(?<!\p{L})fakat(?!\p{L})|(?<!\p{L})ancak(?!\p{L})|(?<!\p{L})lakin(?!\p{L})|(?<!\p{L})yapma(?!\p{L})|(?<!\p{L})yapmay\u0131n(?!\p{L})|(?<!\p{L})yapmayin(?!\p{L})|(?<!\p{L})iptal(?!\p{L})|(?<!\p{L})yanl\u0131\u015f(?!\p{L})|(?<!\p{L})yanlis(?!\p{L})|gerek yok|gerekmez|gerekmiyor|unut|olmaz|olmas\u0131n|olmasin|sak\u0131n|sakin|(?<!\p{L})dur(?!\p{L})|hen\u00fcz de\u011fil|henuz degil|\u015fimdilik de\u011fil|simdilik degil|(?<!\p{L})bekle(?!\p{L})|(?<!\p{L})b\u0131rak(?!\p{L})"""),
        proposal = Regex("""(?:y\u0131m|yim|\u0131m|im|ay\u0131m|eyim|lay\u0131m|leyim)\s+(?:m\u0131|mi)|olur mu|ister misin|ister misiniz|ister mi(?![\p{L}])|\u00f6neririm|\u00f6neriyorum|tavsiye ederim|ne dersin|ne dersiniz|nas\u0131l olur|g\u00fczel olur|iyi olur|faydal\u0131 olur|abilirim|abilir miyim|abilir miyiz|hat\u0131rlayay\u0131m m\u0131|kaydedeyim mi|not alay\u0131m m\u0131|ekleyeyim mi|alay\u0131m m\u0131"""),
    )

    // العربية:نعم、بلى、أجل、حسنا、طيب、تمام、موافق、أكيد、حاضر、لا مشكلة / لا、لن、لا داعي、إلغاء、توقف、خطأ、لكن、انسَ / هل、أقترح、يمكنني、ما رأيك
    private val ar = Confirmations(
        name = "ar",
        prepare = { AR_DIACRITICS.replace(it, "") },
        yes = Regex("""^(?:\u0646\u0639\u0645|\u0628\u0644\u0649|[\u0623\u0625\u0622\u0671\u0627]\u062c\u0644|\u062d\u0633\u0646\u0627|\u0637\u064a\u0628|\u062a\u0645\u0627\u0645|\u0645\u0648\u0627\u0641\u0642|[\u0623\u0625\u0622\u0671\u0627]\u0648\u0627\u0641\u0642|\u0628\u0627\u0644\u062a[\u0623\u0625\u0622\u0671\u0627]\u0643\u064a\u062f|[\u0623\u0625\u0622\u0671\u0627]\u0643\u064a\u062f|\u0645\u0627\u0634\u064a|\u062a\u0641\u0636\u0644|\u062d\u0627\u0636\u0631|\u0628\u0643\u0644 \u0633\u0631\u0648\u0631|\u0644\u0627 \u0645\u0634\u0643\u0644\u0629|\u0648\u0644\u0627 \u064a\u0647\u0645\u0643)(?=$|[\s\u060c,.!\u061f?\u2026])"""),
        no = Regex("""(?:^|[\s\u060c,.!\u061f?])[\u0648\u0641]?\u0644\u0627(?![\p{L}]|\s*(?:\u0645\u0634\u0643\u0644\u0629|\u0628\u0623\u0633|\u0628\u0627\u0633|\u062a\u0642\u0644\u0642|\u062e\u0644\u0627\u0641))|(?<!\p{L})\u0644\u0646(?!\p{L})|(?<!\p{L})\u0628\u062f\u0648\u0646(?!\p{L})|(?<!\p{L})\u0628\u0644\u0627(?!\p{L})|\u0644\u0627 \u062f\u0627\u0639\u064a|\u0644\u0627 \u062d\u0627\u062c\u0629|\u0644\u0627 \u062a\u0642\u0645|\u0644\u0627 \u062a\u0641\u0639\u0644|[\u0623\u0625\u0622\u0671\u0627]\u0644\u063a\u0627\u0621|\u062a\u0648\u0642\u0641|\u062e\u0637[\u0623\u0625\u0622\u0671\u0627]|\u063a\u064a\u0631 \u0635\u062d\u064a\u062d|\u063a\u064a\u0631 \u0635\u062d\u064a\u062d\u0629|\u0644\u064a\u0633 \u0635\u062d\u064a\u062d|\u0644\u0643\u0646|\u0648\u0644\u0643\u0646|\u0627\u0646\u0633(?:[\u0623\u0625\u0622\u0671\u0627]|\u0649|\u064a|\u0627\u0647|\u0647\u0627|\u0647)?(?![\p{L}])|\u0644\u064a\u0633 [\u0623\u0625\u0622\u0671\u0627]\u0644\u0622\u0646|\u0644\u064a\u0633 \u0627\u0644\u0627\u0646|[\u0623\u0625\u0622\u0671\u0627]\u0644\u0622\u0646 \u0644\u0627|\u0627\u0644\u0627\u0646 \u0644\u0627|\u0644\u0645 \u0644\u0627"""),
        proposal = Regex("""[\u0648\u0641]?\u0647\u0644(?![\p{L}])|[\u0623\u0625\u0622\u0671\u0627]\u0642\u062a\u0631\u062d|\u0627\u0642\u062a\u0631\u0627\u062d|[\u0623\u0625\u0622\u0671\u0627]\u0631\u0649 [\u0623\u0625\u0622\u0671\u0627]\u0646|[\u0623\u0625\u0622\u0671\u0627]\u0631\u0649 \u0645\u0646|\u0645\u0646 \u0627\u0644[\u0623\u0625\u0622\u0671\u0627]\u0641\u0636\u0644|\u064a\u0641\u0636\u0644|[\u0623\u0625\u0622\u0671\u0627]\u0646\u0635\u062d|\u064a\u0645\u0643\u0646\u0646\u064a|[\u0623\u0625\u0622\u0671\u0627]\u0633\u062a\u0637\u064a\u0639|\u0627\u0633\u062a\u0637\u064a\u0639|\u0628[\u0623\u0625\u0622\u0671\u0627]\u0645\u0643\u0627\u0646\u064a|\u0628\u0627\u0645\u0643\u0627\u0646\u064a|\u0645\u0627 \u0631[\u0623\u0625\u0622\u0671\u0627]\u064a\u0643|\u0645\u0627\u0630\u0627 \u0639\u0646|\u0643\u064a\u0641 \u0644\u0648|[\u0623\u0625\u0622\u0671\u0627]\u0630\u0627 [\u0623\u0625\u0622\u0671\u0627]\u0631\u062f\u062a|\u0641\u064a \u0631[\u0623\u0625\u0622\u0671\u0627]\u064a\u064a|\u0645\u0646 \u0627\u0644\u062c\u064a\u062f|\u0645\u0646 \u0627\u0644\u0645\u0641\u064a\u062f"""),
    )

    // فارسی:بله、آره、باشه、حتما、خوبه、درسته / نه、نکن、یادت نباشه、لغو、اما、ولی、فراموش کن / می‌توانم、می‌خواهی、پیشنهاد、آیا、بسپارم
    private val fa = Confirmations(
        name = "fa",
        prepare = { it.replace('\u200C', ' ') },
        yes = Regex("""^(?:\u0628\u0644\u0647|\u0622\u0631\u0647|\u0627\u0631\u0647|\u0628\u0627\u0634\u0647|\u062d\u062a\u0645\u0627|\u062d\u062a\u0645\u0627\u064b|\u062e\u0648\u0628\u0647|\u062f\u0631\u0633\u062a\u0647|\u062f\u0631\u0633\u062a \u0627\u0633\u062a|\u0642\u0628\u0648\u0644|\u0642\u0628\u0648\u0644 \u06a9\u0631\u062f\u0645|\u0627\u0648\u06a9\u06cc|\u0627\u0648\u06a9\u06cc\u0647|\u0644\u0637\u0641\u0627|\u0627\u062f\u0627\u0645\u0647 \u0628\u062f\u0647|\u0645\u0634\u06a9\u0644\u06cc \u0646\u06cc\u0633\u062a|\u0628\u06cc \u0645\u0634\u06a9\u0644)(?=$|[\s\u060c,.!\u061f?\u2026])"""),
        no = Regex("""(?<!\p{L})\u0646\u0647(?!\p{L})|\u0646\u06a9\u0646(?:\u06cc\u062f|\u0645|\u06cc\u062f \u0644\u0637\u0641\u0627)?|\u06cc\u0627\u062f\u062a(?:\u0648\u0646)? \u0646\u0628\u0627\u0634(?:\u0647|\u062f)|(?<!\p{L})\u0644\u063a\u0648(?!\p{L})|(?<!\p{L})\u062a\u0648\u0642\u0641(?!\p{L})|(?<!\p{L})\u063a\u0644\u0637(?!\p{L})|(?<!\p{L})\u0627\u0634\u062a\u0628\u0627\u0647(?!\p{L})|\u062f\u0631\u0633\u062a \u0646\u06cc\u0633\u062a|(?<!\p{L})\u0627\u0645\u0627(?!\p{L})|(?<!\p{L})\u0648\u0644\u06cc(?!\p{L})|\u0641\u0631\u0627\u0645\u0648\u0634(?:\u0634)? \u06a9\u0646|\u0644\u0627\u0632\u0645 \u0646\u06cc\u0633\u062a|\u0646\u06cc\u0627\u0632\u06cc \u0646\u06cc\u0633\u062a|\u0647\u0646\u0648\u0632 \u0646\u0647|(?<!\p{L})\u0627\u0644\u0627\u0646(?!\p{L}) \u0646\u0647|(?<!\p{L})\u0627\u0644\u0622\u0646(?!\p{L}) \u0646\u0647|\u0628\u0647\u062a\u0631\u0647 \u0646\u0647"""),
        proposal = Regex("""\u0645\u06cc\s*\u062a\u0648\u0646\u0645|\u0645\u06cc\s*\u062a\u0648\u0627\u0646\u0645|\u0628\u062a\u0648\u0627\u0646\u0645|\u0645\u06cc\s*\u062e\u0648\u0627\u06cc|\u0645\u06cc\s*\u062e\u0648\u0627\u0647\u06cc|\u067e\u06cc\u0634\u0646\u0647\u0627\u062f|\u0646\u0638\u0631\u062a\s+(?:\u0686\u06cc\u0647|\u0686\u0637\u0648\u0631)|\u0628\u0647\u062a\u0631\u0647|\u0628\u0647\u062a\u0631 \u0627\u0633\u062a|(?<!\p{L})\u0622\u06cc\u0627(?!\p{L})|\u0628\u0633\u067e\u0627\u0631\u0645|\u0630\u062e\u06cc\u0631\u0647\s+\u06a9\u0646\u0645|\u06cc\u0627\u062f\u062a\s+\u0628\u0627\u0634\u0647\s*\?|\u0645\u06cc\s*\u062a\u0648\u0646\u06cc \u06cc\u0627\u062f\u062a|\u0645\u06cc\s*\u062a\u0648\u0646\u06cc\u062f \u06cc\u0627\u062f\u062a"""),
    )

    // Tiếng Việt:vâng、dạ、được、đúng rồi、đồng ý、ổn / không、chưa、đừng、thôi、nhưng、quên đi / có thể、có muốn、không?、nhé?、được không
    private val vi = Confirmations(
        name = "vi",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:v\u00e2ng|d\u1ea1|\u0111\u01b0\u1ee3c(?!\s*(?:kh\u00f4ng|ch\u01b0a|g\u00ec|bao gi\u1edd|\u0111\u00e2u))(?![\p{L}])|\u0111\u00fang r\u1ed3i|\u0111\u00fang v\u1eady|\u0111\u00fang(?![\p{L}])|\u0111\u1ed3ng \u00fd|yes(?![\p{L}])|\u1eeb|\u1eebm|ho\u00e0n to\u00e0n \u0111\u1ed3ng \u00fd|t\u1ea5t nhi\u00ean|ch\u1eafc ch\u1eafn r\u1ed3i|ch\u1eafc ch\u1eafn|\u1ed5n|kh\u00f4ng v\u1ea5n \u0111\u1ec1 g\u00ec|kh\u00f4ng sao|hay \u0111\u1ea5y|hay qu\u00e1|t\u1ed1t \u0111\u1ea5y|qu\u00e1 t\u1ed1t|\u0111\u00fang c\u00e1i r\u1ed3i|c\u1ee9 l\u00e0m \u0111i|l\u00e0m \u0111i|\u0111\u01b0\u1ee3c r\u1ed3i)(?=$|[\s,;:!.?\u2026])"""),
        no = Regex("""kh\u00f4ng(?!\s+(?:v\u1ea5n \u0111\u1ec1|sao|c\u00f3 g\u00ec|c\u00f3 v\u1ea5n \u0111\u1ec1|ng\u1ea1i))(?![\p{L}])|ch\u01b0a|\u0111\u1eebng|ch\u1edb|^th\u00f4i(?=$|[\s,.!?])|h\u1ee7y|hu\u1ef7|d\u1eebng|sai(?![\p{L}])|nh\u01b0ng|tuy nhi\u00ean|th\u1ebf nh\u01b0ng|qu\u00ean \u0111i|th\u00f4i kh\u1ecfi|\u0111\u1ec3 sau|b\u1ecf \u0111i|ch\u01b0a mu\u1ed1n"""),
        proposal = Regex("""c\u00f3 th\u1ec3|c\u00f3 mu\u1ed1n|c\u00f3 n\u00ean|\u0111\u1ec1 xu\u1ea5t|g\u1ee3i \u00fd|n\u00ean nh\u1edb|n\u00ean l\u01b0u|n\u00ean ghi|kh\u00f4ng\s*(?:[?\uff1f.]|$)|nh(?:\u00e9|\u00e8|nha|nh\u1ec9)\s*(?:[?\uff1f]|$)|ch\u1ee9\s*(?:[?\uff1f]|$)|\u0111\u01b0\u1ee3c kh\u00f4ng|hay kh\u00f4ng|b\u1ea1n ngh\u0129|b\u1ea1n th\u1ea5y|m\u00ecnh l\u01b0u|m\u00ecnh nh\u1edb|m\u00ecnh ghi|t\u00f4i l\u01b0u|t\u00f4i nh\u1edb|t\u00f4i ghi"""),
    )

    // Bahasa Indonesia:iya、ya、boleh、silakan、tentu、setuju、benar / tidak、jangan、belum、tapi、batal、salah / apakah、maukah、saya bisa、sebaiknya、bagaimana kalau
    private val id = Confirmations(
        name = "id",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:iya|ya(?=$|[,.;:!?\u2026])|boleh(?=$|[,.;:!?\u2026])|silakan|silahkan|monggo|ok(?:ay)?(?![\p{L}])|oke(?![\p{L}])|tentu|setuju|sepakat|pasti|benar|betul|sudah benar|sip|mantap|yoi|lanjut|lanjutkan)(?=$|[\s,;:!.?\u2026])"""),
        no = Regex("""tidak|nggak|gak(?![\p{L}])|bukan|jangan|belum|tak perlu|tapi|namun|tetapi|batal|batalkan|berhenti|stop|salah|keliru|lupakan|nanti saja|kecuali"""),
        proposal = Regex("""apakah|maukah|inginkah|mau\s+(?:saya|aku|kami)|saya bisa|saya dapat|sarankan|saran saya|sebaiknya|baiknya|mungkin baiknya|mungkin lebih baik|bagaimana kalau|gimana kalau|bagaimana jika|gimana jika|boleh saya|boleh aku|akan saya|saya akan|saya usulkan|usul saya"""),
    )

    private val blocks = listOf(zhEn, zhHant, ja, ko, ru, es, pt, tr, ar, fa, vi, id)

    /** Question marks in each word: If the assistant includes one in their answer, it counts as a question. */
    private const val QUESTIONS = "?？؟"

    /** Does this sentence begin with a clear affirmation? */
    fun confirms(text: String): Boolean = blocks.any { it.yes.containsMatchIn(it.prepare(text)) }

    /** Does this sentence contain negation, correction, or 'don't say goodbye for now'? */
    fun negates(text: String): Boolean = blocks.any { it.no.containsMatchIn(it.prepare(text)) }

    /** Was the assistant's previous round of answers suggestions or questions? With question marks, or some kind of suggestion or question in some language. */
    fun isProposal(text: String): Boolean =
        text.any { it in QUESTIONS } || blocks.any { it.proposal.containsMatchIn(it.prepare(text)) }

    /** Which sections (language code) are included? Use the checklist to pin them in the test. */
    internal val languages: List<String> get() = blocks.map { it.name }
}
