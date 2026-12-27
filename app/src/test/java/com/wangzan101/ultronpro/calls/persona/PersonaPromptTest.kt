package com.wangzan101.ultronpro.calls.persona

import com.wangzan101.ultronpro.calls.CallPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaPromptTest {
    private val cfg = CallPersonaConfig(
        enabled = true,
        ownerName = "Ms. Lee",
        owner = listOf(
            OwnerItem("Cell phone", "13800000000", true),
            OwnerItem("Common Addresses", "Somewhere, 1", false),
            OwnerItem("License plate", "", true),
        ),
    )

    @Test
    fun blockCarriesPersonaRulesAndOnlyTheDetailsThatAreOn() {
        val block = PersonaPrompt.systemBlock(cfg, standard = true, outgoing = true)
        assertTrue("AI assistant calling on behalf of Ms. Lee" in block)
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
        assertTrue("AI assistant calling on behalf of the owner" in PersonaPrompt.systemBlock(unnamed, standard = true, outgoing = true))
        assertNull(PersonaPrompt.spoken("I'm ${PersonaDefaults.OWNER}'s assistant", unnamed))
        assertEquals("Uh, okay.", PersonaPrompt.spoken("Uh, okay.", unnamed))
        assertNull(PersonaPrompt.spoken("  ", cfg))
    }

    @Test
    fun incomingCallsGetThePersonaButNotTheOwnerDetails() {
        val block = PersonaPrompt.systemBlock(cfg, standard = true, outgoing = false)
        assertTrue("AI assistant calling on behalf of Ms. Lee" in block)
        assertFalse("13800000000" in block)
        assertFalse("Owner details" in block)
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

    @Test
    fun personaAppliesToEnglishChineseAndMissingOrUnknownLanguages() {
        assertTrue(CallPolicy.supportsPersona("en"))
        assertTrue(CallPolicy.supportsPersona("en-US"))
        assertTrue(CallPolicy.supportsPersona("zh"))
        assertTrue(CallPolicy.supportsPersona("zh-CN"))
        assertTrue(CallPolicy.supportsPersona("zh-Hans"))
        assertTrue(CallPolicy.supportsPersona(null))
        assertTrue(CallPolicy.supportsPersona(""))
        assertTrue(CallPolicy.supportsPersona("   "))
        assertTrue(CallPolicy.supportsPersona("und"))

        assertFalse(CallPolicy.supportsPersona("fr"))
        assertFalse(CallPolicy.supportsPersona("ja-JP"))
    }

    @Test
    fun missingOrBlankLanguageFallsBackToEnglishNotChinese() {
        assertFalse(CallPolicy.isChineseLanguage(null))
        assertFalse(CallPolicy.isChineseLanguage(""))
        assertFalse(CallPolicy.isChineseLanguage("   "))
        assertFalse(CallPolicy.isChineseLanguage("und"))
        assertFalse(CallPolicy.isChineseLanguage("en"))
        assertFalse(CallPolicy.isChineseLanguage("en-US"))

        assertTrue(CallPolicy.isChineseLanguage("zh"))
        assertTrue(CallPolicy.isChineseLanguage("zh-CN"))
        assertTrue(CallPolicy.isChineseLanguage("zh-Hans"))
        assertTrue(CallPolicy.isChineseLanguage("zh-Hant"))
    }

    @Test
    fun disabledPersonaStaysOff() {
        assertFalse(CallPersonaConfig().enabled)
        assertFalse(cfg.copy(enabled = false).enabled)
    }
}

