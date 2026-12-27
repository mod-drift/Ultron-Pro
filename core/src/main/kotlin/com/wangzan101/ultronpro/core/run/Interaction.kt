package com.wangzan101.ultronpro.core.run

/** Questions are sent from AgentLoop and delivered through the current channel; The answer still only comes from RunInbox. */
interface Interaction {
    suspend fun publish(ask: Delivery.Ask): DeliveryState
    fun resolved(askId: String)
    /** Message channels for sending questions to the owner (not the SIM card on the phone): Tasks not next to the phone (scheduled) can also be asked through the device. */
    val remote: Boolean get() = false
}

/** Today's interface and notifications are displayed by the App Status subscription and are considered visible upon release. */
object LocalInteraction : Interaction {
    override suspend fun publish(ask: Delivery.Ask) = DeliveryState.Delivered
    override fun resolved(askId: String) = Unit
}

class ChannelInteraction(
    private val outbox: Outbox,
    private val channel: Channel,
    private val peer: ChannelPeer,
    /** Task to ask ([RunDeliveryIds]); Once you bring it, the channel can match your question with other information about the task. */
    private val runKey: String? = null,
    override val remote: Boolean = false,
    /** How to confirm questions in the channel (tell the owner to reply with "1" agree); Issue as is when null. */
    private val confirmText: ((String) -> String)? = null,
) : Interaction {
    override suspend fun publish(ask: Delivery.Ask): DeliveryState {
        val worded = if (ask.kind == Delivery.Ask.Kind.Confirm && confirmText != null) ask.copy(text = confirmText.invoke(ask.text)) else ask
        return outbox.deliver(channel, peer, if (runKey == null) worded else worded.copy(id = RunDeliveryIds.ask(runKey, worded.id))).state
    }
    override fun resolved(askId: String) = Unit
}
