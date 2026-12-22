package com.wangzan101.ultronpro.core.screen.uistate

import kotlin.math.hypot

/**
 * [context] is the most recent element in the sequence of its history, with a name
 * Prevent buttons with the same name elsewhere from being mistakenly recognized after scrolling. [hint]: The name is the prompt/preset word of the input box (will rotate);
 * [inList]: The element is in the list container (list items will be reused, and the same position may be replaced by other items).
 */
data class ElementLocator(
    val role: String,
    val name: String,
    val resourceId: String?,
    val centerX: Int,
    val centerY: Int,
    val context: String?,
    val hint: Boolean = false,
    val inList: Boolean = false,
)

sealed interface Relocation {
    /** [index] is the index in the new list. */
    data class Found(val index: Int) : Relocation
    /** Still there, but the context has changed or moved too far. */
    data object Moved : Relocation
    /** There is no name and no resource ID, or there are several of the same one. */
    data object Ambiguous : Relocation
    /** It is no longer available in the new interface. */
    data object Gone : Relocation
}

/** Maximum center offset allowed when retrieving: this ratio of the short side of the screen. */
const val RELOCATE_MAX_SHIFT = 0.15

/** The "still in place" deviation limit: this is the proportion of the short edge of the screen. */
const val SAME_SPOT_SHIFT = 0.02

/**
 * After the number expires, find the unique corresponding to [previous] in [after]. It is found only if the same conditions are met: the type, name, and resource ID are the same.
 * And there is only this one in both the old list [before] and the new list; the context is the same; the center movement does not exceed the [RELOCATE_MAX_SHIFT] of the short side.
 *
 * When the entire page is not moving (see [stationary]), relax two points to deal with pages such as carousels and countdowns that only partially change:
 * - If the context changes but the element is still in place and is not in the list container (the list items will be reused), it will still be found;
 * - The name has changed, but the old and new resources have the same resource ID, the same type, it is still in place and it is the only one in place, and the only difference between the name and the name is numbers and spaces.
 *   The name "jumping 3" or the old name is the prefix (hint) for the input box rotation.
 *   The term "concerned" and "recommended" does not count as meaning, for example, "recognised payment".
 */
fun relocate(previous: ElementLocator, before: List<ElementLocator>, after: List<ElementLocator>, shortSide: Int): Relocation {
    if (previous.name.isBlank() && previous.resourceId.isNullOrBlank()) return Relocation.Ambiguous
    val spot = shortSide * SAME_SPOT_SHIFT
    val still by lazy { stationary(before, after, spot) }
    fun same(e: ElementLocator) = e.role == previous.role && e.name == previous.name && e.resourceId == previous.resourceId
    val candidates = after.withIndex().filter { same(it.value) }
    if (candidates.isEmpty()) {
        if (previous.resourceId.isNullOrBlank() || !still) return Relocation.Gone
        val inPlace = after.withIndex().filter { (_, e) ->
            e.role == previous.role && e.resourceId == previous.resourceId && shift(e, previous) <= spot
        }
        val found = inPlace.singleOrNull() ?: return Relocation.Gone
        val renamedAlike = previous.hint || stripDigits(found.value.name) == stripDigits(previous.name)
        return if (renamedAlike) Relocation.Found(found.index) else Relocation.Gone
    }
    if (candidates.size > 1 || before.count(::same) > 1) return Relocation.Ambiguous
    val (index, found) = candidates.single()
    val moved = shift(found, previous)
    if (moved > shortSide * RELOCATE_MAX_SHIFT) return Relocation.Moved
    if (found.context != previous.context && !(still && moved <= spot && !previous.inList)) return Relocation.Moved
    return Relocation.Found(index)
}

private fun stripDigits(s: String) = s.filterNot { it.isDigit() || it.isWhitespace() }

private fun shift(a: ElementLocator, b: ElementLocator) =
    hypot((a.centerX - b.centerX).toDouble(), (a.centerY - b.centerY).toDouble())

/**
 * The page as a whole has not moved: there are at least 2 famous elements that only appear before and after (there are very few page elements such as open-screen pages), and more than 80% of them are still in place.
 * Most of the elements are moved or disappeared when scrolling the list or changing pages, which is not satisfactory.
 */
internal fun stationary(before: List<ElementLocator>, after: List<ElementLocator>, spot: Double): Boolean {
    fun key(e: ElementLocator) = Triple(e.role, e.name, e.resourceId)
    val afterByKey = after.filter { it.name.isNotBlank() }.groupBy(::key)
    var shared = 0
    var inPlace = 0
    for ((k, list) in before.filter { it.name.isNotBlank() }.groupBy(::key)) {
        val a = afterByKey[k]?.singleOrNull() ?: continue
        if (list.size != 1) continue
        shared++
        if (shift(list[0], a) <= spot) inPlace++
    }
    return shared >= 2 && inPlace >= shared * 0.8
}

/** Read and write the input box. [read] Returns the actual text visible to the user (an empty string when displaying prompts), and null if it cannot be read (the password box and node are no longer there). */
interface TextField {
    fun read(): String?
    fun write(text: String): Boolean
    /** Retry changing channels when the readback is inconsistent after the first write; fields that do not have another channel will be rewritten in the original way by default. */
    fun retry(text: String): Boolean = write(text)
}

/** Remove all spaces before comparison: the input box may automatically add spaces to number groups. */
private fun normText(s: String) = s.filterNot { it.isWhitespace() }

/**
 * Read if the original hint + blank + target text is a misleading form.
 * It may be that the controls have the label and the text together, or the user body has already started with the label; it cannot be deleted or matched, and the caller should stop retrying and report UNKNOWN.
 */
fun ambiguousFieldReadback(shown: String, placeholder: String?, typing: String?): Boolean {
    val label = placeholder?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val wanted = typing?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val value = shown.trim()
    if (!value.startsWith(label) || !value.endsWith(wanted)) return false
    val separatorLength = value.length - label.length - wanted.length
    if (separatorLength <= 0) return false
    return value.substring(label.length, label.length + separatorLength).all { it.isWhitespace() }
}

/**
 * Write [text] and read it back for verification. Retry if inconsistent, up to [attempts] times; [settle] waits for the input box to be updated after each write.
 * The only thing that is recognized as "written and read is the target" is that the text is empty before it is written, and it cannot be written out, and returns to UNKNOWN.
 * An empty string means clearing, and reading it back as empty means MATCH.
 * Some input boxes always report the same text (such as prompts) for accessibility, and the reading back never matches: every time it is read back, it is the same as before writing.
 * When at least one write is successful and [reacted] says that new text (associative words, etc.) containing the entered text appears on the interface after input,
 * The App actually receives the input and returns UNKNOWN instead of MISMATCH.
 * [secret] (password box) only writes once, does not retry, and does not read back: the password box cannot read back the original text, and retrying will only write the same paragraph into the box again.
 */
suspend fun typeAndVerify(
    field: TextField,
    text: String,
    attempts: Int = 2,
    settle: suspend () -> Unit = {},
    reacted: () -> Boolean = { false },
    secret: Boolean = false,
): Verification {
    if (secret) {
        return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    }
    val want = normText(text)
    var baseline = field.read() ?: run {
        // Read and write as usual, but not checked; writing itself rejected cannot be described as unknown
        return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    }
    if (want.isNotEmpty() && normText(baseline) == want) {
        val cleared = field.write("")
        settle()
        baseline = field.read() ?: return if (cleared) Verification.UNKNOWN else Verification.MISMATCH
        if (normText(baseline) == want) {
            return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
        }
    }
    var stuck = true
    var wrote = false
    repeat(attempts) { attempt ->
        val accepted = if (attempt == 0) field.write(text) else field.retry(text)
        if (!accepted) return@repeat
        wrote = true
        settle()
        val actual = field.read() ?: return Verification.UNKNOWN
        if (normText(actual) == want) return Verification.MATCH
        if (actual != baseline) stuck = false
    }
    return if (wrote && stuck && reacted()) Verification.UNKNOWN else Verification.MISMATCH
}
