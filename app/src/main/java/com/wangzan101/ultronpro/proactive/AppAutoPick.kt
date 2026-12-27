package com.wangzan101.ultronpro.proactive

import android.app.Notification
import com.wangzan101.ultronpro.core.proactive.NoticeFilter

/**
 * Automatic selection for 'Read these apps': When users haven't changed their list yet, they enable proactive capability to select the default SMS app, then automatically add apps that receive message notifications.
 * Until users change their own lists. Recognized by Android notification categories and session styles, universal across all Android phones, without brand or package name.
 */
internal object AppAutoPick {
    /** When enabling proactive capabilities: only when the user has never changed and the list is empty will auto-select be enabled, returning to the previously selected app (default SMS app; If not available, then empty); Do not enter as null. */
    fun onEnable(edited: Boolean, current: Set<String>, defaultSms: String?): Set<String>? =
        if (edited || current.isNotEmpty()) null else setOfNotNull(defaultSms?.takeUnless(NoticeFilter::isSelf))

    /** Is this notification a message? Android message category (CATEGORY_MESSAGE) or using session style (MessagingStyle). */
    fun isMessage(category: String?, template: String?): Boolean =
        category == Notification.CATEGORY_MESSAGE || template == MESSAGING_TEMPLATE

    /** When auto-selected, whether to add the notification app to the list. */
    fun adds(auto: Boolean, pkg: String, allowed: Set<String>, message: Boolean): Boolean =
        auto && message && pkg !in allowed && !NoticeFilter.isSelf(pkg)

    /** Class name of the session style in Notification.EXTRA_TEMPLATE. */
    private const val MESSAGING_TEMPLATE = "android.app.Notification\$MessagingStyle"
}
