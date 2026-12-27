package com.wangzan101.ultronpro.core.frontdesk

/**
 * The verification of the user's original words in the frontend tool is provided by the entry point (chat page, call). The passage given by the front desk is only for verification: which sentence the user has said directly,
 * The backend is handed over to the entire sentence—extracting clips can't change the user's meaning ('Don't delete those photos' is still the whole sentence).
 * There are several tasks in one sentence, but only one task is assigned: the backend gets the whole sentence and completes everything in order (see [DeskToolExecutor] plagiarism check).
 * "Which sentence does it fall into" uniformly judged by [matches]: When the front desk rephrases, if the writing style is changed (number notation, omission of a few words, punctuation, language variants), it is also accepted.
 */
interface DeskWords {
    /** [fragment] Returns the entire sentence that the user has said (this round or before); Mismatch is null. Used for assigning orders, adding words, and answering questions. */
    fun said(fragment: String): String?

    /** Only the user's current round statement: [fragment] returns the entire sentence if it falls into that round; otherwise, it is null. Cancel usage: Pause a task only if the user wants to stop it at that moment. */
    fun saidNow(fragment: String): String?

    companion object {
        /** This round wasn't something the user spoke up (the front desk said report): they refused to say anything, and the user's old words couldn't be used to assign orders, fill up the conversation, answer, or cancel. */
        val None: DeskWords = object : DeskWords {
            override fun said(fragment: String): String? = null
            override fun saidNow(fragment: String): String? = null
        }

        /** In the retelling, at least this large proportion of adjacent words must appear in the user's sentence for it to be considered the sentence. */
        const val MIN_SHARED = 0.6

        /**
         * Is the [fragment] given by the front end a paraphrase of the user's [sentence]: both sides first [normalize], which is a direct calculation of the substring; Otherwise, look at the two adjacent words in the retelling
         * (Character duple) appears in the original sentence to a certain proportion that is no less than [MIN_SHARED].
         * The front end (especially real-time speech models) listens to the sound, not the transcription; when recapping, numerical spelling, omitted words, and minor word order adjustments are common;
         * If you add a large paragraph of words to the original sentence that wasn't in the original sentence, or say something completely different, the proportion won't increase.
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
         * Normalization for verification: unified lowercase, leaving only letters and numbers (including CJK ideograms), and unifying all numerals into Arabic numerals
         * (Full-width numbers, Chinese numerals "seven", "twelve", "two", "105").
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

        private const val CN_DIGITS = "\u96f6\u3007\u4e00\u4e8c\u4e24\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d"
        private const val CN_UNITS = "\u5341\u767e\u5343\u4e07\u4ebf"

        private fun cnDigit(c: Char): Int = when (c) {
            '\u96f6', '\u3007' -> 0
            '\u4e24' -> 2
            else -> "\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d".indexOf(c) + 1
        }

        /** A continuous Chinese numeric character: non-unital ones are converted bitwise ("2026" →2026), while units with units are calculated by bitwise ("105"→105). */
        private fun chineseNumber(run: CharSequence): String {
            if (run.none { it in CN_UNITS }) return run.map { cnDigit(it) }.joinToString("")
            // A single large unit (the 'ten thousand' in 'wan') is not a number; leave it as is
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
