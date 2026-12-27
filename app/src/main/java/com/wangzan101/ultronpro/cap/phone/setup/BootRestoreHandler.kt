package com.wangzan101.ultronpro.cap.phone.setup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import kotlinx.coroutines.launch

/**
 * Broadcast on startup. Only when the user has enabled "Auto Restore After Reboot" and ULTRON-PRO still holds authorization to modify system settings will it take action.
 * In other cases, do nothing (judgment at [BuiltinShellRecovery.restoreAfterBoot]).
 * App updates ([Intent.ACTION_MY_PACKAGE_REPLACED]) will kill processes, disconnect built-in assistants, and follow the same recovery path as on startup.
 */
open class BootRestoreHandler : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!isRestart(intent.action)) return
        val pending = goAsync()
        val phone = PhoneServices.of(context)
        phone.pairing.scope.launch {
            try {
                runCatching { phone.recovery.restoreAfterBoot() }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** A process has just been restarted by the system, everything that was running before is gone: booting up, or an app just being updated. Both follow the same recovery path. */
        fun isRestart(action: String?): Boolean =
            action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED
    }
}
