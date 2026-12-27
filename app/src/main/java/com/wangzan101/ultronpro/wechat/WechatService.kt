package com.wangzan101.ultronpro.wechat

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.channel.ChannelKeepAliveService

/** Only keep WeChat long polling active; Task execution is still managed by TaskService. Start-stop rules are shown in [ChannelKeepAliveService]. */
class WechatService : ChannelKeepAliveService() {
    override val channelId = WechatChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val titleRes = R.string.wechat_notif_title
    override val bodyRes = R.string.wechat_notif_body
    override val turnOffRes = R.string.wechat_turn_off

    companion object {
        const val ACTION_TURN_OFF = "com.wangzan101.ultronpro.wechat.TURN_OFF"
        /** Offset with the foreground notifications for [com.wangzan101.ultronpro.mcp.McpService](30_001), [com.wangzan101.ultronpro.settings.ChatGptSignInService](30_002): they may be open at the same time. */
        internal const val NOTIFICATION_ID = 30_003
    }
}
