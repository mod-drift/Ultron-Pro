package com.wangzan101.ultronpro.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Set the upper level of the subpage: the top bar return button and the system return key share the [parent] table.
 * In the past, I wrote one set for each of the two places. When returning, the plug-in, list and workflow skipped the previous layer and returned directly to the settings homepage.
 */
class SettingsNavigationTest {
    /** Pages opened directly from elsewhere (common tasks in the sidebar, mobile phone operations in repair): return to the original place, without returning to the settings homepage first; click on the next layer in as usual. */
    @Test
    fun aPageOpenedDirectlyReturnsToWhereItWasOpenedFrom() {
        for (page in listOf(SettingsPage.Recommendations, SettingsPage.PhoneOps)) {
            assertEquals("$page returns exit settings when it is opened directly", null, page.backTo(page))
            assertEquals("$page returns home page when you come in from the set-up of the front page", SettingsPage.Home, page.backTo(null))
        }
    }

    /** If you jump to a page across branches in settings (mobile operation › root → Advanced › root), return to the page where you jumped from, without returning to the parent branch. */
    @Test
    fun aPageJumpedToReturnsToWhereTheJumpStarted() {
        val jump = SettingsJump(SettingsPage.PhoneOps, SettingsPage.Root)
        assertEquals(SettingsPage.PhoneOps, SettingsPage.Root.backTo(null, jump))
        assertEquals(SettingsPage.Advanced, SettingsPage.Root.backTo(null))
        // The default hint for the function page goes to the permission page and returns to the function page
        assertEquals(SettingsPage.Proactive, SettingsPage.Permissions.backTo(null, SettingsJump(SettingsPage.Proactive, SettingsPage.Permissions)))
    }

    @Test
    fun subPagesReturnToThePageTheyCameFrom() {
        assertEquals(SettingsPage.Home, SettingsPage.Home.parent())

        for (page in listOf(
            SettingsPage.Advanced, SettingsPage.PhoneOps,
            SettingsPage.MessagingChannels, SettingsPage.Capsule,
            SettingsPage.Language, SettingsPage.Recommendations,
            SettingsPage.Proactive, SettingsPage.Backup, SettingsPage.Permissions,
        )) assertEquals("$page should return to the settings homepage", SettingsPage.Home, page.parent())

        for (page in listOf(
            SettingsPage.Wechat, SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack,
        )) assertEquals("$page should return message channels", SettingsPage.MessagingChannels, page.parent())

        assertEquals(SettingsPage.PhoneOps, SettingsPage.AppPace.parent())
        assertEquals(SettingsPage.Capsule, SettingsPage.CapsuleEntries.parent())

        for (page in listOf(
            SettingsPage.Sandbox, SettingsPage.Plugins,
            SettingsPage.Root, SettingsPage.Developer,
        )) assertEquals("$page should return Advanced", SettingsPage.Advanced, page.parent())
        // Connecting computers (telephones), MCP servers (capability) are all set on the front page, and back to set the first page
        assertEquals(SettingsPage.PhoneOps, SettingsPage.SelfCheck.parent())
        assertEquals(SettingsPage.Home, SettingsPage.ComputerAccess.parent())
        assertEquals(SettingsPage.Home, SettingsPage.McpServers.parent())

        // Users normally find the pages back: page search on the front page, folders and applications are on the mobile phone, environment variables are in the plugin
        assertEquals(SettingsPage.Home, SettingsPage.WebSearch.parent())
        assertEquals(SettingsPage.PhoneOps, SettingsPage.DeviceDirectories.parent())
        assertEquals(SettingsPage.PhoneOps, SettingsPage.AppAccess.parent())
        assertEquals(SettingsPage.Plugins, SettingsPage.EnvVars.parent())
        assertEquals(SettingsPage.Developer, SettingsPage.RunStats.parent())
    }

    /** Each page can follow the previous layer to return to the settings home page, without loops or getting stuck in the middle. */
    @Test
    fun everyPageReachesHomeWithoutCycles() {
        for (page in SettingsPage.entries) {
            var current = page
            val seen = mutableSetOf<SettingsPage>()
            while (current != SettingsPage.Home) {
                assertTrue("$page returns chain with ring: $seen", seen.add(current))
                current = current.parent()
            }
        }
    }
}
