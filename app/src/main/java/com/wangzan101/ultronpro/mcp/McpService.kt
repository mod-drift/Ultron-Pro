package com.wangzan101.ultronpro.mcp

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.Notification
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.enterForeground
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.task.TaskService

/**
 * Foreground service while the computer connection is open: just to keep the process alive in the background and the port always open; the received tasks are still handed over to [TaskService] for running.
 * The mission service will be out of service without a mission, so the listening is not in it. The permanent notice only shows "ULTRON-PRO is running" and does not contain technical details.
 * It will be rebuilt (START_STICKY) after being recycled by the system; exit on the spot if the switches are turned off. StopWithTask=false in the list: slide away from recent tasks
 * ULTRON-PRO only ends the interface and does not stop monitoring (the computer connection must always be available in the background, and sliding the window does not mean closing the computer connection).
 *
 * The computer also uses this service when turning on and off USB through USB debugging: it is open to the public in the list, but the caller is required to have
 * INTERACT_ACROSS_USERS_FULL. The shell has this permission, but ordinary apps cannot get it (it only gives system signatures and installers, and adb cannot grant it).
 * Therefore, only `adb shell am start-foreground-service` initiated as a shell can be used; ULTRON-PRO itself is not restricted.
 * Starting from the foreground service method: Apps running in the background starting from Android 12 generally cannot open foreground services by themselves, but startup initiated by shell is not limited to this.
 */
class McpService : Service() {
    private val runtime get() = (application as UltronProApp).mcp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        val applied = runCatching { McpModes.apply(intent?.action, runtime.settings, runtime.usb, runtime.relaySettings, runtime.tailscaleSettings) }
            .onFailure { UltronProLog.w("UltronProMcp", "could not update computer access settings", it) }.isSuccess
        // After startForegroundService, you must enter the foreground as soon as possible, even if you are about to exit; if the system does not allow you to enter the foreground, exit to prevent the process from crashing
        val foreground = enterForeground(
            NOTIFICATION_ID,
            onFailure = { UltronProLog.w("UltronProMcp", "computer access service could not enter the foreground", it) },
        ) { notification() }
        val ready = foreground && applied && runCatching { runtime.sync() }
            .onFailure { UltronProLog.w("UltronProMcp", "could not start computer access", it) }.getOrDefault(false)
        if (!ready) {
            runtime.stopServer()
            runtime.usb.unpublish()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runtime.stopServer()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val open = TaskService.openApp(this)
        return Notification.Builder(this, TaskService.CHANNEL_COMPUTER)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.mcp_notif_title))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        /** Staggered with task notification (slot number, result number segment). */
        private const val NOTIFICATION_ID = 30_001
    }
}
