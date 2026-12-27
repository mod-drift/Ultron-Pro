package com.wangzan101.ultronpro.settings

import android.content.Context
import android.content.SharedPreferences
import com.wangzan101.ultronpro.core.device.shell.A11yLoss
import com.wangzan101.ultronpro.core.device.shell.A11yLossRecord
import com.wangzan101.ultronpro.core.device.shell.AccessibilityRepair
import com.wangzan101.ultronpro.core.device.shell.RecoveryCapability
import com.wangzan101.ultronpro.core.device.shell.RecoveryConsent
import com.wangzan101.ultronpro.core.device.shell.RecoveryConsentStore
import com.wangzan101.ultronpro.core.device.shell.RestoreOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Records of the "phone operation" abilities, as well as the results of the last automatic recovery on startup. The startup broadcast and settings page are viewed in the same process.
 *
 * Two boolean values for each term: the original key (e.g., `accessibility`) is marked as "Effective," with the same meaning as before (previously only written true after a successful command);
 * '<Key>_declined' Record "User turned off by hand." The old version only had the previous key: if it says false, it can't tell if it hasn't been moved or turned off,
 * Treat it as untouched—if the new key doesn't exist, it means it hasn't been disabled, so upgrading doesn't require migration. These items will be enabled by default when the connection is available.
 */
class RecoverySettings(private val prefs: SharedPreferences) : RecoveryConsentStore {
    private val _consent = MutableStateFlow(read())
    override val consent: StateFlow<RecoveryConsent> = _consent.asStateFlow()

    private val _lastRestore = MutableStateFlow(readOutcome())
    val lastRestore: StateFlow<RestoreOutcome?> = _lastRestore.asStateFlow()

    private val _lastA11yLoss = MutableStateFlow(readLoss())
    /** The last time ULTRON-PRO started, accessibility services were removed or unbound (for diagnostic information). */
    val lastA11yLoss: StateFlow<A11yLossRecord?> = _lastA11yLoss.asStateFlow()

    /** ULTRON-PRO's accessibility service is connected: only if it doesn't connect at startup does it count; if it was never set up, it doesn't count. */
    var accessibilitySeen: Boolean
        get() = prefs.getBoolean(A11Y_SEEN, false)
        set(v) { if (v != accessibilitySeen) prefs.edit().putBoolean(A11Y_SEEN, v).apply() }

    /** The user manually disabled ULTRON-PRO's accessibility service in the system settings: it no longer writes back to them until they turn it back on themselves (see [AccessibilityRepair]). */
    val accessibilityUserOff = object : AccessibilityRepair.UserOffStore {
        override var value: Boolean
            get() = prefs.getBoolean(A11Y_USER_OFF, false)
            set(v) { if (v != value) prefs.edit().putBoolean(A11Y_USER_OFF, v).apply() }
    }

    fun recordA11yLoss(record: A11yLossRecord) {
        prefs.edit().putString(A11Y_LOSS, record.loss.name).putLong(A11Y_LOSS_AT, record.atMs).apply()
        _lastA11yLoss.value = record
    }

    private fun readLoss(): A11yLossRecord? {
        val loss = prefs.getString(A11Y_LOSS, null)?.let { n -> A11yLoss.entries.firstOrNull { it.name == n } } ?: return null
        return A11yLossRecord(loss, prefs.getLong(A11Y_LOSS_AT, 0))
    }

    @Synchronized override fun save(consent: RecoveryConsent) {
        val restore = RecoveryCapability.RestoreAfterReboot
        val restoreChanged = consent.isApplied(restore) != _consent.value.isApplied(restore)
        prefs.edit().apply {
            for ((c, key) in KEYS) {
                putBoolean(key, consent.isApplied(c))
                putBoolean(key + DECLINED, !consent.wants(c))
            }
            if (restoreChanged) remove(LAST_RESTORE)
        }.commit()
        _consent.value = consent
        // After reopening or closing the device, the old boot results no longer indicate the problem
        if (restoreChanged) _lastRestore.value = null
    }

    fun recordRestore(outcome: RestoreOutcome) {
        prefs.edit().putString(LAST_RESTORE, outcome.name).commit()
        _lastRestore.value = outcome
    }

    private fun read() = RecoveryConsent(
        applied = KEYS.filter { (_, key) -> prefs.getBoolean(key, false) }.keys,
        // These switches no longer appear in the settings: all are required, and those previously turned off manually are handled as needed
        declined = emptySet(),
    )

    private fun readOutcome(): RestoreOutcome? =
        prefs.getString(LAST_RESTORE, null)?.let { n -> RestoreOutcome.entries.firstOrNull { it.name == n } }

    companion object {
        private const val PREFS = "builtin_shell_recovery"
        private val KEYS = mapOf(
            RecoveryCapability.Accessibility to "accessibility",
            RecoveryCapability.BatteryWhitelist to "battery_whitelist",
            RecoveryCapability.RestoreAfterReboot to "restore_after_reboot",
            RecoveryCapability.AutoWirelessDebugging to "auto_wireless_debugging",
        )
        private const val DECLINED = "_declined"
        private const val LAST_RESTORE = "last_restore"
        private const val A11Y_SEEN = "a11y_seen"
        private const val A11Y_USER_OFF = "a11y_user_off"
        private const val A11Y_LOSS = "a11y_loss"
        private const val A11Y_LOSS_AT = "a11y_loss_at"

        /** The preferred read/write file in the product (created by [com.wangzan101.ultronpro.cap.phone.PhoneServices]. */
        fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}
