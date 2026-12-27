package com.wangzan101.ultronpro.core.screen.uistate

import kotlin.math.hypot

/**
 * Used to recognize the characteristics of "the same element" in the new interface. [context] is the most recent named element before it in the traversal order,
 * This prevents buttons with the same name from appearing in other places after scrolling and are mistakenly recognized. [hint]: The name is a prompt/prefix in the input box (rotates);
 * [inList]: Element in the list container (list items are reused, and the same position may be replaced by another entry).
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
    /** It still exists, but the context has changed or moved too far. */
    data object Moved : Relocation
    /** No name or resource ID, or several identical ones. */
    data object Ambiguous : Relocation
    /** No longer in the new interface. */
    data object Gone : Relocation
}

/** Maximum allowable center offset when recovered: this ratio of the screen's short edge. */
const val RELOCATE_MAX_SHIFT = 0.15

/** The offset limit for "still in place": the ratio of the short edge of the screen. */
const val SAME_SPOT_SHIFT = 0.02

/**
 * After the number expires, find the unique corresponding to [previous] in [after]. Only if both conditions are met are found to: type, name, and resource ID are the same,
 * and only this one exists in both the old list [before] and the new list; Same context; Center movement must not exceed the short side [RELOCATE_MAX_SHIFT].
 *
 * When the entire page remains unchanged (see [stationary]), relax two points to handle pages like carousels and countdowns where only locally changing pages are affected:
 * - If the context changes but the element remains in place and is not in the list container (list items are reused), it still counts as found;
 * - The name has changed, but both the old and new have the same resource ID, the same type, still in the same place, and only it exists in the original place, with only the number and space difference in the name
 *   ("Skip 3" → "Skip 2"), or old names where the input box is a rotation hint, are also considered found.
 *   "Followed" → "Followed," "Next," → "Confirm payment" with renewed meanings do not count.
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
 * The page remained largely unchanged: at least two famous elements appeared before and after (splash page elements are rare), and over 80% of them remained in place.
 * When scrolling the list or changing pages, most elements have been moved or missing, which is unsatisfactory.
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

/** Input box read/write. [read] Returns the actual text visible to the user (empty string when displaying prompts); if unread (password box or node no longer exists), it is null. */
interface TextField {
    fun read(): String?
    fun write(text: String): Boolean
    /** Channel retry if the read returns after the first write are inconsistent; Fields without another channel are written as they are by default. */
    fun retry(text: String): Boolean = write(text)
}

/** Remove all spaces before comparison: the input box may automatically add spaces to group numbers. */
private fun normText(s: String) = s.filterNot { it.isWhitespace() }

/**
 * Reading back is whether it is an ambiguous form like "original prompt + blank + target text".
 * It could be a control that combines tags with the body, or the user's body text starting with a tag; If prefixes cannot be deleted or matched as a match, the caller should stop retrying and report UNKNOWN.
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
 * Write [text] and read back for verification, retry for inconsistency, up to [attempts] times; [settle] Wait for input box updates after each write.
 * Only recognizing that 'the text read after writing happens to be the target'; If the target is already written before writing, clear it first; if it can't be cleared, it can't be distinguished whether it was written or not, and returns UNKNOWN.
 * An empty string means clearing; reading back empty means MATCH.
 * Some input boxes repeatedly report the same passage of text (such as a prompt) for accessibility, and the reread never matches: each time it is read back the same as before writing,
 * At least once, when the write was successful, and the [reacted] interface displayed new text containing the entered text (such as associative words) after input,
 * The app actually received the input and returned UNKNOWN instead of MISMATCH.
 * [secret] (Password box) Only write once, no retry, no rereading: The password box cannot read back the original text; retrying will only rewrite the same passage into the box.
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
        // If you can't read it, you still write it as usual, but you can't verify it; The writing itself is rejected, and it cannot be called unknown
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
