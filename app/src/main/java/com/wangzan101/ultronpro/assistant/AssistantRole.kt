package com.wangzan101.ultronpro.assistant

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.wangzan101.ultronpro.cap.phone.PhoneServices

/**
 * Is ULTRON-PRO the default digital assistant (the "assistant" role in the system) on Android, and where to set it? This role cannot be applied for by the regular app yourself,
 * Only users can select this option in the system settings; When the built-in assistant (shell identity) is connected, it can be set up for the user in one step, and the same system command selected by the user in the settings.
 */
object AssistantRole {
    fun held(context: Context): Boolean = runCatching {
        context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
    }.getOrDefault(false)

    /**
     * On the default digital assistant page: first select "Assistance and Voice Input"; if not, select "Default Apps"; do not open the settings homepage.
     * Each player places this item differently, opening whichever page they can.
     */
    fun settingsIntent(context: Context): Intent = listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)
        .map { Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        .first { it.resolveActivity(context.packageManager) != null || it.action == Settings.ACTION_SETTINGS }

    fun command(packageName: String) = "cmd role add-role-holder ${RoleManager.ROLE_ASSISTANT} $packageName"

    /** Set as the default digital assistant via built-in assistant; Return: Is it set or not? */
    suspend fun setByShell(context: Context): Boolean {
        runCatching { PhoneServices.of(context).shellManager.commandRunner.exec(command(context.packageName)) }
        return held(context)
    }
}
