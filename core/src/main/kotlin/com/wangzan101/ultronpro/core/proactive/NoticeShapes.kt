package com.wangzan101.ultronpro.core.proactive

/**
 * Organize a chat notification so that the rest is recognized: [NoticeRecord.title] is the conversation name (person or group), [[NoticeRecord.sender] is the person speaking in the group,
 * [NoticeRecord.text] Only that sentence remains, [[NoticeRecord.group] says whether this is a group. Unread counts are not content, so remove them. Pure functions, in cleaning
 * ([NoticeFilter.sanitize]) After that, before entering the inbox, do it once. Subsequent decisions, reminders, summaries, and contacts should all be organized.
 *
 * Session-style notifications (any app): Listen to the system ([styled]) regardless of the session name or group status, regardless of which app it is.
 *
 * For those that don't use the system session style, several chat apps cram "which session, who said it, and which post" into the title and body. Here, we'll break it down according to each brand's style.
 * The few brands that have only seen the writing on real machines; Other apps don't guess—if you guess wrong, they split notifications that aren't chats into a "spokesperson."
 *
 * Each author's writing style (focusing only on structure, not content):
 * - QQ group: Seen on the real device, titled "Group Name (13 new messages)", body text "Someone: That Sentence".
 * - QQ private chat: **Never seen it on a real device**, guessed by 'The title is the other party, the main text does not contain 'someone:''.
 * - WeChat private chat: Seen on the real device, the title is the other party, the main text is '[3] someone: That sentence', 'someone' is the title.
 * - WeChat group: **Never seen it on a real device**, guessed based on 'the title is the group name, the 'someone' in the main text is not the title.'
 * The two guesses must be verified on the real device; The consequence of a mistake before verification is that the person in the article, group, or private chat is labeled incorrectly.
 * Notifications with session styles and notifications from other apps remain unchanged. When the app changes its writing or encounters a new style, if it can't be unpacked, it just keeps it as is, no guessing.
 *
 * Known misjudgment: In private chats, messages from the other party are like "Time: Tomorrow" (QQ private messages have no prefix), so they are mistaken for someone in the group named "Time."
 * It only affects who says the item and does not affect which session it counts in.
 */
object NoticeShapes {
    private val QQ = setOf("com.tencent.mobileqq", "com.tencent.tim", "com.tencent.qqlite", "com.tencent.mobileqqi")
    private const val WECHAT = "com.tencent.mm"

    /** The "[3 points]" at the beginning of the WeChat main text. */
    private val UNREAD_PREFIX = Regex("^\\[[0-9]+\u6761\\]\\s*")
    /** "Someone: That sentence": The name is short, and there is no colon inside. */
    private val SAID = Regex("^([^:\uff1a]{1,40}): (.+)$")

    fun apply(r: NoticeRecord): NoticeRecord = when {
        // With conversational style, you can tell who said what; Change the session name to the one given by the system
        r.conversation || r.messages.isNotEmpty() -> styled(r)
        r.packageName in QQ -> chat(r, ContactIdentity.withoutUnreadCount(r.title), r.text, privateWithoutPrefix = true)
        r.packageName == WECHAT -> chat(r, r.title, UNREAD_PREFIX.replace(r.text, ""), privateWithoutPrefix = false)
        else -> r
    }

    /**
     * Conversation-style group chat: The system writes the notification title as "Session Name: Speaker" (the speaker takes the latest message), and the conversation name is placed in a separate field.
     * If you use the title as the conversation name, everyone in the same group speaks as another "conversation." If there is a session name, use it as the title, and place the speaker in the title in [NoticeRecord.sender]
     * (Indicate who said the word in the reminder or judgment section.)
     *
     * Is it a group: If the system says yes, then yes; If the system doesn't specify a session name but has a conversation name, it should be a group (in the old way, the conversation name is only set for group chat). The system says no, but the conversation name can't tell—
     * The old method only set the conversation name and did not say it was a group; the new approach also allows private chat to be named as a session—leaving it to the model to judge, without insisting on calling it a private chat.
     *
     * No conversation name: The private chat title is originally the other person, no action. The group chat (the system says it's a group) is titled the latest spokesperson. If you don't recognize the conversation, just make a note.
     */
    private fun styled(r: NoticeRecord): NoticeRecord {
        val name = r.conversationTitle?.trim().orEmpty()
        if (name.isEmpty()) return if (r.group == true) r.copy(titleIsSpeaker = true) else r
        val rest = r.title.trim().removePrefix(name).trimStart()
        val speaker = if (rest.startsWith(":") || rest.startsWith("：")) rest.drop(1).trim() else ""
        // The spokesperson is the conversation name (private chat using the other person's name as the conversation name) and is not separately recorded, just like in [chat].
        return r.copy(title = name, sender = speaker.takeIf { it.isNotEmpty() && it != name }, group = if (r.group == false) null else true)
    }

    /**
     * [title], [[text] are those with the number of unread lines removed. If the main text is 'someone: That sentence': 'Someone' means the title is a private chat, not someone in the group.
     * If the main text doesn't look like this: [privateWithoutPrefix] on the App (QQ) is used as a private chat; I can't tell anything else.
     */
    private fun chat(r: NoticeRecord, title: String, text: String, privateWithoutPrefix: Boolean): NoticeRecord {
        val m = if (title.isBlank()) null else SAID.matchEntire(text)
        val name = m?.groupValues?.get(1)?.trim().orEmpty()
        return when {
            m == null || name.isEmpty() -> r.copy(title = title, text = text, sender = null, group = if (privateWithoutPrefix && title.isNotBlank()) false else null)
            name == title.trim() -> r.copy(title = title, text = m.groupValues[2].trim(), sender = null, group = false)
            else -> r.copy(title = title, text = m.groupValues[2].trim(), sender = name, group = true)
        }
    }
}
