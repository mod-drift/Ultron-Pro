package com.wangzan101.ultronpro.assistant

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.wangzan101.ultronpro.cap.phone.PhoneServices

/**
 * ULTRON-PRO is an Andre's default digital assistant (the "assist" role in the system) and where to set it up. This character is normal App, and it can't apply for it itself
 * Only users can select from the system settings; the embedded assistant (shell identity) can set up one step for the user when connected, and the user selects the same system command in the settings.
 */
object AssistantRole {
    fun held(context: Context): Boolean = runCatching {
        context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
    }.getOrDefault(false)

    /**
     * Select the page of the default digital assistant in the system: "Assist and voice input" first, "Application default" without default, without opening the first page.
     * Each company places this item in a different position, so you can open whichever page you can.
     */
    fun settingsIntent(context: Context): Intent = listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)
        .map { Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        .first { it.resolveActivity(context.packageManager) != null || it.action == Settings.ACTION_SETTINGS }

    fun command(packageName: String) = "cmd role add-role-holder ${RoleManager.ROLE_ASSISTANT} $packageName"

    /** Set as the default digital assistant through the built-in assistant; returns whether it has been set. */
    suspend fun setByShell(context: Context): Boolean {
        runCatching { PhoneServices.of(context).shellManager.commandRunner.exec(command(context.packageName)) }
        return held(context)
    }
}
