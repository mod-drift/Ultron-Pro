package com.wangzan101.ultronpro.proactive

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Active ability to lock the screen state: when the screen is off, the phone is not woken up once for this feature.
 *
 * The status is read from the system each time ([read]: screen on, lock screen is present), SCREEN_OFF / SCREEN_ON / USER_PRESENT broadcast only as a valid signal
 * "Time to take another look," shifting from [ProactiveRuntime] to [refresh]. When the screen is off, they just wait for the broadcast, never doing anything at fixed times.
 * The only thing to poll about is 'the lock screen is still on': some unlock methods are first released, USER_PRESENT lock screen screen takes a while before it withdraws, and after that, there is no more broadcast
 * (See the explanation above [com.wangzan101.ultronpro.task.LockState]). Only when this state is read and after the guard ([[start]).
 * Read again every [POLL_MS]; When it reads something else (screen off or unlocked), stop polling. Whether to poll is determined by the pure function [shouldPoll].
 *
 * All methods must be upclocked on the coroutine of the [scope] serial (broadcasts are also thrown there first), so no additional locks are applied.
 */
internal class ProactiveLockWatch(private val read: () -> Reading, private val scope: CoroutineScope) {
    data class Reading(val interactive: Boolean, val keyguardLocked: Boolean) {
        val locked get() = !interactive || keyguardLocked
    }

    private var active = false
    private val _locked = MutableStateFlow(true)
    /** Screen off or lock; [start] Never read it before, when locked (better to read less). */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** Ongoing polling; Only when "guarded, lit, and the lock screen is still there" is available. Test it out. */
    internal var pollJob: Job? = null
        private set

    /** Start guarding: read once. */
    fun start() {
        active = true
        refresh()
    }

    /** Stop guarding: stop polling; Afterwards, [refresh] reads as usual, but no polling is initiated. */
    fun stop() {
        active = false
        cancelPoll()
    }

    /** The system reads it once, and then determines whether to open or stop polling based on what is read. */
    fun refresh() {
        val r = read()
        _locked.value = r.locked
        if (!shouldPoll(active, r)) cancelPoll()
        else if (pollJob?.isActive != true) pollJob = scope.launch { poll() }
    }

    /** When polling yourself, if you read that you should no longer poll, you will exit directly without [refresh]. */
    private suspend fun poll() {
        while (true) {
            delay(POLL_MS)
            val r = read()
            _locked.value = r.locked
            if (!shouldPoll(active, r)) {
                pollJob = null
                return
            }
        }
    }

    private fun cancelPoll() {
        pollJob?.cancel()
        pollJob = null
    }

    companion object {
        const val POLL_MS = 500L

        /** Only polling is conducted when guarded, the screen is on, and the lock screen is still active; No polling (waiting SCREEN_ON) when the screen is off. */
        fun shouldPoll(active: Boolean, r: Reading): Boolean = active && r.interactive && r.keyguardLocked
    }
}
