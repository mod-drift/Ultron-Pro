package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.RunOrigin

/**
 * When starting a run, decide whether the task can be unlocked when the screen is locked: always possible for scheduled tasks; interface tasks, tasks handed over by computer and web version AI (MCP),
 * The chat software is sent with a switch ([unlockEnabled]) to "Cellphone Operations, Zip-Chip-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Clock-Close-Close-Close-Class-Close-Class-Class-Class-Class-Class-Class-Class-Call-Class-Class-Call-Class-Call-Call-Class-Call-Call-Call-Class-Call-Call-Call-Call-Call-Call-Call-Call-Call-Cy-Call-Call-Call-Call-Clock-Clock-Call-Clock-Call-Call-Call-Call-
 * Subtasks can never be unlocked.
 *
 * The channel mission also identified this person: [channelUnlock], via the channel id, who returned to the channel to review the peer decision (only the person who was bound was in private conversations), and the other two who were arrested were arrested
 * Return null when the channel does not support unlocking (or is not recognized). Do not write down each channel ID one by one.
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
