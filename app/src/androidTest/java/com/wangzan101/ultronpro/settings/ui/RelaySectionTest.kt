package com.wangzan101.ultronpro.settings.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.remote.RelayState
import com.wangzan101.ultronpro.settings.RelayConfig
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RelaySectionTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    private val config = mutableStateOf(RelayConfig())
    private val state = mutableStateOf(RelayState.Off)
    private val failure = mutableStateOf<RelayFailure?>(null)
    private val changes = mutableListOf<Boolean>()
    private var paired: Pair<String, String>? = null
    private var unpaired = 0
    private var copied = 0

    private fun page() {
        compose.setContent { UltronProTheme {
            PageScaffold("Remote", {}) {
                RelayControls(config.value, state.value, false, failure.value,
                    { url, code -> paired = url to code }, changes::add, { unpaired++ }, { copied++ }, { copied++ })
            }
        } }
    }

    @Test fun pairingRequiresHttpsAndClearsCodeWithoutEnablingAccess() {
        page()
        compose.onNodeWithTag("relay-pair").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("relay-code").performTextInput("example-pairing-code")
        compose.onNodeWithTag("relay-pair").assertIsNotEnabled()
        compose.onNodeWithTag("relay-gateway").performTextInput("https://relay.example")
        compose.onNodeWithTag("relay-pair").performScrollTo().performClick()
        assertEquals("https://relay.example" to "example-pairing-code", paired)
        assertTrue(changes.isEmpty())
        compose.onNodeWithTag("relay-code").assertTextEquals("")
    }

    @Test fun pairedSettingsKeepTokensHiddenAndRequireExplicitEnableAndUnpair() {
        config.value = RelayConfig(gateway = "https://relay.example/")
        page()
        compose.onNodeWithText("Matched, remote access not enabled").assertIsDisplayed()
        compose.onNodeWithTag("relay-code").assertDoesNotExist()
        compose.onNodeWithTag("relay-enabled").performClick()
        assertEquals(listOf(true), changes)
        compose.onNodeWithTag("relay-device-access").assertDoesNotExist()
        compose.onNodeWithText("Copy MCP Address").performScrollTo().performClick()
        assertEquals(1, copied)
        compose.onNodeWithText("Disable the gateway").performScrollTo().performClick()
        assertEquals(0, unpaired)
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, unpaired)
    }

    @Test fun onlineAndRevokedStateAreShownAsObserved() {
        config.value = RelayConfig(true, "https://relay.example/")
        state.value = RelayState.Online
        page()
        compose.onNodeWithText("Gateway connected, wait CLI / MCP Request").assertIsDisplayed()
        compose.runOnIdle { state.value = RelayState.Unauthorized }
        compose.onNodeWithText("Matching is invalid or cancelled, re-matching gateway").assertIsDisplayed()
        compose.runOnIdle { state.value = RelayState.Incompatible }
        compose.onNodeWithText("Please update ULTRON-PRO to a matching version").assertIsDisplayed()
    }

    @Test fun rejectedPairingCodeAndOtherFailuresAreToldApart() {
        page()
        compose.runOnIdle { failure.value = RelayFailure.PairingRejected }
        compose.onNodeWithText("The gateway rejects the pair: it may be wrong, it is expired or it is already in use. Try again after the gateway is recreated.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("If you fail, check the gateway address, network and pairing. Remote access is closed when the match is off; please try again or cancel the cell phone at the gateway.").assertDoesNotExist()
        compose.runOnIdle { failure.value = RelayFailure.Generic }
        compose.onNodeWithText("If you fail, check the gateway address, network and pairing. Remote access is closed when the match is off; please try again or cancel the cell phone at the gateway.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("The gateway rejects the pair: it may be wrong, it is expired or it is already in use. Try again after the gateway is recreated.").assertDoesNotExist()
    }

    /** Gateway current limit: only prompts to wait for one minute, does not say that the pairing code is rejected, and does not let people check the address, network and pairing code. */
    @Test fun rateLimitedPairingAsksToWaitInstead() {
        page()
        compose.runOnIdle { failure.value = RelayFailure.PairingRateLimited }
        compose.onNodeWithText("Please wait a minute before trying.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("The gateway rejects the pair: it may be wrong, it is expired or it is already in use. Try again after the gateway is recreated.").assertDoesNotExist()
        compose.onNodeWithText("If you fail, check the gateway address, network and pairing. Remote access is closed when the match is off; please try again or cancel the cell phone at the gateway.").assertDoesNotExist()
    }

    /** When remotes are using Tailscale, the self-built gateway page is only described and "reused " ; Tailscale cannot change when it is open, and exits first. */
    @Test fun gatewayPageAsksToSignOutOfTailscaleBeforeSwitching() {
        val on = mutableStateOf(true)
        var switched = 0
        compose.setContent { UltronProTheme { PageScaffold("Self-build gateway", {}) { UseGateway(on.value) { switched++ } } } }
        compose.onNodeWithTag("remote-use-gateway").assertIsNotEnabled()
        compose.onNodeWithText("Exit Tailscale", substring = true).assertIsDisplayed()
        compose.runOnIdle { on.value = false }
        compose.onNodeWithTag("remote-use-gateway").performClick()
        assertEquals(1, switched)
    }
}
