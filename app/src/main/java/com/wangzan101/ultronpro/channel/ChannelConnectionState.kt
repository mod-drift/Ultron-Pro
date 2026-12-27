package com.wangzan101.ultronpro.channel

/** The connection status of remote channels (WeChat, Telegram, Discord, Slack) is maintained by [ChannelLinkRuntime], and the settings page is displayed by clicking it. */
sealed interface ChannelConnectionState {
    data object Off : ChannelConnectionState
    /** Not bound, or the certificate has been revoked/invalidated: You must rebind to receive messages again. */
    data object NeedsBinding : ChannelConnectionState
    data object Connecting : ChannelConnectionState
    data object Connected : ChannelConnectionState
    data class Failed(val message: String) : ChannelConnectionState
}
