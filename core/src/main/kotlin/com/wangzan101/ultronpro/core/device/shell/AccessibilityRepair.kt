package com.wangzan101.ultronpro.core.device.shell

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** ULTRON-PRO accessibility service seen by the app: whether it appears in the system list ([enabled]), and whether the service instance is connected ([[connected]). */
data class A11yObservation(val enabled: Boolean, val connected: Boolean) {
    /**
     * If the service isn't running, it needs to be fixed: whether it's running in the system but not bound (if the process is killed and the system crashes),
     * Or was it removed from the system list (the system does this when forcibly stopped). If users want to turn it off, they turn off "Open Accessibility for Me."
     */
    val stuck: Boolean get() = !connected
}

/** How far does the automatic reboot of accessibility service go: the party using the service decides whether to wait longer or give up immediately. */
enum class RepairPhase {
    /** No repairs needed (service connected, user closed ULTRON-PRO but opened it for me, assistant was not present, tried twice but gave up). */
    Idle,
    /** It was stuck, so I waited a bit to see if the system could connect on its own. */
    Pending,
    /** Removing and re-adding, waiting for service connection. */
    Repairing,
}

/**
 * Results of the last automatic reboot of accessibility services (only recorded in memory, with a note on the settings page, self-test, and diagnostic information).
 * [error] is the reason for the last failed write to system settings if it failed; All commands succeeded, but the service failed to connect, resulting in null.
 */
data class RepairOutcome(val restarted: Boolean, val atMillis: Long, val attempts: Int, val error: String? = null)

/**
 * ULTRON-PRO's accessibility services do not automatically open during operation: the built-in assistant writes ULTRON-PRO services back to the system list during operation
 * ([RecoveryPermissions.restartAccessibility]: If in the list, remove it and add it back so the system can rebind it; if not, add it directly.)
 * When the app itself has the authorization to modify system settings ([[direct]), it can be written directly without waiting for the assistant (wireless debugging can be fixed even with it off).
 * Only check the three statuses: whether the service ([A11yObservation]), built-in assistant, and user are unlocked; Any change is re-evaluated without polling.
 *
 * - Repair as long as it's not running; Users disable "Enable accessibility for me" in ULTRON-PRO, or manually disable ULTRON-PRO services ([userOff]) in the system settings before this issue is ignored.
 *   You can tell when you turn it off yourself: when the ULTRON-PRO is running, it disappears from the system list and hasn't returned after [GRACE_MS]. When forcibly stopped, the process is killed first,
 *   If you don't see this moment, next time you start it as usual and fix it; If you remove it yourself and then add it back for just one or two seconds, it won't be mistaken for turning it off yourself. Users can open it again (in system settings or the repair button in ULTRON-PRO) to clear it.
 * - After booting, if the user has not unlocked the device once (credential encryption storage has not been unlocked), services that do not support direct startup cannot be bound to begin immediately: no repairs are made at this point,
 *   After the user unlocks ([watch] unlocked becomes true), it will be checked again, and the necessary repair will be done as usual.
 * - Wait [GRACE_MS]: When a process starts, the system usually connects immediately, so no manual intervention is needed.
 * - Each jam can be attempted at most [MAX_ATTEMPTS] times, with intervals gradually lengthened; Still, if you can't connect, just stop and leave the interface with manual handling prompts.
 *   Only when the service is connected does it count as the last time, then disconnect and recount.
 */
class AccessibilityRepair(
    private val restart: suspend (gapMs: Long) -> PermissionResult,
    private val consent: () -> RecoveryConsent,
    /** The app can write system settings itself (and has obtained authorization to modify system settings). If set to true, there is no need to wait for the built-in assistant. */
    private val direct: () -> Boolean = { false },
    /** The user manually disabled the ULTRON-PRO service in the system settings (remember that if disabled, ULTRON-PRO will be killed and cannot be rewritten when revived). */
    private val userOff: UserOffStore = UserOffStore.InMemory(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Record "The user turned it off themselves"; The app has preferences and tests that use memory. */
    interface UserOffStore {
        var value: Boolean

        class InMemory(override var value: Boolean = false) : UserOffStore
    }

    private val _last = MutableStateFlow<RepairOutcome?>(null)
    val last: StateFlow<RepairOutcome?> = _last.asStateFlow()

    private val _phase = MutableStateFlow(RepairPhase.Idle)
    val phase: StateFlow<RepairPhase> = _phase.asStateFlow()

    private enum class Result { Restored, GaveUp, Interrupted }

    private data class WatchInputs(
        val service: A11yObservation,
        val helper: BuiltinShellStatus,
        val unlocked: Boolean,
    )

    /**
     * Keep watching until it gets canceled. Any changes in the state during the revision process (including removing and restoring the item yourself) should be judged again according to the latest version.
     * [unlocked] Refers to whether the user has unlocked the device after startup; If it's unlocked, don't fix it; let the changes when unlocking let us judge it again.
     */
    suspend fun watch(
        service: StateFlow<A11yObservation>,
        helper: StateFlow<BuiltinShellStatus>,
        unlocked: StateFlow<Boolean> = MutableStateFlow(true),
    ) {
        var exhausted = false
        var wasEnabled: Boolean? = null
        // This process has personally seen it disappear from the list (possibly disabled by the user in system settings); Only after returning to the list did it clear.
        // Missing and disconnecting often come in two separate periods, so you must always remember them, not just look at adjacent two times at once
        var removedWhileWatching = false
        combine(service, helper, unlocked, ::WatchInputs).conflate().collect { (s, h, u) ->
            if (wasEnabled == true && !s.enabled) removedWhileWatching = true
            if (s.enabled) removedWhileWatching = false
            wasEnabled = s.enabled
            if (s.enabled && userOff.value) userOff.value = false
            if (s.connected) {
                exhausted = false
                return@collect
            }
            if (exhausted || !eligible(s, h, u)) return@collect
            try {
                _phase.value = RepairPhase.Pending
                delay(GRACE_MS)
                // If you saw it disappeared or waited for it to disappear (disconnect first, then add the list), and the waiting time has passed and you haven't returned: when you manually close it, note it down and never write it back
                if ((removedWhileWatching || s.enabled) && !service.value.enabled) {
                    userOff.value = true
                    return@collect
                }
                if (!eligible(service.value, helper.value, unlocked.value)) return@collect
                _phase.value = RepairPhase.Repairing
                exhausted = repair(service, helper, unlocked) == Result.GaveUp
            } finally {
                _phase.value = RepairPhase.Idle
            }
        }
    }

    private fun eligible(s: A11yObservation, h: BuiltinShellStatus, unlocked: Boolean) =
        s.stuck && unlocked &&
            (direct() || h == BuiltinShellStatus.Running) && consent().wants(RecoveryCapability.Accessibility) && !userOff.value

    private suspend fun repair(
        service: StateFlow<A11yObservation>,
        helper: StateFlow<BuiltinShellStatus>,
        unlocked: StateFlow<Boolean>,
    ): Result {
        var error: String? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            if (attempt > 1) {
                delay(BACKOFF_MS * (attempt - 1))
                val s = service.value
                if (s.connected) return Result.Restored.also { record(true, attempt - 1) }
                if (!eligible(s, helper.value, unlocked.value)) return Result.Interrupted
            }
            val result = restart(GAP_MS * attempt)
            error = (result as? PermissionResult.Failed)?.detail
            if (result == PermissionResult.Done &&
                withTimeoutOrNull(CONNECT_TIMEOUT_MS) { service.first { it.connected } } != null
            ) {
                return Result.Restored.also { record(true, attempt) }
            }
        }
        record(false, MAX_ATTEMPTS, error)
        return Result.GaveUp
    }

    private fun record(restarted: Boolean, attempts: Int, error: String? = null) {
        _last.value = RepairOutcome(restarted, now(), attempts, error)
    }

    companion object {
        const val GRACE_MS = 3_000L
        const val MAX_ATTEMPTS = 2
        /** Remove the pause between adding and readd, gradually lengthening (1 second, 2 seconds): if the two writes are too close together, the system may only see the last list. */
        const val GAP_MS = 1_000L
        const val BACKOFF_MS = 5_000L
        const val CONNECT_TIMEOUT_MS = 8_000L
        /** How long does it take to go from stuck to abandonment: wait a bit first, remove twice and restore, reconnect at each level, retreat once in between, and leave some room to run commands. */
        const val WORST_CASE_MS = GRACE_MS + MAX_ATTEMPTS * CONNECT_TIMEOUT_MS + GAP_MS * 3 + BACKOFF_MS + 2_000L

        /**
         * When using accessibility services, wait for it: wait as usual [baseMs]; Not connected yet, but about to repair or in progress ([phase] is not Idle),
         * Just wait until the connection or repair side stops (after fixing the service, the service is connected, abandoning and returning to null), the total does not exceed [capMs].
         * If you don't have anything to fix, it's the same as before, and [baseMs] returns null.
         */
        suspend fun <T : Any> awaitService(
            service: StateFlow<T?>,
            phase: StateFlow<RepairPhase>,
            baseMs: Long,
            capMs: Long = WORST_CASE_MS,
        ): T? {
            withTimeoutOrNull(baseMs) { service.filterNotNull().first() }?.let { return it }
            if (phase.value == RepairPhase.Idle) return service.value
            return withTimeoutOrNull((capMs - baseMs).coerceAtLeast(0)) {
                combine(service, phase, ::Pair).first { (s, p) -> s != null || p == RepairPhase.Idle }.first
            }
        }
    }
}
