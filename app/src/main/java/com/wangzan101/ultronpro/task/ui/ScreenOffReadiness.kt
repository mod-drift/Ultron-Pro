package com.wangzan101.ultronpro.task.ui

import com.wangzan101.ultronpro.settings.DeviceAccessConfig

/** System battery strategy for ULTRON-PRO. Limited time alarm clocks and front desk services may be blocked, and they may not be able to run as planned. */
internal enum class PlanBatteryPolicy { Restricted, Managed, Unrestricted, Unknown }

/**
 * Can the mobile phone step in the scheduled task be unlocked by itself when the screen is locked (the mechanism of #852: the scheduled task can be unlocked by turning on either the local or remote switch.
 * The local switch takes priority; if neither is turned on, the mobile phone steps and waits for the user to unlock it).
 */
internal enum class PlanUnlockReadiness {
    /** The switch is on; those who have set a lock screen password have also saved their credentials. */
    Ready,
    /** The switch is on, but the lock screen password is set but no credentials are saved: the unlock will fail at this point and will wait for the user to unlock it. */
    NeedsCredential,
    /** Deactivated after the last failed unlock, requiring the user to recheck credentials. */
    Blocked,
    /** The system does not support entering credentials on the lock screen (Android 13 or below) and the phone has a lock screen password: it cannot run automatically when the screen is locked, and the phone steps must wait for the user to unlock it. */
    Unsupported,
    /** Neither switch is turned on: the mobile phone step is waiting for the user to unlock it, and the reminder, web page, and sandbox steps are not affected. */
    Off,
}

/** There are three conditions for whether the plan can run on time when the screen is turned off. Read only system and settings, don't change anything. */
internal data class ScreenOffReadiness(
    val exactAlarm: Boolean,
    val battery: PlanBatteryPolicy,
    val unlock: PlanUnlockReadiness,
    val virtualDisplayWhileLocked: Boolean,
) {
    /** There are several things that users need to deal with: the accurate alarm clock is not turned on, the battery is limited, credentials are required to unlock, or it is disabled. It does not count if the user has not unlocked it himself or the system does not support it. */
    val pending: Int get() = listOf(
        !exactAlarm,
        battery == PlanBatteryPolicy.Restricted,
        // Consistent with TaskGate: Do not try to unlock the physical screen when working on the virtual screen.
        !virtualDisplayWhileLocked && (unlock == PlanUnlockReadiness.NeedsCredential || unlock == PlanUnlockReadiness.Blocked),
    ).count { it }
}

/**
 * The scheduled task takes the placeholder of the local machine (see RunPhoneStage.assembleGate), so look at the deactivation mark of the local machine.
 * [credentialUnlock] The system does not support entering credentials on the lock screen (see CredentialUnlock); if it does not support it and a lock screen password is set, it cannot be unlocked no matter how you turn on the switch.
 */
internal fun unlockReadiness(config: DeviceAccessConfig, deviceSecure: Boolean, credentialUnlock: Boolean = true): PlanUnlockReadiness {
    if (deviceSecure && !credentialUnlock) return PlanUnlockReadiness.Unsupported
    if (!config.enabled) return PlanUnlockReadiness.Off
    return when {
        config.localBlocked -> PlanUnlockReadiness.Blocked
        deviceSecure && config.kind == null -> PlanUnlockReadiness.NeedsCredential
        else -> PlanUnlockReadiness.Ready
    }
}
