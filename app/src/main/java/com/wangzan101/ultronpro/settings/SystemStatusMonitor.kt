package com.wangzan101.ultronpro.settings

import android.app.AppOpsManager
import android.app.NotificationManager
import com.wangzan101.ultronpro.task.TaskService
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserManager
import android.provider.Settings
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellControl
import com.wangzan101.ultronpro.core.device.shell.ShizukuPlatformState
import com.wangzan101.ultronpro.cap.phone.setup.DeveloperSettings
import com.wangzan101.ultronpro.cap.phone.setup.PairingNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import com.wangzan101.ultronpro.a11y.UltronProAccessibilityService

/**
 * Summarize the system status required to start tasks in real time. Built-in assistant, accessibility, developer switches that change whenever callbacks are needed;
 * Notification permissions do not have callbacks; when the interface returns to the foreground, it is dialed [refresh].
 */
private const val OP_RESTRICTED_SETTINGS = "android:access_restricted_settings"

class SystemStatusMonitor(context: Context, private val shell: BuiltinShellControl) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val _status = MutableStateFlow(read())
    val status: StateFlow<SystemStatus> = _status.asStateFlow()

    private var scope: CoroutineScope? = null
    private val a11ySetting = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    fun start() {
        if (scope != null) return
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
        app.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, a11ySetting,
        )
        ScreenAccessibility.instance.onEach { refresh() }.launchIn(s)
        // The guide page should follow the system switch in real time: after opening it in system settings, users will see the next step upon returning
        app.contentResolver.registerContentObserver(DeveloperSettings.developerOptionsUri, false, a11ySetting)
        app.contentResolver.registerContentObserver(DeveloperSettings.wirelessDebuggingUri, false, a11ySetting)
        app.contentResolver.registerContentObserver(DeveloperSettings.usbDebuggingUri, false, a11ySetting)
        shell.status.onEach { _status.value = read() }.launchIn(s)
        val manager = PhoneServices.of(app).shellManager
        manager.shizuku.state.onEach { _status.value = read() }.launchIn(s)
        refresh()
    }

    fun stop() {
        scope?.cancel()
        scope = null
        app.contentResolver.unregisterContentObserver(a11ySetting)
    }

    fun refresh() {
        (app as? PhoneServices.Owner)?.phone?.shellManager?.refreshShizukuAsync()
        _status.value = read()
    }

    private fun read(): SystemStatus {
        val shizukuState = (app as? PhoneServices.Owner)?.phone?.shellManager?.shizuku?.state?.value
            ?: ShizukuPlatformState.Unavailable
        return SystemStatus(
            sdkInt = Build.VERSION.SDK_INT,
            builtinShell = shell.status.value,
            accessibility = accessibilityState(),
            userLocked = userLocked(),
            notificationsAllowed = app.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
            attentionLowered = channelLowered(TaskService.CHANNEL_ATTENTION),
            resultLowered = channelLowered(TaskService.CHANNEL_RESULT),
            // First, create a channel: before pairing, you can tell if it's turned off or down, and you can open its settings page directly
            pairingChannel = PairingNotifier.ensureChannel(app).health,
            developerOptions = DeveloperSettings.developerOptions(app.contentResolver),
            wirelessDebugging = DeveloperSettings.wirelessDebugging(app.contentResolver),
            wirelessDebuggingMissing = DeveloperSettings.wirelessDebuggingMissing(app.contentResolver),
            developerSettingsMissing = DeveloperSettings.developerOptionsPageMissing(app.packageManager),
            usbDebugging = DeveloperSettings.usbDebugging(app.contentResolver),
            restrictedSettings = restrictedSettings(),
            helperRestart = shell.restart,
            rootStart = shell.rootStart,
            shizuku = shizukuState,
            wirelessPaired = shell.paired,
            shizukuStart = shell.shizukuStart,
        )
    }

    /** The channel is already set up but less important than "pop-up" (if the user or system lowers it, the app cannot revert). */
    private fun channelLowered(id: String) = app.getSystemService(NotificationManager::class.java).getNotificationChannel(id)
        ?.let { it.importance < NotificationManager.IMPORTANCE_HIGH } ?: false

    /**
     * Will the system block you from opening the accessibility? Based on ability: starting from Android 13, there is the "Restricted Settings" permission; if you can read and allow it, it will not be blocked;
     * If it cannot be read (the system does not have this or does not allow reading), it is considered possible to block it, just providing an additional entry point.
     */
    private fun restrictedSettings(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val mode = runCatching {
            app.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow(OP_RESTRICTED_SETTINGS, Process.myUid(), app.packageName)
        }.getOrNull()
        return mode != AppOpsManager.MODE_ALLOWED
    }

    private fun accessibilityState(): AccessibilityState {
        if (ScreenAccessibility.instance.value != null) return AccessibilityState.On
        val enabled = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').mapNotNull { ComponentName.unflattenFromString(it.trim()) }
        val me = ComponentName(app, UltronProAccessibilityService::class.java)
        return if (me in enabled) AccessibilityState.EnabledNotRunning else AccessibilityState.Off
    }

    /** After booting, it hasn't been unlocked even once: At this point, the accessibility service cannot bind to the system, not a glitch. */
    private fun userLocked(): Boolean =
        runCatching { app.getSystemService(UserManager::class.java)?.isUserUnlocked }.getOrNull() == false
}
