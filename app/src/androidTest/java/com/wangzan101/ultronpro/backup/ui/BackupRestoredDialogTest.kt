package com.wangzan101.ultronpro.backup.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.backup.BackupEntryInfo
import com.wangzan101.ultronpro.backup.BackupManifest
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The only exit that can be "Close ULTRON-PRO" is the window after the backup has been restored.
 * The return key should not turn it off - the process still contains the service providers, conversations and projects before importing, allowing the user to return to the interface.
 * What I write after that falls on the file that was just restored.
 */
@RunWith(AndroidJUnit4::class)
class BackupRestoredDialogTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val manifest = BackupManifest(
        appVersionName = "0.1.55", appVersionCode = 56, exportedAtEpochMs = 0,
        entries = List(3) { BackupEntryInfo("files/f$it.json", encrypted = false) },
    )

    private fun dialog(onCloseApp: () -> Unit = {}) {
        compose.setContent { UltronProTheme { BackupRestoredDialog(manifest, onCloseApp) } }
        compose.onNodeWithText("Backup Restored").assertIsDisplayed()
        compose.onNodeWithText("3 files have been restored.").assertIsDisplayed()
    }

    @Test
    fun backPressLeavesTheDialogInPlace() {
        dialog()
        Espresso.pressBack()
        compose.onNodeWithText("Backup Restored").assertIsDisplayed()
    }

    @Test
    fun thereIsNoCancelButton() {
        dialog()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
    }

    @Test
    fun closeUltronProIsTheActionAndStillWorksAfterABackPress() {
        var closed = 0
        dialog(onCloseApp = { closed++ })
        Espresso.pressBack()
        compose.onNodeWithText("Close ULTRON-PRO").performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }
}
