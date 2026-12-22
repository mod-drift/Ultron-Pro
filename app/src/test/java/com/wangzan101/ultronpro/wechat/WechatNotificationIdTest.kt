package com.wangzan101.ultronpro.wechat

import com.wangzan101.ultronpro.settings.ChatGptSignInService
import org.junit.Assert.assertEquals
import org.junit.Test

class WechatNotificationIdTest {
    /** Notifications with the same number that are sent later override those that are sent first: front-end services that can be opened at the same time use their own numbers. */
    @Test fun foregroundServicesUseTheirOwnIds() {
        val ids = mapOf(
            "WechatService" to WechatService.NOTIFICATION_ID,
            "ChatGptSignInService" to ChatGptSignInService.NOTIFICATION_ID,
            "TelegramService" to com.wangzan101.ultronpro.telegram.TelegramService.NOTIFICATION_ID,
            "DiscordService" to com.wangzan101.ultronpro.discord.DiscordService.NOTIFICATION_ID,
            "SlackService" to com.wangzan101.ultronpro.slack.SlackService.NOTIFICATION_ID,
        )
        assertEquals(ids.toString(), ids.size, ids.values.toSet().size)
    }
}
