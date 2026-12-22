package com.wangzan101.ultronpro.calls.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaPromptTest {
    private val cfg = CallPersonaConfig(enabled = true, ownerName = "Ms. Lee",
        owner = listOf(OwnerItem("Cell phone", "13800000000", true), OwnerItem("Common Addresses", "Somewhere, 1", false), OwnerItem("License plate", "", true)))

    @Test
    fun blockCarriesPersonaRulesAndOnlyTheDetailsThatAreOn() {
        val block = PersonaPrompt.systemBlock(cfg, standard = true, outgoing = true)
        assertTrue("Ms. Lee's secretary, AI" in block)
        assertFalse(PersonaDefaults.OWNER in block)
        assertTrue("- Cell phone: 13800000000" in block)
        assertFalse("Somewhere" in block)
        assertFalse("License plate" in block)
        assertTrue(PersonaPrompt.FOCUS_RULE in block)
    }

    @Test
    fun focusRuleStaysOutOfRealtimeCalls() {
        assertFalse(PersonaPrompt.FOCUS_RULE in PersonaPrompt.systemBlock(cfg, standard = false, outgoing = true))
    }

    @Test
    fun unnamedOwnerIsCalledTheOwnerInThePromptButNotOutLoud() {
        val unnamed = cfg.copy(ownerName = "")
        assertTrue("The owner of the machine, the AI secretary" in PersonaPrompt.systemBlock(unnamed, standard = true, outgoing = true))
        assertNull(PersonaPrompt.spoken("I'm a ${PersonaDefaults.OWNER} secretary", unnamed))
        assertEquals("Uh, okay.", PersonaPrompt.spoken("Uh, okay.", unnamed))
        assertNull(PersonaPrompt.spoken("  ", cfg))
    }

    @Test
    fun incomingCallsGetThePersonaButNotTheOwnerDetails() {
        val block = PersonaPrompt.systemBlock(cfg, standard = true, outgoing = false)
        assertTrue("Ms. Lee's secretary, AI" in block)
        assertFalse("13800000000" in block)
        assertFalse("Owner information" in block)
    }

    @Test
    fun emptyProfileSaysSo() {
        assertEquals("(none)", PersonaPrompt.profile(cfg.copy(owner = emptyList())))
    }

    @Test
    fun defaultsNameNoRealPeopleOrPlaces() {
        val text = PersonaDefaults.cards.joinToString { "${it.who}${it.examples}${it.whoami}" }
        listOf("Wang", "Grandma's", "138").forEach { assertFalse(it, it in text) }
    }
}
