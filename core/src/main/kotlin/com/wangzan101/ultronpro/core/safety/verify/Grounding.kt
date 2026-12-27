package com.wangzan101.ultronpro.core.safety.verify

/**
 * Code back-up: After the checker passes the test, it uses a rule unrelated to the model to re-check the textual evidence. Code only checks what it can approve—literally whether it exists,
 * It does not determine whether a value belongs to what the answer said (that is the verification of the model, see the verifier prompt). In the answer body (before "Basis:"):
 * - The original text in quotation marks ("..." "..." "...", except for those already in the title) must be found in a certain source;
 *   In quotation marks, a letter is used instead of answering the number you have written ('Today +N' refers to 'Today +2,271' in the main text), which means answering your own writing style, not the words on the screen;
 * - Numbers with units, currency, percent signs, or orders of magnitude (ten thousand/hundred/thousand), decimals, integers with three or more digits, numbering placed inside letters, must be found in the entire word somewhere in the material;
 * - Date and time (October 23, 2026-10-23, 14:05) are also to be found.
 * Only citations are checked in "Basis:": Each citation must be found in a certain part of the material (the citation ... Divide it into several sections, each in the same place);
 * The remaining characters in the basis (source, URL, reading time, count in the description) are not facts to verify; if they match, they can help locate the location; if not, they are not rejected.
 * Integers within two digits without units are not required anywhere. The numbers in the question and the original text are considered known.
 * The other two sources are also known, each only proving the day it proves: the title or evidence states "tomorrow" or "Tuesday," calculated by the clock;
 * The result of the equation written in the answer (a, operator b = c, both a and b are matched in the evidence) is clearly stated as a rounding of divisors (approximations, ≈).
 * Unified notation for the first two sides: full-width half-width (NFKC), zero-width characters, citation numbers and footnotes, thousandths, tens of thousands to billions, punctuation and whitespace; both sides were to follow the proper ranks,
 * The line of the answer should not be joined with the next line (the list number at the beginning of the line should be removed by row), and the material should not be joined as a whole string; The "Current App:" line is not considered on-screen text.
 * The boundary of the reference number is made with explicit back-and-back assertions, not \b:Java's \b treating Chinese characters as word characters. The 46 in "@e46 display" will be treated as a number in the answer.
 */
internal object Grounding {
    private val QUOTED = Regex("\u300c([^\u300d]*)\u300d|\u300e([^\u300f]*)\u300f|\u201c([^\u201d]*)\u201d|\"([^\"]*)\"|\u2018([^\u2019]*)\u2019")
    private val EVIDENCE = Regex("\u4f9d\u636e\\**\\s*[:\uff1a]")
    /**
     * The numbers after 'billion', 'tens of thousands', or 'thousands' are orders of magnitude (only spaces exist in between; apps are often listed as '15.61 million popularity'); If punctuation is separated, it's not);
     * In "kilometer," "kilogram," and "kilowatt," the thousand is part of a unit, not an order of magnitude. At the beginning of the line and at the beginning of the quotation ("5 Spirited Away"), first click [ORDINAL] to remove it.
     */
    private val NUMBER = Regex("(?<!\\d)(?<!\\d[.,])\\d+(?:[.,]\\d+)*(?!\\d)([ \\t]*(?:[\u4ebf\u4e07]|\u5343(?![\u7c73\u514b\u74e6\u5361\u5e15\u7126])))?")
    private val THOUSANDS = Regex("^\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?$")
    private val DIGITS = Regex("\\d+")
    /** Characters immediately following a number indicate that it is a quantity (the number will not be followed by them): units, orders of magnitude, measure words. */
    private const val UNIT_WORDS = "\u516c\u91cc|\u5343\u7c73|\u7c73|\u5398\u7c73|\u6beb\u7c73|\u516c\u65a4|\u5343\u514b|\u65a4|\u514b|\u5428|\u5143|\u5757|\u89d2|\u5c0f\u65f6|\u5206\u949f|\u79d2|\u5c81|\u5ea6|\u5206|\u4eba|\u6b21|\u4e2a|\u6761|\u4ef6|\u4e07|\u4ebf|\u5343[\u7c73\u514b\u74e6\u5361\u5e15\u7126]|[A-Za-z%\u2103\u00b0]"

    /** The sequence number is not a number to be verified: Nth item/step/name..., first N/item..., Top N, No.N, #N, list numbers at the beginning of the line (1, 2, 3)). "2026" is a value, not counted. */
    private val ORDINAL = Regex(
        "\u7b2c[ \\t]*\\d+[ \\t]*(?=[\u6761\u4e2a\u96c6\u9875\u9879\u5f20\u7bc7\u6b65\u540d\u4f4d\u884c\u7ae0\u8282\u8f6e\u6b21\u9898])|\u524d[ \\t]*\\d+[ \\t]*(?=[\u4e2a\u6761\u540d\u4f4d\u9879\u7bc7\u5f20])|(?i:top)[ \\t]*\\d+|(?i:no)\\.[ \\t]*\\d+|#\\d+" +
            "|(?m)^[ \\t]*\\d+[ \\t]*[.\u3001)\uff09](?!\\d)" +
            // The number at the beginning of a line or at the beginning of a quotation is followed by a space indicating the name ("5 Spirited Away..."): not a value
            "|(?m)(?:^|(?<=[\u300c\u300e\u201c\"\u2018]))[ \\t]*\\d{1,3}[ \\t]*[.\u3001](?!\\d)|(?m)(?:^|(?<=[\u300c\u300e\u201c\"\u2018]))[ \\t]*\\d{1,3}[ \\t]+(?=\\p{L})(?!$UNIT_WORDS)",
    )
    /** Date and time; Use . Those separated only recognize the age. Month. Three segments of the day, so as not to mistake 1561.5 for a date. */
    private val DATE = Regex(
        "(?<!\\d)(?:\\d{4}\\s*[-/\u5e74]\\s*\\d{1,2}(?:\\s*[-/\u6708]\\s*\\d{1,2}\\s*[\u65e5\u53f7]?)?|\\d{4}\\.\\d{1,2}\\.\\d{1,2}" +
            "|\\d{1,2}\\s*\u6708\\s*\\d{1,2}\\s*[\u65e5\u53f7]?|\\d{1,2}\\s*:\\s*\\d{2}(?:\\s*:\\s*\\d{2})?)(?!\\d)",
    )
    /** Immediately following the count indicates it is a unit of measure (the quantifiers "Strip" and "Individual" used for counting do not count: those are counted by oneself). */
    private val UNIT_AFTER = Regex(
        "^\\s*(?:%|\u2030|\u5143|\u5757|\u89d2|\u7f8e\u5143|\u6b27\u5143|\u65e5\u5143|\u6e2f\u5143|\u82f1\u9551|\u2103|\u00b0|\u5ea6|\u516c\u91cc|\u5343\u7c73|\u7c73|\u5398\u7c73|\u6beb\u7c73|\u516c\u65a4|\u5343\u514b|\u65a4|\u514b|\u5428|\u5c0f\u65f6|\u5206\u949f|\u79d2|\u6beb\u79d2|\u5c81|\u82f1\u5bf8|\u5bf8|\u6298|\u661f" +
            "|(?:km|cm|mm|kg|mAh|GB|MB|KB|TB|Hz|ms|[kKwWmgGM])(?![A-Za-z]))",
    )
    private val CURRENCY_BEFORE = Regex("[\u00a5$\u20ac\u00a3]\\s*$")
    private val ZERO_WIDTH = Regex("[\\u200B\\u200C\\u200D\\uFEFF\\u2060]")
    /** The emphasis and code tags in the answers (**bold**, __bold__, ~~delete~~, ['Code') are just formatting, not content; A single * may be a multiplication sign and not moved. */
    private val MARKUP = Regex("\\*\\*|__|~~|`")
    private val FRAGMENT_BREAK = Regex("[^\\p{L}]+")
    private val PIECE_BREAK = Regex("[^\\p{L}\\p{N}]+")
    /**
     * Different model references include element numbering (@e16, @v2, possibly enclosed in parentheses), bracket footnotes ([1], [^2], [3]).
     * If it's not the content of the answer, remove it before comparison. Boundaries should be asserted with front-and-back statements: the following Chinese characters (@e46 display) must also be recognized.
     */
    private val REF_CITATION = Regex(
        "[(\\[\u3010]\\s*@[ev]\\d+(?:\\s*[,\u3001]\\s*@[ev]\\d+)*\\s*[)\\]\u3011]|(?<![A-Za-z0-9_])@[ev]\\d+(?!\\d)",
    )
    private val FOOTNOTE = Regex("\\[\\^?\\d{1,3}]|\u3010\\d{1,3}\u3011")
    private val MAGNITUDE = mapOf("\u4ebf" to 8, "\u4e07" to 4, "\u5343" to 3)
    const val APP_HEADER = "\u5f53\u524d App:"
    /** If the text fragments inside the basis are too short, they happen to match any screen ('on-screen' or 'settings'), so it doesn't count. */
    private const val MIN_FRAGMENT = 4
    /** When a line appears in the reference list on the screen, it must contain at least a few words. */
    private const val MIN_LINE_IN_BASIS = 2

    private data class Num(val value: String, val magnitude: String) {
        /** Value converted with units (53,000 is the same as 53,000); Cannot be calculated as null. */
        val scaled: String? = value.toBigDecimalOrNull()?.let { v ->
            (MAGNITUDE[magnitude]?.let { v.movePointRight(it) } ?: v).stripTrailingZeros().toPlainString()
        }
        fun matches(screen: Num) = (value == screen.value && (magnitude.isEmpty() || magnitude == screen.magnitude)) ||
            (scaled != null && scaled == screen.scaled)
    }

    /** [Token]: The number sandwiched inside the English letters (G7541, a3f899c), measured by a single word, not by number. [Quote] Includes citations from the reference. */
    enum class Kind { Quote, Number, Date, Token }

    /** A specific fact in the answer. Numbers and dates are values that can be written in text; Only citations without numbers may only appear on the screen (such as when a radio box is selected). */
    data class Claim(val kind: Kind, val text: String) {
        val visualOnly: Boolean get() = kind == Kind.Quote && text.none(Char::isDigit)
    }

    /**
     * The result is a safety net. [unmatched] is a fact that cannot be found in any source of evidence; [anchored] indicates that at least one of the facts or evidence matches up.
     * [found]: Matches true, does not false, and the answer contains no verifiable items (or only number pairs, no citations or positioning) null.
     * [items] is the number of verifiable entries in the answer (answer_grounded for reviews, see [check]).
     */
    class Result(
        val found: Boolean?, val claims: List<Claim>, val unmatched: List<Claim>, val anchored: Boolean, val located: Boolean = false, val items: Int = 0,
    )

    /** After NFKC ... It is already ... */
    private const val CUT = "..."
    /** Right next to the answer ... (at least a few characters before comparing). */
    private val BEFORE_CUT = Regex("([^\\n.\u300c\u300d\u300e\u300f\u201c\u201d\"]{2,20})\\.\\.\\.")

    private fun isCut(line: String) = line.trimEnd().endsWith(CUT)

    /**
     * Is the answer based on the truncated text: the answer is immediately next to ... The original text in quotation marks (removing the ending ...) only appears on the screen in the truncated line,
     * And it continues all the way to the cutoff. The truncated text is only part of the value and cannot be verified as a complete value.
     * Just check if the text on the screen is truncated: Answer yourself using ... The latter half of the quote is omitted, but the line on the screen is complete and not truncated.
     */
    fun builtOnTruncated(answer: String, screens: List<String>): Boolean {
        val a = canon(answer)
        val raw = screens.flatMap { canon(it).lines() }.filter { it.isNotBlank() && !it.startsWith(APP_HEADER) }
        fun onlyOnCutLines(piece: String): Boolean {
            val p = norm(piece)
            if (p.length < 2) return false
            val hits = raw.filter { p in norm(it) }
            return hits.isNotEmpty() && hits.all { l -> isCut(l) && norm(l.trimEnd().removeSuffix(CUT)).endsWith(p) }
        }
        // The quotation is ... Beginning (the first half of the line on screen is cut off): This paragraph only appears in ... In the first line
        fun onlyOnHeadCutLines(piece: String): Boolean {
            val p = norm(piece)
            if (p.length < 2) return false
            val hits = raw.filter { p in norm(it) }
            return hits.isNotEmpty() && hits.all { l -> l.trimStart().startsWith(CUT) && norm(l.trimStart().removePrefix(CUT)).startsWith(p) }
        }
        val quoted = quotes(a).map(String::trim)
        if (quoted.any { q -> q.endsWith(CUT) && onlyOnCutLines(q.removeSuffix(CUT)) }) return true
        if (quoted.any { q -> q.startsWith(CUT) && onlyOnHeadCutLines(q.removePrefix(CUT).removeSuffix(CUT)) }) return true
        if (quoted.any(::onlyOnCutLines)) return true
        // Adjacent to ... The word may be preceded by a response to the person ("Request Kotlin + Jetpack..."): take the longest tail segment that appears on the screen for comparison
        return BEFORE_CUT.findAll(a).any { m ->
            val cap = m.groupValues[1]
            val tail = cap.indices.map { cap.substring(it) }.firstOrNull { t -> norm(t).length >= 2 && raw.any { norm(t) in norm(it) } }
            tail != null && onlyOnCutLines(tail)
        }
    }

    /** Remove citation numbers and footnotes (not the content of the answer). */
    fun stripRefs(s: String): String = s.replace(REF_CITATION, " ").replace(FOOTNOTE, " ")

    /** Remove zero-width characters and typographic marks (such as **bold**, 'Code'), leaving the text as seen by readers. */
    fun plain(s: String): String = s.replace(ZERO_WIDTH, "").replace(MARKUP, "")

    /** Unified writing before double-sided alignment: full-width half-width (NFKC), zero-width characters, typesetting marks, citation numbers, and footnotes. */
    private fun canon(s: String): String = stripRefs(plain(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC)))

    private fun norm(s: String) = s.filter { it.isLetterOrDigit() }

    // The empty quotes (the "", "" in JSON) have no verifiable original text: skip, and the entire task must not be interrupted as a result
    private fun quotes(s: String) = QUOTED.findAll(s).mapNotNull { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } }.toList()

    private fun num(m: MatchResult): Num {
        val raw = m.value.substring(0, m.value.length - m.groupValues[1].length)
        return Num(if (THOUSANDS.matches(raw)) raw.replace(",", "") else raw, m.groupValues[1].trim())
    }

    private fun numbers(s: String): List<Num> = NUMBER.findAll(s).map(::num).toList()

    /**
     * Numbers counted as facts in [s]: decimal numbers with orders of magnitude, units, or currency symbols, integers with three or more digits.
     * Integers without units within two digits are counted, numbered, or ranked, and do not count.
     */
    private fun valueNumbers(s: String, known: Set<String>): List<Num> = NUMBER.findAll(s).mapNotNull { m ->
        val n = num(m)
        if (n.scaled != null && n.scaled in known) return@mapNotNull null
        val after = s.substring(m.range.last + 1, minOf(s.length, m.range.last + 9))
        val unit = n.magnitude.isNotEmpty() || UNIT_AFTER.containsMatchIn(after) || CURRENCY_BEFORE.containsMatchIn(s.substring(0, m.range.first))
        val decimal = '.' in n.value
        val long = n.value.substringBefore('.').substringBefore(',').length >= 3
        n.takeIf { unit || decimal || long }
    }.toList()

    private fun components(s: String) = DIGITS.findAll(s).map { it.value.trimStart('0').ifEmpty { "0" } }.toList()

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
    private fun Char.isAsciiAlnum() = isAsciiLetter() || this in '0'..'9'

    /**
     * On the screen, whether the number from [start] to [end] (excludes) is a complete word: the preceding character cannot be an English letter or number; When followed by an English letter,
     * It can only end with a string of letters (unit, e.g., 128GB), and no numbers can be added. Hashes, URLs, and IDs like a3f899c do not count as numbers on the screen.
     * The decimal point and thousandth in the count do not affect it.
     */
    private fun wholeToken(s: String, start: Int, end: Int): Boolean {
        if (s.getOrNull(start - 1)?.isAsciiAlnum() == true) return false
        var i = end
        while (i < s.length && s[i].isAsciiLetter()) i++
        return i == end || i == s.length || s[i] !in '0'..'9'
    }

    /**
     * Which lines in [text] (according to line numbers in [[text]) match the facts in the answer: when showing excerpts to the verification model, these lines must be left ([EvidenceLedger.excerpt]). Not a verification rule.
     */
    fun hitLines(goal: String, answer: String, text: String, today: java.time.LocalDate? = null): Set<Int> {
        val r = check(goal, answer, listOf(text), today)
        val ok = r.claims.filter { it !in r.unmatched }
        if (ok.isEmpty()) return emptySet()
        val pieces = ok.filter { it.kind == Kind.Quote }.flatMap { q -> q.text.split(CUT).flatMap { it.split(PIECE_BREAK) } }.map(::norm).filter { it.length >= 2 }
        val raw = canon(text).lines()
        return raw.indices.filter { i ->
            val l = raw[i]
            if (l.isBlank() || l.startsWith(APP_HEADER)) return@filter false
            val line = lines(listOf(l)).single()
            pieces.any { it in line.text } || ok.any { c ->
                when (c.kind) {
                    Kind.Quote -> false
                    Kind.Number -> numbers(c.text).firstOrNull()?.let { n -> line.nums.any(n::matches) } == true
                    Kind.Date -> components(c.text).let { v -> v.isNotEmpty() && line.digits.windowed(v.size).any { it == v } } ||
                        components(c.text).drop(1).let { v -> v.size == 2 && line.digits.windowed(2).any { it == v } }
                    Kind.Token -> c.text.lowercase() in line.tokens
                }
            }
        }.toSet()
    }

    /** The complete number in a single line on the screen (see [wholeToken]). */
    private fun screenNumbers(s: String): List<Num> = NUMBER.findAll(s).mapNotNull { m ->
        val n = num(m)
        n.takeIf { wholeToken(s, m.range.first, m.range.first + m.value.length - m.groupValues[1].length) }
    }.toList()

    /** A complete string of numbers in a single line on the screen (used for dates). */
    private fun screenComponents(s: String) = DIGITS.findAll(s).filter { wholeToken(s, it.range.first, it.range.last + 1) }
        .map { it.value.trimStart('0').ifEmpty { "0" } }.toList()

    private class Line(val text: String, val nums: List<Num>, val digits: List<String>, val tokens: Set<String>)

    private val ALNUM_RUN = Regex("[A-Za-z0-9]+")

    /** A string of English letters and numbers in a line (used for numbering, case-insensitive). */
    private fun alnumRuns(s: String) = ALNUM_RUN.findAll(s).map { it.value.lowercase() }.toSet()

    /**
     * [s] The numbers inserted inside English letters (numbers are not complete words, see [wholeToken]), and the text replaced with equal spaces of equal length:
     * The entire number is checked as a value, and the digits inside are no longer counted.
     */
    private fun idTokens(s: String): Pair<List<String>, String> {
        val ids = NUMBER.findAll(s).filterNot { m -> wholeToken(s, m.range.first, m.range.first + m.value.length - m.groupValues[1].length) }
            .mapNotNull { m ->
                var a = m.range.first
                var b = m.range.last + 1
                while (a > 0 && s[a - 1].isAsciiAlnum()) a--
                while (b < s.length && s[b].isAsciiAlnum()) b++
                a until b
            }.distinct().toList()
        var t = s
        ids.forEach { r -> t = t.replaceRange(r, " ".repeat(r.last - r.first + 1)) }
        return ids.map { s.substring(it) } to t
    }

    private fun lines(screens: List<String>) = screens.flatMap { canon(it).lines() }
        .filter { it.isNotBlank() && !it.startsWith(APP_HEADER) }.map { Line(norm(it), screenNumbers(it), screenComponents(it), alnumRuns(it)) }

    /** At least one line in the citation (possibly spanning several lines) can be found on a certain line on the screen. */
    fun quoteInReads(quote: String, screens: List<String>): Boolean {
        val ls = lines(screens)
        return canon(quote).lines().map(::norm).filter { it.length >= 2 }.any { q -> ls.any { q in it.text } }
    }

    /** Returns true if true, false if not; Returns null when the answer contains nothing to verify. */
    fun found(goal: String, answer: String, screens: List<String>): Boolean? = check(goal, answer, screens).found

    /** Corresponding days: today, tomorrow, the day after, yesterday, Week X / Week X. */
    private val RELATIVE_DAY = Regex("\u4eca\u5929|\u4eca\u65e5|\u660e\u5929|\u660e\u65e5|\u540e\u5929|\u6628\u5929|\u6628\u65e5|(?:\u5468|\u661f\u671f|\u793c\u62dc)([\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u65e5\u5929])")
    private val WEEKDAY_CHARS = "\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u65e5"
    /** The range of weeks X converted to specific dates: from yesterday to one week later. */
    private const val WEEK_AHEAD = 7L

    /** [word] Dates converted by [[today] (week X may have two dates between yesterday and one week later). */
    private fun resolve(word: MatchResult, today: java.time.LocalDate): List<java.time.LocalDate> = when (word.value) {
        "Today", "Today" -> listOf(today)
        "Tomorrow", "The next day" -> listOf(today.plusDays(1))
        "The day after tomorrow" -> listOf(today.plusDays(2))
        "Yesterday", "Yesterday" -> listOf(today.minusDays(1))
        else -> {
            val c = word.groupValues[1].replace("Heaven", "Day")
            val dow = java.time.DayOfWeek.of(WEEKDAY_CHARS.indexOf(c) + 1)
            (-1L..WEEK_AHEAD).map(today::plusDays).filter { it.dayOfWeek == dow }
        }
    }

    /** Year, month, and day in date notation; Only the year and month or time are null. */
    private fun dateParts(d: String): Triple<Int?, Int, Int>? {
        if (':' in d) return null
        val c = DIGITS.findAll(d).map { it.value.toInt() }.toList()
        return when {
            c.size == 3 && c[0] >= 1000 -> Triple(c[0], c[1], c[2])
            c.size == 2 && !Regex("^\\d{4}").containsMatchIn(d.trim()) -> Triple(null, c[0], c[1])
            else -> null
        }
    }

    /**
     * The date the clock can testify: if a line in the title or evidence says "tomorrow" or "Tuesday," converted by [today],
     * When the answer body (other than quotations and "basis:") is written on a specific date, the clock shall bear witness. Relative statements that only appear in the answers prove nothing; Times, dates in quotes,
     * The dates in the records (answered as read from the page) are not confirmed by the clock.
     */
    private fun clockDates(body: String, basis: String, said: List<String>, today: java.time.LocalDate?): Set<String> {
        today ?: return emptySet()
        val meant = said.flatMap { t -> RELATIVE_DAY.findAll(t).flatMap { resolve(it, today) }.toList() }.toSet()
        if (meant.isEmpty()) return emptySet()
        val plain = QUOTED.replace(body) { " ".repeat(it.value.length) }
        val quotedOrRead = quotes(body).joinToString("\n") + "\n" + basis
        return plain.lines().flatMap { DATE.findAll(it).toList() }.mapNotNull { m ->
            val text = m.value.trim()
            val (y, mo, d) = dateParts(text) ?: return@mapNotNull null
            if (DATE.findAll(quotedOrRead).any { it.value.trim() == text }) return@mapNotNull null
            text.takeIf { meant.any { it.monthValue == mo && it.dayOfMonth == d && (y == null || it.year == y) } }
        }.toSet()
    }

    private const val NUM_TOKEN = "(\\d+(?:,\\d{3})*(?:\\.\\d+)?)"
    /** An operand: can include a currency symbol, a following unit (letters, °C, °, %), and the source in parentheses ("399 (product page)"). */
    private const val OPERAND = "([\u00a5$\u20ac\u00a3]?)\\s*$NUM_TOKEN\\s*([\\p{L}\u2103\u00b0%]{0,4})\\s*(?:[(\uff08][^()\uff08\uff09\\n]{1,20}[)\uff09])?\\s*"
    /**
     * The one-step operation specified in the answer: a operator b = c (or ≈ c, = approximately c); The operator is + - − × * ÷ /. When c is followed by %, the results of ÷ and / are percentaged.
     */
    private val EXPRESSION = Regex(
        OPERAND + "([+\\-\u2212\u00d7*\u00f7/])\\s*" + OPERAND + "(=|\u2248)\\s*(\u7ea6|\u2248)?\\s*([\u00a5$\u20ac\u00a3]?)\\s*$NUM_TOKEN(\\s*%)?\\s*([\\p{L}\u2103\u00b0]{0,4})",
    )

    /** A standard unit: dimensions and multiples converted to base units. */
    private class Unit(val dimension: String, val factor: java.math.BigDecimal)

    /**
     * Standard unit synonyms and conversions (closed table, no further guesses): kilometer/kilometer/km, meter/m, yuan/yuan/yuan/yuan/¥/RMB/RMB, gram/g, kilogram/kg/kg,
     * Hours/h, minutes/min, %/percent. The longest form is first recognized.
     */
    private val UNITS: List<Pair<String, Unit>> = listOf(
        "kilometers" to Unit("length", java.math.BigDecimal(1000)), "kilometers" to Unit("length", java.math.BigDecimal(1000)), "km" to Unit("length", java.math.BigDecimal(1000)),
        "meters" to Unit("length", java.math.BigDecimal.ONE), "m" to Unit("length", java.math.BigDecimal.ONE),
        "Renminbi" to Unit("cny", java.math.BigDecimal.ONE), "RMB" to Unit("cny", java.math.BigDecimal.ONE), "Yuan" to Unit("cny", java.math.BigDecimal.ONE),
        "Block" to Unit("cny", java.math.BigDecimal.ONE), "¥" to Unit("cny", java.math.BigDecimal.ONE),
        "kilograms" to Unit("mass", java.math.BigDecimal(1000)), "Kilograms" to Unit("mass", java.math.BigDecimal(1000)), "kg" to Unit("mass", java.math.BigDecimal(1000)),
        "Grams" to Unit("mass", java.math.BigDecimal.ONE), "g" to Unit("mass", java.math.BigDecimal.ONE),
        "Hours" to Unit("time", java.math.BigDecimal(3600)), "h" to Unit("time", java.math.BigDecimal(3600)),
        "minutes" to Unit("time", java.math.BigDecimal(60)), "min" to Unit("time", java.math.BigDecimal(60)),
        "Percent" to Unit("percent", java.math.BigDecimal.ONE), "%" to Unit("percent", java.math.BigDecimal.ONE),
    ).sortedByDescending { it.first.length }

    /** The standard unit recognized in the currency symbol and the character following the number; Cannot recognize as null (counted as unwritten units). */
    private fun unitOf(before: String, after: String): Unit? =
        UNITS.firstOrNull { (k, _) -> before == k }?.second ?: UNITS.firstOrNull { (k, _) -> after.startsWith(k, ignoreCase = k.all { it.isAsciiLetter() }) && !after.drop(k.length).take(1).any { it.isAsciiLetter() } }?.second

    /** Units of operands in formulas: some in tables use standard units; Write what isn't in the table (dollar sign, mile, ......) Each is considered a kind of scale, only of its own kind. */
    private fun operandUnit(before: String, after: String): Unit? =
        unitOf(before, after) ?: (before + after.trim()).takeIf { it.isNotBlank() }?.let { Unit("other:" + it.lowercase(), java.math.BigDecimal.ONE) }
    /** A sign immediately before a number, explicitly stated to be a divisor. */
    private val APPROX_BEFORE = Regex("(?:\u7ea6|\u2248)\\s*[\u00a5$\u20ac\u00a3]?\\s*$")

    /**
     * [x] is the result of rounding [[d]: if not a divisor, only the last digit written by [x] is recognized as a whole (integers must be equal, decimals rounded to decimal places);
     * When explicitly stated as a divisor (approximate, ≈), the final zero is also considered accurate (900 is taken to the hundreds place), and the relative error does not exceed [MAX_ROUND_ERROR].
     */
    private fun roundsTo(x: java.math.BigDecimal, d: java.math.BigDecimal, approx: Boolean): Boolean {
        val diff = (x - d).abs()
        if (diff.signum() == 0) return true
        val power = when {
            x.scale() > 0 -> -x.scale()
            approx -> minOf(-x.stripTrailingZeros().scale(), MAX_ROUND_POWER).coerceAtLeast(0)
            else -> 0
        }
        val half = java.math.BigDecimal.ONE.scaleByPowerOfTen(power).divide(java.math.BigDecimal(2))
        if (diff > half) return false
        return !approx || (d.signum() != 0 && diff.divide(d.abs(), java.math.MathContext.DECIMAL64) <= MAX_ROUND_ERROR)
    }

    private const val MAX_ROUND_POWER = 6
    private val MAX_ROUND_ERROR = java.math.BigDecimal("0.05")
    private val HUNDRED = java.math.BigDecimal(100)

    private fun plainValue(s: String) = s.replace(",", "").toBigDecimalOrNull()

    /**
     * The answer clearly states the formula, and the result where both operands match in the evidence ("6363−5464=899"): the return result is written (the exact way the number is written in the answer).
     * [grounded] Determine whether a number matches the evidence (excluding the numbers in the question).
     */
    private fun computed(body: String, grounded: (String) -> Boolean): Set<String> = body.lines().flatMap { EXPRESSION.findAll(it).toList() }.mapNotNull { m ->
        val g = m.groupValues
        val (aCur, aRaw, aUnit, op) = listOf(g[1], g[2], g[3], g[4])
        val (bCur, bRaw, bUnit, eq) = listOf(g[5], g[6], g[7], g[8])
        val (approxWord, cCur, cRaw, pct) = listOf(g[9], g[10], g[11], g[12])
        val cUnitText = g[13]
        if (!grounded(aRaw) || !grounded(bRaw)) return@mapNotNull null
        var a = plainValue(aRaw) ?: return@mapNotNull null
        var b = plainValue(bRaw) ?: return@mapNotNull null
        var c = plainValue(cRaw) ?: return@mapNotNull null
        val mc = java.math.MathContext.DECIMAL64
        // Addition and subtraction must be the same dimension: if the unit is written, convert it to standard units (kilometers and kilometers are the same thing, but kilometers and meters differ by 1000 times); Expressions with different dimensions do not count
        if (op in setOf("+", "-", "−")) {
            val ua = operandUnit(aCur, aUnit)
            val ub = operandUnit(bCur, bUnit)
            val uc = unitOf(cCur, if (pct.isNotBlank()) "%" else cUnitText)
            val units = listOfNotNull(ua, ub, uc)
            if (units.map { it.dimension }.distinct().size > 1) return@mapNotNull null
            val base = ua ?: ub ?: uc
            if (base != null) {
                a = a * (ua ?: base).factor; b = b * (ub ?: base).factor
                c = c * (uc ?: ua ?: base).factor
            }
        }
        val r = when (op) {
            "+" -> a + b
            "-", "−" -> a - b
            "×", "*" -> a * b
            else -> if (b.signum() == 0) return@mapNotNull null else a.divide(b, mc)
        }
        val result = if (pct.isNotBlank() && (op == "÷" || op == "/")) r * HUNDRED else r
        val approx = eq == "≈" || approxWord.isNotEmpty()
        cRaw.replace(",", "").takeIf { roundsTo(c, result, approx) }
    }.toSet()

    /** A letter of the substitute number in the quote ("Today +N"). */
    private val PLACEHOLDER = Regex("(?<![A-Za-z])[A-Za-z](?![A-Za-z])")

    /**
     * The quotation [q] refers to answering your own writing: there are letters that substitute for numbers, and after replacing the letters with numbers, it is exactly the same as the response to a passage written in the main text (outside quotation marks) ("Today +N" versus "Today +2,271").
     */
    private fun template(q: String, plain: String): Boolean {
        if (!PLACEHOLDER.containsMatchIn(q)) return false
        val pattern = q.trim().split(Regex("\\s+")).joinToString("\\s*") { w ->
            PLACEHOLDER.split(w).joinToString("\\d+(?:[.,]\\d+)*") { Regex.escape(it) }
        }
        return Regex(pattern).containsMatchIn(plain)
    }

    private val EMPHASIS = Regex("\\*\\*|__|`")
    /** List notation at the beginning of the line (1, 2, 3) (1) - * •). */
    private val LIST_MARK = Regex("^[ \\t]*(?:\\(?\\d{1,3}[.\u3001)\uff09:\uff1a]|\uff08\\d{1,3}\uff09|[\u2460-\u2473]|[-*\u2022\u00b7])[ \\t]*")
    /** The value of the "Tag: Value" in the list. */
    private val LABEL_VALUE = Regex("^[^:\uff1a]{1,12}[:\uff1a]\\s*(.+)$")
    /** Each entry should have at least a few characters (single words and punctuation can be found on every screen, and cannot be used to fill in the numbers). */
    private const val MIN_ITEM = 2

    fun check(goal: String, answer: String, screens: List<String>, today: java.time.LocalDate? = null): Result {
        val a = canon(answer)
        val entries = screens.map { lines(listOf(it)) }
        val ls = entries.flatten()
        val g = canon(goal)
        val goalNums = numbers(g).map { it.value }.toSet()
        // Value ratio of numbers in the problem (1000.0 and 1000 are the same number)
        val goalValues = numbers(g).mapNotNull { it.scaled }.toSet()
        val goalText = norm(g)
        val at = EVIDENCE.find(a)
        val basis = at?.let { a.substring(it.range.last + 1) }.orEmpty()
        val body = at?.let { a.substring(0, it.range.first) } ?: a

        fun numOnScreen(n: Num) = ls.any { l -> l.nums.any(n::matches) }
        /** [q] In [where] lines: the entire paragraph is on a certain line, or each paragraph separated by punctuation and spaces is on a specific line (the number is proportional to the whole number). */
        fun textIn(q: String, where: List<Line>): Boolean {
            val t = norm(q)
            if (t.isEmpty() || where.any { t in it.text }) return true
            val pieces = q.split(PIECE_BREAK).map(::norm).filter(String::isNotEmpty)
            // The serial number at the beginning of the line ("5 Spirited Away") and the number inserted inside the letters (AQ3A) are not numbers and should not be compared to others
            return pieces.size > 1 && pieces.all { p -> where.any { p in it.text } } &&
                screenNumbers(ORDINAL.replace(q.trim(), " ")).all { n -> where.any { l -> l.nums.any(n::matches) } }
        }
        /** The quote is in a certain material: by ... The separate sections align and are in the same place. */
        fun quoteFound(q: String): Boolean {
            val parts = q.split(CUT).filter { norm(it).isNotEmpty() }.ifEmpty { listOf(q) }
            return entries.any { e -> parts.all { textIn(it, e) } }
        }
        fun dateOnScreen(d: String): Boolean {
            val c = components(d)
            val variants = listOfNotNull(c, c.takeIf { it.size == 3 && it[0].length == 4 }?.drop(1))
            return variants.any { v -> ls.any { l -> l.digits.windowed(v.size).any { it == v } } }
        }

        // Value taken line by line: the line of the answer is not joined with the next line, and the list number at the beginning of the line is removed by row
        fun values(line: String): List<Claim> {
            val dates = DATE.findAll(line).map { it.value }.filter { d -> components(d).any { it !in goalNums } }.toList()
            val (ids, plain) = idTokens(ORDINAL.replace(DATE.replace(line, " "), " "))
            return dates.map { Claim(Kind.Date, it.trim()) } + ids.filter { norm(it) !in goalText }.map { Claim(Kind.Token, it) } +
                valueNumbers(plain, goalValues).map { Claim(Kind.Number, it.value + it.magnitude) }
        }
        val plainBody = QUOTED.replace(body, " ")
        val bodyQuotes = quotes(body).filter { norm(it).length >= 2 && norm(it) !in goalText && !template(it, plainBody) }
        val basisQuotes = quotes(basis).filter { norm(it).length >= 2 }
        val bodyLines = body.lines().map { it.replace(EMPHASIS, "") }
        val lineClaims = bodyLines.map(::values)
        val claims = (bodyQuotes.map { Claim(Kind.Quote, it) } + lineClaims.flatten() + basisQuotes.map { Claim(Kind.Quote, it) }).distinct()

        // The evidence contains the words "tomorrow" and "Tuesday": the title, every line in the evidence
        val byClock = clockDates(body, basis, listOf(g) + ls.map { it.text }, today)
        fun matched(c: Claim) = when (c.kind) {
            Kind.Quote -> quoteFound(c.text)
            Kind.Number -> numbers(c.text).firstOrNull()?.let(::numOnScreen) ?: false
            Kind.Date -> dateOnScreen(c.text) || c.text in byClock
            Kind.Token -> ls.any { c.text.lowercase() in it.tokens }
        }
        // Numbers matching the evidence (numbers in the question do not count: the results calculated by the numbers given in the question must still be read on the screen)
        fun grounded(n: Num) = (n.scaled == null || n.scaled !in goalValues) && numOnScreen(n)
        fun groundedRaw(raw: String) = numbers(raw).firstOrNull()?.let(::grounded) == true
        val known = a.lines().flatMap { numbers(ORDINAL.replace(DATE.replace(it, " "), " ")) }.filter(::grounded).mapNotNull { it.scaled?.toBigDecimalOrNull() }
        // Write the result of the equation, and clearly say it is an approximate number (approximate, ≈), rounded to the precision of the written number equals a certain matching number
        val derivedNums = computed(body, ::groundedRaw) + body.lines().flatMap { line ->
            NUMBER.findAll(line).mapNotNull { m ->
                val n = num(m)
                val x = n.scaled?.toBigDecimalOrNull() ?: return@mapNotNull null
                if (!APPROX_BEFORE.containsMatchIn(line.substring(0, m.range.first))) return@mapNotNull null
                (n.value + n.magnitude).takeIf { known.any { roundsTo(x, it, approx = true) } }
            }.toList()
        }
        val unmatched = claims.filterNot { matched(it) || (it.kind == Kind.Number && it.text in derivedNums) }

        // Words other than the quoted text only help locate (matching the previous one is enough); if it doesn't match, it is not rejected
        val basisNorm = norm(basis)
        val fragments = QUOTED.replace(basis, " ").split(FRAGMENT_BREAK).map(::norm).filter { it.length >= MIN_FRAGMENT }
        val located = (basisQuotes.isNotEmpty() && basisQuotes.all(::quoteFound)) || fragments.any { f -> ls.any { f in it.text } } ||
            ls.any { it.text.length >= MIN_LINE_IN_BASIS && it.text in basisNorm }

        val quoteMatched = claims.any { it.kind == Kind.Quote && it !in unmatched }
        val found = when {
            unmatched.isNotEmpty() -> false
            quoteMatched || located -> true
            // No citations, no fixed evidence: only numbers match, numbers might just happen to appear on screen, and relying solely on them doesn't count as matches
            else -> null
        }

        // Documentable entries: lines in answers that match the facts (lines with identical content count only once), and lists without values where entire paragraphs are on a single line;
        // Take the larger one among the different facts compared to the one above
        val okClaims = claims.filter { it !in unmatched }.toSet()
        val rows = mutableSetOf<String>()
        val bare = mutableSetOf<String>()
        bodyLines.forEachIndexed { i, raw ->
            val key = norm(raw)
            if (key.isEmpty()) return@forEachIndexed
            val inLine = lineClaims[i] + quotes(raw).map { Claim(Kind.Quote, it) }
            if (inLine.any { it in okClaims }) { rows += key; return@forEachIndexed }
            if (inLine.isNotEmpty() || !LIST_MARK.containsMatchIn(raw)) return@forEachIndexed
            val item = raw.replace(LIST_MARK, "").trim().let { t -> LABEL_VALUE.find(t)?.groupValues?.get(1) ?: t }
            if (norm(item).length >= MIN_ITEM && norm(item) !in goalText && textIn(item, ls)) bare += norm(item)
        }
        val okInBody = (bodyQuotes.map { Claim(Kind.Quote, it) } + lineClaims.flatten()).filter { it in okClaims }.toSet()
        val items = maxOf(rows.size, okInBody.size) + bare.size
        return Result(found, claims, unmatched, anchored = located || claims.size > unmatched.size, located = located, items = items)
    }
}
