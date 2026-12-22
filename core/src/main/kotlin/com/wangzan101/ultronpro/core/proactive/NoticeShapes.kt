package com.wangzan101.ultronpro.core.proactive

/**
 * Organize a chat notification into something you can recognize later: [NoticeRecord.title] is the name of the conversation (person or group), [NoticeRecord.sender] is the person speaking in the group,
 * [NoticeRecord.text] Only that sentence is left, [NoticeRecord.group] says whether this is a group. The number of unread items is not the content, so remove it. Pure function, cleaning
 * Do this once after ([NoticeFilter.sanitize]) and before entering the inbox. The subsequent judgments, reminders, summaries, and contacts are all organized.
 *
 * Notifications with session style (any App): Session name, whether the group listens to the system ([styled]), regardless of which App it is.
 *
 * Without a systematic session style, there are a few chats, App, which "who said, who said, which articles" are all wrapped in the title and text, and here they are unwritten.
 * Only those who saw writing on the real machine; the other App didn't know — wrong guessing would tear out a "speaker" for not chat.
 *
 * How each company writes (only look at the structure, not the content):
 * - QQ: See on the machine, title "The Group's Name (13 new messages), text "Someone: That Word".
 * - QQ: ** didn't see ** on the real machine, guessed by "The Headline is the Other, There's No Person:"
 * - Micro-intelligence: The title is the other one, the text "Someone: That Word" is the title.
 * - Micro-Culture: ** did not see ** on the real machine, guessed by "The title is the group name, the person in the text is not the title".
 * The two guesses need to be verified on the real machine; the consequence of incorrect opening before verification is that the speaker and group/private chat of that item are incorrectly marked.
 * Notifications with conversational style and notifications from other apps remain unchanged. When the App changes the writing method, or encounters a writing method that it has never seen before, if it cannot be removed, it will be left as it is without guessing.
 *
 * Known miscalculation: The words of the private conversation are themselves "time: tomorrow" (QQ is not prefixed) and are used as the words of a group called "time."
 * It only affects who said this item and does not affect which conversation it is counted in.
 */
object NoticeShapes {
    private val QQ = setOf("com.tencent.mobileqq", "com.tencent.tim", "com.tencent.qqlite", "com.tencent.mobileqqi")
    private const val WECHAT = "com.tencent.mm"

    /** The main text of the letter is "[3]". */
    private val UNREAD_PREFIX = Regex("^\\ [[0-9]+\\]\\s*KT")
    /** "Someone: That sentence": "no longer name, no colon in it." */
    private val SAID = Regex("^([^:：]{1,40}): (.+)$")

    fun apply(r: NoticeRecord): NoticeRecord = when {
        // You know who said what you're talking about. You're gonna change the name of the session to the one you're talking to
        r.conversation || r.messages.isNotEmpty() -> styled(r)
        r.packageName in QQ -> chat(r, ContactIdentity.withoutUnreadCount(r.title), r.text, privateWithoutPrefix = true)
        r.packageName == WECHAT -> chat(r, r.title, UNREAD_PREFIX.replace(r.text, ""), privateWithoutPrefix = false)
        else -> r
    }

    /**
     * Session styles: The system has the title of the notification as "session name: speaker" (speaker takes the latest news), with the session name in a field.
     * If you use a title as a title, everyone in the same group is talking as another "meeting." Use it as a title, and the speaker in the title puts it on [NoticeRecord.sender]
     * (Please note who said the sentence in the reminder and judgment).
     *
     * Whether it is a group: The system says yes; the system does not say, if there is a session name, it is a group (in the old way, the session name is only set for group chat). The system says it’s not, but there is a session name and I can’t tell——
     * The old way of writing only sets the conversation name and does not say it is a group. The new way of writing can also give the private chat a session name - it is left to the model to judge, and it is not said to be a private chat.
     *
     * No conversation name: The title of the private chat is originally the other party and does not move. The title of the group chat (the system says it is a group) is the speaker of the latest chat. If you don’t recognize the conversation, make a note of it.
     */
    private fun styled(r: NoticeRecord): NoticeRecord {
        val name = r.conversationTitle?.trim().orEmpty()
        if (name.isEmpty()) return if (r.group == true) r.copy(titleIsSpeaker = true) else r
        val rest = r.title.trim().removePrefix(name).trimStart()
        val speaker = if (rest.startsWith(":") || rest.startsWith("：")) rest.drop(1).trim() else ""
        // The speaker is a meeting name
        return r.copy(title = name, sender = speaker.takeIf { it.isNotEmpty() && it != name }, group = if (r.group == false) null else true)
    }

    /**
     * [title], [text], removes unreaded numbers. The text is "Somebody: that sentence" when: someone is a private conversation, not a group of people.
     * When the text does not look like this: [privateWithoutPrefix] is used as a private chat in App (QQ); nothing else can be seen.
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
