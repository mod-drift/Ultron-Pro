package com.wangzan101.ultronpro.about.ui

import androidx.compose.ui.test.assertTextEquals
import com.wangzan101.ultronpro.ChineseUi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.content.ClipboardManager
import com.wangzan101.ultronpro.about.CheckStatus
import com.wangzan101.ultronpro.about.UltronProLinks
import com.wangzan101.ultronpro.about.ReleaseInfo
import com.wangzan101.ultronpro.about.UpdateState
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.SystemStatus
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.chat.ui.ChatDrawer
import com.wangzan101.ultronpro.chat.ui.DrawerSections
import com.wangzan101.ultronpro.settings.ui.SettingsContent
import com.wangzan101.ultronpro.ui.awaitOne

@RunWith(AndroidJUnit4::class)
class AboutScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val r020 = ReleaseInfo(
        "0.2.0", "ULTRON-PRO 0.2.0", "### Added\n- Accessories Panel", "2026-11-05",
        "https://github.com/mod-drift/Ultron-Pro/releases/tag/v0.2.0", "https://github.com/x/ultronpro-0.2.0.apk",
    )

    private class Calls {
        val urls = mutableListOf<String>()
        var checks = 0
        var saves = 0
        var licenses = 0
    }

    private val sampleDiagnostics = "UltronPro Diagnostic information / UltronPro diagnostics\n\n[App]\nversion: 0.1.0 (build abc1234)\n"

    private fun about(update: UpdateState = UpdateState()): Calls {
        val calls = Calls()
        compose.setContent {
            UltronProTheme {
                AboutScreen(
                    versionName = "0.1.0", build = "abc1234", beta = true, update = update, issueUrl = "issue://prefilled",
                    onCheck = { calls.checks++ }, onOpenUrl = { calls.urls += it },
                    onSaveQr = { calls.saves++; true }, onOpenLicense = { calls.licenses++ }, onBack = {},
                    diagnostics = { sampleDiagnostics },
                )
            }
        }
        return calls
    }

    private fun scrollTo(text: String) {
        compose.awaitOne(text).performScrollTo()
        compose.waitForIdle()
    }

    @Test
    fun showsHeroRowsNoteAndFooter() {
        about()
        compose.onNodeWithText("ULTRON-PRO").assertIsDisplayed()
        compose.onNodeWithText(AboutCopy.TAGLINE).assertIsDisplayed()
        compose.onNodeWithText("Version 0.1.0").assertIsDisplayed()
        compose.onNodeWithText("Beta").assertIsDisplayed()
        compose.onNodeWithText(":: Build abc1234").assertIsDisplayed()
        for (t in listOf("Check for updates", "Update records", "Contact author", "Watch on X", "Feedback issues", "Open Source Repository", "Description of use", AboutCopy.DATA_NOTE, AboutCopy.AUTHOR)) {
            scrollTo(t)
            compose.onNodeWithText(t).assertIsDisplayed()
        }
        // Licences are only on footers, not single rows
        compose.onAllNodesWithText("Open Source Licence").assertCountEquals(0)
    }

    @Test
    fun externalRowsOpenLinks() {
        val calls = about()
        for (t in listOf("Watch on X", "Open Source Repository", "Description of use")) {
            scrollTo(t)
            compose.onNodeWithText(t).performClick()
        }
        assertEquals(listOf(UltronProLinks.X, UltronProLinks.REPO, UltronProLinks.README), calls.urls)
    }

    @Test
    fun footerOpensLicense() {
        val calls = about()
        compose.onNodeWithTag("about-license").performScrollTo().performClick()
        assertEquals(1, calls.licenses)
    }

    @Test
    fun feedbackSheetHasGitHubAndDiagnostics() {
        val calls = about()
        compose.onNodeWithText("Feedback issues").performClick()
        compose.awaitOne(AboutCopy.FEEDBACK_SHEET_SUB)
        compose.onAllNodesWithTag("feedback-option").assertCountEquals(2)
        compose.onNodeWithText("Copy Diagnostic Information").assertIsDisplayed()
        compose.onNodeWithText(AboutCopy.FEEDBACK_GITHUB).performClick()
        compose.waitForIdle()
        assertEquals(listOf("issue://prefilled"), calls.urls)
    }

    /** Copying diagnostics opens the preview: the whole text is visible, and the clipboard is only made after "copying". */
    @Test
    fun feedbackDiagnosticsPreviewsThenCopies() {
        about()
        compose.onNodeWithText("Feedback issues").performClick()
        compose.awaitOne("Copy Diagnostic Information").performClick()
        compose.awaitOne("Does not contain API Key, chat content and screen content")
        compose.waitUntil(5_000) { compose.onAllNodesWithText(sampleDiagnostics).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diagnostics-text").assertIsDisplayed()
        compose.onNodeWithTag("diagnostics-share").assertExists()
        compose.onNodeWithTag("diagnostics-copy").performClick()
        compose.waitForIdle()
        var clip: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val cm = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(ClipboardManager::class.java)
            clip = cm.primaryClip?.getItemAt(0)?.text?.toString()
        }
        assertEquals(sampleDiagnostics, clip)
    }

    /** Contact author panel: author microcodes, tips and save buttons are all stored, and a callback is saved. */
    @Test
    fun groupRowOpensGroupSheet() {
        val calls = about()
        scrollTo("Contact author")
        compose.onNodeWithText("Contact author").performClick()
        compose.awaitOne(AboutCopy.GROUP_SHEET_SUB).assertIsDisplayed()
        compose.onNodeWithTag("wechat-qr").assertExists()
        compose.onNodeWithText(AboutCopy.GROUP_HINT).assertExists()
        compose.onNodeWithText(AboutCopy.SAVE_QR).performClick()
        compose.waitForIdle()
        assertEquals(1, calls.saves)
    }

    @Test
    fun checkRowStartsCheckWhenNoUpdate() {
        val calls = about(UpdateState(latest = r020.copy(version = "0.1.0")))
        compose.onNodeWithText(AboutCopy.UP_TO_DATE).assertIsDisplayed()
        compose.onNodeWithText("Check for updates").performClick()
        assertEquals(1, calls.checks)
        compose.onAllNodesWithTag("update-dot", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun checkingShowsSpinner() {
        about(UpdateState(status = CheckStatus.Checking))
        compose.onNodeWithTag("update-spinner").assertExists()
    }

    @Test
    fun offlineShowsReason() {
        about(UpdateState(status = CheckStatus.Failed))
        compose.onNodeWithText(AboutCopy.OFFLINE).assertIsDisplayed()
    }

    @Test
    fun updateRowOpensUpdateSheet() {
        val calls = about(UpdateState(latest = r020, update = r020, status = CheckStatus.Done))
        compose.onNodeWithText("0.2.0 updateable").assertIsDisplayed()
        compose.onNodeWithTag("update-dot", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Check for updates").performClick()
        compose.awaitOne("Found new version of 0.2.0")
        compose.onNodeWithText("Current 0.1.0 Beta Launch").assertExists()
        compose.onNodeWithText("We'll talk later").assertExists()
        compose.onNodeWithText("Download Update").assertExists()
        compose.waitForIdle()
        assertEquals(0, calls.checks)
        assertTrue(calls.urls.isEmpty())
    }

    @Test
    fun updateWithoutApkStillOpensReleasePage() {
        val r = r020.copy(apkUrl = null)
        val calls = about(UpdateState(latest = r, update = r))
        compose.onNodeWithText("Check for updates").performClick()
        compose.awaitOne("Download from GitHub").performClick()
        assertEquals(listOf(r.pageUrl), calls.urls)
    }

    /** The next thing I know, I'm going to be able to get a new one. */
    @Test
    fun downloadedUpdateOffersInstall() {
        var installs = 0
        compose.setContent {
            UltronProTheme {
                androidx.compose.foundation.layout.Column {
                    UpdateDownloadActions(com.wangzan101.ultronpro.about.ApkDownloadState(com.wangzan101.ultronpro.about.DownloadPhase.Ready),
                        false, null, {}, { installs++ }, {})
                }
            }
        }
        compose.onNodeWithText("Install Update").performClick()
        compose.onAllNodesWithText("Delete Download").assertCountEquals(0)
        assertEquals(1, installs)
    }

    /** Not downloaded yet: button to write the installation package size; when automatic update is on, it will prompt you to connect to Wi-Fi and it will download by itself. */
    @Test
    fun notDownloadedShowsSizeAndWifiHint() {
        var downloads = 0
        compose.setContent {
            UltronProTheme {
                androidx.compose.foundation.layout.Column {
                    UpdateDownloadActions(com.wangzan101.ultronpro.about.ApkDownloadState(com.wangzan101.ultronpro.about.DownloadPhase.Idle),
                        false, null, { downloads++ }, {}, {}, size = 38L * 1000 * 1000, autoOnWifi = true)
                }
            }
        }
        compose.onNodeWithText("Download Update . 38", substring = true).performClick()
        compose.onNodeWithText("Connect to Wi-Fi").assertExists()
        assertEquals(1, downloads)
    }

    @Test
    fun downloadingShowsProgressAndCanBeCancelled() {
        var deletes = 0
        compose.setContent {
            UltronProTheme {
                androidx.compose.foundation.layout.Column {
                    UpdateDownloadActions(com.wangzan101.ultronpro.about.ApkDownloadState(com.wangzan101.ultronpro.about.DownloadPhase.Downloading, 50, 100),
                        false, null, {}, {}, { deletes++ })
                }
            }
        }
        compose.onNodeWithTag("update-progress").assertExists()
        compose.onNodeWithText("Downloading 50%").assertExists()
        compose.onNodeWithText("Delete Download").performClick()
        assertEquals(1, deletes)
    }

    @Test
    fun failedDownloadCanBeRetried() {
        var retries = 0
        compose.setContent {
            UltronProTheme {
                androidx.compose.foundation.layout.Column {
                    UpdateDownloadActions(com.wangzan101.ultronpro.about.ApkDownloadState(com.wangzan101.ultronpro.about.DownloadPhase.Failed),
                        false, null, { retries++ }, {}, {})
                }
            }
        }
        compose.onNodeWithText("Redownload").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun changelogSheetShowsLatestNotes() {
        val calls = about(UpdateState(latest = r020))
        compose.onNodeWithText("Update records").performClick()
        compose.awaitOne(AboutCopy.CHANGELOG_ALL)
        compose.onNodeWithText("0.2.0 · 2026-11-05").assertExists()
        compose.onNodeWithText(AboutCopy.CHANGELOG_ALL).performClick()
        compose.waitForIdle()
        assertEquals(listOf(UltronProLinks.RELEASES), calls.urls)
    }

    /** New edition: Set the left "update" button at the top of the sidebar, click it to open the new version; the gears are not red dots because of the new version. */
    @Test
    fun drawerShowsUpdateButtonWhenUpdateAvailable() {
        val calls = mutableListOf<String>()
        compose.setContent {
            UltronProTheme {
                ChatDrawer(
                    Prerequisites.Check(emptyList()), DrawerSections(emptyList(), emptyList()),
                    onNew = {},
                    onSettings = { calls += "settings" }, onOpen = {},
                    onUpdate = { calls += "update" },
                )
            }
        }
        compose.onAllNodesWithTag("drawer-settings-dot", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("drawer-update").assertTextEquals("Update").performClick()
        compose.onNodeWithTag("drawer-settings").performClick()
        assertEquals(listOf("update", "settings"), calls)
    }

    @Test
    fun drawerSettingsNoDotWhenAllReady() {
        compose.setContent {
            UltronProTheme {
                ChatDrawer(
                    Prerequisites.Check(emptyList()), DrawerSections(emptyList(), emptyList()),
                    onNew = {}, onSettings = {}, onOpen = {},
                )
            }
        }
        compose.onNodeWithTag("drawer-settings").assertIsDisplayed()
        compose.onAllNodesWithTag("drawer-settings-dot", useUnmergedTree = true).assertCountEquals(0)
    }

    /** Sets the line on the first page "ULTRON-PRO": A new version of the page "x to update" has a red dot. */
    @Test
    fun settingsAboutRowShowsUpdate() {
        compose.setContent {
            UltronProTheme {
                SettingsContent(
                    status = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true),
                    androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {},
                    versionName = "0.1.0", updateVersion = "0.2.0",
                )
            }
        }
        scrollTo("0.2.0 updateable")
        compose.onNodeWithText("0.2.0 updateable").assertIsDisplayed()
        compose.onNodeWithTag("update-dot", useUnmergedTree = true).assertExists()
    }
}
