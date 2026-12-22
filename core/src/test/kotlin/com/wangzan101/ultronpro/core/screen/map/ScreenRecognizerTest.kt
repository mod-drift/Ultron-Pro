package com.wangzan101.ultronpro.core.screen.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenRecognizerTest {
    private fun node(id: String, vararg anchors: String) = ScreenNode(id = id, app = "com.example.app", anchors = anchors.associateWith { 1 })

    @Test fun fullMatchRecognizesScreen() {
        val n = node("a", "About the machine", "Settings", "More")
        val r = ScreenRecognizer.identify(setOf("About the machine", "Settings", "More"), listOf(n))
        assertNotNull(r)
        assertEquals("a", r!!.id)
        assertEquals(setOf("About the machine", "Settings", "More"), r.matched)
        assertEquals(1.0, r.confidence, 1e-9)
    }

    @Test fun missingOneAnchorStillRecognizes() {
        // One page of two structures "no banner": one bone-mounted anchor remaining (coverage < 1.0 tolerance)
        val n = node("a", "About the machine", "Settings", "More")
        val r = ScreenRecognizer.identify(setOf("About the machine", "Settings"), listOf(n))
        assertNotNull(r)
        assertEquals("a", r!!.id)
        assertEquals(setOf("About the machine", "Settings"), r.matched)
        assertTrue(r.confidence >= 0.5)
    }

    @Test fun commonWordAcrossScreensDoesNotMergeThem() {
        // "Sure" appears on both screens: only this generic word is seen, and the confidence is rarely pressed below the threshold and is not recognized as any screen
        val a = node("a", "Save", "Sure")
        val b = node("b", "Cancel", "Sure")
        assertNull(ScreenRecognizer.identify(setOf("Sure"), listOf(a, b)))
    }

    @Test fun rarityDisambiguatesWhenUniqueAnchorAlsoPresent() {
        // Universal + "Saving" for A only
        val a = node("a", "Save", "Sure")
        val b = node("b", "Cancel", "Sure")
        val r = ScreenRecognizer.identify(setOf("Sure", "Save"), listOf(a, b))
        assertNotNull(r)
        assertEquals("a", r!!.id)
    }

    @Test fun screenNotInGraphReturnsNull() {
        val n = node("a", "About the machine", "Settings")
        assertNull(ScreenRecognizer.identify(setOf("Title of an entirely new interface"), listOf(n)))
    }

    @Test fun onlyFuzzyAnchorsReturnsNull() {
        // Two-screen sharing of "sure" "return" only see these vague words, → below the threshold, →
        val a = node("a", "Sure", "Back", "About the machine")
        val b = node("b", "Sure", "Back", "Settings")
        assertNull(ScreenRecognizer.identify(setOf("Sure", "Back"), listOf(a, b)))
    }
}
