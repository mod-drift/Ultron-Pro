package com.wangzan101.ultronpro.channel

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.run.ChannelCommands
import com.wangzan101.ultronpro.core.run.ChannelInput
import com.wangzan101.ultronpro.core.run.ChannelInputSink
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.i18n.tr
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** There is a message in the channel inbox that has been noted but not yet confirmed. The archives of each channel share this record. */
@Serializable
data class PendingChannelMessage(
    val messageId: String,
    val peer: ChannelPeer,
    val text: String,
    val replyToAskId: String? = null,
    /**
     * Only one prompt will be replied ([text] is the prompt), and the task cannot be completed: the picture is confiscated, and the message type is not supported ([ChannelInbox.isUnsupported]).
     * You cannot let a task run with missing attachments. The old field names will be used in the archive.
     */
    @SerialName("imageFailure") val noticeOnly: Boolean = false,
    /** Null identifies journal records written before image replies were marked explicitly. */
    val requireMatchingAsk: Boolean? = null,
    /**
     * The message that started the task also contained attachments that could not be received (pictures and files were mixed in one message, and the picture started the task as usual): Reply to this sentence before handing over the task.
     * Place the order along with this record, and start over with the task when re-investing.
     */
    val alsoNotice: String? = null,
)

/**
 * General rules for receiving messages through remote channels, please click here for WeChat, Telegram, and Discord:
 * - When the task is waiting for the user's answer, the new message will carry the question number, so that the gateway will treat it as an answer instead of a new task;
 * - A pure "stop" without a quote reply without a number makes it stop the entire line;
 * - If the question in a message with a picture is changed before and after receiving the picture, you will only confirm the acceptance and do not respond appropriately;
 * - For messages that cannot be received and the message type is not supported ([isUnsupported]), only one [Delivery.Notice] message will be replied and confirmed again, and the task will not be completed;
 * - When pictures are mixed with other attachments in a message, the pictures will still perform their tasks, and the ones that cannot be collected will receive another prompt ([PendingChannelMessage.alsoNotice]).
 *
 * Each channel will only hand over the message here after confirming that it is the bound owner (or the party in the group that the group chat switch allows to receive), and other people's messages will still be ignored in the channel.
 * Each speaker in the group has a line (see ChannelPeer.group). Question numbering, stopping, and canceling are only in his own line, and he cannot touch other people's tasks.
 */
class ChannelInbox(
    private val channelId: String,
    private val activeAsk: (String) -> Delivery.Ask?,
    private val reportNotice: suspend (ChannelPeer, Delivery.Notice) -> Unit,
) {
    /** This line is waiting for the question number entered by the user; confirmation questions are not counted (remote channels do not confirm). */
    fun inputAskId(threadId: String): String? =
        activeAsk(threadId)?.takeIf { it.kind == Delivery.Ask.Kind.Input }?.askId

    /** The question number that should be included in a plain text message. [quotesMessage]: Whether the user quoted a reply to a message. */
    fun textReplyTo(askId: String?, text: String, quotesMessage: Boolean): String? =
        askId.takeUnless { !quotesMessage && ChannelCommands.isStop(text) }

    /**
     * Messages that ULTRON-PRO cannot receive: There are attachments such as files, voices, and videos that are not pictures, or there are neither words nor pictures (stickers, locations...).
     * [text] is the text of the prompt word put together by the channel (including quotes); [hasImages] with or without pictures (pictures in quotes are also counted and are only used to determine whether there is content);
     * [otherAttachments] With or without other attachments.
     */
    fun isUnsupported(text: String, hasImages: Boolean, otherAttachments: Boolean): Boolean =
        otherAttachments || (text.isBlank() && !hasImages)

    /** The unsupported message is returned to the owner by pressing the current language of the App. */
    fun unsupportedText(): String = tr(R.string.channel_unsupported_message)

    /**
     * How to receive this message from a channel (Discord, Slack) that can have multiple attachments in one message: [unsupported] When true, the entire message will only reply with a prompt and no task;
     * Otherwise [alsoNotice] is the sentence that needs to be replied before handing over the task: when the picture is mixed with other attachments, do not let those who cannot accept it drag the picture down together.
     * Pictures work as usual (same as Telegram albums mixed with videos).
     *
     * The attachments that cannot be received can only be ignored if the message itself contains the picture ([ownImages]); the picture in the reference ([quotedImages]) can only be used when the message can originally start the task.
     * Bring it in as context: Reply to a message with a picture, I only sent a file, and still only replied to the prompt, and did not use the picture in the quote to start a task that the user did not ask for.
     */
    fun verdict(text: String, ownImages: Boolean, otherAttachments: Boolean, quotedImages: Boolean = false): Pair<Boolean, String?> =
        if (ownImages) false to if (otherAttachments) unsupportedText() else null
        else isUnsupported(text, hasImages = quotedImages, otherAttachments) to null

    suspend fun dispatch(
        pending: PendingChannelMessage,
        sink: ChannelInputSink,
        acknowledge: () -> Unit,
        requireMatchingAsk: Boolean = pending.requireMatchingAsk ?: false,
    ) {
        if (pending.noticeOnly) {
            val notice = Delivery.Notice(
                "$channelId:notice:${pending.peer.threadId}:${pending.messageId}",
                pending.peer.threadId,
                pending.text,
            )
            reportNotice(pending.peer, notice)
            acknowledge()
        } else {
            // Respond to the prompt first and then turn in the task. The order is the same as answering the prompt.
            pending.alsoNotice?.let {
                reportNotice(pending.peer, Delivery.Notice(
                    "$channelId:notice:${pending.peer.threadId}:${pending.messageId}:attachments", pending.peer.threadId, it,
                ))
            }
            sink.receive(ChannelInput.Text(pending.peer, pending.messageId, pending.text, pending.replyToAskId, requireMatchingAsk))
        }
    }
}
