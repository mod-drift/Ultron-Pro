package com.wangzan101.ultronpro.core.run

/** Questions are sent from AgentLoop and delivered by the current channel; answers are still only returned from RunInbox. */
interface Interaction {
    suspend fun publish(ask: Delivery.Ask): DeliveryState
    fun resolved(askId: String)
    /** Send questions to the message channel of the phone owner (not the card on the phone): Tasks (scheduled) that are not next to the phone can also ask the phone owner through this. */
    val remote: Boolean get() = false
}

/** The interface and notification for today is shown by the App subscription status and is considered visible when published. */
object LocalInteraction : Interaction {
    override suspend fun publish(ask: Delivery.Ask) = DeliveryState.Delivered
    override fun resolved(askId: String) = Unit
}

class ChannelInteraction(
    private val outbox: Outbox,
    private val channel: Channel,
    private val peer: ChannelPeer,
    /** The task of asking questions ([RunDeliveryIds]); bringing the back channel can match the questions with other information about this task. */
    private val runKey: String? = null,
    override val remote: Boolean = false,
    /** The question of confirmation is what it says in the channel (to tell the owner that he agreed to "1"); it was sent as it was when null was sent. */
    private val confirmText: ((String) -> String)? = null,
) : Interaction {
    override suspend fun publish(ask: Delivery.Ask): DeliveryState {
        val worded = if (ask.kind == Delivery.Ask.Kind.Confirm && confirmText != null) ask.copy(text = confirmText.invoke(ask.text)) else ask
        return outbox.deliver(channel, peer, if (runKey == null) worded else worded.copy(id = RunDeliveryIds.ask(runKey, worded.id))).state
    }
    override fun resolved(askId: String) = Unit
}
