package com.wangzan101.ultronpro.chat.ui

/**
 * The answers and text on the result card are taken only from here. The new answer lacks a substance paragraph (source code can be found in the evidence ledger, see [SourceScreen]);
 * The old runtime records and dialogue files still have the model write itself in the "Basis:" section at the end, and I have taken it out as before. [evidence] Once given, use it directly.
 */
fun answerParts(answer: String, evidence: String? = null): Pair<String, String?> =
    evidence?.trim()?.takeIf { it.isNotEmpty() }?.let { answer.trim() to it } ?: splitEvidence(answer)

/** In the runtime log, the "place" on the webpage screen is written as "website<Domain name>." */
internal const val SITE_PREFIX = "website "

/**
 * Break the answer into "conclusion" and "basis." In old runtime records and conversation files, the last line of the answer started with "Basis:";
 * The model does not necessarily follow the instructions, so it also recognizes "evidence/source" and the continuation at the end of the sentence; subsequent information counts as basis.
 * If you can't recognize it, the whole paragraph is a conclusion, and no "source" is placed below the answer.
 */
fun splitEvidence(answer: String): Pair<String, String?> {
    val m = EVIDENCE.find(answer) ?: return answer.trim() to null
    val evidence = answer.substring(m.range.last + 1).trim()
    val main = answer.substring(0, m.range.first + m.groupValues[1].length).trim()
    if (evidence.isEmpty() || main.isEmpty()) return answer.trim() to null
    return main to evidence
}

// After punctuation at the beginning or end of a paragraph, you can use markdown prefixes like **, #, -, etc
private val EVIDENCE = Regex("""(^|\n|[\u3002.!\uff01?\uff1f]\s*)[\s*#>\-]*\**(?:\u4f9d\u636e|\u8bc1\u636e|\u6765\u6e90|based on|evidence|source)\**\s*[:\uff1a]\**""", RegexOption.IGNORE_CASE)
