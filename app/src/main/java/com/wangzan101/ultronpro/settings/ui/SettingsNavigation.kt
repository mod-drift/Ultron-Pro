package com.wangzan101.ultronpro.settings.ui

/** The subpages that can be entered in the settings; [Home] is the settings home page, and [Advanced] only contains the entrance for expansion, troubleshooting, and debugging. */
enum class SettingsPage { Home, Advanced, AppAccess, PhoneOps, MessagingChannels, Wechat, Telegram, Discord, Slack, AppPace, Capsule, CapsuleEntries, Language, Recommendations, Sandbox, Plugins, EnvVars, SelfCheck, ComputerAccess, McpServers, Root, Developer, DeviceDirectories, RunStats, Proactive, ProactiveDiag, Backup, WebSearch, Permissions }

/**
 * One level above the subpage. The return button on the top bar and the system return key all follow this table. Don’t write them down on each sub-page——
 * If you write one set in each place, it will be missed. When you return, you will jump directly to the settings homepage. [Home] There is no previous level, return to yourself.
 */
internal fun SettingsPage.parent(): SettingsPage = when (this) {
    SettingsPage.Home -> SettingsPage.Home
    SettingsPage.Advanced, SettingsPage.PhoneOps,
    SettingsPage.MessagingChannels, SettingsPage.Capsule,
    SettingsPage.Language, SettingsPage.Recommendations,
    SettingsPage.Proactive, SettingsPage.Backup, SettingsPage.WebSearch,
    SettingsPage.ComputerAccess, SettingsPage.McpServers, SettingsPage.Permissions -> SettingsPage.Home
    SettingsPage.Wechat, SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack -> SettingsPage.MessagingChannels
    SettingsPage.CapsuleEntries -> SettingsPage.Capsule
    SettingsPage.Sandbox, SettingsPage.Plugins,
    SettingsPage.Root, SettingsPage.Developer -> SettingsPage.Advanced
    SettingsPage.EnvVars -> SettingsPage.Plugins
    SettingsPage.DeviceDirectories, SettingsPage.AppAccess, SettingsPage.SelfCheck, SettingsPage.AppPace -> SettingsPage.PhoneOps
    SettingsPage.RunStats, SettingsPage.ProactiveDiag -> SettingsPage.Developer
}

/**
 * Where to go by pressing return on this page: [entry] is the page opened directly from elsewhere (see openPage of SettingsScreen). Returning on it will leave the settings (null),
 * Go back to the place where you opened it; [jump] is the page that jumped across branches in the settings, return to the page that jumped out; the remaining pages go back layer by layer according to [parent].
 */
internal fun SettingsPage.backTo(entry: SettingsPage?, jump: SettingsJump? = null): SettingsPage? = when {
    this == entry -> null
    jump != null && jump.to == this -> jump.from
    else -> parent()
}

/**
 * Jump from one page to another page in another sub-tree in settings (for example, click root in Mobile Operation › Built-in Assistant and go to Advanced › root):
 * Return to [from] on [to], and return to other branches without pressing [parent].
 */
internal data class SettingsJump(val from: SettingsPage, val to: SettingsPage)

/** Depth in the settings hierarchy for directional NavSlide transitions. */
internal fun SettingsPage.depth(): Int = when (this) {
    SettingsPage.Home -> 0
    else -> 1 + parent().depth()
}
