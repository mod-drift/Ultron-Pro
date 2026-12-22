package com.wangzan101.ultronpro.core.run

import com.wangzan101.ultronpro.core.action.ConfirmChoice
import kotlinx.serialization.Serializable

/**
 * A party in the channel. Private chat: [peerId] is the other party, [threadId] is the conversation.
 * @ULTRON-PRO round: [group] is a group (channel) id, which is sent back there; [peerId] is the spokesperson; [threadId] is separated by "group + spokesperson" and the [threadId] is the only one that is able to communicate with the other
 * The mission, the questions, the conversation, the conversation, the other people's news can't answer, stop, or cancel. [group] is null.
 */
@Serializable
data class ChannelPeer(
    val channelId: String,
    val peerId: String,
    val threadId: String,
    val group: String? = null,
    /**
     * The response position established when the group message triggers the task: Slack message line ts or Discord message id. This is only the response, not part of "Who's the Other":
     * Save [withoutReplyReference] for long-term notes and repeated use in the future (scheduled plans, etc.), otherwise you will return to the original message every time in the future.
     */
    val replyReference: String? = null,
) {
    /** The only thing left is "who the other party is, what conversation": long-term recording of this side, or comparison of the same side, is used. */
    fun withoutReplyReference(): ChannelPeer = if (replyReference == null) this else copy(replyReference = null)
}

sealed interface Delivery {
    val id: String
    val threadId: String

    data class Ask(
        override val id: String, override val threadId: String, val askId: String,
        val kind: Kind, val text: String,
    ) : Delivery {
        enum class Kind { Input, Confirm, Takeover }
    }

    data class Result(
        override val id: String, override val threadId: String, val text: String,
        val restored: Boolean = false, val title: String = "ULTRON-PRO Task Result",
    ) : Delivery
    /** A file explicitly exported by this task; hosts resolve the opaque URI, never a model-supplied path. */
    data class Image(
        override val id: String, override val threadId: String,
        val uri: String, val name: String, val size: Long, val sha256: String? = null,
    ) : Delivery
    data class Progress(override val id: String, override val threadId: String, val text: String) : Delivery
    data class Notice(override val id: String, override val threadId: String, val text: String) : Delivery
}

/**
 * Service number of the task:Registration confirmed `accepted:<Tasks>`Results `result:<Tasks>`(When the conditions are not met `condition:<Tasks>`)、
 * Questions in the channel. `ask:<Tasks>:<Numbering>`. The channel matches several messages from the same mission.,Not in the conversation.
 */
object RunDeliveryIds {
    fun accepted(runKey: String) = "accepted:$runKey"
    fun result(runKey: String) = "result:$runKey"
    fun condition(runKey: String) = "condition:$runKey"
    fun ask(runKey: String, id: String) = "ask:$runKey:$id"

    /** The number of the task to which this delivery belongs; it is null when it does not belong to a task (or the number is not as shown above). */
    fun runKey(delivery: Delivery): String? {
        val prefixes = when (delivery) {
            is Delivery.Notice -> listOf("accepted:")
            is Delivery.Result -> listOf("result:", "condition:")
            is Delivery.Ask -> listOf("ask:")
            is Delivery.Image, is Delivery.Progress -> return null
        }
        val prefix = prefixes.firstOrNull { delivery.id.startsWith(it) } ?: return null
        return delivery.id.removePrefix(prefix).substringBefore(':').ifEmpty { null }
    }

    /** The registration confirmed (the "working" of the mission takes precedence). */
    fun isAccepted(delivery: Delivery) = delivery is Delivery.Notice && runKey(delivery) != null
}

sealed interface ChannelInput {
    val peer: ChannelPeer
    data class Text(
        override val peer: ChannelPeer, val messageId: String, val text: String, val replyToAskId: String? = null,
        val requireMatchingAsk: Boolean = false,
    ) : ChannelInput
    data class Confirm(override val peer: ChannelPeer, val askId: String, val choice: ConfirmChoice) : ChannelInput
    data class Stop(override val peer: ChannelPeer, val runId: RunId) : ChannelInput
}

fun interface ChannelInputSink { suspend fun receive(input: ChannelInput) }

enum class SendOutcome { Delivered, Failed, Uncertain }

/** The service of the channel clearly returns "no" (interface error, failure of assurance): The message must not have been sent. The interface of the channels has been abnormally effective. */
interface ChannelRejection

/**
 * What kind of outcome is the exception thrown when sending, shared by all channels: if the server explicitly rejects it ([ChannelRejection]), it will be considered a failure;
 * Other IO exceptions (network disconnection, timeout, read response error, incorrect HTTP status) are considered uncertain if the other party does not know whether they received it or not; the rest (local errors) are considered failures.
 * Cancellation is thrown as usual.
 */
fun sendOutcomeOf(e: Throwable): SendOutcome = when (e) {
    is kotlinx.coroutines.CancellationException -> throw e
    is ChannelRejection -> SendOutcome.Failed
    is java.io.IOException -> SendOutcome.Uncertain
    else -> SendOutcome.Failed
}

/** The channel is responsible for sending and receiving, and does not decide who is the owner or who can approve. */
interface Channel {
    val id: String
    val supportsImages: Boolean get() = false
    /** Can answer payment confirmation in this channel (only payment is asked, only agreed on mobile phone). */
    val confirms: Boolean
    fun isAlive(peer: ChannelPeer): Boolean = true
    fun start(sink: ChannelInputSink): AutoCloseable
    /** Confirm after the inbound message has been persisted as a task; channels without pending ledgers do not need to be implemented. */
    fun acknowledge(messageId: String) = Unit
    suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome
}

/** Pairing is not equal to the master; only bound peers can send messages to Run. */
interface OwnerIdentity {
    fun isOwner(peer: ChannelPeer): Boolean
}

class MemoryOwnerIdentity : OwnerIdentity {
    private val owners = mutableSetOf<Pair<String, String>>()
    @Synchronized fun bind(peer: ChannelPeer) { owners += peer.channelId to peer.peerId }
    @Synchronized fun unbind(peer: ChannelPeer) { owners -= peer.channelId to peer.peerId }
    @Synchronized override fun isOwner(peer: ChannelPeer): Boolean = peer.channelId to peer.peerId in owners
}
