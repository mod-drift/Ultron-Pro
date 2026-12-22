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
 * The records of the mobile phone operation capabilities and the results of the previous automatic recovery.
 *
 * Each of the two boolean values: the original key (e.g. `accessibility`) is "valid" and has the same meaning as before (previously only true was written after the successful command);
 * `<Keys>_declined` Remember "User turn off" with your own hand. The old version only has the previous key:It says, false I can't tell if it hasn't moved or turned off.,
 * Always treat it as untouched - if the new key does not exist, it has not been turned off, so there is no need to perform additional migrations when upgrading. These items will be opened by default when the connection is available.
 */
class RecoverySettings(private val prefs: SharedPreferences) : RecoveryConsentStore {
    private val _consent = MutableStateFlow(read())
    override val consent: StateFlow<RecoveryConsent> = _consent.asStateFlow()

    private val _lastRestore = MutableStateFlow(readOutcome())
    val lastRestore: StateFlow<RestoreOutcome?> = _lastRestore.asStateFlow()

    private val _lastA11yLoss = MutableStateFlow(readLoss())
    /** The last time ULTRON-PRO was started it was found that the accessibility service was removed or not bound (for diagnostic information). */
    val lastA11yLoss: StateFlow<A11yLossRecord?> = _lastA11yLoss.asStateFlow()

    /** ULTRON-PRO ' s accessibility service was connected: it was not connected to the problem when it was launched, and it was not set. */
    var accessibilitySeen: Boolean
        get() = prefs.getBoolean(A11Y_SEEN, false)
        set(v) { if (v != accessibilitySeen) prefs.edit().putBoolean(A11Y_SEEN, v).apply() }

    /** The user has personally turned off the accessibility service of ULTRON-PRO in the system settings: no more writing will be done for him until he turns it on again (see [AccessibilityRepair]). */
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
        // Once it's reopened or turned off, the old starter doesn't make sense
        if (restoreChanged) _lastRestore.value = null
    }

    fun recordRestore(outcome: RestoreOutcome) {
        prefs.edit().putString(LAST_RESTORE, outcome.name).commit()
        _lastRestore.value = outcome
    }

    private fun read() = RecoveryConsent(
        applied = KEYS.filter { (_, key) -> prefs.getBoolean(key, false) }.keys,
        // There are no more switches in the setup: always, and the ones that were turned off were handled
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

        /** The read-write preference file in the product (created by [com.wangzan101.ultronpro.cap.phone.PhoneServices]). */
        fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}
