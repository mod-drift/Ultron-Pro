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
 * - [allowGroupMentions]: Reply when @ULTRON-PRO is in the group (only recognizes the owner);
 * - [allowAnyone]: Others in the group @ULTRON-PRO also replied;
 * - [allowNonOwnerPhoneTasks]: People can get ULTRON-PRO to do things on their cell phones. People can only talk when they're off, without access to their master's phone and information.
 */
@Serializable
data class ChannelGroupPolicy(
    val allowGroupMentions: Boolean = false,
    val allowAnyone: Boolean = false,
    val allowNonOwnerPhoneTasks: Boolean = false,
) {
    /** Whether to accept this @ULTRON-PRO message in the group. */
    fun allowsGroupMessage(isOwner: Boolean): Boolean =
        allowGroupMentions && (isOwner || allowAnyone)

    /** This guy in the group can get ULTRON-PRO to do his work with his phone and his owner's information; he can't talk only. */
    fun allowsPhoneTasks(isOwner: Boolean): Boolean =
        isOwner || (allowGroupMentions && allowAnyone && allowNonOwnerPhoneTasks)

    /** When the upper switch is turned off, the lower switch will be turned off. */
    fun normalized(): ChannelGroupPolicy = when {
        !allowGroupMentions -> ChannelGroupPolicy()
        !allowAnyone -> copy(allowNonOwnerPhoneTasks = false)
        else -> this
    }
}

/**
 * The group chat switch of a channel and the identity determination in the group are shared by Telegram, Discord and Slack. The switch is stored in [file] in the channel directory,
 * If it cannot be read, it will be counted as full. [ownerId] is the user ID of the bound owner on this platform.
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

    /** Whether this party in the group still accepts it (the switch may be turned off at any time). Private chat is not managed here and returns false. */
    fun accepts(peer: ChannelPeer): Boolean = peer.group != null && _policy.value.allowsGroupMessage(isOwner(peer))

    /** Can I use my mobile phone to work with the owner’s information? Private chat (with the owner) is always possible. */
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null || _policy.value.allowsPhoneTasks(isOwner(peer))

    /** The party in the group where [senderId] is @ULTRON-PRO in [groupId]; the switch does not allow the closing time to be null. */
    fun peer(channelId: String, senderId: String, groupId: String): ChannelPeer? =
        groupPeer(channelId, senderId, groupId).takeIf(::accepts)

    private fun read(): ChannelGroupPolicy = runCatching {
        if (!file.isFile) ChannelGroupPolicy()
        else json.decodeFromString(ChannelGroupPolicy.serializer(), file.readText()).normalized()
    }.getOrDefault(ChannelGroupPolicy())
}

/** The one in the group, the one in the @ULTRON-PRO: returns to the group, and the conversation is divided by "group + spokesperson" (see [ChannelPeer]). */
fun groupPeer(channelId: String, senderId: String, groupId: String): ChannelPeer =
    ChannelPeer(channelId, senderId, "$channelId-group_${groupId}_$senderId", group = groupId)

/** Recognize the message called ULTRON-PRO in the group and remove the @ mark. The rest is what needs to be done. */
object ChannelGroupMentions {
    /**
     * I only @ in the group and brought nothing: after removing the mark, there is no text, no pictures or files, and no other news quoted.
     * This is not a matter of doing, and all channels are simply ignoring: not leaving the deal, not answering the message, not "don't support it."
     */
    fun isBareMention(body: String, hasAttachments: Boolean, quotesMessage: Boolean): Boolean =
        body.isBlank() && !hasAttachments && !quotesMessage

    /**
     * Discord, Slack (Discord and `<@!id>`): No @, then null;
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
     * Telegram In the group. `@Robot Username`,Or is it responding to the robot's message?:Neither is the time. null;
     * If yes, return the text after removing @ (may be an empty string).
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

    /** Continuous spaces and tabs in a line (preceded by non-blank spaces); the indentation at the beginning of the line is not included here. */
    private val innerSpaces = Regex("(?<=\\S)[ \\t]{2,}")

    /**
     * Clean up the spaces after removing the mark: remove the leading and trailing spaces, and merge the consecutive spaces and tabs within one line of the text into one; keep the line breaks, and the requirements for writing on separate lines will not be pressed into one line.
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
