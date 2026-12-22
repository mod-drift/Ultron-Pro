package com.wangzan101.ultronpro.core.proactive

/**
 * A native record of a notification. All text comes from the notification app (anyone can send messages to the user) and is only viewed as data:
 * Not parsing links, improper instructions, and not rendering formats. It is cleaned by [NoticeFilter.sanitize] before entering [NoticeInbox].
 *
 * [key] is the system's message key (which contains a App custom tag, which may contain any character); [postedAtMs] is the time of dispatch that the system records
 * It is not the display time filled in by the App itself. The following items are notification characteristics used for filtering.
 */
data class NoticeRecord(
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val messages: List<NoticeMessage> = emptyList(),
    /** Notification with session style (MessagingStyle). */
    val conversation: Boolean = false,
    val ongoing: Boolean = false,
    val groupSummary: Boolean = false,
    val foregroundService: Boolean = false,
    val clearable: Boolean = true,
    val category: String? = null,
    /**
     * Who says this: "It is only when you notify yourself who wrote "who" in the text and the name of the session is not the same (a person in a group).
     * Detached from [NoticeShapes] according to the writing method of App; notifications that cannot be detached, private messages, and not chats are all null. Notifications with session style: When there is a session name, the system writes it in the title
     * The spokesperson (the latest received message), the sender of each message looks at [messages].
     */
    val sender: String? = null,
    /** Is this a group chat (true) or a private chat with one person (false); if it cannot be seen, it is null if it is not a chat. Also determined by [NoticeShapes]. */
    val group: Boolean? = null,
    /**
     * The message is a session name (group name) that is given to the system in the session style. Sometimes, the system writes "session name: spokesperson" for [title], and the speaker is changing every message
     * Cannot be used to identify conversations. [NoticeShapes] Replace [title] with it; if there is no conversation style or private chat, it will be null.
     */
    val conversationTitle: String? = null,
    /**
     * For a group chat with conversation style, the system does not give a conversation name: At this time, the system writes [title] as the speaker of the latest message, not the name of the conversation.
     * Each of the groups is a "meeting" and a private conversation with the same name; so this notification does not include the contact (see [ContactPool.apply]).
     */
    val titleIsSpeaker: Boolean = false,
    /** The system says the notice is silent and silent (the level of importance is below "default"); it is heard when it is not known. See [LiveUpdates]. */
    val silent: Boolean = false,
) {
    /** The one that shows people and models: who says the tape in the group says the other is the text. */
    val said: String get() = if (sender.isNullOrBlank()) text else "$sender: $text"
}

/** A message in conversation style; [sender] may not have it (sent it by yourself or not by the App). */
data class NoticeMessage(val sender: String?, val text: String, val atMs: Long)
