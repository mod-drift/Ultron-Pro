package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Notification of the activation of the listening component [NoticeListenerService]. Proactive capabilities and the notification data source of the mini-app share this one listener (same notification usage rights),
 * Both sides are only enabled here, and no one deactivates them: the default list is disabled (for those who haven't used either of these methods, ULTRON-PRO is not listed in the system's "Notification Usage Rights").
 * Activate it the first time you need it; After that, it will not be disabled—once the Android 16 component is disabled, the system revokes notification usage rights,
 * If you close one side, you take away the usage rights on the other side, and when you open it again, you have to authorize again.
 */
object ListenerComponent {
    private const val TAG = "UltronProProactive"

    fun of(context: Context): ComponentName = ComponentName(context.applicationContext, NoticeListenerService::class.java)

    /** Activating before it even starts; Failure is logged only. */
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
