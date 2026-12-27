package com.wangzan101.ultronpro.core.proactive

/**
 * Local record of a notification. All text comes from the notification app (anyone can send a message to the user), just as data:
 * Do not parse links, improper instructions, or render formats. Before entering [NoticeInbox], it must be cleaned by [NoticeFilter.sanitize].
 *
 * [key] is the notification key provided by the system (it contains a custom tag set by the app, which may contain any characters); [postedAtMs] is the time the system records the issuance time,
 * Display time not entered by the app itself. The following items are the notification features to filter for.
 */
data class NoticeRecord(
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val messages: List<NoticeMessage> = emptyList(),
    /** Notification with MessagingStyle. */
    val conversation: Boolean = false,
    val ongoing: Boolean = false,
    val groupSummary: Boolean = false,
    val foregroundService: Boolean = false,
    val clearable: Boolean = true,
    val category: String? = null,
    /**
     * Who said this phrase: Only when notifying yourself to write 'who' in the body text, and the name isn't the same as the conversation (someone in the group).
     * Extracted from [NoticeShapes] according to the app's syntax; Notifications that can't be split, private chat, or non-chat notifications are all null. Conversation-style notifications: When there is a session name, the system will write it in the title
     * The spokesperson (the latest message received), and the sender of each message is [messages].
     */
    val sender: String? = null,
    /** Is this a group chat (true) or a private chat with a person (false)? If you can't tell and it's not chatting, it's null. Also determined by [NoticeShapes]. */
    val group: Boolean? = null,
    /**
     * The session name (group name) assigned by the system in notifications with session style. When it is present, the system writes [title] as "Session Name: Speaker" — each message of the speaker changes,
     * It can't be used for conversation. [NoticeShapes] Replace it with [title]; If there is no session style and private chat, it is null.
     */
    val conversationTitle: String? = null,
    /**
     * In a group chat with a session style, the system does not assign a session name: at this point, the system writes [title] as the spokesperson of the latest message, not the conversation name.
     * If you use it to recognize conversations, everyone in the group becomes a 'conversation,' and it can even be mixed with private chats with the same name; Therefore, such notifications do not record contacts (see [ContactPool.apply]).
     */
    val titleIsSpeaker: Boolean = false,
    /** The system says this notification is silent and won't pop up (its importance is below "default"); I don't know if Shidang will make a sound. See [LiveUpdates]. */
    val silent: Boolean = false,
) {
    /** The sentence shown to people and models: 'Who said it in the group ('Zhang San: See you tomorrow'), and the rest is the main text. */
    val said: String get() = if (sender.isNullOrBlank()) text else "$sender: $text"
}

/** A message in a session style; [sender] Probably not (either self-issued or not provided by the app). */
data class NoticeMessage(val sender: String?, val text: String, val atMs: Long)
