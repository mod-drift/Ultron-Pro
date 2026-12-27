package com.wangzan101.ultronpro.proactive

/**
 * After rebinding, if the monitor still doesn't connect, what else should you do? Pure logic, [ProactiveRuntime] just follow it.
 *
 * "Ask the system to rebind" only works for monitoring that the system has marked "Paused," meaning ULTRON-PRO itself has asked it to unbind (lock screen, import backup, then close ULTRON-PRO).
 * If the system itself is not bound, this request has no effect: some systems refuse to bind listening when the app is not running and does not allow it to start automatically, and does not retry
 * (This applies to startup and after processes are forcibly stopped); Afterwards, users open ULTRON-PRO to listen to authorized monitors, no connection, and no matter how you try to connect, you can't connect.
 * At this point, first request the system to unbind the component name once—it enters "Pause"—then request rebinding, and only then will the system actually bind it; ULTRON-PRO is currently running and can be tied up.
 *
 * Only do this when all these conditions are met: guarding, not locking the screen (which should not be connected when locked), not connected, notifying that usage rights remain;
 * Additionally, the system has interfaces for unbinding by component name (starting from [SDK_BY_NAME]). Earlier systems had no way to do it, so I just waited for the system to bind it myself.
 * If the system is just slow, it's fine to do this one more time: the one it is binding will complete as usual; The callback that has already been bound or just connected arrived late,
 * It will disconnect multiple times and reconnect again; duplicates during re-collection are blocked by deduplication.
 */
object ListenerReconnect {
    /** Please wait so long after rebinding before reading; It normally connects in less than a second. */
    const val WAIT_MS = 3_000L
    /** Interfaces that are debound by component name have been available since this system version. */
    const val SDK_BY_NAME = 34

    enum class Step {
        /** Do nothing. */
        None,
        /** Please unbind the system by the component name, then rebind again. */
        Reregister,
    }

    fun next(watching: Boolean, locked: Boolean, connected: Boolean, authorized: Boolean, sdk: Int): Step =
        if (watching && !locked && !connected && authorized && sdk >= SDK_BY_NAME) Step.Reregister else Step.None
}
