package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.testing.button
import com.wangzan101.ultronpro.core.testing.field
import com.wangzan101.ultronpro.core.testing.label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DescribedTargetTest {
    private val screen = listOf(
        label("@e1", "Login"),
        button("@e2", "Login", y = 300),
        button("@e3", "Attention", y = 400),
        button("@e4", "Attention", y = 500),
        button("@e5", "Sign in with email", y = 600),
        field("@e6", "Search for commodities", y = 700).copy(placeholder = "Search for commodities"),
        field("@e7", "Zhang San", y = 800, hint = false).copy(placeholder = "Recipient"),
        UiElement("@e8", "link", "Attention", 540, 2200, listOf(0, 880, 999, 960), null, true, false, false),
    )

    private fun match(text: String, role: String? = null, field: Boolean = false) = DescribedTarget.match(screen, ElementQuery(text, role, field))

    @Test fun uniqueExactNameIsFound() {
        assertEquals("@e5", (match("sign in with EMAIL") as DescribedMatch.Found).element.ref)
    }

    @Test fun sameTextOnALabelAndAButtonPicksTheOneThatCanBeTapped() {
        assertEquals("@e2", (match("Login") as DescribedMatch.Found).element.ref)
    }

    @Test fun severalTappableMatchesAreAmbiguous() {
        val m = match("Attention") as DescribedMatch.Ambiguous
        assertEquals(listOf("@e3", "@e4", "@e8"), m.candidates.map { it.ref })
    }

    @Test fun roleNarrowsSameNamedElements() {
        assertEquals("@e8", (match("Attention", role = "LINK") as DescribedMatch.Found).element.ref)
        assertTrue(match("Attention", role = "button") is DescribedMatch.Ambiguous)
    }

    @Test fun exactMatchWinsOverPartialMatches() {
        val els = listOf(button("@e1", "Submit"), button("@e2", "Submission of orders"))
        assertEquals("@e1", (DescribedTarget.match(els, ElementQuery("Submit")) as DescribedMatch.Found).element.ref)
    }

    @Test fun partialTextIsUsedWhenNothingMatchesExactly() {
        assertEquals("@e5", (match("Sign in") as DescribedMatch.Found).element.ref)
    }

    @Test fun exactnessIsReported() {
        assertEquals(true, (match("sign in with email") as DescribedMatch.Found).exact)
        assertEquals(false, (match("Sign in") as DescribedMatch.Found).exact)
    }

    @Test fun disabledElementsDoNotCountAsActionable() {
        val off = button("@e1", "Next").copy(states = setOf(UiStates.DISABLED))
        val on = button("@e2", "Next", y = 300)
        assertEquals("@e2", (DescribedTarget.match(listOf(off, on), ElementQuery("Next")) as DescribedMatch.Found).element.ref)
    }

    @Test fun substringOnlyMatchesActionableElements() {
        val els = listOf(label("@e1", "Read user protocols first"), button("@e2", "Agree to user protocol and continue", y = 300))
        // User protocol is only a part of the text: it contains only the points of recognition
        assertEquals("@e2", (DescribedTarget.match(els, ElementQuery("User Protocol")) as DescribedMatch.Found).element.ref)
        assertEquals(DescribedMatch.None, DescribedTarget.match(listOf(els[0]), ElementQuery("User Protocol")))
    }

    @Test fun ambiguousListsActionableCandidatesFirst() {
        val els = listOf(label("@e1", "Attention"), label("@e2", "Attention", y = 300))
        assertEquals(listOf("@e1", "@e2"), (DescribedTarget.match(els, ElementQuery("Attention")) as DescribedMatch.Ambiguous).candidates.map { it.ref })
        val mixed = listOf(label("@e1", "Attention"), button("@e2", "Attention", y = 300), button("@e3", "Attention", y = 400))
        assertEquals(listOf("@e2", "@e3", "@e1"), (DescribedTarget.match(mixed, ElementQuery("Attention")) as DescribedMatch.Ambiguous).candidates.map { it.ref })
    }

    @Test fun neighbourIsTheClosestOtherText() {
        val els = listOf(label("@e1", "Zhang San", y = 290), button("@e2", "Attention", y = 300), label("@e3", "Li Siu", y = 600))
        assertEquals("Zhang San", DescribedTarget.neighbour(els[1], els))
    }

    @Test fun nothingMatching() {
        assertEquals(DescribedMatch.None, match("Shopping van"))
        assertEquals(DescribedMatch.None, match("   "))
        assertEquals(DescribedMatch.None, match("Attention", role = "checkbox"))
    }

    @Test fun typingLooksOnlyAtInputFieldsAndTheirPlaceholders() {
        assertEquals("@e7", (match("Recipient", field = true) as DescribedMatch.Found).element.ref)
        assertEquals("@e6", (match("Search", field = true) as DescribedMatch.Found).element.ref)
        assertEquals(DescribedMatch.None, match("Login", field = true))
    }
}
