package com.wangzan101.ultronpro.settings.ui.models

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The key area in the service provider details: the title, each Key, added rows and footnotes are based on the number of Keys in the pool, and follow the interface language
 * (The assertion is written in Simplified Chinese; this section was previously written in dead English).
 */
@RunWith(AndroidJUnit4::class)
class KeyPoolSectionDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val removed = mutableListOf<String>()
    private var added = 0

    private fun show(keys: List<String>) {
        compose.setContent {
            UltronProTheme {
                KeyPoolSection(keys, showKeys = false, onToggleShow = {}, onRemove = { removed += it }, onAdd = { added++ })
            }
        }
    }

    @Test
    fun withoutKeysTheSectionSaysSoAndOffersToAddOne() {
        show(emptyList())
        compose.onNodeWithText("API Key").assertIsDisplayed()
        compose.onNodeWithText("Not filled in Key").assertIsDisplayed()
        compose.onNodeWithText("Add a Key to connect this service").assertIsDisplayed()
        compose.onNodeWithText("You have to fill it").assertIsDisplayed()
        compose.onNodeWithText("Add API Key").assertIsDisplayed()
        compose.onNodeWithText("Paste your Key to connect").assertIsDisplayed()
        // No Key, no hidden switch, no footnotes
        compose.onNodeWithTag("toggle-show-keys").assertDoesNotExist()
        compose.onNodeWithText("Add a few Keys to automatically fail to rotate.").assertDoesNotExist()
    }

    @Test
    fun oneKeyIsListedMaskedWithANudgeToAddMore() {
        show(listOf("key-one-0123456789"))
        compose.onNodeWithText("API Key pool 1 Key").assertIsDisplayed()
        compose.onNodeWithText("Key 1").assertIsDisplayed()
        // default to cover the middle; no appearance
        compose.onNodeWithText("key-one-…6789").assertIsDisplayed()
        compose.onNodeWithText("key-one-0123456789").assertDoesNotExist()
        compose.onNodeWithText("In force").assertIsDisplayed()
        compose.onNodeWithText("Add a Key to the rotation pool").assertIsDisplayed()
        compose.onNodeWithText("Add a few Keys to automatically fail to rotate.").assertIsDisplayed()
        // Only one is not removed alone
        compose.onNodeWithText("Remove").assertDoesNotExist()
    }

    @Test
    fun showKeysToggleRevealsTheKeysInPlain() {
        var showKeys by mutableStateOf(false)
        compose.setContent {
            UltronProTheme {
                KeyPoolSection(listOf("key-one-0123456789"), showKeys, onToggleShow = { showKeys = !showKeys }, onRemove = {}, onAdd = {})
            }
        }
        compose.onNodeWithText("Show Key").assertIsDisplayed()
        compose.onNodeWithTag("toggle-show-keys").performClick()
        compose.onNodeWithText("key-one-0123456789").assertIsDisplayed()
        compose.onNodeWithText("Hide Key").assertIsDisplayed()
    }

    @Test
    fun severalKeysAreEachRemovableAndTheFooterExplainsRotation() {
        show(listOf("key-one-0123456789", "key-two-0123456789", "key-abc-0123456789"))
        compose.onNodeWithText("API Key pool . 3 from Key to auto-rotate").assertIsDisplayed()
        compose.onNodeWithText("Key 2").assertIsDisplayed()
        compose.onNodeWithText("Key rotates automatically. Key that encounters a 429 limit or timeout is jumped and used again, without interruption.").assertIsDisplayed()
        compose.onNodeWithTag("remove-key-0").assertIsDisplayed()
        compose.onNodeWithTag("remove-key-2").assertIsDisplayed()
        compose.onNodeWithTag("remove-key-1").performClick()
        assertEquals(listOf("key-two-0123456789"), removed)
        compose.onNodeWithText("Add API Key").performClick()
        assertEquals(1, added)
    }
}
