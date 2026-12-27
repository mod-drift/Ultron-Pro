package com.wangzan101.ultronpro.teach

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.wangzan101.ultronpro.task.ConfirmationNotifier

/**
 * Recognize the desktop and default browser according to the system's intent, without recognizing brands or rigid package names.
 * If any step cannot be found, it returns an empty set/rollback package name: Fold therefore fail-open, without accidentally deleting the step.
 */
internal object TeachApps {
    fun launchers(context: Context): Set<String> = runCatching {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())

    fun defaultBrowsers(context: Context): Set<String> = runCatching {
        val view = Intent(Intent.ACTION_VIEW).apply { data = Uri.parse("http://") }
        context.packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())

    fun label(context: Context, packageName: String): String =
        runCatching { ConfirmationNotifier.appLabel(context, packageName) }.getOrDefault(packageName)
}
