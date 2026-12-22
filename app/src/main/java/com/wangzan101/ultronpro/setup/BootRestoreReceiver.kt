package com.wangzan101.ultronpro.setup

import com.wangzan101.ultronpro.cap.phone.setup.BootRestoreHandler
import com.wangzan101.ultronpro.task.TriggerRuntime
import android.content.Context
import android.content.Intent
import android.app.AlarmManager

/**
 * Entrance to boot broadcast: The full name is registered in the list; it is implemented in the mobile phone capabilities.
 * After the App is updated ([Intent.ACTION_MY_PACKAGE_REPLACED]), the ancillary services will be restored the same as booting, see [BootRestoreHandler.isRestart].
 */
class BootRestoreReceiver : BootRestoreHandler() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val restart = isRestart(intent.action)
        if (restart || intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
            intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.rearm(context)
        // Changed time zone: Local time plan to follow equipment time zone is immediately recalculated to the new time zone (internal alarm clocks will be reset), visible nailing to the rest of the time zone
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.syncTimeZone(context)
        // The computer connection that is on or after the LAN is on and re-hearsing
        // Do not automatically pull up when you collapse (interface will be added when the user opens ULTRON-PRO)
        if (restart && !com.wangzan101.ultronpro.diag.CrashGuard.crashLoop) (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).mcp.ensureRunning()
        // The AI phone has been set up before: pull up the call running time, and after the built-in assistant restores the connection, it will automatically redo the step that was lost after powering on.
        // Update not to switch on the number: Pull up the set on this starter
        if (restart) {
            val access = com.wangzan101.ultronpro.calls.CallTelecomAccess(context.applicationContext)
            if (access.preparedOnEarlierBoot() || access.ready()) (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).calls
        }
    }
}
