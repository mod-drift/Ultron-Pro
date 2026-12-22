package com.wangzan101.ultronpro.calls

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.ui.MainActivity

/**
 * Ask the host for instructions on the phone: Questions are registered in [questions] (write into the conversation to which this call belongs [conversationId]),
 * At the same time, send a notification with a direct reply (RemoteInput, standard API) in the request channel ([CallNotifications.OWNER_ASK_CHANNEL], high importance, will pop up).
 * The host replies in the session or in the notification, whichever comes first counts; the other side is immediately invalidated (the notification is removed).
 * The channel is closed: the question still enters the conversation (that line reminds you to open it), and the caller tells the other party to reply back; it is not sent even if there is no conversation.
 */
internal class OwnerAskNotifier(
    private val context: Context,
    private val questions: OwnerQuestions,
    private val conversationId: String?,
) : OwnerAsk {
    private var token: String? = null

    override fun ask(question: String, onReply: (String) -> Unit): OwnerReach {
        // And then again, the old one is changed
        token?.let {
            questions.cancel(it)
            dismiss(context)
        }
        token = null
        val ready = CallNotifications(context).ownerAskReady()
        val handle = questions.open(conversationId, question, notified = ready) { reply ->
            dismiss(context)
            onReply(reply)
        }
        token = handle.token
        if (ready && post(context, handle.token, question, conversationId)) return OwnerReach.Notified
        if (conversationId != null) return OwnerReach.InConversation
        cancel()
        return OwnerReach.Unreachable
    }

    /** The call was closed: the questions that have not been answered were withdrawn, and the session was completed with a line "repeated" and the notification was withdrawn. */
    override fun cancel() {
        val id = token ?: return
        token = null
        questions.withdraw(id)
        dismiss(context)
    }

    companion object {
        const val KEY_REPLY = "owner_reply"
        const val EXTRA_TOKEN = "owner_ask_token"
        const val EXTRA_CONVERSATION = "owner_ask_conversation"
        const val ACTION_REPLY = "com.wangzan101.ultronpro.calls.OWNER_REPLY"
        /** The notification number is also the request code of two PendingIntents; the foreground notification on background standby during the call is still there and cannot have the same number as it ([CallStandbyService]). */
        internal const val NOTIFICATION_ID = 90_121

        /** There is a reply in the notification: If it is correct, please give it to the person who asked the question; an empty reply will not count, and it will be sent again as it is for the owner to refill (the system is waiting for this notification to be updated, otherwise the reply box will keep spinning). */
        fun deliver(context: Context, questions: OwnerQuestions, token: String?, reply: String?, conversationId: String?) {
            if (token == null) return
            if (questions.answer(token, reply.orEmpty())) return
            questions.question(token)?.let { post(context, token, it, conversationId) }
        }

        private fun dismiss(context: Context) {
            context.getSystemService(NotificationManager::class.java)?.let { runCatching { it.cancel(NOTIFICATION_ID) } }
        }

        private fun post(context: Context, token: String, question: String, conversationId: String?): Boolean = runCatching {
            val input = RemoteInput.Builder(KEY_REPLY).setLabel(context.getString(R.string.calls_owner_ask_hint)).build()
            // RemoteInput needs to fill in the reply to the Intent, and the PendingIntent must be variable; the Intent specifies the receiver and is not exported.
            val replyIntent = Intent(context, OwnerReplyReceiver::class.java).setAction(ACTION_REPLY)
                .putExtra(EXTRA_TOKEN, token).putExtra(EXTRA_CONVERSATION, conversationId)
            val reply = PendingIntent.getBroadcast(
                context, NOTIFICATION_ID, replyIntent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val action = Notification.Action.Builder(null, context.getString(R.string.calls_owner_ask_reply), reply)
                .addRemoteInput(input)
                .setAllowGeneratedReplies(false)
                .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
            // The screen is locked and the other one's still waiting on the phone
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) action.setAuthenticationRequired(false)
            // Click: enter a session with a session of one ' s own (also return there) and enter a AI phone page without a session
            val open = if (conversationId != null) TaskService.openApp(context, conversationId)
            else PendingIntent.getActivity(context, NOTIFICATION_ID, Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_OPEN_CALLS, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = Notification.Builder(context, CallNotifications.OWNER_ASK_CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle(context.getString(R.string.calls_owner_ask_title))
                .setContentText(question)
                .setStyle(Notification.BigTextStyle().bigText(question))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(action.build())
                .build()
            val nm = context.getSystemService(NotificationManager::class.java) ?: return false
            nm.notify(NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }
}
