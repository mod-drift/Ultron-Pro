package com.wangzan101.ultronpro.cap.phone.setup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.core.device.shell.A11yLossRecord
import com.wangzan101.ultronpro.core.device.shell.A11yObservation
import com.wangzan101.ultronpro.core.device.shell.A11yStartCheck
import com.wangzan101.ultronpro.core.device.shell.AccessibilityList
import com.wangzan101.ultronpro.core.device.shell.AccessibilityRepair
import com.wangzan101.ultronpro.core.device.shell.BootRestore
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellControl
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.PermissionCommands
import com.wangzan101.ultronpro.core.device.shell.PermissionResult
import com.wangzan101.ultronpro.core.device.shell.RecoveryCapability
import com.wangzan101.ultronpro.core.device.shell.RecoveryInputs
import com.wangzan101.ultronpro.core.device.shell.RecoveryPermissions
import com.wangzan101.ultronpro.core.device.shell.RecoveryPolicy
import com.wangzan101.ultronpro.core.device.shell.RestoreOutcome
import com.wangzan101.ultronpro.core.device.shell.ShellCommandRunner
import com.wangzan101.ultronpro.settings.RecoverySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The self-recovered self-help of the built-in assistant and the ability to run. shell Command used [runner](Connected by Assistant or Matched;I don't have either.);
 * Capabilities and boot results are recorded in [settings]; [control] is the built-in assistant itself. Create a copy by [com.wangzan101.ultronpro.cap.phone.PhoneServices],
 * Start watching the connection by [start] when the App starts.
 */
class BuiltinShellRecovery(
    context: Context,
    private val runner: ShellCommandRunner,
    private val settings: RecoverySettings,
    private val control: BuiltinShellControl,
) {
    private val app = context.applicationContext

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false

    val permissions: RecoveryPermissions by lazy {
        // The assistant is running (however) or twinning, and the order is the way
        RecoveryPermissions({ runner.takeIf { control.status.value == BuiltinShellStatus.Running || control.paired } }, settings, app.packageName)
    }

    /**
     * The accessibility service does not automatically turn it on at runtime; the result ([AccessibilityRepair.last]) says something to the settings page.
     * App has its own authorization to change the system settings ( "reactivate automatically") and does not have to wait for helpers; no helper.
     */
    val accessibilityRepair = AccessibilityRepair(
        restart = { gap -> if (canWriteSecure()) restartDirectly(gap) else permissions.restartAccessibility(gap) },
        consent = { settings.consent.value },
        direct = ::canWriteSecure,
        userOff = settings.accessibilityUserOff,
    )

    private fun canWriteSecure() =
        app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** The same steps as [RecoveryPermissions.restartAccessibility], except that the app writes the system settings by itself: if it is not available, add it, if it is not bound, remove it and add it back. */
    private suspend fun restartDirectly(gapMs: Long): PermissionResult = withContext(Dispatchers.IO) {
        val cr = app.contentResolver
        val me = PermissionCommands.accessibilityService(app.packageName)
        fun read() = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        fun write(list: String) {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.ifEmpty { null })
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, if (list.isEmpty()) 0 else 1)
        }
        try {
            val current = read()
            if (AccessibilityList.contains(current, me)) {
                write(AccessibilityList.without(current, me))
                withContext(NonCancellable) {
                    delay(gapMs)
                    // Write back the original list (with the total switch) when adding failed to prevent ULTRON-PRO from disappearing from the list; this time, you still report the failure by adding the back
                    try {
                        write(AccessibilityList.with(read(), me))
                    } catch (e: Exception) {
                        runCatching { write(current.orEmpty()) }
                        throw e
                    }
                }
            } else {
                write(AccessibilityList.with(current, me))
            }
            PermissionResult.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PermissionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Every time the assistant is running (just after pairing, restarting after being disconnected, already paired when the app is started, automatically restoring the connection after booting), it will be turned on by default.
     * Users do not turn off the pieces. These roads end up in the same state, so they look here and not be split.
     * Also watch the accessibility service: automatically open it when it is not running and there is a way to write system settings (the App itself has authorization or the assistant is running).
     */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch { permissions.applyWhenRunning(control.status) }
        val service = accessibility
        // Take a look at the start: the system removes the service from the list after being forced to stop, or delays in binding it; write down the diagnosis information
        val initial = service.value
        val seen = settings.accessibilitySeen
        scope.launch {
            val connected = withTimeoutOrNull(A11yStartCheck.CONNECT_WAIT_MS) { service.first { it.connected } } != null
            A11yStartCheck.loss(initial, connected, seen)?.let {
                settings.recordA11yLoss(A11yLossRecord(it, System.currentTimeMillis()))
            }
        }
        scope.launch { service.collect { if (it.connected) settings.accessibilitySeen = true } }
        scope.launch { accessibilityRepair.watch(service, control.status, userUnlocked) }
    }

    /**
     * Whether the user has unlocked it after booting ([UserManager.isUserUnlocked]): If it is not unlocked, the accessibility service cannot be bound, and the automatic repair will not work;
     * When receiving [Intent.ACTION_USER_UNLOCKED], read it again and let it be automatically repaired and then judged. One copy of the entire process.
     */
    private val userUnlocked: StateFlow<Boolean> by lazy {
        fun read() = runCatching { app.getSystemService(UserManager::class.java)?.isUserUnlocked }.getOrNull() != false
        callbackFlow {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) { trySend(read()) }
            }
            val filter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(receiver, filter)
            trySend(read()) // Changes before and after registration
            awaitClose { runCatching { app.unregisterReceiver(receiver) } }
        }.stateIn(scope, SharingStarted.Eagerly, read())
    }

    /** Whether there is ULTRON-PRO in the system list (following the change of system settings) and whether the service instance is connected (following the connection and disconnection). One copy of the entire process. */
    val accessibility: StateFlow<A11yObservation> by lazy { serviceObservations() }

    private fun serviceObservations(): StateFlow<A11yObservation> {
        val cr = app.contentResolver
        val me = PermissionCommands.accessibilityService(app.packageName)
        fun enabled() = AccessibilityList.contains(Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), me)
        val listChanges = callbackFlow {
            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) { trySend(Unit) }
            }
            cr.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, observer)
            send(Unit)
            awaitClose { cr.unregisterContentObserver(observer) }
        }
        return combine(listChanges, ScreenAccessibility.instance) { _, service -> A11yObservation(enabled(), service != null) }
            .stateIn(scope, SharingStarted.Eagerly, A11yObservation(enabled(), ScreenAccessibility.instance.value != null))
    }

    /** Reopen wireless debugging and re-starting assistants when they turn on the machine and recommence it with the active "Auto-Renewal"; return to null when no action is required. */
    suspend fun restoreAfterBoot(): RestoreOutcome? {
        // No match for a match (aides from a computer started with a USB): ULTRON-PRO can't start up on its own, can't debug the wireless;
        // Start with root or Shizuku when ready, and do not debug the wireless
        if (!control.paired || control.rootStart || control.shizukuStart) return null
        val holds = app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
        when (BootRestore.gate(Build.VERSION.SDK_INT, settings.consent.value, holds)) {
            BootRestore.Gate.Skip -> return null
            BootRestore.Gate.PermissionMissing -> return RestoreOutcome.PermissionMissing.also(settings::recordRestore)
            BootRestore.Gate.Act -> Unit
        }
        val cr = app.contentResolver
        // Capability test: Write rejected (with exception of / returning to false) or write back not 1, when the cell phone is not supported
        val written = DeveloperSettings.turnOnWirelessDebugging(cr) && DeveloperSettings.wirelessDebugging(cr)
        if (!written) return RestoreOutcome.SettingUnavailable.also(settings::recordRestore)

        val outcome = withTimeoutOrNull(BOOT_BUDGET_MS) {
            RecoveryPolicy.recover(
                inputs = {
                    RecoveryInputs(
                        paired = control.paired,
                        // When not on trusted Wi-Fi, the system will turn the switch back: reread each round, turn it back and stop
                        wirelessDebugging = DeveloperSettings.wirelessDebugging(cr),
                        status = control.status.value,
                    )
                },
                attempt = { control.retry() },
            )
        }
        val result = if (outcome?.recovered == true) RestoreOutcome.Restored else RestoreOutcome.NotRecovered
        return result.also(settings::recordRestore)
    }

    private companion object {
        /** About one minute after boot broadcast goAsync; leave a margin. */
        const val BOOT_BUDGET_MS = 50_000L
    }
}
