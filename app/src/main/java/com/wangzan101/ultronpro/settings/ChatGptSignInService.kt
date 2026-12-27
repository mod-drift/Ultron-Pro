package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.enterForeground
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.task.TaskService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Frontend services during ChatGPT login: ULTRON-PRO retreats to the background, supports the process while the user logs in the browser, and the system does not freeze it.
 * Local callbacks ensure that people receive and exchange tokens without delays. There was only a quiet notification that could "cancel" this login.
 * Don't do things yourself: Login runs in [ChatGptSignIns], here watch its running, and stops once login ends (success, failure, cancellation, timeout).
 */
class ChatGptSignInService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val signIns get() = (application as UltronProApp).chatGptSignIn
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        // After startForegroundService, you must enter the foreground as soon as possible, even if it needs to stop immediately; If you can't enter the front desk, stop there; log in as usual (just without this layer of protection).
        val foreground = enterForeground(
            NOTIFICATION_ID,
            onFailure = { UltronProLog.w(TAG, "sign-in service could not enter the foreground", it) },
        ) { notification() }
        if (intent?.action == ACTION_CANCEL) signIns.cancel()
        if (!foreground) {
            stopSelf()
            return START_NOT_STICKY
        }
        watch?.cancel()
        watch = scope.launch {
            signIns.running.first { !it }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        // Once a process loses login, it disappears and no need to rebuild
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val cancel = PendingIntent.getService(this, 1, Intent(this, ChatGptSignInService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, TaskService.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(signIns.noticeTitle ?: tr(R.string.chatgpt_signin_notif_title))
            .setContentText(signIns.noticeBody ?: tr(R.string.chatgpt_signin_notif_body))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(TaskService.openApp(this))
            .addAction(Notification.Action.Builder(null, tr(R.string.cancel), cancel).build())
            .build()
    }

    companion object {
        private const val TAG = "UltronProChatGpt"
        private const val ACTION_CANCEL = "com.wangzan101.ultronpro.chatgpt.CANCEL_SIGN_IN"
        /** Notifications for tasks and computer connections are staggered. */
        internal const val NOTIFICATION_ID = 30_002

        /** Dial at login start (user just clicks login, ULTRON-PRO is in the foreend, can enable frontend service); If you can't open and throw, the caller will record it. */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, ChatGptSignInService::class.java))
        }
    }
}
