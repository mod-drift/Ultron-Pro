package com.wangzan101.ultronpro.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.app.ActivityCompat
import com.wangzan101.ultronpro.browser.ui.findActivity

/**
 * Runtime permission denied mark, and the judgment that "the system no longer pops up, can only open it on the app information page," are common across all entry points (microphone, camera, photos...... ）。
 *
 * Usage: In the callback for permission requests, only [record] is used. Don't judge on the spot—when the first popup is pressed to return or click outside to cancel, the rationale is also false.
 * Some systems have rationale always set to false, and if you judge on the spot, you'll throw the user straight into the settings page. Next time users click on the phone, ask [blocked]:
 * If you refuse, and [permissions] doesn't require you to "explain before asking," it means the system won't pop up again. Only then do you go to the app info page ([appDetailsIntent]).
 *
 * Symbol exists under [[key] of the [prefs] file; The file name and key of the entry that have already been launched are stored on the user's phone and cannot be changed.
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

    /** Rejected, and the system no longer has pop-ups, so no further explanation is needed: you can only open it on the app's permissions page. */
    fun blocked(context: Context): Boolean {
        val activity = context.findActivity() ?: return false
        return isBlocked(denied(context)) { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
    }

    /** Judgment itself: Denied, and the system does not require "explain before asking" for any permission item. */
    internal fun isBlocked(denied: Boolean, showRationale: (String) -> Boolean): Boolean =
        denied && permissions.none(showRationale)
}

/** The app's system "App Information" page allows users to open denied permissions. */
internal fun appDetailsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
