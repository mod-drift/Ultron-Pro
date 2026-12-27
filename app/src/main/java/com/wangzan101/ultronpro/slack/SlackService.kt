package com.wangzan101.ultronpro.slack

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.channel.ChannelKeepAliveService

/** Only long connections in Slack Socket Mode are kept alive; tasks are still running in TaskService. See [ChannelKeepAliveService] for start and stop rules. */
class SlackService : ChannelKeepAliveService() {
    override val channelId = SlackChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val titleRes = R.string.slack_title
    override val bodyRes = R.string.slack_notif_body
    override val turnOffRes = R.string.slack_notif_turn_off

    companion object {
        const val ACTION_TURN_OFF = "com.wangzan101.ultronpro.slack.TURN_OFF"
        /** Staggered with McpService(30_001), ChatGptSignInService(30_002), WechatService(30_003), TelegramService(30_004), DiscordService(30_005). */
        internal const val NOTIFICATION_ID = 30_006
    }
}
