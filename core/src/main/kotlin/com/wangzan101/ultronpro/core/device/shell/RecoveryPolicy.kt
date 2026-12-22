package com.wangzan101.ultronpro.core.device.shell

import kotlinx.coroutines.delay

/** Several things to look at when judging whether to restart the assistant. */
data class RecoveryInputs(
    /** This machine stores the pairing key. */
    val paired: Boolean,
    /** The wireless debugging switch of the system; some mobile phones cannot read it, so it is null. */
    val wirelessDebugging: Boolean?,
    val status: BuiltinShellStatus,
)

enum class StopReason {
    NotPaired,
    /** Wireless debugging is off: wait until it is turned on (retriggered by the party listening to the switch). */
    WirelessDebuggingOff,
    /** Failed categories require user action (re-pairing, Wi-Fi connection), and retrying is useless. */
    NeedsUser,
    OutOfAttempts,
}

sealed interface RecoveryDecision {
    data object Healthy : RecoveryDecision
    /** Wait for [delayMs] and then reconnect with the paired key. */
    data class Try(val delayMs: Long) : RecoveryDecision
    /** Others are connecting: wait for [delayMs] and try again, without overlapping and reconnecting. */
    data class Wait(val delayMs: Long) : RecoveryDecision
    data class Stop(val reason: StopReason) : RecoveryDecision
}

data class RecoveryOutcome(val recovered: Boolean, val attempts: Int, val stoppedBecause: StopReason?)

/**
 * When to restart when the assistant is not available, how often, and how many times to try. Unplugging USB and restarting adbd will take away all shell identity processes.
 * So, without distinguishing between "how not": as long as the pair is still in place, the wireless debugging is not confirmed off, and failure does not require a user to take the shot, then you will avoid the reconnection.
 * Whether you trust the network or not and cannot read it, always try first. Failure will be determined by the connection result.
 */
object RecoveryPolicy {
    const val MAX_ATTEMPTS = 5
    const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 30_000L

    /** Try immediately for the first time, then 2, 4, 8, 16 seconds... capped at 30 seconds. */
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
     * Press [decide] and keep trying until resume or stop. [attempt] is a reconnection (actually `BuiltinShellControl.retry()`,
     * It does not throw exceptions, and the results are written into the status); [inputs] is read again in each round.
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

/** If you want to "react on the restart" when you turn it on, see if it's working (defaultly open, completed) and whether you have dialed the switch. */
object BootRestore {
    const val MIN_SDK = 31

    enum class Gate { Act, Skip, PermissionMissing }

    fun gate(sdkInt: Int, consent: RecoveryConsent, holdsPermission: Boolean): Gate = when {
        sdkInt < MIN_SDK || !consent.isApplied(RecoveryCapability.RestoreAfterReboot) -> Gate.Skip
        !holdsPermission -> Gate.PermissionMissing
        else -> Gate.Act
    }
}

/** The results of automatic recovery from the last boot are displayed truthfully on the settings page. */
enum class RestoreOutcome {
    Restored,
    /** This item has been turned on, but the authorization to modify system settings is no longer available. */
    PermissionMissing,
    /** Writing the wireless debugging switch is rejected by the system or does not take effect: this phone does not support automatic opening at boot. */
    SettingUnavailable,
    /** The switch is turned on, but cannot be connected (for example, not on a trusted Wi-Fi). */
    NotRecovered,
}
