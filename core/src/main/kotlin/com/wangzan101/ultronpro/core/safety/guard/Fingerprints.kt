package com.wangzan101.ultronpro.core.safety.guard

import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Screen reading, image viewing, and diagnostic screens are examples: guards repeat by tool, not by parameter. */
internal val DIAGNOSTIC_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Screenshot, Verb.Describe, Verb.Diagnose, Verb.ViewPastScreens)
/** Read-only but not page viewing: when the page remains unchanged, it is repeatedly read by [OperationGuards.read]. */
internal val PAGE_READ_VERBS = DIAGNOSTIC_VERBS + setOf(Verb.ReadPage, Verb.EvaluateJs, Verb.SiteCommand)

/** Fingerprint of the tool result (excluding screen reading numbers that are changed each time). */
internal fun resultFingerprint(content: JsonObject): Long {
    val text = JsonObject(content - "snapshotId" - "guard" - "advice").toString()
    var h = -0x340d631b7bdddcdbL
    for (b in text.toByteArray(Charsets.UTF_8)) h = (h xor (b.toLong() and 0xff)) * 0x100000001b3L
    return h
}

/** Screen fingerprint: 64-bit FNV-1a of element list text. The plain text model doesn't take screenshots but can still tell 'the image hasn't changed.' */
internal fun elementsHash(elements: JsonArray?): Long? {
    elements ?: return null
    // No numbering: When stable numbering is enabled, elements with the same name that repeat on the same screen are renumbered each time, so it shouldn't be treated as a screen swap
    val text = JsonArray(elements.map { e -> (e as? JsonObject)?.let { JsonObject(it - "ref") } ?: e }).toString()
    var h = -0x340d631b7bdddcdbL
    for (b in text.toByteArray(Charsets.UTF_8)) {
        h = (h xor (b.toLong() and 0xff)) * 0x100000001b3L
    }
    return h
}
