package com.wangzan101.ultronpro.setup

import com.wangzan101.ultronpro.cap.phone.setup.BootRestoreHandler
import com.wangzan101.ultronpro.task.TriggerRuntime
import android.content.Context
import android.content.Intent
import android.app.AlarmManager

/**
 * Entry point for the startup broadcast: the full name is registered in the list; This is realized within the capabilities of mobile phones.
 * After the app updates ([Intent.ACTION_MY_PACKAGE_REPLACED]), ancillary services are restored just like at startup, see [BootRestoreHandler.isRestart].
 */
class BootRestoreReceiver : BootRestoreHandler() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val restart = isRestart(intent.action)
        if (restart || intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
            intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.rearm(context)
        // Changed time zones: Immediately reset the local time plan according to the device's time zone (the internal alarm will be rearranged), explicitly pinning other time zones to the station
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.syncTimeZone(context)
        // After booting or updating, the LAN computer connection will resume listening while on (USB type that does not restart: the boot number has been changed, so it is counted as off here, and the last connection information has also been cleared).
        // Does not automatically pull up when connected to a crash (the interface will be updated when the user opens ULTRON-PRO)
        if (restart && !com.wangzan101.ultronpro.diag.CrashGuard.crashLoop) (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).mcp.ensureRunning()
        // AI phones have previously been set up: pull up during calls, and after the built-in assistant reconnects, it will automatically redo the step lost after booting.
        // Update without changing the startup number: Pull up the settings already set during this startup
        if (restart) {
            val access = com.wangzan101.ultronpro.calls.CallTelecomAccess(context.applicationContext)
            if (access.preparedOnEarlierBoot() || access.ready()) (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).calls
        }
    }
}
