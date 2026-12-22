package com.wangzan101.ultronpro.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.remote.OAuthClientInfo
import com.wangzan101.ultronpro.core.remote.RelayState
import com.wangzan101.ultronpro.core.remote.RemoteTransport
import com.wangzan101.ultronpro.core.remote.TokenClientInfo
import com.wangzan101.ultronpro.core.remote.TokenClients
import com.wangzan101.ultronpro.core.remote.TokenKind
import com.wangzan101.ultronpro.chat.ConversationSummary
import com.wangzan101.ultronpro.core.remote.TailscaleNode
import com.wangzan101.ultronpro.mcp.McpServerState
import com.wangzan101.ultronpro.mcp.ui.ConnectActions
import com.wangzan101.ultronpro.mcp.ui.ConnectAiPage
import com.wangzan101.ultronpro.mcp.ui.ConnectAiUi
import com.wangzan101.ultronpro.mcp.ui.ConnectPage
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** "Let AI use ULTRON-PRO" pages: one page, a line remotely connected to the top of the home page, followed by new, conversational, accessed AI; buttons only turn back, without touching the real connection. */
@RunWith(AndroidJUnit4::class)
class ConnectAiScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val off = ConnectAiUi(McpServerState.Off, usb = false, wifi = false, port = 8765, prompt = "PROMPT")
    private val ready = off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Ready("https://m.ts.net", "me@github"),
        publicBase = "https://m.ts.net", token = "example-ui-test-value", code = "482913",
        clients = listOf(OAuthClientInfo("c1", "Claude", "claude.ai", 1_700_000_000_000, null),
            OAuthClientInfo("c2", "Today", "api.today.ai", 1_700_000_000_000, null)), conversations = 8,
        tokenClients = listOf(
            TokenClientInfo("t1", "claude-code", RemoteTransport.Relay, 1_700_000_000_000, 1_800_000_000_000, TokenKind.Own, TokenClients.FROM_MESSAGE),
            TokenClientInfo("usb:ultronpro-cli", "ultronpro-cli", RemoteTransport.Usb, 1_700_000_000_000, 1_700_000_000_001, TokenKind.Usb)),
        conversationList = listOf(ConversationSummary("x1", "You understand the driver?", 1_800_000_000_000, via = "claude-code"),
            ConversationSummary("x2", "Little Red Book", 1_800_000_000_000, via = "Today")))
    private val ui = mutableStateOf(off)
    private val page = mutableStateOf(ConnectPage.Home)
    private val went = mutableListOf<ConnectPage>()
    private val copied = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val usb = mutableListOf<Boolean>()
    private val wifi = mutableListOf<Boolean>()
    private val removed = mutableListOf<String>()
    private var started = 0
    private var home = 0
    private var fixPort = 0
    private var config = 0
    private var newCode = 0
    private val issued = mutableListOf<String>()
    private val openedAis = mutableListOf<String>()
    private var docs = 0
    private var loggedOut = 0

    private fun show(initial: ConnectAiUi, at: ConnectPage = ConnectPage.Home) {
        ui.value = initial; page.value = at
        val actions = ConnectActions(go = { went += it }, home = { home++ }, copy = { copied += it }, openUrl = { opened += it },
            startTailscale = { started++ }, logoutTailscale = { loggedOut++ }, usb = { usb += it }, wifi = { wifi += it },
            fixPort = { fixPort++ }, copyConfig = { config++ }, issue = { issued += it }, newCode = { newCode++ },
            openAi = { openedAis += it }, removeAi = { removed += it }, openDocs = { docs++ })
        compose.setContent { UltronProTheme { ConnectAiPage(page.value, ui.value, actions, onBack = {}) } }
    }

    private fun tag(t: String) = compose.onNodeWithTag(t).performScrollTo()

    @Test fun firstVisitHasOnlySignIn() {
        show(off)
        compose.onNodeWithText("Let AI use ULTRON-PRO").assertIsDisplayed()
        compose.onNodeWithText("Get on the AI you're using").assertIsDisplayed()
        tag("ts-start").performClick()
        assertEquals(1, started)
        // Other roads, tokens, switches are not on the home page
        compose.onNodeWithTag("mcp-usb").assertDoesNotExist()
        compose.onNodeWithText("Access tokens").assertDoesNotExist()
        // It's not open yet. It's only a guide card and other connections
        compose.onNodeWithTag("connect-add").assertDoesNotExist()
        compose.onNodeWithTag("connect-ais").assertDoesNotExist()
        tag("connect-other").performClick()
        assertEquals(listOf(ConnectPage.Other), went)
    }

    @Test fun readyHomeListsEveryAiWithHowItConnected() {
        show(ready)
        // Remote readiness is only one line at the top, no address
        compose.onNodeWithText("Remote Connection").assertIsDisplayed()
        compose.onNodeWithText("Ready").assertIsDisplayed()
        compose.onNodeWithText("https://m.ts.net/mcp").assertDoesNotExist()
        tag("connect-remote").performClick()
        tag("connect-add").performClick()
        compose.onNodeWithText("8 segment").assertIsDisplayed()
        tag("external-conversations-open").performClick()
        assertEquals(listOf(ConnectPage.Remote, ConnectPage.Add, ConnectPage.Conversations), went)
        // A list of accesses to authorized codes and tokens, recently used in the first place, followed by access
        tag("connect-ai-0"); compose.onNodeWithText("Claude Code").assertIsDisplayed()
        compose.onAllNodes(hasText("Remote")).assertCountEquals(3)
        tag("connect-ai-3"); compose.onNodeWithText("Command Line").assertIsDisplayed()
        compose.onNodeWithText("USB").assertIsDisplayed()
        tag("connect-ai-0").performClick()
        assertEquals(listOf("token:t1"), openedAis)
        compose.onNodeWithText("Access tokens").assertDoesNotExist()
        compose.onNodeWithText("Undo All").assertDoesNotExist()
    }

    @Test fun oneAiPageShowsItsConversationsAndRemovesIt() {
        show(ready.copy(selected = "token:t1"), ConnectPage.Ai)
        compose.onNodeWithText("Remotely").assertIsDisplayed()
        compose.onNodeWithText("Connection description").assertIsDisplayed()
        // Only the part it gave me
        compose.onNodeWithText("You understand the driver?").assertIsDisplayed()
        compose.onNodeWithText("Little Red Book").assertDoesNotExist()
        tag("connect-ai-remove").performClick()
        assertEquals(listOf("token:t1"), removed)
        // The authorized code can also be removed individually; not by data line
        compose.runOnIdle { ui.value = ready.copy(selected = "oauth:c2") }
        compose.onNodeWithText("Little Red Book").assertIsDisplayed()
        tag("connect-ai-remove").performClick()
        compose.runOnIdle { ui.value = ready.copy(selected = "token:usb:ultronpro-cli") }
        compose.onNodeWithTag("connect-ai-remove").assertDoesNotExist()
        compose.onNodeWithText("It's connected by the data lines, and the dials are broken.").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("token:t1", "oauth:c2"), removed)
    }

    @Test fun signInStepsOpenTheirPagesInTheBrowser() {
        show(off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Starting))
        compose.onNodeWithText("Connecting Tailscale..").assertIsDisplayed()
        compose.runOnIdle { ui.value = ui.value.copy(tailscale = TailscaleNode.State.Login("https://login.tailscale.com/a/x")) }
        tag("ts-login").performClick()
        compose.runOnIdle { ui.value = ui.value.copy(tailscale = TailscaleNode.State.Funnel("https://login.tailscale.com/f/x", "me@github")) }
        compose.onNodeWithText("Logged in to me@github", substring = true).assertIsDisplayed()
        tag("ts-funnel").performClick()
        assertEquals(listOf("https://login.tailscale.com/a/x", "https://login.tailscale.com/f/x"), opened)
        compose.runOnIdle { ui.value = ui.value.copy(tailscale = TailscaleNode.State.Failed("x")) }
        compose.onNodeWithText("Connection error, retrying").assertIsDisplayed()
    }

    @Test fun onlyNearbyLeadsBackToRemote() {
        show(off.copy(usb = true, server = McpServerState.Listening(8765)))
        compose.onNodeWithText("It's only connected").assertIsDisplayed()
        tag("connect-open-remote").performClick()
        assertEquals(1, started)
        compose.runOnIdle { ui.value = ui.value.copy(server = McpServerState.Failed("port busy")) }
        compose.onNodeWithText("port busy", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Change Port").performClick()
        assertEquals(1, fixPort)
    }

    @Test fun gatewayModeLeadsToTheGatewayPage() {
        show(off.copy(tailscaleMode = false))
        tag("connect-setup-gateway").performClick()
        compose.runOnIdle { ui.value = ui.value.copy(relayPaired = true, relayEnabled = true, relayState = RelayState.Unauthorized) }
        compose.onNodeWithText("Matching is invalid or cancelled, re-matching gateway").assertIsDisplayed()
        compose.runOnIdle { ui.value = ui.value.copy(relayState = RelayState.Online, publicBase = "https://relay.example") }
        compose.onNodeWithText("Ready").assertIsDisplayed()
        tag("connect-remote").performClick()
        assertEquals(listOf(ConnectPage.Gateway, ConnectPage.Gateway), went)
    }

    /** The following three relays are selected: address and token, web site only with an authorized number, text and middle " or " . */
    @Test fun addShowsAllThreeWaysOnOnePage() {
        show(ready, ConnectPage.Add)
        compose.onNodeWithText("Bean bag work", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Fill in address and tokens").assertIsDisplayed()
        compose.onNodeWithText("Only fill in the web site").assertExists()
        compose.onNodeWithText("Just say something and let it go").assertExists()
        compose.onAllNodesWithText("or").assertCountEquals(2)
        // Top of the list of "filling addresses and tokens" with the most used
        assertTrue(compose.onNodeWithTag("connect-way-config").fetchSemanticsNode().boundsInRoot.top <
            compose.onNodeWithTag("connect-way-url").fetchSemanticsNode().boundsInRoot.top)
        assertTrue(compose.onNodeWithTag("connect-way-url").fetchSemanticsNode().boundsInRoot.top <
            compose.onNodeWithTag("connect-way-text").fetchSemanticsNode().boundsInRoot.top)
        tag("connect-server-url-action").performClick()
        tag("connect-header-name-action").performClick()
        tag("connect-header-value-action").performClick()
        tag("connect-copy-config-action").performClick()
        tag("connect-web-address-action").performClick()
        compose.onNodeWithText("482 913").performScrollTo().assertIsDisplayed()
        tag("relay-web-code-action").performClick()
        tag("computer-copy-ai-action").performClick()
        assertEquals(listOf("https://m.ts.net/mcp", "Authorization", "Bearer example-ui-test-value",
            "https://m.ts.net/mcp", "PROMPT"), copied)
        assertEquals(1, newCode); assertEquals(1, config)
        // Only if you copy the tokens. One AI
        assertEquals(listOf(TokenClients.FROM_HEADER, TokenClients.FROM_MESSAGE), issued)
        // Remotely not open: the site and configuration only allow for the opening of remotes
        compose.runOnIdle { ui.value = off.copy(token = "t") }
        compose.onAllNodesWithTag("connect-web-address").assertCountEquals(0)
        compose.onAllNodes(hasText("Open it") and hasClickAction()).assertCountEquals(2)
        compose.onAllNodes(hasText("Open it") and hasClickAction()).onLast().performScrollTo().performClick()
        assertEquals(1, home)
    }

    @Test fun otherWaysHoldTheSwitchesGatewayAndCommandLine() {
        show(off.copy(wifi = true, server = McpServerState.Listening(8765), addresses = listOf("192.168.1.23")), ConnectPage.Other)
        tag("mcp-usb").performClick(); tag("mcp-enabled").performClick()
        assertEquals(listOf(true), usb); assertEquals(listOf(false), wifi)
        compose.onNodeWithText("http://192.168.1.23:8765").performScrollTo().assertIsDisplayed()
        tag("computer-address-action").performClick()
        assertEquals(listOf("http://192.168.1.23:8765"), copied)
        tag("connect-gateway").performClick(); tag("connect-cli").performClick()
        assertEquals(listOf(ConnectPage.Gateway, ConnectPage.Cli), went)
    }

    @Test fun commandLinePageGivesTheTokenAndDocs() {
        show(ready, ConnectPage.Cli)
        tag("connect-cli-token").performClick()
        tag("computer-manual").performClick()
        assertEquals(listOf("example-ui-test-value"), copied)
        assertEquals(listOf(TokenClients.FROM_CLI), issued)
        assertEquals(1, docs)
    }

    @Test fun remotePageShowsTheAddressAndSignsOutAfterConfirming() {
        show(ready, ConnectPage.Remote)
        compose.onNodeWithText("https://m.ts.net/mcp").assertIsDisplayed()
        tag("ts-logout").performClick()
        compose.onAllNodes(hasText("Exit Tailscale") and hasClickAction()).onLast().performClick()
        assertEquals(1, loggedOut)
        assertTrue(copied.isEmpty())
    }
}
