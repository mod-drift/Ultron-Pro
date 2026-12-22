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

/** A message in the channel inbox that has been noted but not yet confirmed. The archives of each channel share this record. */
@Serializable
data class PendingChannelMessage(
    val messageId: String,
    val peer: ChannelPeer,
    val text: String,
    val replyToAskId: String? = null,
    /**
     * Only one prompt is returned ([text] is the prompt), and the task cannot be completed: the picture is confiscated, and the message type is not supported ([ChannelInbox.isUnsupported]).
     * Cannot allow missions to run with missing attachments. The old field names will be used in the archive.
     */
    @SerialName("imageFailure") val noticeOnly: Boolean = false,
    /** Null identifies journal records written before image replies were marked explicitly. */
    val requireMatchingAsk: Boolean? = null,
    /**
     * The message that started the task also contained attachments that could not be received (pictures and files were mixed in one message, and the picture started the task as usual): Reply to this sentence before handing over the task.
     * Place the bet along with this record, and start over with the task when re-investing.
     */
    val alsoNotice: String? = null,
)

/**
 * General rules for receiving messages through remote channels, please click here for WeChat, Telegram, and Discord:
 * - The task is waiting for the user to answer, and the new message is given the question number, which will be considered by the gateway as an answer rather than a new task;
 * - The pure "stop" without the number of the response was not quoted, which allowed it to stop the whole line;
 * - In a message with a picture, if the question is changed before and after receiving the picture, you will only confirm the acceptance and do not respond appropriately;
 * - If the picture cannot be received and the message type is not supported ([isUnsupported]), only one [Delivery.Notice] message will be returned and confirmed again, and the task will not be completed;
 * - When pictures are mixed with other attachments in a message, the pictures will still work as usual, and the ones that cannot be received will be given another reminder ([PendingChannelMessage.alsoNotice]).
 *
 * The information was only delivered to the source after it was confirmed that it was the owner of the binding (or the one in the group that talked about the switch) and the information of others was ignored.
 * Each speaker in the group has a line (see ChannelPeer.group) and the questions are numbered, stopped, cancelled, and only on his own line, without any contact with another person ' s mission.
 */
class ChannelInbox(
    private val channelId: String,
    private val activeAsk: (String) -> Delivery.Ask?,
    private val reportNotice: suspend (ChannelPeer, Delivery.Notice) -> Unit,
) {
    /** This line is waiting for the question number entered by the user; confirmation questions are not counted (remote channels do not confirm). */
    fun inputAskId(threadId: String): String? =
        activeAsk(threadId)?.takeIf { it.kind == Delivery.Ask.Kind.Input }?.askId

    /** The question number that should be included in the plain text message. [quotesMessage]: Whether the user quoted a message in reply. */
    fun textReplyTo(askId: String?, text: String, quotesMessage: Boolean): String? =
        askId.takeUnless { !quotesMessage && ChannelCommands.isStop(text) }

    /**
     * Messages that ULTRON-PRO cannot receive: There are attachments such as files, voices, and videos that are not pictures, or there are neither words nor pictures (stickers, locations...).
     * [text] is the text of the prompt word spelled out by the channel (including quotes); [hasImages] with or without pictures (pictures in quotes are also counted and are only used to determine whether there is content);
     * [otherAttachments] With or without other attachments.
     */
    fun isUnsupported(text: String, hasImages: Boolean, otherAttachments: Boolean): Boolean =
        otherAttachments || (text.isBlank() && !hasImages)

    /** The unsupported message is returned to the owner, according to the current language of the App. */
    fun unsupportedText(): String = tr(R.string.channel_unsupported_message)

    /**
     * How to receive this message from channels (Discord, Slack) that can have multiple attachments in one message: [unsupported] When true, the entire message will only reply to prompts and not allow tasks;
     * Otherwise, [alsoNotice] is the other one that will be returned before handing over the mission: when the pictures are mixed with other attachments, the ones that cannot be collected are not dragged together
     * Pictures work as usual (same as videos mixed in Telegram album).
     *
     * Only the images in the message ([ownImages]) that cannot be received can be ignored; the images in the quote ([quotedImages]) can only be used when the message can originally start the task.
     * Bring it in as context: Reply to a message with a picture, I only sent a file, but the whole message is still only a prompt, and the picture in the quote is not used to start a task that the user did not ask for.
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
            //Reply to the prompt first and then hand in the task. The order is the same as replying to the prompt only.
            pending.alsoNotice?.let {
                reportNotice(pending.peer, Delivery.Notice(
                    "$channelId:notice:${pending.peer.threadId}:${pending.messageId}:attachments", pending.peer.threadId, it,
                ))
            }
            sink.receive(ChannelInput.Text(pending.peer, pending.messageId, pending.text, pending.replyToAskId, requireMatchingAsk))
        }
    }
}
