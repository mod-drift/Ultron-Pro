package com.wangzan101.ultronpro.core.screen.uistate

import kotlin.math.hypot

/**
 * No numbering, pointing to an element by description: [text] is the displayed word or accessible name (can also be a prompt in the input box when typing), [role] is optional,
 * [field] When true, only input boxes are found (for typing).
 */
data class ElementQuery(val text: String, val role: String? = null, val field: Boolean = false)

sealed interface DescribedMatch {
    /** [exact]: Name (or prompt) and description are exactly the same; Otherwise, you should find it by the beginning or inclusion, and the result should clearly state who actually matches you. */
    data class Found(val element: UiElement, val exact: Boolean) : DescribedMatch
    /** More than one is worth it; [candidates] Operate first; others will be read in the order of screen reading. */
    data class Ambiguous(val candidates: List<UiElement>) : DescribedMatch
    data object None : DescribedMatch
}

/**
 * Find unique elements on a screen by description. Remove spaces and case insensitivity before comparison. Search by strict to wide layers, using whichever layer yields results first:
 * Name (or prompt) is exactly the same→ Name starts with a description→ Name contains description (this layer only recognizes operable elements, so that the main text doesn't happen to contain these words).
 * On the same level, you can type to see if you can type; for the others, check if you can click it; Not counted as unusable) Priority: exactly one is it;
 * If there are several, or even one operable but several match, it's [DescribedMatch.Ambiguous], no guess. [role] When given to him, he only watched this character.
 */
object DescribedTarget {
    fun match(elements: List<UiElement>, q: ElementQuery): DescribedMatch {
        val want = norm(q.text)
        if (want.isEmpty()) return DescribedMatch.None
        val pool = elements.filter { e ->
            (!q.field || e.editable) && (q.role == null || e.role.equals(q.role.trim(), ignoreCase = true))
        }
        val tiers: List<Pair<(String) -> Boolean, Boolean>> = listOf(
            { s: String -> s == want } to false, { s: String -> s.startsWith(want) } to false, { s: String -> want in s } to true,
        )
        for ((i, tier) in tiers.withIndex()) {
            val (test, actionableOnly) = tier
            val hits = pool.filter { e -> labels(e, q.field).any(test) && (!actionableOnly || usable(e, q.field)) }
            if (hits.isEmpty()) continue
            val usable = hits.filter { usable(it, q.field) }
            return when {
                usable.size == 1 -> DescribedMatch.Found(usable[0], exact = i == 0)
                usable.isEmpty() && hits.size == 1 -> DescribedMatch.Found(hits[0], exact = i == 0)
                else -> DescribedMatch.Ambiguous(usable + (hits - usable.toSet()))
            }
        }
        return DescribedMatch.None
    }

    /** Operable: Type to see if you can input; otherwise check if you can click or input; Pages marked as unavailable do not count. */
    fun usable(e: UiElement, field: Boolean): Boolean =
        UiStates.DISABLED !in e.states && (if (field) e.editable else e.clickable || e.editable)

    /** Another named word (different from it) closest to [e]: When candidates share the same name, they can distinguish which by it. */
    fun neighbour(e: UiElement, elements: List<UiElement>): String? = elements
        .filter { it !== e && it.name.isNotBlank() && norm(it.name) != norm(e.name) }
        .minByOrNull { hypot((it.centerX - e.centerX).toDouble(), (it.centerY - e.centerY).toDouble()) }?.name

    /** Words that can describe elements: name; The input box also has its own prompt. */
    private fun labels(e: UiElement, field: Boolean): List<String> =
        listOfNotNull(e.name, e.placeholder.takeIf { field || e.editable }).map(::norm).filter { it.isNotEmpty() }

    private fun norm(s: String) = s.filterNot(Char::isWhitespace).lowercase()
}
