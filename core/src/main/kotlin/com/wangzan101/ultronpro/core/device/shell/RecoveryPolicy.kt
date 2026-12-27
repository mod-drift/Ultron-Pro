package com.wangzan101.ultronpro.core.device.shell

import kotlinx.coroutines.delay

/** Decide whether to restart the assistant and check the items you looked at. */
data class RecoveryInputs(
    /** The device holds a pairing key. */
    val paired: Boolean,
    /** Wireless debugging switch for the system; Some phones cannot read it, so it is null. */
    val wirelessDebugging: Boolean?,
    val status: BuiltinShellStatus,
)

enum class StopReason {
    NotPaired,
    /** Wireless debugging turned off: wait until it is turned on to reactivate (reactivated by the listening switch). */
    WirelessDebuggingOff,
    /** Failed categories require user intervention (re-pairing, connecting to Wi-Fi), and retrying is useless. */
    NeedsUser,
    OutOfAttempts,
}

sealed interface RecoveryDecision {
    data object Healthy : RecoveryDecision
    /** After waiting [delayMs], reconnect again using the paired key. */
    data class Try(val delayMs: Long) : RecoveryDecision
    /** Others are connecting: wait for [delayMs] to check again, do not reconnect again. */
    data class Wait(val delayMs: Long) : RecoveryDecision
    data class Stop(val reason: StopReason) : RecoveryDecision
}

data class RecoveryOutcome(val recovered: Boolean, val attempts: Int, val stoppedBecause: StopReason?)

/**
 * When the assistant is away, when to restart, how long, and how many times to try. Unplugging USB and restarting adbd will remove all processes with shell identities,
 * So there's no distinction between "how it didn't work": as long as pairing is still on, wireless debugging hasn't been confirmed to be turned off, or failure doesn't require user intervention, just press BackAvoid and reconnect.
 * Whether the trust network cannot be read is always tested; failure is determined by the connection result.
 */
object RecoveryPolicy {
    const val MAX_ATTEMPTS = 5
    const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 30_000L

    /** Try it immediately the first time, then 2, 4, 8, 16 seconds...... Capped at 30 seconds. */
    fun backoffMs(attempt: Int): Long =
        if (attempt <= 0) 0L else (BASE_DELAY_MS shl (attempt - 1).coerceAtMost(20)).coerceAtMost(MAX_DELAY_MS)

    fun decide(inputs: RecoveryInputs, attempts: Int): RecoveryDecision {
        val s = inputs.status
        return when {
            s == BuiltinShellStatus.Running -> RecoveryDecision.Healthy
            !inputs.paired || s == BuiltinShellStatus.NotPaired -> RecoveryDecision.Stop(StopReason.NotPaired)
            inputs.wirelessDebugging == false -> RecoveryDecision.Stop(StopReason.WirelessDebuggingOff)
            s is BuiltinShellStatus.Failed && needsUser(s.reason) -> RecoveryDecision.Stop(StopReason.NeedsUser)
            attempts >= MAX_ATTEMPTS -> RecoveryDecision.Stop(StopReason.OutOfAttempts)
            s == BuiltinShellStatus.Connecting -> RecoveryDecision.Wait(backoffMs(attempts).coerceAtLeast(BASE_DELAY_MS))
            else -> RecoveryDecision.Try(backoffMs(attempts))
        }
    }

    private fun needsUser(f: BuiltinShellFailure) = f.defaultFix != BuiltinShellFix.Retry

    /**
     * Press [decide] and keep trying until you resume or stop. [attempt] is a relink (in the true implementation it is `BuiltinShellControl.retry()`,
     * It does not throw exceptions, and the result is written to the state); [inputs] Reread each round.
     */
    suspend fun recover(
        inputs: suspend () -> RecoveryInputs,
        attempt: suspend () -> Unit,
        sleep: suspend (Long) -> Unit = { delay(it) },
    ): RecoveryOutcome {
        var attempts = 0
        while (true) {
            when (val d = decide(inputs(), attempts)) {
                RecoveryDecision.Healthy -> return RecoveryOutcome(recovered = true, attempts = attempts, stoppedBecause = null)
                is RecoveryDecision.Stop -> return RecoveryOutcome(recovered = false, attempts = attempts, stoppedBecause = d.reason)
                is RecoveryDecision.Wait -> { sleep(d.delayMs); attempts++ }
                is RecoveryDecision.Try -> { sleep(d.delayMs); attempt(); attempts++ }
            }
        }
    }
}

/** When starting up, do you need to try the "automatic recovery after reboot": check if it has already taken effect (default enabled or restored counts), not whether the user has toggled the switch. */
object BootRestore {
    const val MIN_SDK = 31

    enum class Gate { Act, Skip, PermissionMissing }

    fun gate(sdkInt: Int, consent: RecoveryConsent, holdsPermission: Boolean): Gate = when {
        sdkInt < MIN_SDK || !consent.isApplied(RecoveryCapability.RestoreAfterReboot) -> Gate.Skip
        !holdsPermission -> Gate.PermissionMissing
        else -> Gate.Act
    }
}

/** The result of the last automatic recovery at startup is displayed truthfully on the settings page. */
enum class RestoreOutcome {
    Restored,
    /** This item was enabled, but the authorization to modify system settings is no longer available. */
    PermissionMissing,
    /** Writing wireless debug switch is rejected by the system or not activated: This phone does not support automatic power on startup. */
    SettingUnavailable,
    /** The switch is on, but I can't connect (for example, not on a trusted Wi-Fi). */
    NotRecovered,
}
