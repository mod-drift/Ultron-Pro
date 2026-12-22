package com.wangzan101.ultronpro.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.app.ActivityCompat
import com.wangzan101.ultronpro.browser.ui.findActivity

/**
 * The logs that were denied access to run time, and the determination that "the system is out of frame and can only be opened on the App information page" are used for all access points (microphones, cameras, photographs ...).
 *
 * Usage: There is only [record] in the callback of the permission request. Don’t judge on the spot - when the pop-up box is pressed to return for the first time and click outside to cancel, rationale is also false.
 * In some systems, rationale is always false, and the on-the-spot judgment will throw the user directly into the settings page. Next time the user clicks, ask [blocked]:
 * The App information page ([appDetailsIntent]) is only then when it is rejected and none of the [permissions]s are "explained and asked" to indicate that the system will not be loaded again.
 *
 * Marks under [key] where [prefs] files are present; file names and keys at the already online entry are on the user phone and cannot be changed.
 */
internal class PermissionDenial(
    private val prefs: String,
    private val key: String,
    private vararg val permissions: String,
) {
    fun denied(context: Context): Boolean =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).getBoolean(key, false)

    fun record(context: Context, denied: Boolean) =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().putBoolean(key, denied).apply()

    /** If it is rejected and the system no longer pops up the box, there should be no explanation: it can only be opened on the App’s permissions page. */
    fun blocked(context: Context): Boolean {
        val activity = context.findActivity() ?: return false
        return isBlocked(denied(context)) { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
    }

    /** The decision itself: has been rejected, and each system of authority does not require an "explaination before asking". */
    internal fun isBlocked(denied: Boolean, showRationale: (String) -> Boolean): Boolean =
        denied && permissions.none(showRationale)
}

/** This App system "App Info" page, where users open denied permissions. */
internal fun appDetailsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
