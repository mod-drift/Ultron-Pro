package com.wangzan101.ultronpro.discord

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.channel.ChannelKeepAliveService

/** Only keep the Discord gateway alive for long connections; The task is still running in TaskService. Start-stop rules are shown in [ChannelKeepAliveService]. */
class DiscordService : ChannelKeepAliveService() {
    override val channelId = DiscordChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val titleRes = R.string.discord_title
    override val bodyRes = R.string.discord_notif_body
    override val turnOffRes = R.string.discord_notif_turn_off

    companion object {
        const val ACTION_TURN_OFF = "com.wangzan101.ultronpro.discord.TURN_OFF"
        /** Offset with McpService(30_001), ChatGptSignInService(30_002), WechatService(30_003), TelegramService(30_004). */
        internal const val NOTIFICATION_ID = 30_005
    }
}
