package com.wangzan101.ultronpro.settings.ui

/** Subpages accessible in settings; [Home] is the homepage for setting up, and [Advanced] only holds the entry points for extension, troubleshooting, and debugging. */
enum class SettingsPage { Home, Advanced, AppAccess, PhoneOps, MessagingChannels, Wechat, Telegram, Discord, Slack, AppPace, Capsule, CapsuleEntries, Language, Recommendations, Sandbox, Plugins, EnvVars, SelfCheck, ComputerAccess, McpServers, Root, Developer, DeviceDirectories, RunStats, Proactive, ProactiveDiag, Backup, WebSearch, Permissions }

/**
 * The previous layer of the subpage. Use the top column return button and system return button to navigate through this table; don't record them separately on each subpage—
 * If you write one set for each of the two places, you'll miss it, and when you go back, you'll be redirected directly to the settings homepage. [Home] No one went up, returned to themselves.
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
 * On this page, click 'Return': [entry] is the page opened directly from elsewhere (see SettingsScreen's openPage). Returning above it leaves Settings (null),
 * Return to the place where it was opened; [jump] is the page that jumps across branches in the settings; return to the page where it jumped out; The remaining pages [parent] go back layer by layer.
 */
internal fun SettingsPage.backTo(entry: SettingsPage?, jump: SettingsJump? = null): SettingsPage? = when {
    this == entry -> null
    jump != null && jump.to == this -> jump.from
    else -> parent()
}

/**
 * In settings, jumping from one page to another in a subtree (for example, in Mobile Controls › Built-in Assistant, click root to Advanced › root):
 * Return back to [from] on [to], without pressing [parent] to back to another branch.
 */
internal data class SettingsJump(val from: SettingsPage, val to: SettingsPage)

/** Depth in the settings hierarchy for directional NavSlide transitions. */
internal fun SettingsPage.depth(): Int = when (this) {
    SettingsPage.Home -> 0
    else -> 1 + parent().depth()
}
