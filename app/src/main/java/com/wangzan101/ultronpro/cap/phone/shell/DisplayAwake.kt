package com.wangzan101.ultronpro.cap.phone.shell

import java.lang.reflect.Method

/**
 * Keep the ULTRON-PRO's virtual screen lit continuously. Screens with OWN_DISPLAY_GROUP (trusted screens from Android 13 onward) form their own display groups with their own screen timers;
 * Input injected doesn't count as user operation; if ignored, when screen breaks time, the screen will go to sleep: the image no longer composited, screenshots unchanged, taps no response.
 * When the screen is active, it reports a user operation every [PERIOD_MS] (much shorter than the system's allowed minimum screen time), and stops once the screen is released.
 * [poke] If it cannot be reported (the system does not have an interface to press the screen report), do not try again; the screen still uses the correct usage.
 *
 * When the lock screen or home screen is off, the system will also put this set to sleep, reporting that user actions cannot wake it, and the injected touch is discarded (#1058). When the main screen is off:
 * In each round, press the screen number to wake only this group ([wake], see [DisplayWake]; When the system is awake, the system does nothing), and before injecting or starting this screen,
 * [beforeUse]: After the main screen is off, wake it up the first time you use it and wait for it to recover [SETTLE_MS]. The main screen stayed black.
 * If the system does not have an interface to wake by screen number, [wake] returns false, maintaining the original status and not using global wake-up that lights up the main screen.
 */
internal class DisplayAwake(
    /** Reporting user actions on this screen; Failed to report returns false. */
    private val poke: (Int) -> Boolean,
    /** Run immediately, then run every [PERIOD_MS]; Return to the way it stopped. */
    private val repeat: (Runnable) -> () -> Unit,
    /** Only wake up the group where this screen is located; No path returns false. */
    private val wake: (Int) -> Boolean = { false },
    /** Whether the main screen (DEFAULT_DISPLAY) is lit can be found in [com.wangzan101.ultronpro.device.MainScreen]. */
    private val mainOn: () -> Boolean = { true },
    private val now: () -> Long = { 0L },
    private val pause: (Long) -> Unit = {},
) {
    private val running = HashMap<Int, () -> Unit>()
    /** The moment when each screen is awakened for the first time after the main screen is turned off; When the main screen lights up, just clear it. Same lock as [running]. */
    private val woken = HashMap<Int, Long>()
    @Volatile private var unavailable = false

    fun start(displayId: Int) {
        if (unavailable) return
        val cancel = repeat(Runnable {
            if (!mainOn()) wakeGroup(displayId) else synchronized(running) { woken.clear() }
            if (!poke(displayId)) giveUp()
        })
        synchronized(running) { running.put(displayId, cancel) }?.invoke()
        // If you can't register on the first try, giveUp may run before registration: make up for the stop
        if (unavailable) stopAll()
    }

    /** Inject input into [displayId] and call before launching the app. It's not that the screens that are being preserved here (the main screen, someone else's screen, or screens that don't form a single group) do nothing. */
    fun beforeUse(displayId: Int) {
        if (displayId <= DEFAULT_DISPLAY || synchronized(running) { displayId !in running }) return
        if (mainOn()) { synchronized(running) { woken.clear() }; return }
        val at = synchronized(running) { woken[displayId] } ?: (if (wakeGroup(displayId)) now() else return)
        val left = at + SETTLE_MS - now()
        if (left > 0) pause(left)
    }

    private fun wakeGroup(displayId: Int): Boolean {
        if (!wake(displayId)) return false
        val t = now()
        synchronized(running) { if (displayId in running) woken.putIfAbsent(displayId, t) }
        return true
    }

    fun stop(displayId: Int) {
        synchronized(running) { woken.remove(displayId); running.remove(displayId) }?.invoke()
    }

    fun stopAll() {
        synchronized(running) { woken.clear(); running.values.toList().also { running.clear() } }.forEach { it() }
    }

    private fun giveUp() {
        unavailable = true
        stopAll()
    }

    companion object {
        const val PERIOD_MS = 4_000L
        /** After wakeing, wait for this screen to resume receiving input (issue tested 300–450 ms). */
        const val SETTLE_MS = 500L
        private const val DEFAULT_DISPLAY = 0
        // PowerManager.USER_ACTIVITY_EVENT_TOUCH
        const val EVENT_TOUCH = 2
        // Display.DEFAULT_DISPLAY_GROUP (Hidden Constants)
        private const val DEFAULT_DISPLAY_GROUP = 0

        /**
         * Should we report this screen for you: only when it truly stands alone? The default check-in group (the group where the user's home screen is located) keeps the user's home screen on forever.
         * If [groupId] cannot be read, it is null. In this case, whether [ownGroupFlag] was added when creating the screen.
         */
        fun needed(flags: Int, ownGroupFlag: Int, groupId: Int?): Boolean =
            flags and ownGroupFlag != 0 && groupId != DEFAULT_DISPLAY_GROUP

        /**
         * The overload in IPowerManager that reports user operations [`userActivity(int displayId, long time, int event, int flags)` (from Android 12);
         * Only old overloads without screen numbers are null: it reports to the default group, causing the user's home screen to stay on and not be used.
         */
        fun userActivityMethod(cls: Class<*>): Method? = cls.methods.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.contentEquals(PER_DISPLAY)
        }

        private val PER_DISPLAY = arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    }
}
