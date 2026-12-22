package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Enable notification listening component [NoticeListenerService]. The active capability and the notification data source of the mini-application share this listener (the same notification usage right).
 * Both sides are only activated here and everyone is not used: it is defaulted to be disabled in the list (no one uses either, no ULTRON-PRO in the system 'notification right' list) and it is not used in the list
 * Enable it when you want to use it for the first time; no longer deactivate it after that - as soon as the component is deactivated on the real machine (Android 16), the system will take back the right to use notifications.
 * Turning off one side will take away the right to use the other side, and opening it again requires the user to re-authorize.
 */
object ListenerComponent {
    private const val TAG = "UltronProProactive"

    fun of(context: Context): ComponentName = ComponentName(context.applicationContext, NoticeListenerService::class.java)

    /** Enable it before it is enabled; only log if it fails. */
    fun enable(context: Context) {
        val component = of(context)
        val pm = context.applicationContext.packageManager
        runCatching {
            if (pm.getComponentEnabledSetting(component) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
        }.onFailure { UltronProLog.w(TAG, "cannot enable the notification listener", it) }
    }
}
