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

/** The ULTRON-PRO accessibility service seen by the App: whether it is in the system list ([enabled]), and whether the service instance is connected ([connected]). */
data class A11yObservation(val enabled: Boolean, val connected: Boolean) {
    /**
     * If the service is not running, it needs to be repaired: whether it is open in the system but not bound (the system will treat it as a crash after the process is killed),
     * The system is still being removed from the list of systems (which will be done when forced to stop).
     */
    val stuck: Boolean get() = !connected
}

/** At what stage does the automatic restart of the accessibility service proceed: The party who wants to use the service decides to wait a little longer or give up immediately. */
enum class RepairPhase {
    /** There is nothing to fix (the service is connected, the user turned it off in ULTRON-PRO and turned it on for me, the assistant is not there, I tried twice and gave up). */
    Idle,
    /** Stuck, wait for a while to see if the system can connect by itself. */
    Pending,
    /** Removing and adding back again, waiting for the service to connect. */
    Repairing,
}

/**
 * The result of the last automatic restart of accessibility services (only recorded in memory, and a message for the settings page, self-test and diagnostic information).
 * [error] is the reason why the last time writing system settings failed when it failed; it is null when the commands are successful but the service is not connected.
 */
data class RepairOutcome(val restarted: Boolean, val atMillis: Long, val attempts: Int, val error: String? = null)

/**
 * ULTRON-PRO accessibility service is not automatically open while running: the built-in assistant used to write back the list of ULTRON-PRO services while running
 * ([RecoveryPermissions.restartAccessibility]: If it is in the list, remove it and add it back to let the system rebind it. If it is not in the list, add it directly).
 * When the App itself has the authorization to modify the system settings ([direct]), write directly without waiting for the assistant (wireless debugging can be repaired even if wireless debugging is turned off).
 * Only look at three-way status: service ([A11yObservation]), built-in assistant and whether the user is unlocked; any changes will be re-judged without polling.
 *
 * - To repair the service if it is not running; it is not up to the user to turn off "open the barrier" in ULTRON-PRO or to turn off the services of ULTRON-PRO ([userOff]) in the system setting.
 * You can tell by turning it off by hand: when ULTRON-PRO is turned on, it disappears from the system list, and it has not returned after [GRACE_MS]. When forced to stop, the process will be killed first.
 *   If you don't see this, the next time you start the business as usual is taken off and fixed; you take it off and you add it back for a second or two, and you don't turn it off. Users turn it on (system settings or ULTRON-PRO fixes buttons).
 * - When the user has not unlocked it once after booting (the encrypted credential storage has not yet been unlocked), services that do not support direct startup cannot be bound: no repair is required at this time.
 *   Once the user has unlocked (unlocked has become true), the repairs are done.
 * - Wait first when stuck [GRACE_MS]: When the process just starts up, the system will usually connect immediately, no need to do anything.
 * - Each time it gets stuck, the maximum number of attempts is [MAX_ATTEMPTS], and the interval is gradually lengthened; if it still fails to connect, it will stop, leaving a prompt for manual processing on the interface.
 * This time is not counted until the service is connected, and will be counted again when it is disconnected.
 */
class AccessibilityRepair(
    private val restart: suspend (gapMs: Long) -> PermissionResult,
    private val consent: () -> RecoveryConsent,
    /** True when the App can write system settings by itself (obtains authorization to modify system settings): there is no need to wait for the built-in assistant. */
    private val direct: () -> Boolean = { false },
    /** The user has personally turned off the ULTRON-PRO service in the system settings (remember across processes: ULTRON-PRO will not be able to write back after it is killed after being turned off). */
    private val userOff: UserOffStore = UserOffStore.InMemory(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Remember, "User turned off"; App exists in preference, tested for memory. */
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
     * Keep watching until canceled. Changes in status during the repair process (including removing and adding back by yourself) will be judged again based on the latest version.
     * [unlocked] refers to whether the user has unlocked it after booting; if it is not unlocked, it will not be repaired. Its changes when unlocked will be judged again here.
     */
    suspend fun watch(
        service: StateFlow<A11yObservation>,
        helper: StateFlow<BuiltinShellStatus>,
        unlocked: StateFlow<Boolean> = MutableStateFlow(true),
    ) {
        var exhausted = false
        var wasEnabled: Boolean? = null
        // The process saw it disappear from the list (possibly the user turned off in the system settings); it was only cleared when you returned to the list.
        // We always go in two separates. We can't just look at each other twice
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
                // I saw it disappeared before, or disappeared during the waiting period (disconnect first, then exit the list), and it has not come back after the waiting time: turn it off manually, write it down and never write it back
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
        /** The pause between removing and adding back is lengthened one by one (1 second, 2 seconds): the two writes are too close together, and the system may only see the last list. */
        const val GAP_MS = 1_000L
        const val BACKOFF_MS = 5_000L
        const val CONNECT_TIMEOUT_MS = 8_000L
        /** How long does it take at the longest time from getting stuck to giving up: wait for a while, remove it twice and then add it back, wait for each connection, retreat once in the middle, and leave some margin for running commands. */
        const val WORST_CASE_MS = GRACE_MS + MAX_ATTEMPTS * CONNECT_TIMEOUT_MS + GAP_MS * 3 + BACKOFF_MS + 2_000L

        /**
         * Wait for it when you want to use accessibility services: first wait for [baseMs] as usual; not connected yet, but about to be repaired or being repaired ([phase] is not Idle),
         * Then wait until the connected or repaired side stops (the repaired service is already connected, if it is given up, null is returned), and the total does not exceed [capMs].
         * If there is nothing to modify, it will be the same as before, and [baseMs] will return null.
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
