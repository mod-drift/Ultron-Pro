package com.wangzan101.ultronpro.proactive

/**
 * Please do something else if the monitoring is still not connected after rebinding the system. Pure logic, [ProactiveRuntime] does it.
 *
 * "Re-lock the system" is only effective when the system is "stopped" with a "touch" that ULTRON-PRO itself asked to untie (lock screen, import backup, close ULTRON-PRO).
 * If the system itself is not bound, this request has no effect: some systems refuse to bind the listener when the App is not running and does not allow it to start automatically, and will not try again.
 * (This is how it happens when the process is forced to stop; then the user opens the ULTRON-PRO, listening to authorized, unconnected, and not in the "suspension" is not connected.
 * The system will be untied once by the name of the component, and then "stop" will be required to re-tie the system; ULTRON-PRO is running and tied.
 *
 * Only do it when these are true: under guard, not locked (it should not be connected when locked), not connected, and notification rights are still there;
 * And the system has an interface for unbinding by component name (starting from [SDK_BY_NAME]). There is no solution for earlier systems, so we have to wait for the system to bind itself.
 * It's no harm that the system is only doing this one more time when it's tied slowly: the one it's tied up is done as usual; it's tied up and only the back of the line is late
 * It will be disconnected and reconnected multiple times. When re-collecting, the repeated blocks will be removed and re-blocked.
 */
object ListenerReconnect {
    /** Please wait this long before reconnecting; it takes less than a second to connect normally. */
    const val WAIT_MS = 3_000L
    /** The interface to be unbound by component name is available starting from this system version. */
    const val SDK_BY_NAME = 34

    enum class Step {
        /** Do nothing. */
        None,
        /** Please unbind the system according to the component name, and then rebind it. */
        Reregister,
    }

    fun next(watching: Boolean, locked: Boolean, connected: Boolean, authorized: Boolean, sdk: Int): Step =
        if (watching && !locked && !connected && authorized && sdk >= SDK_BY_NAME) Step.Reregister else Step.None
}
