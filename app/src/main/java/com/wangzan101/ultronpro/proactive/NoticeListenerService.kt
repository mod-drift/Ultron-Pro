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
 * Notification listening shared by proactive capabilities and the small app notification data source. Components are disabled by default and only enabled when active capabilities are enabled or notification data sources are enabled
 * (See [ListenerComponent]; ULTRON-PRO is only listed in the system's "Notification Usage Rights" list).
 * Here, only system callbacks are forwarded to [ProactiveRuntime]; For new notifications, first submit a data source distribution to the mini app (regardless of whether proactive capability is enabled).
 * Active capability is off, and if it hasn't been built at runtime, don't build it for these callbacks (see [runtimeOrNull]).
 */
class NoticeListenerService : NotificationListenerService() {
    private val app get() = application as UltronProApp

    /** Give it when active abilities are enabled, or when already created (turned on and off again) during runtime; Otherwise, null—at this point, it wouldn't read anything anyway. */
    private fun runtimeOrNull(): ProactiveRuntime? =
        if (app.proactiveCreated || FeatureFlags.get(app).proactive()) app.proactive else null

    override fun onListenerConnected() {
        current = this
        val runtime = runtimeOrNull()
        if (runtime != null) {
            runtime.onConnected(this)
            return
        }
        // When not running: it sees the system is not on guard and asks the system to unbind; Now only the notification data source should be linked to this item (to read the registration and put it in the background).
        app.appScope.launch(Dispatchers.IO) {
            if (current === this@NoticeListenerService && !NoticeFeedListener.keepBound(app)) unbindQuietly()
        }
    }

    override fun onListenerDisconnected() {
        if (current === this) current = null
        // Once disconnected, you cannot adjust any other monitoring method; Afterwards, the system can only request rebinding via a static requestRebind via [ProactiveRuntime].
        runtimeOrNull()?.onDisconnected(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        // Data sources for mini apps: only join the team, handled in the backend, swallow any mistakes that happen, and don't delay or block the initiative of the lower ranks
        if (sbn != null) runCatching { NoticeFeedDispatcher.post(this, sbn) }
        if (sbn != null) runtimeOrNull()?.onPosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        // Users click, cross out, and clear: have already viewed it, removed from inbox; App recalls, timeouts, etc. are not counted
        if (sbn != null && reason in SEEN_REASONS) runtimeOrNull()?.onSeen(sbn.key, reason)
    }

    /** Please unbind the system; It only works when connected; calling it when not connected will throw an exception, so it is swallowed here. Return whether the request was sent. */
    fun unbindQuietly(): Boolean = runCatching { requestUnbind() }.isSuccess

    /**
     * Notices in the notification section; Cannot read as null—the system may give null or throw an exception (not connected yet, just disconnected).
     * Cannot read and 'the notification box is empty' must be separated: the former means no additional charges were made this time, and they still have to try again.
     */
    fun activeOrNull(): Array<StatusBarNotification>? = runCatching { activeNotifications }.getOrNull()

    /** The importance of the system ranking this notification (NotificationManager.IMPORTANCE_*); Cannot read (not connected yet, not provided by the system) as null. */
    fun importanceOf(key: String): Int? = runCatching {
        val ranking = Ranking()
        if (currentRanking.getRanking(key, ranking)) ranking.importance else null
    }.getOrNull()

    companion object {
        val SEEN_REASONS = setOf(REASON_CLICK, REASON_CANCEL, REASON_CANCEL_ALL)

        /**
         * The one connected at this moment (the note of connection on the upper stage, the clear note when disconnected). Active capabilities are installed later than the company is established, and the system is taken over from here;
         * When closing ULTRON-PRO, if it is not running, you can also request the system to unbind it through it.
         */
        @Volatile var current: NoticeListenerService? = null
            private set
    }
}
