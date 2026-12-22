package com.wangzan101.ultronpro.proactive

import android.app.Notification
import com.wangzan101.ultronpro.core.proactive.NoticeFilter

/**
 * Read these Apps: When the user has not changed the list, open the active ability to select the default text message for App, and then automatically add App to the message type notification
 * Until the user changes the list himself. Recognize it according to the Android notification category and session style, which is common to all Android phones. Do not write the brand or package name.
 */
internal object AppAutoPick {
    /** When turning on the active ability: the user has never changed and the list is empty before entering the automatic selection, and returns the first selected App (default SMS App; if not, it will be empty); if not entered, it will be null. */
    fun onEnable(edited: Boolean, current: Set<String>, defaultSms: String?): Set<String>? =
        if (edited || current.isNotEmpty()) null else setOfNotNull(defaultSms?.takeUnless(NoticeFilter::isSelf))

    /** Is this notification a message: Android message category (CATEGORY_MESSAGE), or using session style (MessagingStyle). */
    fun isMessage(category: String?, template: String?): Boolean =
        category == Notification.CATEGORY_MESSAGE || template == MESSAGING_TEMPLATE

    /** When automatically selected, whether the app of this notification should be added to the list. */
    fun adds(auto: Boolean, pkg: String, allowed: Set<String>, message: Boolean): Boolean =
        auto && message && pkg !in allowed && !NoticeFilter.isSelf(pkg)

    /** The class name of the session style in Notification.EXTRA_TEMPLATE. */
    private const val MESSAGING_TEMPLATE = "android.app.Notification\$MessagingStyle"
}
