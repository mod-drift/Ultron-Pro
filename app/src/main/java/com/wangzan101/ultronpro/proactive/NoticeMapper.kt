package com.wangzan101.ultronpro.proactive

import android.app.Notification
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.wangzan101.ultronpro.core.proactive.NoticeMessage
import com.wangzan101.ultronpro.core.proactive.NoticeRecord

/** A few items taken from system notifications as they were (none have been cleaned yet); [RawNotice.toRecord] is a pure function that can be tested on a computer. */
data class RawNotice(
    val key: String,
    val packageName: String,
    /** The system records the issuance time (StatusBarNotification.postTime), which does not require the app to fill in `when`. */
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
    /** Session names (group names) assigned by the system in the session style; Not null. */
    val conversationTitle: String? = null,
    /** In the conversation style, the system says, "Is this a group chat?"; It wasn't said to be null. */
    val groupConversation: Boolean? = null,
    /** The importance of the system ranking this notification (NotificationManager.IMPORTANCE_*); Cannot be obtained as null. */
    val importance: Int? = null,
) {
    /** The main text prioritizes retrieving the expanded long text, without taking the main text of an additional line; Count sessions with session styles or message lists. */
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
        // Only those with session styles trust these two items: in other notifications, these two keys have no agreed meaning
        group = groupConversation.takeIf { messagingStyle || messages.isNotEmpty() },
        conversationTitle = conversationTitle?.takeIf { messagingStyle || messages.isNotEmpty() },
        // Below "default" (low, lowest) means no sound; When the importance is not met, it will speak up
        silent = importance != null && importance < IMPORTANCE_DEFAULT,
    )

    private companion object {
        /** NotificationManager.IMPORTANCE_DEFAULT。 */
        const val IMPORTANCE_DEFAULT = 3
    }
}

/**
 * StatusBarNotification → [RawNotice]。 The extras in notifications are stuffed into other apps, so they might throw any exceptions when reading:
 * The caller ([read]) covers the entire issue; if it can't be read, just pretend it doesn't exist.
 */
object NoticeMapper {
    fun read(sbn: StatusBarNotification): RawNotice? = runCatching { readUnsafe(sbn) }.getOrNull()

    /** Is this notification a message (see [AppAutoPick.isMessage]): Only the category and style are read, not the text. */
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

    /** If the session style cannot be retrieved, it reads every message in the EXTRA_MESSAGES directly (with the key matching the system Notification.MessagingStyle.Message). */
    @Suppress("DEPRECATION")
    private fun legacyMessages(extras: Bundle): List<NoticeMessage> =
        runCatching { extras.getParcelableArray(Notification.EXTRA_MESSAGES) }.getOrNull().orEmpty().mapNotNull { p ->
            val b = p as? Bundle ?: return@mapNotNull null
            val text = b.getCharSequence("text")?.toString() ?: return@mapNotNull null
            NoticeMessage(b.getCharSequence("sender")?.toString(), text, b.getLong("time"))
        }
}
