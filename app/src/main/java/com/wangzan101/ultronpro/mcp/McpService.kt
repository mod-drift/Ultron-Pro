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
 * Frontend service while the computer is connected: only to keep processes alive in the background and ports always open; The received tasks are still assigned to [TaskService] to run.
 * The task service will exit automatically when there are no tasks, so monitoring is not included in it. The persistent notification only shows "ULTRON-PRO is running normally," without technical details.
 * After being recovered by the system, it will be rebuilt (START_STICKY); Turn off all the switches and exit on the spot. stopWithTask=false in the list: Slides from recent tasks
 * ULTRON-PRO only ends the interface and does not stop listening (the computer connection must remain in the background; swiping the window does not mean closing the connection).
 *
 * The service also applies when a computer is debugged via USB to turn USB on or off: it is listed and open to the public, but the caller must hold it
 * INTERACT_ACROSS_USERS_FULL。 The shell has this permission, but regular apps can't get it (only for system signatures and installers; adb can't grant it either).
 * So only `adb shell am start-foreground-service` can be initiated as a shell; ULTRON-PRO is self-limiting.
 * Frontend service method: Starting with Android 12, background apps generally cannot enable frontend services themselves, but shell-initiated startups are exempt.
 */
class McpService : Service() {
    private val runtime get() = (application as UltronProApp).mcp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        val applied = runCatching { McpModes.apply(intent?.action, runtime.settings, runtime.usb, runtime.relaySettings, runtime.tailscaleSettings) }
            .onFailure { UltronProLog.w("UltronProMcp", "could not update computer access settings", it) }.isSuccess
        // After startForegroundService, you must enter the foreground as soon as possible, even if you have to exit immediately; If the system doesn't allow you to enter the foreend, exit immediately to prevent the process from crashing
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
        /** Offset from task notifications (slot number, result number segment). */
        private const val NOTIFICATION_ID = 30_001
    }
}
