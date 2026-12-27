package com.wangzan101.ultronpro.voice.ondevice

/**
 * Writes Arabic-script Uyghur recognition output in the Latin script (ULY) for the Latin interface,
 * using the same rules as the interface translation (`tools/uyghur/ug_latn.py`); other text stays.
 */
object UyghurSpeechText {
    /** Look-alike Arabic letters other keyboards produce, mapped to the Uyghur ones the models were trained on. */
    private val lookAlikes = mapOf('\u06cc' to '\u064a', '\u06a9' to '\u0643', '\u0647' to '\u06be', '\u06c1' to '\u06be', '\u06c0' to '\u06d5', '\u0629' to '\u06d5')

    private val latin = mapOf(
        '\u0627' to "a", '\u06d5' to "e", '\u0628' to "b", '\u067e' to "p", '\u062a' to "t", '\u062c' to "j", '\u0686' to "ch", '\u062e' to "x", '\u062f' to "d", '\u0631' to "r",
        '\u0632' to "z", '\u0698' to "zh", '\u0633' to "s", '\u0634' to "sh", '\u063a' to "gh", '\u0641' to "f", '\u0642' to "q", '\u0643' to "k", '\u06af' to "g", '\u06ad' to "ng",
        '\u0644' to "l", '\u0645' to "m", '\u0646' to "n", '\u06be' to "h", '\u0648' to "o", '\u06c7' to "u", '\u06c6' to "ö", '\u06c8' to "ü", '\u06cb' to "w", '\u06d0' to "ë",
        '\u0649' to "i", '\u064a' to "y", '\u060c' to ",", '\u061b' to ";", '\u061f' to "?",
    )
    /** Letter pairs that would read as one Latin digraph when written next to each other; an apostrophe keeps them apart. */
    private val split = setOf("n" to "g", "n" to "gh", "s" to "h", "z" to "h", "g" to "h", "c" to "h")

    /** Arabic-script Uyghur written in the Latin script (ULY); other text stays. The first letter is a capital. */
    fun toLatin(text: String): String {
        val out = StringBuilder()
        var last: String? = null
        for (raw in text) {
            val ch = lookAlikes[raw] ?: raw
            when {
                // the hamza seat is silent at the start of a word and marks a break inside one
                ch == '\u0626' -> if (last != null) out.append('\'')
                ch in latin -> {
                    val cur = latin.getValue(ch)
                    if (last != null && (last to cur) in split) out.append('\'')
                    out.append(cur)
                    last = cur.takeIf { it.first().isLetter() }
                    continue
                }
                else -> { out.append(raw); last = null }
            }
        }
        val first = out.indexOfFirst { it.isLetter() }
        if (first >= 0) out.setCharAt(first, out[first].uppercaseChar())
        return out.toString()
    }
}
