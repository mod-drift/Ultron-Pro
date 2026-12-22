package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.util.Log
import com.wangzan101.ultronpro.core.miniapp.MiniAppStore
import com.wangzan101.ultronpro.proactive.ListenerComponent
import com.wangzan101.ultronpro.proactive.NoticeListenerService
import com.wangzan101.ultronpro.settings.FeatureFlags

/**
 * Informing the data source whether to inform the listening link (design § 9.2 "no active ability; notice of access is the same").
 *
 * Required: There is an open notification data source. At this time, the listening component ([ListenerComponent],
 * When running without the active ability), please bind the system; ask [keepBound] on the active ability side, and when it is true, do not ask the system to unbind (it will be unbound when it is turned off and the screen is locked).
 * It is still not read by itself (closed, skipped when the screen is locked).
 * No more: please unbind the system when the active capability is turned off (Android 14 and later has an interface to unbind by component name, and earlier systems will unbind the active capability the next time it is connected);
 * When the active ability is on, it will control it according to its own rules. The component is not deactivated (see [ListenerComponent]).
 *
 * "Is there an open source of notification data" to read the registration and list, and to record it in the memory; switch data sources, delete minor applications, and then rerun [sync] by a new version.
 */
object NoticeFeedListener {
    private const val TAG = "MiniAppNotice"

    /** Is there any open notification data source? It is null if it has not been calculated yet. */
    @Volatile private var feedsOn: Boolean? = null
    /** Whether to connect during the last [sync]. */
    @Volatile private var wanted = false

    /** Do you want to notify the monitoring connection at this moment (ask before unbinding the active ability). Read the registration once when you first ask. */
    fun keepBound(context: Context): Boolean {
        val app = context.applicationContext
        return feedsOn ?: recompute(app)
    }

    /**
     * Recalculate and align monitoring: enable the component if required, and ask the system to bind it (this request will do nothing if it is already tied);
     * Please unbind the system when changing from necessary to unnecessary, and the active ability is turned off again. Read the market and make adjustments in the background; don’t throw out any mistakes.
     * Switch data sources, possibly synchronized at start-up, one at a time (in thousands of United States dollars)[wanted] Read and write without staggering.
     */
    @Synchronized
    fun sync(context: Context) {
        val app = context.applicationContext
        runCatching {
            recompute(app)
            val want = keepBound(app)
            val before = wanted
            wanted = want
            if (want) {
                ListenerComponent.enable(app)
                runCatching { NotificationListenerService.requestRebind(ListenerComponent.of(app)) }
                    .onFailure { Log.i(TAG, "rebind refused: ${it.javaClass.simpleName}") }
            } else if (before && !FeatureFlags.get(app).proactive() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { NotificationListenerService.requestUnbind(ListenerComponent.of(app)) }
                    .onFailure { Log.i(TAG, "unbind refused: ${it.javaClass.simpleName}") }
            }
        }.onFailure { UltronProLog.w(TAG, "could not sync the notification listener", it) }
    }

    /**
     * Close the ULTRON-PRO timing after importing the backup ([com.wangzan101.ultronpro.UltronProRestart]): When the active capability is turned off, the monitoring is connected to the data source, please unbind the system——
     * When the active ability is on, it is unbound by itself. Don’t read the tape; don’t throw out any mistakes. [sync] will be reattached as usual the next time you start it.
     */
    @Synchronized
    fun release(context: Context) {
        val app = context.applicationContext
        runCatching {
            if (FeatureFlags.get(app).proactive()) return
            if (NoticeListenerService.current?.unbindQuietly() == true) return
            if (wanted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { NotificationListenerService.requestUnbind(ListenerComponent.of(app)) }
                    .onFailure { Log.i(TAG, "unbind refused: ${it.javaClass.simpleName}") }
            }
        }.onFailure { UltronProLog.w(TAG, "could not release the notification listener", it) }
    }

    private fun recompute(app: Context): Boolean =
        runCatching { anyNoticeFeedOn(MiniApps.get(app).store) }.getOrDefault(false).also { feedsOn = it }

    /** Is there any small application that has a notification data source open (see the type according to the current version of the list); a small application whose list cannot be read is not counted. */
    internal fun anyNoticeFeedOn(store: MiniAppStore): Boolean = store.list().any { e ->
        val on = e.feeds.filterValues { it.enabled }.keys
        on.isNotEmpty() && runCatching { store.manifest(e.id).feeds.any { it.id in on && it.on.notification != null } }.getOrDefault(false)
    }
}
