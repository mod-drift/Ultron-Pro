package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.Turn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBackgroundTest {
    private val asked = mutableListOf<String>()
    private val background = deskBackground({ emptyList() }) { q -> asked += q; "- Users don't eat spicy" }

    // No background notes for each round of live calls: one opening draw, and the memory of the latest user-retribution of this conversation outside the taskboard
    @Test fun theOpeningCarriesMemoryForTheLatestUserWords() = runBlocking {
        val prior = listOf(
            Turn("Get me a dailies", "Okay", DeskTurn.STATUS),
            Turn("I'll book a restaurant tomorrow", "Okay", DeskTurn.STATUS),
            Turn("", "It's set", DeskTurn.REPORT_STATUS),
        )
        val opening = background.opening(prior)!!
        assertEquals(listOf("I'll book a restaurant tomorrow"), asked)
        assertTrue(opening, opening.contains(DeskBackground.MEMORY_HEADING))
        assertTrue(opening.contains("- Users don't eat spicy"))
    }

    // The front desk needs to know what little applications the user has (E3): otherwise, "Chuck1KT block spent lunch" will only be remembered in the back, "about the account book:..."
    @Test fun miniAppsComeAfterMemoryUnderTheirOwnHeading() = runBlocking {
        val said = mutableListOf<String>()
        val withApps = deskBackground({ emptyList() }, { "- Users don't eat spicy" }) { q -> said += q; "• To be used in the collection of expenses" }
        val text = withApps.render("Lunch spent 32")!!
        assertEquals(listOf("Lunch spent 32"), said)
        val heading = text.indexOf(DeskBackground.miniAppsHeading())
        assertTrue(text, heading > text.indexOf(DeskBackground.MEMORY_HEADING))
        assertTrue(text, text.endsWith("${DeskBackground.miniAppsHeading()}\nAccount books · For spending"))
    }

    // Data sources are only available to users in small application pages (real 27e: front desk assignments are on, and 10 steps after subtasking to system settings): the paragraph on small applications is to be specified and where to go
    @Test fun miniAppsSectionSaysOnlyTheUserSwitchesDataSourcesOnAndWhere() {
        val heading = DeskBackground.miniAppsHeading()
        assertTrue(heading, "only be switched on by the user" in heading && "menu → Data sources" in heading && "notification access" in heading)
    }

    @Test fun noMiniAppsNoSection() = runBlocking {
        val none = deskBackground({ emptyList() }, { null }) { null }
        assertNull(none.render("Hello"))
        // The original two-parameters are the same: there is no small application in this section
        assertNull(deskBackground({ emptyList() }) { null }.render("Hello"))
    }

    @Test fun aNewConversationOpensWithoutMemory() = runBlocking {
        assertNull(background.opening(emptyList()))
        assertTrue(asked.isEmpty())
    }
}
