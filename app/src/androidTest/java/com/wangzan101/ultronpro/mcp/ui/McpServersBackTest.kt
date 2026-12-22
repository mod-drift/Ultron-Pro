package com.wangzan101.ultronpro.mcp.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.cap.mcp.McpCatalog
import com.wangzan101.ultronpro.settings.KeyCipher
import com.wangzan101.ultronpro.settings.McpServerStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Return of MCP server page: Go back to the previous level step by step in the page, and do not leave this page until you reach the service list (in the past, the system return key directly exited the entire page). */
@RunWith(AndroidJUnit4::class)
class McpServersBackTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun systemBackReturnsOneLevelInsideTheMcpPageThenLeaves() {
        val store = McpServerStore(tmp.root, TrivialCipher(), OkHttpClient(), catalog = McpCatalog.Empty)
        var left = 0
        compose.setContent { McpServersScreen(store, onBack = { left++ }) }

        compose.onNodeWithText("MCP Server").assertIsDisplayed()
        compose.onNodeWithText("Browse service directories").performClick()
        compose.onNodeWithText("MCP Service").assertIsDisplayed()

        Espresso.pressBack()
        compose.onNodeWithText("MCP Server").assertIsDisplayed()
        assertEquals(0, left)

        Espresso.pressBack()
        assertEquals(1, left)
    }

    private class TrivialCipher : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }
}
