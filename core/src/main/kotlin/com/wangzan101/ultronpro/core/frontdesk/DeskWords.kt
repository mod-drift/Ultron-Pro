package com.wangzan101.ultronpro.core.frontdesk

/**
 * Users in front-end tools(words)Checks,From the entrance(Chat Page、Phone)Here.。The part from the front desk is only for checking.:Which line did the user say?,
 * That's the whole line that was handed over to the backstage.——The clips don't change the user's meaning.(「Don't delete those photos.」Quote「Remove those photos.」I'll give you the whole thing.)。
 * There's only one mission left in one sentence.:Backstage, get the whole line.,It's all in order.(See [DeskToolExecutor] & Reconsideration)。
 * 「In which line?」Unique [matches] Judgement:The front desk recapitulated.(Numbering、A few words omitted、Punctuation、Language variant)I'll admit it.。
 */
interface DeskWords {
    /** [fragment] Which line did the user say?(This round or before.),Return the whole sentence;I'm not. null。Pier、Complementary、Answer the question.。 */
    fun said(fragment: String): String?

    /** Only the user said it.:[fragment] And then you'll return the whole sentence in the next round.,Otherwise, null。Cancel:Stop a task. The user has to stop right now.。 */
    fun saidNow(fragment: String): String?

    companion object {
        /** This round is not a user's mouth.(The receptionist said report.):I don't know what to say.,The old user's words are not for the bill.、Complementary、Answer or cancel。 */
        val None: DeskWords = object : DeskWords {
            override fun said(fragment: String): String? = null
            override fun saidNow(fragment: String): String? = null
        }

        /** At least that much of the next word in the recaps is going to appear in the user's sentence.,That's what I'm talking about.。 */
        const val MIN_SHARED = 0.6

        /**
         * From the front desk. [fragment] Is this a restatement of the user? [sentence]:Two sides first. [normalize],It's a sub-serial.;Otherwise, we'll repeat the two words.
         * (Character binary group)What percentage of the original sentence was there?,No less than [MIN_SHARED] Even if...。
         * Front desk.(Especially real-time voice models.)It's a sound.、Not the transcrib.,Numbering when Repeating、omitted Words、Small sequence adjustments are common.;
         * I'm gonna add a big word to the original sentence.、Or something else.,The ratio is not up.。
         */
        fun matches(sentence: String, fragment: String): Boolean {
            val f = normalize(fragment)
            val s = normalize(sentence)
            if (f.isEmpty() || s.isEmpty()) return false
            if (f in s) return true
            if (f.length < 2 || s.length < 2) return false
            val grams = s.windowed(2).toHashSet()
            val asked = f.windowed(2)
            return asked.count { it in grams } >= asked.size * MIN_SHARED
        }

        /**
         * Harmonization of reconciliations:Unified lowercase,Leave letters and numbers only(Ham CJK Organisation),The numbers in the various writings are unified into Arabic numerals.
         * (Full-angle number、Chinese numerals「VII」「XII」「Two.」「105.」)。
         */
        fun normalize(text: String): String {
            val out = StringBuilder(text.length)
            val run = StringBuilder()
            fun flush() {
                if (run.isNotEmpty()) out.append(chineseNumber(run))
                run.setLength(0)
            }
            for (c in text.lowercase()) {
                when {
                    c in CN_DIGITS || c in CN_UNITS -> run.append(c)
                    c.isDigit() -> { flush(); out.append('0' + c.digitToInt()) }
                    c.isLetterOrDigit() -> { flush(); out.append(c) }
                    else -> flush()
                }
            }
            flush()
            return out.toString()
        }

        private const val CN_DIGITS = "nil〇One, two, two, three, four, five, six, seven, eight, nine."
        private const val CN_UNITS = "One billion dollars."

        private fun cnDigit(c: Char): Int = when (c) {
            '\u96f6', '\u3007' -> 0
            '\u4e24' -> 2
            else -> "One, two, three, four, five, six, seven, eight, nine.".indexOf(c) + 1
        }

        /** A Chinese-language numeric text.:Ununited Swap(「Two hundred twenty-six.」→2026),Unit by bit(「105.」→105)。 */
        private fun chineseNumber(run: CharSequence): String {
            if (run.none { it in CN_UNITS }) return run.map { cnDigit(it) }.joinToString("")
            // One large unit.(「What if...」It's...「Thousand」)Not counting.,Stay as you are.
            if (run.length == 1 && run[0] != '\u5341') return run.toString()
            var total = 0L
            var section = 0L
            var number = 0L
            for (c in run) {
                when (c) {
                    '\u5341' -> { section += (if (number == 0L) 1 else number) * 10; number = 0 }
                    '\u767e' -> { section += number * 100; number = 0 }
                    '\u5343' -> { section += number * 1000; number = 0 }
                    '\u4e07' -> { total += (section + number) * 10_000; section = 0; number = 0 }
                    '\u4ebf' -> { total = (total + section + number) * 100_000_000; section = 0; number = 0 }
                    else -> number = cnDigit(c).toLong()
                }
            }
            return (total + section + number).toString()
        }
    }
}
