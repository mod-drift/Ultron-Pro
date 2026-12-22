package com.wangzan101.ultronpro.proactive

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.miniapp.NoticeFeedDispatcher
import com.wangzan101.ultronpro.miniapp.NoticeFeedListener
import com.wangzan101.ultronpro.settings.FeatureFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Notification monitoring shared by active capabilities and small application notification data sources. The component is disabled by default and is enabled when the active capability is turned on or the notification data source is enabled.
 * (See [ListenerComponent]; only ULTRON-PRO is in the system 'notification right' list.
 * Here only the system callback is transferred to [ProactiveRuntime]; the newly arrived notification is first handed over to the data source distribution of the small application (regardless of whether the active capability is turned on or not).
 * Do not build it for these callbacks when the active capability is turned off and its runtime has not yet been built (see [runtimeOrNull]).
 */
class NoticeListenerService : NotificationListenerService() {
    private val app get() = application as UltronProApp

    /** Give it when the active capability is on, or the runtime has been built (turned on and off); otherwise null - it will not read anything at this time. */
    private fun runtimeOrNull(): ProactiveRuntime? =
        if (app.proactiveCreated || FeatureFlags.get(app).proactive()) app.proactive else null

    override fun onListenerConnected() {
        current = this
        val runtime = runtimeOrNull()
        if (runtime != null) {
            runtime.onConnected(this)
            return
        }
        // No time running: it was the one who asked the system to untie without being guarded; it was the only one who informed the data source whether or not to link it (to read the register, put it backstage)
        app.appScope.launch(Dispatchers.IO) {
            if (current === this@NoticeListenerService && !NoticeFeedListener.keepBound(app)) unbindQuietly()
        }
    }

    override fun onListenerDisconnected() {
        if (current === this) current = null
        // No more wiretapping this listening method after disconnect; then only the static requestRebind system can be re-locked
        runtimeOrNull()?.onDisconnected(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        // Data source for small applications: only team, backstage, swallow everything, without delay, without blocking the next active capacity
        if (sbn != null) runCatching { NoticeFeedDispatcher.post(this, sbn) }
        if (sbn != null) runtimeOrNull()?.onPosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        // User point open, cut, emptied: read it, removed from the inbox; App withdrew, timed out, etc
        if (sbn != null && reason in SEEN_REASONS) runtimeOrNull()?.onSeen(sbn.key, reason)
    }

    /** Please unbind the system; it is only valid when connected. If called when not connected, an exception will be thrown. Swallow it here. Returns whether the request has been sent. */
    fun unbindQuietly(): Boolean = runCatching { requestUnbind() }.isSuccess

    /**
     * Existing notifications in the notification bar; cannot be read as null - the system may give null or throw an exception (not connected yet, just disconnected).
     * The first one is not done, but it has to be tried again.
     */
    fun activeOrNull(): Array<StatusBarNotification>? = runCatching { activeNotifications }.getOrNull()

    /** The importance assigned by the system to this notification (NotificationManager.IMPORTANCE_*); if it cannot be read (not connected yet, the system has not given it), it is null. */
    fun importanceOf(key: String): Int? = runCatching {
        val ranking = Ranking()
        if (currentRanking.getRanking(key, ranking)) ranking.importance else null
    }.getOrNull()

    companion object {
        val SEEN_REASONS = setOf(REASON_CLICK, REASON_CANCEL, REASON_CANCEL_ALL)

        /**
         * The one that is connected at the moment (recorded when connected, clear when disconnected). The running time of the active ability is taken over from here later than when it is built;
         * When ULTRON-PRO is turned off and not running, you can also ask the system to unbind it through it.
         */
        @Volatile var current: NoticeListenerService? = null
            private set
    }
}
