package com.wangzan101.ultronpro.proactive

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Actively control your own lock screen status: Do not let the phone wake up for this function once when the screen is turned off.
 *
 * The status is read from the system every time ([read]: whether the screen is on or not, whether the lock screen interface is present), SCREEN_OFF / SCREEN_ON / USER_PRESENT broadcast only when
 * "It's time to look again" from [ProactiveRuntime] to [refresh]. The screen is closed only for broadcast and nothing is done at any given time.
 * The only thing to ask is "lighted but locked interfaces": some unlocked the circuits first, USER_PRESENT, the lock interface came down later, and no more broadcasts
 * (See [com.wangzan101.ultronpro.task.LockState] description above). Only when reading this state and after guarding ([start])
 * Read again every [POLL_MS]; stop polling when reading something else (screen off or unlocked). Whether to poll or not is determined by the pure function [shouldPoll].
 *
 * All methods must be called up in the [scope] serial coroutine (broadcasts are also thrown there first), so no additional locks are required.
 */
internal class ProactiveLockWatch(private val read: () -> Reading, private val scope: CoroutineScope) {
    data class Reading(val interactive: Boolean, val keyguardLocked: Boolean) {
        val locked get() = !interactive || keyguardLocked
    }

    private var active = false
    private val _locked = MutableStateFlow(true)
    /** Turn off or lock the screen; [start] If you have not read it before, treat it as locked (prefer to read less). */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** The running round of questioning; only when "the guard, the light, the lock interface is still there." Test it. */
    internal var pollJob: Job? = null
        private set

    /** Start guarding: read once. */
    fun start() {
        active = true
        refresh()
    }

    /** Stop watching: stop polling; then [refresh] will still read, but no longer start polling. */
    fun stop() {
        active = false
        cancelPoll()
    }

    /** Read once from the system, and decide whether to start or stop polling based on what you read. */
    fun refresh() {
        val r = read()
        _locked.value = r.locked
        if (!shouldPoll(active, r)) cancelPoll()
        else if (pollJob?.isActive != true) pollJob = scope.launch { poll() }
    }

    /** Polling itself will exit directly when it reads that it should no longer be polled, without canceling itself through [refresh]. */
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

        /** Only poll when guarding, the screen is on, and the lock screen interface is still there; do not poll when the screen is off (wait for SCREEN_ON). */
        fun shouldPoll(active: Boolean, r: Reading): Boolean = active && r.interactive && r.keyguardLocked
    }
}
