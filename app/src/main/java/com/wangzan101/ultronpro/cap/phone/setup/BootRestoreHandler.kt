package com.wangzan101.ultronpro.cap.phone.setup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import kotlinx.coroutines.launch

/**
 * Turning on the radio. Only when the user has turned on "auto-recover" and ULTRON-PRO has the authorization to change the system settings, does it work?
 * Do nothing in other cases (judged in [BuiltinShellRecovery.restoreAfterBoot]).
 * App update ([Intent.ACTION_MY_PACKAGE_REPLACED]) will kill the process, disconnect the built-in assistant, and take the same recovery path as booting.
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
        /** The process has just been restarted by the system, and everything that was open before is gone: booting, or the App has just been updated. Both follow the same recovery path. */
        fun isRestart(action: String?): Boolean =
            action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED
    }
}
