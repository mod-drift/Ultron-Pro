package com.wangzan101.ultronpro.calls

/**
 * Accepts only an unambiguous closing from a caller's or assistant's final utterance. No transcript is retained.
 *
 * Chinese and other languages are divided into two paths, each of which can be recognized separately. If you recognize either one, you will be fine: the rules and segmentation of the Chinese path are the same as the original word-for-word (only traditional Chinese fonts are recognized),
 * Vocabulary lists, negation and paraphrase rules of other languages do not affect Chinese.
 */
internal object CallFarewellPolicy {
    // --- Chinese (Simplified, Traditional) ---
    private const val ZH_THANKS = "[Expressed] [chuckles] [chuckles] [chuckles] [chuckles] [sighs] [sighs] [sighs] [sighs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [scoffs] [screasions] [scretions] [scretions] [scorts] [scary]"
    private const val ZH_COURTESY = "Okay?"
    private const val ZH_CLOSING_CONTEXT = "(?:Well...)?Just...(?:First)?[Here.][Sample]Yeah.|(?:I'm...[Here.][Side]|I'm...)?[No, no, no.](?:Yes.)?[No, no, no.]It's about time.|No, I won't.[Disturbing]Yes.|(?:Some other time.|Back[Boss.])Talk to you later."
    private const val ZH_SEE_WHEN = "(?: [Sunweek] Sunday [Chattering] [Day] [Day] 12,345] Day after tomorrow, Sunday after Sunday, and evening after afternoon at noon at noon [Sunweek] at the end of the hour until [hour]? [Head] Day after [Day] [Day] [Day] [Day]?"
    private const val ZH_GOODBYE = "♪ ♪ [Seeing] Bye-bye ♪"
    private const val ZH_SELF_HANGUP = "(? : [Crowd] [This [Standing]]? (? : just) (? (? ) ? (? ) ? (? [Electron] [Telephones] ? ?"
    private const val ZH_REQUEST_HANGUP = "(? ? (? : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : ? ? ? ? ? L L ? ? ? ? ? ? ? ? ? ? ? K ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ?" +
        "(? : : : : : : : : : : : : : : : : : : : : : : : ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ?" +
        "(?:Yeah.|[Please.])(?:Direct)?[Conclusion]Bong(?:[Here.]Number of times)?All[Words](?:Yes.|Yeah.)?|" +
        "(?:Yeah.|[Please.])(?:Direct)?[Hang up.][Break](?:[Electricity][Words])?(?:Yes.|Yeah.)?|[Hang up.](?:[Break])?[Electricity][Words]Yeah.|[Hang up.][Break]Yeah.|Yeah.[Hang up.]Yes.)"

    // --- Multilingual courtesy / context / farewell / hangup patterns (lowercased) ---
    private const val MULTI_THANKS =
        "thank(?:s|\\s+you)(?:\\s+(?:so|very)\\s+much|\\s+a\\s+lot)?|many\\s+thanks|" +
            "muchas\\s+gracias|gracias|merci(?:\\s+beaucoup)?|danke(?:\\s+schön|\\s+sehr)?|vielen\\s+dank|" +
            "obrigad[oa]|muito\\s+obrigad[oa]|grazie(?:\\s+mille)?|спасибо|большое\\s+спасибо|" +
            "- What?" +
            "धन्यवाद|शुक्रिया|shukriya|dhanyavaad|terima\\s+kasih|teşekkür(?:ler|\\s+ederim)|" +
            "cảm\\s+ơn|ขอบคุณ(?:ครับ|ค่ะ)?|dank\\s+je|bedankt|dziękuję|شكرا(?:\\s+جزيلا)?|" +
            "(?:كۆپ\\s+)?رەھمەت(?:\\s+سىزگە)?|(?:köp\\s+)?rehmet(?:\\s+sizge)?"

    private const val MULTI_COURTESY =
        "ok(?:ay)?|alright|all\\s+right|sure|got\\s+it|sounds\\s+good|perfect|great|wonderful|" +
            "no\\s+(?:problem|worries)|you(?:'re|\\s+are)\\s+welcome|" +
            "vale|de\\s+acuerdo|está\\s+bien|d'accord|très\\s+bien|alles\\s+klar|gut|in\\s+ordnung|" +
            "tudo\\s+bem|certo|va\\s+bene|perfetto|хорошо|ладно|понятно|" +
            "♪ I'm not sure I'm gonna be able to get a hold of you ♪" +
            "بولىدۇ|ماقۇل|بوپتۇ|bolidu|maqul|boptu|" +
            "baik|tamam|vâng|được\\s+rồi|ครับ|ค่ะ|โอเค|goed|dobrze|حسنا|تمام|" +
            "$MULTI_THANKS"

    private const val MULTI_CLOSING_CONTEXT =
        "that(?:'s|\\s+is)\\s+(?:all|it|everything)(?:\\s+for\\s+(?:now|today))?|" +
            "(?:i\\s+)?(?:have\\s+)?nothing\\s+else|all\\s+(?:set|good|done)|" +
            "(?:i(?:'ve|\\s+have)\\s+)?got(?:ta|\\s+to)\\s+go|(?:i\\s+)?need\\s+to\\s+go|" +
            "we(?:'re|\\s+are)\\s+(?:all\\s+)?done|that\\s+will\\s+be\\s+all|" +
            "eso\\s+es\\s+todo|nada\\s+más|c'est\\s+tout|das\\s+wär(?:'s|\\s+es)|alles\\s+erledigt|" +
            "é\\s+só\\s+isso|è\\s+tutto|на\\s+этом\\s+всё|больше\\s+ничего|" +
            "The above-mentioned twilight|The government has a plan.|더\\s+이상\\s+없어요|बस\\s+इतना\\s+ही|और\\s+कुछ\\s+नहीं"

    private const val MULTI_GOODBYE =
        "(?:good\\s*)?bye(?:\\s+bye)?|see\\s+(?:you|ya)(?:\\s+(?:later|soon|around))?|" +
            "talk\\s+(?:to\\s+you\\s+)?(?:later|soon)|ttyl|take\\s+care|" +
            "have\\s+a\\s+(?:good|great|nice|wonderful|lovely)\\s+(?:day|evening|night|weekend|one)|" +
            "catch\\s+you\\s+later|until\\s+next\\s+time|farewell|" +
            "adiós|chao|chau|hasta\\s+(?:luego|pronto|mañana)|nos\\s+vemos|" +
            "au\\s+revoir|à\\s+(?:bientôt|plus(?:\\s+tard)?)|bonne\\s+(?:journée|soirée)|" +
            "tschüss|tschau|auf\\s+wieder(?:sehen|hören)|bis\\s+(?:bald|dann|später)|schönen\\s+(?:tag|abend)(?:\\s+noch)?|" +
            "tchau|adeus|até\\s+(?:logo|mais|breve)|tenha\\s+um\\s+bom\\s+dia|" +
            "arrivederci|a\\s+presto|buona\\s+(?:giornata|serata)|" +
            "до\\s+свидания|всего\\s+(?:доброго|хорошего)|увидимся|хорошего\\s+дня|" +
            "I'm sorry to have to be a friend of mine" +
            "안녕히\\s*(?:계세요|가세요)|바이바이|잘\\s*가|수고하세요|좋은\\s*하루\\s*되세요|" +
            "अलविदा|बाय(?:\\s+बाय)?|फिर\\s+मिलेंगे|ख़ुदा\\s+हाफ़िज़|अल्लाह\\s+हाफ़िज़|alvida|khuda\\s+hafiz|allah\\s+hafiz|phir\\s+milenge|" +
            "مع\\s+السلامة|وداعا|إلى\\s+اللقاء|باي|خداحافظ|بدرود|" +
            "sampai\\s+jumpa|dadah|selamat\\s+tinggal|" +
            "خەير\\s*خوش|كۆرۈشكىچە|كېيىن\\s+كۆرۈشەيلى|ئامان\\s+بولۇڭ|xeyr\\s*xosh|körüshkiche|këyin\\s+körüsheyli|aman\\s+bolung|" +
            "hoşça\\s+kal(?:ın)?|görüşürüz|güle\\s+güle|" +
            "tạm\\s+biệt|chào\\s+tạm\\s+biệt|hẹn\\s+gặp\\s+lại|" +
            "ลาก่อน|บ๊ายบาย|tot\\s+ziens|doei|do\\s+widzenia"

    // Hanging up is a self-statement (I'm going to hang up) or an invitation to hang up (You can hang up); a verb "colgar" "hangKK2KT" may be asking, retransposing, not counting
    private const val MULTI_HANGUP =
        "(?:i(?:'m|\\s+am)\\s+)?hanging\\s+up(?:\\s+now)?|" +
            "(?:i(?:'ll|\\s+will)|i(?:'m|\\s+am)\\s+going\\s+to|i(?:'m|\\s+am)\\s+gonna|let\\s+me|you\\s+can|you\\s+may|please|go\\s+ahead\\s+and)\\s+" +
            "(?:hang\\s+up|end\\s+(?:the|this)\\s+call)(?:\\s+(?:now|please))?|" +
            "(?:puedes|puede|ya\\s+puedes|ya\\s+puede)\\s+colgar|voy\\s+a\\s+colgar|te\\s+cuelgo|le\\s+cuelgo|ya\\s+cuelgo|" +
            "(?:tu\\s+peux|vous\\s+pouvez)\\s+raccrocher|je\\s+raccroche|" +
            "(?:du\\s+kannst|sie\\s+können)\\s+auflegen|ich\\s+lege\\s+auf|" +
            "(?:pode|podes|já\\s+pode)\\s+desligar|vou\\s+desligar|" +
            "(?:puoi|può)\\s+riattaccare|riattacco|" +
            "(?:можешь\\s+|можете\\s+)?положить\\s+трубку|клади\\s+трубку|завершай\\s+звонок|" +
            "(♪ Phone rings ♪ ♪ Cut ♪ ♪ In the middle ♪" +
            "(?:전화\\s*)?끊(?:을게요|어도\\s*돼요|어)|" +
            "(?:फ़ोन|कॉल)\\s*(?:रखो|रख\\s+दो|काटो|काट\\s+दो)|(?:phone|call)\\s+(?:rakho|kaat\\s+do)|" +
            "أغلق\\s+المكالمة|يمكنك\\s+إنهاء\\s+المكالمة|" +
            "تېلېفوننى\\s+(?:قويۇۋېتەي|قويۇۋەتسىڭىز\\s+بولىدۇ|قويۇۋېتىڭ)|tëlëfonni\\s+(?:qoyuwëtey|qoyuwetsingiz\\s+bolidu|qoyuwëting)|" +
            "tutup\\s+telepon|telefonu\\s+kapat|cúp\\s+máy|วางสายได้เลย|(?:je\\s+kunt|u\\s+kunt)\\s+ophangen|ik\\s+hang\\s+op|rozłącz\\s+się"

    private val spaces = Regex("[ \\t\\r\\n　]+")

    private val zhSplitClause = Regex("[,，、。.!！；;]+")
    private val zhClosing = Regex("(?:$ZH_COURTESY){0,4}(?:(?:$ZH_GOODBYE){1,2}|$ZH_SELF_HANGUP|$ZH_REQUEST_HANGUP)(?:$ZH_THANKS)?")
    private val zhBefore = Regex("(?:$ZH_COURTESY)|(?:$ZH_CLOSING_CONTEXT)")
    private val zhAfter = Regex(ZH_THANKS)
    private val zhQuoteOrQuestion = "?？\"'“”‘’「」『』《》〈〉＂＇"
    // "Speak of this." It's a wrap. It's not a lesson
    private val zhReportedSpeech = Regex(
        "For example, if the words \"set\" are false, the words \"supposed\" are used (?: ? [this]]?" +
            "(? : can you please say that the [deposit] [should] [please] the | [test] [suppose] to use]] (? : first to ? to 0 to 0 to T to T to T to T to T to T to 0 to 0 to 0 to T to 0 to 0 to 0 to 0 to 0 to 0 to | to | ? to | ? to | to | to | ? to | to | to ? ? to ? ? to ? to ? to ? to ? to ? ? to ? to ? to ? ? to ? to ? to ? to ? ? to ? to ? to ? to ? ? to ? to ? to ? ? to ? to ? to ? to ? ? to ? ? ? to ? to ? ? to ? ? to ? ? to ? ? to ? ? to" +
            "(?: He [speaks] | [speaks to] [speaks to] [speaks to] [saids] | [speaks] | [repeated] | | | | ? :] ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ?",
    )
    private val zhSettledEnding = Regex(
        "(?: (: : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : : :  : :" +
            "(? : : : : ? : ? ? : ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ? ?    ? ? ?   ?      ?     ? ?       *              *" +
            // See you Friday after the appointment, and then the end of the sentence, "Bye-bye."
            "♪ ♪ That's good ♪" +
            "(?:That|Okay|Okay|Okay|Okay)?(?:$ZH_GOODBYE){1,2}",
    )

    // --- Other languages: Match in lowercase, retain spaces between words ---
    private val multiSplitClause = Regex("[,，、。.!！；;।،·~～…]+")
    private val boundaryQuote = Regex("(?:^|[\\s:：,，(（])['’]|['’](?:$|[\\s,，.。!！)）])")
    private val alwaysQuoteOrQuestion = "?？¿؟\"“”「」『』《》〈〉＂"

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
            "nicht\\s+auflegen|warte|warten|не\\s+клади|подожди|подождите|" +
            "I'm gonna watch the \\s*K3KTs+\\K6KT+Truck" +
            "قويۇۋەتمە|توختاپ\\s+تۇر|ساقلاپ\\s+تۇر|qoyuwetme|toxtap\\s+tur|saqlap\\s+tur",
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
            "adiós|au\\s+revoir|auf\\s+wieder(?:sehen|hören)|tschüss|tchau|arrivederci|до\\s+свидания|" +
            "I'm here.|(?:Zenium|Zenium|Zenium|- Your Highness.|Zenium)?(?:I'll take care of it.)?I'm sorry.|(?:Zenium|Zenium|Zenium)I'm sorry.|안녕히\\s*(?:계세요|가세요)|अलविदा|مع\\s+السلامة|خداحافظ|sampai\\s+jumpa|hoşça\\s+kalın|tạm\\s+biệt|ลาก่อน|tot\\s+ziens|do\\s+widzenia",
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

    // "¡" only marks the beginning of the exclamation sentence, and removes it; the inappropriate semi-terminator, with the words "se Áadiós" in front, will not be left with a farewell note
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
