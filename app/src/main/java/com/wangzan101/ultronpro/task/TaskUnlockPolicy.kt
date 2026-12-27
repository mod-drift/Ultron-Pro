package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.RunOrigin

/**
 * When running, decide whether the task can be unlocked when the screen is locked: timed tasks can always be done; interface tasks, tasks handed over by computer and web version AI (MCP),
 * The tasks assigned by the chat software all follow the "Mobile Operation › Lock Screen › Bright Screen and Unlock" switch ([unlockEnabled]). Still reread when actually unlocked.
 * Subtasks can never be unlocked.
 *
 * The channel task also requires the platform to recognize this person: [channelUnlock] According to the channel id, return to the channel to review the peer's judgment (only the bound person is recognized in the private chat),
 * Returns null if the channel does not support unlocking (or is not recognized). Do not write down each channel ID one by one.
 */
internal fun taskUnlockAuthorization(
    origin: RunOrigin,
    peer: ChannelPeer?,
    unlockEnabled: () -> Boolean = { false },
    channelUnlock: (channelId: String) -> ((ChannelPeer) -> Boolean)?,
): (() -> Boolean)? = when {
    origin == RunOrigin.Trigger -> ({ true })
    origin == RunOrigin.Channel -> peer?.takeIf { unlockEnabled() }?.let { p ->
        channelUnlock(p.channelId)?.takeIf { it(p) }?.let { canUnlock -> { unlockEnabled() && canUnlock(p) } }
    }
    (origin == RunOrigin.Ui || origin == RunOrigin.Mcp) && unlockEnabled() -> ({ unlockEnabled() })
    else -> null
}
