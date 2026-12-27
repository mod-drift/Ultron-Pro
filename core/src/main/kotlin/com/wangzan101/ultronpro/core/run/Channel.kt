package com.wangzan101.ultronpro.core.run

import com.wangzan101.ultronpro.core.action.ConfirmChoice
import kotlinx.serialization.Serializable

/**
 * One side in the channel. Private chat: [peerId] is the other party, [threadId] is this conversation.
 * In group chats, a round of @ULTRON-PRO: [group] is the group (channel) ID, reply to that area; [peerId] is the spokesperson; [threadId] Separate by "Group + Speaker",
 * Everyone's tasks, questions, and stops are in their own conversations; others' messages cannot be answered, stopped, or canceled from another's message. In private chat, [group] is null.
 */
@Serializable
data class ChannelPeer(
    val channelId: String,
    val peerId: String,
    val threadId: String,
    val group: String? = null,
    /**
     * The reply location determined when a group message triggers a task: Slack message column ts or Discord original message ID. This is only a response for this time, not part of 'who the other person is':
     * Keep long-term notes and places you will repeatedly use in the future (like timed plans) and store [[withoutReplyReference], otherwise you will always return to the original message from now on.
     */
    val replyReference: String? = null,
) {
    /** Only 'who the other party is and which conversation' remains: used to record this side long-term or compare whether it's the same party. */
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
        val restored: Boolean = false, val title: String = "ULTRON-PRO mission results",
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
 * Service number for a task: registration confirmation 'accepted:<Mission>', result 'result:<Mission>' (if conditions are not met 'condition:<Mission>'),
 * Questions in the channel 'ask:<Mission><Number>:'. The channel matches several messages from the same task accordingly, not guessing through dialogue.
 */
object RunDeliveryIds {
    fun accepted(runKey: String) = "accepted:$runKey"
    fun result(runKey: String) = "result:$runKey"
    fun condition(runKey: String) = "condition:$runKey"
    fun ask(runKey: String, id: String) = "ask:$runKey:$id"

    /** The number of this service assignment; Null when it does not belong to a task (or if the number is not as shown above). */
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

    /** Register confirmation (task "Thinking" slot). */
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

/** The channel's server clearly replied with "No Acceptance" (interface error, authentication failed): the message definitely wasn't sent. Interface exceptions for each channel implement it. */
interface ChannelRejection

/**
 * Exceptions thrown during sending are considered outcomes shared by all channels: if the server explicitly rejects ([ChannelRejection]), it is considered a failure;
 * Other IO exceptions (network disconnection, timeout, read response errors, incorrect HTTP status) are uncertain, not knowing whether the other party received it; The rest (local errors) are considered failures.
 * Cancel normal throw.
 */
fun sendOutcomeOf(e: Throwable): SendOutcome = when (e) {
    is kotlinx.coroutines.CancellationException -> throw e
    is ChannelRejection -> SendOutcome.Failed
    is java.io.IOException -> SendOutcome.Uncertain
    else -> SendOutcome.Failed
}

/** Channels handle sending and receiving without deciding who is the master or who can approve. */
interface Channel {
    val id: String
    val supportsImages: Boolean get() = false
    /** You can confirm payment within this channel (only the payment is asked, and consent is only accepted on the phone). */
    val confirms: Boolean
    fun isAlive(peer: ChannelPeer): Boolean = true
    fun start(sink: ChannelInputSink): AutoCloseable
    /** Inbound messages have been persisted as post-task confirmation; Channels without pending ledgers do not need to be implemented. */
    fun acknowledge(messageId: String) = Unit
    suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome
}

/** Pairing is not equal to the host; Only bound peers can send messages to Run. */
interface OwnerIdentity {
    fun isOwner(peer: ChannelPeer): Boolean
}

class MemoryOwnerIdentity : OwnerIdentity {
    private val owners = mutableSetOf<Pair<String, String>>()
    @Synchronized fun bind(peer: ChannelPeer) { owners += peer.channelId to peer.peerId }
    @Synchronized fun unbind(peer: ChannelPeer) { owners -= peer.channelId to peer.peerId }
    @Synchronized override fun isOwner(peer: ChannelPeer): Boolean = peer.channelId to peer.peerId in owners
}
