package com.wangzan101.ultronpro.channel

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.enterForeground
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.task.TaskService

/**
 * The keep-alive front-end service of the remote channel: only the long connection of the channel is left in the foreground, and the task still runs in [TaskService].
 * Each channel only gives the registration ID, notification number, closing action and three sentences of notification text; the start and stop rules are all here:
 * - Stop when you cannot enter the front desk, the channel is not bound or opened ([ChannelRuntime.sync] is false) and returns START_NOT_STICKY;
 * - Notifications use the unified small icon and task progress notification channel of the application. Click the notification to return to the application.
 */
abstract class ChannelKeepAliveService : Service() {
    /** The channel id in [RemoteChannels]. */
    protected abstract val channelId: String
    /** A notification number that is staggered from other front-end services that may be open at the same time. */
    protected abstract val notificationId: Int
    protected abstract val turnOffAction: String
    protected abstract val titleRes: Int
    protected abstract val bodyRes: Int
    protected abstract val turnOffRes: Int

    private val runtime: ChannelRuntime
        get() = checkNotNull((application as UltronProApp).channels.runtimeFor(channelId)) { "Unregistered channel $channelId" }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        if (intent?.action == turnOffAction) runtime.setEnabled(false)
        val foreground = enterForeground(
            notificationId,
            onFailure = { UltronProLog.w(TAG, "$channelId service could not enter the foreground", it) },
        ) { notification() }
        if (!foreground || !runtime.sync()) {
            runtime.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runtime.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val off = PendingIntent.getService(
            this,
            1,
            Intent(this, javaClass).setAction(turnOffAction),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, TaskService.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(titleRes))
            .setContentText(tr(bodyRes))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(TaskService.openApp(this))
            .addAction(Notification.Action.Builder(null, tr(turnOffRes), off).build())
            .build()
    }

    private companion object {
        const val TAG = "UltronProChannelService"
    }
}
