package com.wangzan101.ultronpro.channel

import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The three switches of @ULTRON-PRO in group chats and server channels are all turned off by default (only private messages from the owner are accepted).
 * - [allowGroupMentions]: Reply when @ULTRON-PRO is in the group (only the owner is recognized);
 * - [allowAnyone]: Others in the group @ULTRON-PRO also replied;
 * - [allowNonOwnerPhoneTasks]: Others can also let ULTRON-PRO use their mobile phones to do things. When it is closed, others can only chat and cannot access the owner's mobile phone and information.
 */
@Serializable
data class ChannelGroupPolicy(
    val allowGroupMentions: Boolean = false,
    val allowAnyone: Boolean = false,
    val allowNonOwnerPhoneTasks: Boolean = false,
) {
    /** Do you want to accept this @ULTRON-PRO message in the group? */
    fun allowsGroupMessage(isOwner: Boolean): Boolean =
        allowGroupMentions && (isOwner || allowAnyone)

    /** Can this person in the group let ULTRON-PRO use his mobile phone and the owner's information to do things? If not, he can just chat. */
    fun allowsPhoneTasks(isOwner: Boolean): Boolean =
        isOwner || (allowGroupMentions && allowAnyone && allowNonOwnerPhoneTasks)

    /** When the switch on the upper level is turned off, the switch on the lower level follows suit. */
    fun normalized(): ChannelGroupPolicy = when {
        !allowGroupMentions -> ChannelGroupPolicy()
        !allowAnyone -> copy(allowNonOwnerPhoneTasks = false)
        else -> this
    }
}

/**
 * The group chat switch on a channel and the identity determination in the group are shared by Telegram, Discord, and Slack. The switch is stored in [file] under the channel directory,
 * If you can't read it, it will be counted as full. [ownerId] is the user ID of the bound owner on this platform.
 */
class ChannelGroups(private val file: File, private val ownerId: () -> String?) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _policy = MutableStateFlow(read())
    val policy: StateFlow<ChannelGroupPolicy> = _policy.asStateFlow()

    @Synchronized fun set(next: ChannelGroupPolicy) {
        val value = next.normalized()
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, json.encodeToString(ChannelGroupPolicy.serializer(), value), durable = true)
        _policy.value = value
    }

    @Synchronized fun clear() {
        file.delete()
        _policy.value = ChannelGroupPolicy()
    }

    /** Whether this party is the owner: Private chats will all be counted (the owner of the private chat will be checked by each channel), and the group will check whether the spokesperson is the bound person. */
    fun isOwner(peer: ChannelPeer): Boolean = peer.group == null || peer.peerId == ownerId()

    /** This side of the group can't accept it now (the switch may be turned off at any time). Private chat is not managed here and returns false. */
    fun accepts(peer: ChannelPeer): Boolean = peer.group != null && _policy.value.allowsGroupMessage(isOwner(peer))

    /** Can I use my mobile phone to work with the owner’s information? Private chat (with the owner) is always possible. */
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null || _policy.value.allowsPhoneTasks(isOwner(peer))

    /** In the group [senderId] is the party of @ULTRON-PRO in [groupId]; the switch does not allow the closing time to be null. */
    fun peer(channelId: String, senderId: String, groupId: String): ChannelPeer? =
        groupPeer(channelId, senderId, groupId).takeIf(::accepts)

    private fun read(): ChannelGroupPolicy = runCatching {
        if (!file.isFile) ChannelGroupPolicy()
        else json.decodeFromString(ChannelGroupPolicy.serializer(), file.readText()).normalized()
    }.getOrDefault(ChannelGroupPolicy())
}

/** The party where one person is @ULTRON-PRO in the group: the reply is sent to the group, and the conversation is separated by "group + speaker" (see [ChannelPeer]). */
fun groupPeer(channelId: String, senderId: String, groupId: String): ChannelPeer =
    ChannelPeer(channelId, senderId, "$channelId-group_${groupId}_$senderId", group = groupId)

/** Recognize the message called ULTRON-PRO in the group and remove the @ mark. The rest is what you need to do. */
object ChannelGroupMentions {
    /**
     * I just @ in the group and brought nothing: after removing the mark, there is no text, no pictures or files, and no other news cited.
     * This is not something that needs to be done, and all channels simply ignore it: no placement, no reply, and no reply of "not supported yet".
     */
    fun isBareMention(body: String, hasAttachments: Boolean, quotesMessage: Boolean): Boolean =
        body.isBlank() && !hasAttachments && !quotesMessage

    /**
     * Discord, Slack's '<@Robot ID>' (Discord also has '<@!id>'): no @ will be null;
     * When @ arrives, remove the mark and return the rest of the text. If only @ is added or only pictures are included, the string will be empty.
     */
    fun extractUserIdMention(text: String, botUserId: String?): String? {
        val id = botUserId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val plainTag = "<@$id>"
        val nickTag = "<@!$id>"
        if (!text.contains(plainTag) && !text.contains(nickTag)) return null
        return collapseWhitespace(text.replace(plainTag, " ").replace(nickTag, " "))
    }

    /**
     * '@Bot username' in a Telegram group, or when replying to a message from a robot: null if neither;
     * If yes, return the text after removing @ (which may be an empty string).
     */
    fun extractTelegramGroupText(text: String, botUsername: String?, isReplyToBot: Boolean): String? {
        val username = botUsername?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }
        if (username != null) {
            val target = "@$username"
            var pos = 0
            var matched = false
            val out = StringBuilder(text.length)
            while (pos < text.length) {
                val idx = text.indexOf(target, startIndex = pos, ignoreCase = true)
                if (idx < 0) {
                    out.append(text, pos, text.length)
                    break
                }
                val end = idx + target.length
                val beforeOk = idx == 0 || !isIdentChar(text[idx - 1])
                val afterOk = end == text.length || !isIdentChar(text[end])
                if (beforeOk && afterOk) {
                    matched = true
                    out.append(text, pos, idx)
                    out.append(' ')
                    pos = end
                } else {
                    out.append(text, pos, idx + 1)
                    pos = idx + 1
                }
            }
            if (matched) return collapseWhitespace(out.toString())
        }
        return if (isReplyToBot) text.trim() else null
    }

    private fun isIdentChar(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_'

    /** Continuous spaces and tabs within a line (preceded by non-blank spaces); the indentation at the beginning of the line is not included here. */
    private val innerSpaces = Regex("(?<=\\S)[ \\t]{2,}")

    /**
     * After removing the mark, clean up the spaces: remove the leading and trailing spaces, merge the consecutive spaces and tabs within one line of the text into one; keep the line breaks, and the requirements for writing on separate lines will not be pressed into one line.
     * The indentation within the code block (between the three backtick fences) and at the beginning of each line remains unchanged: the code and stack posted in the group rely on them to express their meaning.
     */
    private fun collapseWhitespace(raw: String): String {
        val out = StringBuilder(raw.length)
        var inCode = false
        for (line in raw.split('\n')) {
            if (out.isNotEmpty()) out.append('\n')
            val fence = line.trimStart().startsWith("```")
            when {
                inCode -> {
                    out.append(line)
                    if (fence) inCode = false
                }
                fence -> {
                    inCode = true
                    out.append(line)
                }
                else -> out.append(innerSpaces.replace(line, " "))
            }
        }
        return out.toString().trim()
    }
}
