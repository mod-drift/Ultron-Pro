package com.wangzan101.ultronpro.proactive

import android.app.Notification
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.wangzan101.ultronpro.core.proactive.NoticeMessage
import com.wangzan101.ultronpro.core.proactive.NoticeRecord

/** Several items taken out from the system notification as they are (have not been cleaned yet); [RawNotice.toRecord] is a pure function and can be tested on a computer. */
data class RawNotice(
    val key: String,
    val packageName: String,
    /** The system records the dispatch time (StatusBarNotification.postTime) without App filling in the `when` itself. */
    val postTime: Long,
    val title: String?,
    val bigText: String?,
    val text: String?,
    val messages: List<NoticeMessage>,
    val messagingStyle: Boolean,
    val flags: Int,
    val ongoing: Boolean,
    val clearable: Boolean,
    val category: String?,
    /** The session name (group name) given by the system in the session style; if not, it is null. */
    val conversationTitle: String? = null,
    /** The session style says "Is this a group chat?"; it doesn't say "null". */
    val groupConversation: Boolean? = null,
    /** The importance assigned by the system to this notification (NotificationManager.IMPORTANCE_*); if not available, it is null. */
    val importance: Int? = null,
) {
    /** The text takes priority to take the expanded long text, and does not take another line of text; those with conversation style or message list are counted as conversations. */
    fun toRecord(): NoticeRecord = NoticeRecord(
        key = key,
        packageName = packageName,
        postedAtMs = postTime,
        title = title.orEmpty(),
        text = bigText?.takeIf { it.isNotBlank() } ?: text.orEmpty(),
        messages = messages,
        conversation = messagingStyle || messages.isNotEmpty(),
        ongoing = ongoing || flags and Notification.FLAG_ONGOING_EVENT != 0,
        groupSummary = flags and Notification.FLAG_GROUP_SUMMARY != 0,
        foregroundService = flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
        clearable = clearable,
        category = category,
        // Only if you have a session style. These two keys don't mean anything in the other notice
        group = groupConversation.takeIf { messagingStyle || messages.isNotEmpty() },
        conversationTitle = conversationTitle?.takeIf { messagingStyle || messages.isNotEmpty() },
        // Under " Default " (low, lowest) is silent; if not significant, sound is made
        silent = importance != null && importance < IMPORTANCE_DEFAULT,
    )

    private companion object {
        /** NotificationManager.IMPORTANCE_DEFAULT。 */
        const val IMPORTANCE_DEFAULT = 3
    }
}

/**
 * StatusBarNotification → [RawNotice]. The extras of the notification are inserted by other apps, and any exception may be thrown when reading:
 * The caller ([read]) ignores the whole thing. If it cannot read, it will be treated as if there is no such thing.
 */
object NoticeMapper {
    fun read(sbn: StatusBarNotification): RawNotice? = runCatching { readUnsafe(sbn) }.getOrNull()

    /** Whether this notification is a message (see [AppAutoPick.isMessage]): only look at the category and style, not the text. */
    fun isMessage(sbn: StatusBarNotification): Boolean = runCatching {
        val n = sbn.notification
        AppAutoPick.isMessage(n.category, n.extras?.getString(Notification.EXTRA_TEMPLATE))
    }.getOrDefault(false)

    private fun readUnsafe(sbn: StatusBarNotification): RawNotice {
        val n = sbn.notification
        val extras = n.extras ?: Bundle.EMPTY
        val style = runCatching { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) }.getOrNull()
        val messages = style?.messages?.map { m ->
            NoticeMessage(m.person?.name?.toString(), m.text?.toString().orEmpty(), m.timestamp)
        } ?: legacyMessages(extras)
        return RawNotice(
            key = sbn.key,
            packageName = sbn.packageName,
            postTime = sbn.postTime,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            messages = messages,
            messagingStyle = style != null,
            flags = n.flags,
            ongoing = sbn.isOngoing,
            clearable = sbn.isClearable,
            category = n.category,
            conversationTitle = (style?.conversationTitle ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))?.toString(),
            groupConversation = if (extras.containsKey(Notification.EXTRA_IS_GROUP_CONVERSATION)) extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
                else style?.isGroupConversation?.takeIf { it },
        )
    }

    /** When the session style cannot be retrieved, directly read each message in EXTRA_MESSAGES (the key name is consistent with the system Notification.MessagingStyle.Message). */
    @Suppress("DEPRECATION")
    private fun legacyMessages(extras: Bundle): List<NoticeMessage> =
        runCatching { extras.getParcelableArray(Notification.EXTRA_MESSAGES) }.getOrNull().orEmpty().mapNotNull { p ->
            val b = p as? Bundle ?: return@mapNotNull null
            val text = b.getCharSequence("text")?.toString() ?: return@mapNotNull null
            NoticeMessage(b.getCharSequence("sender")?.toString(), text, b.getLong("time"))
        }
}
