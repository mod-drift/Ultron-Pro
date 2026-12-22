package com.wangzan101.ultronpro.settings.ui.models

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.settings.Ability
import com.wangzan101.ultronpro.settings.Vendors
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VendorDirectoryTest {
    @get:Rule val compose = createComposeRule()

    private fun show(filter: VendorFilter, picked: MutableList<String>) {
        compose.setContent {
            UltronProTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    VendorDirectoryContent(
                        AddedVendors(emptyList(), null, null), filter,
                        VendorDirectoryActions(pick = { picked += it.id }, signIn = { picked += "signin" },
                            local = { picked += "local" }, custom = { picked += "custom" }),
                    )
                }
            }
        }
    }

    /** Press the "out of the picture" screen: only those service providers who can do the drawing are listed and can only talk without appearing. */
    @Test fun imageFilterListsOnlyVendorsThatMakeImages() {
        val picked = mutableListOf<String>()
        show(VendorFilter.Image, picked)
        Vendors.all.forEach { v ->
            val node = compose.onNodeWithTag("vendor-${v.id}")
            if (v.can(Ability.Image)) node.performScrollTo() else node.assertDoesNotExist()
        }
        compose.onNodeWithTag("vendor-openai").performScrollTo().performClick()
        assertEquals(listOf("openai"), picked)
    }

    @Test fun otherWaysSitAboveTheVendors() {
        val picked = mutableListOf<String>()
        show(VendorFilter.All, picked)
        compose.onNodeWithTag("vendor-signin").performScrollTo().performClick()
        compose.onNodeWithTag("vendor-local").performScrollTo().performClick()
        compose.onNodeWithTag("vendor-custom").performScrollTo().performClick()
        assertEquals(listOf("signin", "local", "custom"), picked)
    }

    /** "Other means" is on the list of service providers, which can be reached as soon as they come in without slipping. */
    @Test fun otherWaysAreAboveTheFirstVendor() {
        show(VendorFilter.All, mutableListOf())
        val way = compose.onNodeWithTag("vendor-custom").fetchSemanticsNode().boundsInRoot.top
        val first = compose.onNodeWithTag("vendor-deepseek").fetchSemanticsNode().boundsInRoot.top
        assertTrue(way < first)
    }

    /** The sifting "out" is only left with a custom interface (OpenAI compatible transit can also be shown). */
    @Test fun imageFilterKeepsOnlyCustom() {
        val picked = mutableListOf<String>()
        show(VendorFilter.Image, picked)
        compose.onNodeWithTag("vendor-signin").assertDoesNotExist()
        compose.onNodeWithTag("vendor-local").assertDoesNotExist()
        compose.onNodeWithTag("vendor-custom").performClick()
        assertEquals(listOf("custom"), picked)
    }

    /** Scanning by Search: Only search services are listed and accounts are entered without other means of access. */
    @Test fun searchFilterHidesOtherWays() {
        val picked = mutableListOf<String>()
        show(VendorFilter.Search, picked)
        compose.onNodeWithTag("vendor-signin").assertDoesNotExist()
        compose.onNodeWithTag("vendor-kimi").assertDoesNotExist()
        compose.onNodeWithTag("vendor-exa").performScrollTo().performClick()
        assertEquals(listOf("exa"), picked)
    }
}
