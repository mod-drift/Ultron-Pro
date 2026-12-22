package com.wangzan101.ultronpro.chat.ui

/**
 * The answers and evidence text on the result card are only taken from here. The new answer does not have a basis section (the source is found by the code from the evidence ledger, see [SourceScreen]);
 * The old runbook, the model in the dialogue file, is written at the end of the page. The paragraph is broken down as it was. [evidence] is used directly.
 */
fun answerParts(answer: String, evidence: String? = null): Pair<String, String?> =
    evidence?.trim()?.takeIf { it.isNotEmpty() }?.let { answer.trim() to it } ?: splitEvidence(answer)

/** The "local" on the page screen in the running log is written as "web site." <Domain Name>」。 */
internal const val SITE_PREFIX = "Website "

/**
 * The answer is broken down into "conclusions" and "basis." In the old logs, in the dialogue document, the last line of the answer starts with "ground:"
 * The model is not necessarily done, so it is recognized that the evidence / source and the subsequent writing at the end of the sentence are all based on the basis of the following.
 * If you don’t recognize it, the entire paragraph will be the conclusion, so don’t put “source” below the answer.
 */
fun splitEvidence(answer: String): Pair<String, String?> {
    val m = EVIDENCE.find(answer) ?: return answer.trim() to null
    val evidence = answer.substring(m.range.last + 1).trim()
    val main = answer.substring(0, m.range.first + m.groupValues[1].length).trim()
    if (evidence.isEmpty() || main.isEmpty()) return answer.trim() to null
    return main to evidence
}

// #, - etc. with markdown prefix after the point at the beginning or end of the sentence
private val EVIDENCE = Regex("""[\s*#>-] KK5KT\**(?: according to the |Evidence Source)\**8KT*[: \**]""")
