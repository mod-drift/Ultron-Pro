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
 * Built-in assistant for automatic recovery and several other functions. To run the shell command, use [runner] (via assistant or a paired connection; If neither is available, it is not given);
 * Ability and startup results are recorded at [settings]; [control] is the built-in assistant itself. Create one from [com.wangzan101.ultronpro.cap.phone.PhoneServices],
 * When the app starts, [start] starts watching the connection.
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
        // Once the assistant is running (no matter how it was started) or paired, the command has a path
        RecoveryPermissions({ runner.takeIf { control.status.value == BuiltinShellStatus.Running || control.paired } }, settings, app.packageName)
    }

    /**
     * Accessibility services do not automatically turn on while running; The result ([AccessibilityRepair.last]) says a word to the settings page.
     * If the app itself has permission to modify system settings (the "automatic recovery after restart" option), just write directly without waiting for the assistant; No assistant for the Talent Bureau.
     */
    val accessibilityRepair = AccessibilityRepair(
        restart = { gap -> if (canWriteSecure()) restartDirectly(gap) else permissions.restartAccessibility(gap) },
        consent = { settings.consent.value },
        direct = ::canWriteSecure,
        userOff = settings.accessibilityUserOff,
    )

    private fun canWriteSecure() =
        app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** The same steps as [RecoveryPermissions.restartAccessibility], but the app writes the system settings itself: if not, add it; if it exists but it is not bound, remove it and add it back. */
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
                    // If re-add fails, write back the original list (including the master switch) to prevent ULTRON-PRO from disappearing from the list; This time, the report was again restored as a failure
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
     * Every time the assistant becomes running (just paired, restarts after disconnection, the app was paired when launched, or automatically reconnects on startup), I turn on the default,
     * Fill in the items that users haven't closed or activated yet. These paths all end up in the same state, so I'll only look at them here and not adjust them separately.
     * At the same time, look at accessibility services: when not running, and you can write system settings (such as the app itself authorized or the assistant running), it automatically opens it.
     */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch { permissions.applyWhenRunning(control.status) }
        val service = accessibility
        // A quick look at startup: after being forcibly stopped, the system will remove the service from the list, or it may remain in the list but remain unbound for a long time; Record it and provide diagnostic information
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
     * After booting, has the user unlocked it ([UserManager.isUserUnlocked]): Without unlocking, accessibility services cannot be linked to begin with, so auto-repair is temporarily unused;
     * Reread once upon receiving [Intent.ACTION_USER_UNLOCKED] to allow automatic repair before judgment. The entire process is one copy.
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
            trySend(read()) // Changes between before and after registration
            awaitClose { runCatching { app.unregisterReceiver(receiver) } }
        }.stateIn(scope, SharingStarted.Eagerly, read())
    }

    /** Check if ULTRON-PRO (which changes with system settings) and service instances are connected (connected and disconnected with the system list). The entire process is one copy. */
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

    /** After powering on, click the "Restart Recovery After Reboot" option to restart wireless debugging and restart the assistant; Returns null when no manual action is needed. */
    suspend fun restoreAfterBoot(): RestoreOutcome? {
        // Never paired (the assistant is connected via USB): ULTRON-PRO can't start the assistant on its own, so I don't do wireless debugging;
        // When starting with root or when Shizuku is ready, do not perform wireless debugging
        if (!control.paired || control.rootStart || control.shizukuStart) return null
        val holds = app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
        when (BootRestore.gate(Build.VERSION.SDK_INT, settings.consent.value, holds)) {
            BootRestore.Gate.Skip -> return null
            BootRestore.Gate.PermissionMissing -> return RestoreOutcome.PermissionMissing.also(settings::recordRestore)
            BootRestore.Gate.Act -> Unit
        }
        val cr = app.contentResolver
        // Capability check: If write is denied (throws exception/returns false) or writes but returns a read that is not 1, the phone is considered unsupported
        val written = DeveloperSettings.turnOnWirelessDebugging(cr) && DeveloperSettings.wirelessDebugging(cr)
        if (!written) return RestoreOutcome.SettingUnavailable.also(settings::recordRestore)

        val outcome = withTimeoutOrNull(BOOT_BUDGET_MS) {
            RecoveryPolicy.recover(
                inputs = {
                    RecoveryInputs(
                        paired = control.paired,
                        // When not on a trusted Wi-Fi, the system flips the switch back: reload each cycle, and stops when it is turned back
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
        /** About one minute after booting up goAsync broadcast; leaving some surplus in place. */
        const val BOOT_BUDGET_MS = 50_000L
    }
}
