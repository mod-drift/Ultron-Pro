package com.wangzan101.ultronpro.core.device.shell

/**
 * ULTRON-PRO gives the inner assistant the wish to pull up his own process ([revive]) and write back the list of ULTRON-PRO accessibility services ([accessibility]) before he kills.
 * The assistant cannot read the settings of ULTRON-PRO and only recognizes the last copy of ULTRON-PRO handed over by Binder (see [RestoreWishSender]).
 */
data class RestoreWish(val revive: Boolean, val accessibility: Boolean) {
    /** Integer passed via AIDL. */
    val flags: Int get() = (if (revive) REVIVE else 0) or (if (accessibility) ACCESSIBILITY else 0)

    companion object {
        const val REVIVE = 1
        const val ACCESSIBILITY = 2

        /** When the assistant just wakes up and ULTRON-PRO has not handed over the wish: do nothing. */
        val NONE = RestoreWish(revive = false, accessibility = false)

        fun fromFlags(flags: Int) = RestoreWish(flags and REVIVE != 0, flags and ACCESSIBILITY != 0)

        /**
         * Restore the ability that the user is still using when dying abnormally: the capsule is always displayed, the task is running, or the accessibility service is turned on.
         * The last one also restores the service authorization, which cannot be repaired only when the resident capsule or task is in progress.
         * Accessibility services are only closed in ULTRON-PRO without users
         * And only when there is indeed ULTRON-PRO ([accessibilityOn]) in the system list at this moment is it written back: The user turned off ULTRON-PRO in the system settings while it was alive, and did not turn it on for him.
         */
        fun of(
            capsuleAlways: Boolean,
            taskRunning: Boolean,
            accessibilityWanted: Boolean,
            accessibilityOn: Boolean,
        ): RestoreWish {
            val revive = capsuleAlways || taskRunning || accessibilityOn
            return RestoreWish(revive, revive && accessibilityWanted && accessibilityOn)
        }
    }
}

/**
 * ULTRON-PRO side: Give your wishes to the assistant in your hand. Submit only after you have changed your assistant (new Binder) or your wish has changed; if you fail to submit, you will not be remembered and will submit again next time.
 * [send] Returns whether it has been handed in.
 */
class RestoreWishSender<T : Any>(private val send: (T, RestoreWish) -> Boolean) {
    private var shell: T? = null
    private var sent: RestoreWish? = null

    @Synchronized
    fun update(current: T?, wish: RestoreWish) {
        if (current == null) {
            shell = null
            sent = null
            return
        }
        if (current === shell && wish == sent) return
        if (send(current, wish)) {
            shell = current
            sent = wish
        } else {
            shell = null
            sent = null
        }
    }
}

/** What the assistant tells ULTRON-PRO during handover: the last time it was pulled up, how many times it was pulled up in the recent window, and the last time it was stopped because it was pulled too hard (wall clock milliseconds, 0 means none). */
data class HelperRestoreReport(val lastRestoredAtMs: Long, val recent: Int, val gaveUpAtMs: Long) {
    val empty: Boolean get() = lastRestoredAtMs == 0L && gaveUpAtMs == 0L
}

/**
 * Assistant side: When the process of ULTRON-PRO is gone and has not returned after passing [GRACE_MS], decide whether to pull it up or not.
 * Only look at the last [RestoreWish] handed in by ULTRON-PRO and whether the system marks the package as forced stop; [windowMs] can be pulled up to [maxAttempts] times, and if it is pulled up and it dies immediately, stop and wait for the window to pass.
 */
class HelperRestorePolicy(
    private val maxAttempts: Int = MAX_ATTEMPTS,
    private val windowMs: Long = WINDOW_MS,
) {
    enum class Decision {
        Restore,
        /** ULTRON-PRO is not required (the user has explicitly exited, or has no ability that is still in use and needs to be restored). */
        NotWanted,
        /** The user forcibly stopped ULTRON-PRO in the system; this death cannot be automatically pulled back like abnormal death. */
        ForceStopped,
        /** While waiting for a while, ULTRON-PRO came back by itself (or was being handed over). */
        AppBack,
        /** I have been pulling too hard recently: ULTRON-PRO dies as soon as I pull it up and stops pulling it. */
        BackedOff,
    }

    private val attempts = ArrayDeque<Long>()
    private var lastRestoredAt = 0L
    private var gaveUpAt = 0L

    @Synchronized
    fun decide(wish: RestoreWish, appBack: Boolean, now: Long, forceStopped: Boolean = false): Decision {
        if (appBack) return Decision.AppBack
        if (forceStopped) return Decision.ForceStopped
        if (!wish.revive) return Decision.NotWanted
        prune(now)
        if (attempts.size >= maxAttempts) {
            gaveUpAt = now
            return Decision.BackedOff
        }
        attempts.addLast(now)
        lastRestoredAt = now
        return Decision.Restore
    }

    @Synchronized
    fun report(now: Long): HelperRestoreReport {
        prune(now)
        return HelperRestoreReport(lastRestoredAt, attempts.size, gaveUpAt)
    }

    private fun prune(now: Long) {
        // And when the clock goes backwards, it's clear: it doesn't count if it can't be seen
        while (attempts.isNotEmpty() && (now - attempts.first() >= windowMs || now < attempts.first())) attempts.removeFirst()
    }

    companion object {
        /** Wait this long after ULTRON-PRO dies: the system or user may reopen it immediately, so there is no need for an assistant to do so. */
        const val GRACE_MS = 8_000L
        const val MAX_ATTEMPTS = 3
        const val WINDOW_MS = 10 * 60_000L
    }
}

/** Before the assistant pulls up ULTRON-PRO, write back the accessibility service command (the way the original Android settings are written). */
object RestoreCommands {
    const val ENABLE_ACCESSIBILITY = "settings put secure accessibility_enabled 1"

    /** If there is no ULTRON-PRO in the list, add it (other services will not move), if there is, just turn on the main switch; [current] is the original output read by `settings get`. */
    fun accessibility(current: String?, component: String): List<String> =
        if (AccessibilityList.contains(current, component)) listOf(ENABLE_ACCESSIBILITY)
        else PermissionCommands.writeAccessibility(AccessibilityList.with(current, component))
}

/** Accessibility service problem seen when ULTRON-PRO is started: it is removed from the system list, or it is in the list but has not been bound. */
enum class A11yLoss { Removed, Unbound }

/** Accessibility service issue and time (wall clock milliseconds) last seen on ULTRON-PRO startup. */
data class A11yLossRecord(val loss: A11yLoss, val atMs: Long)

object A11yStartCheck {
    /** The time to wait for the service to connect: When the process just starts, the system usually binds within a few seconds. */
    const val CONNECT_WAIT_MS = 5_000L

    /**
     * [initial] is what ULTRON-PRO looks like when it first wakes up, [connectedSoon] is [CONNECT_WAIT_MS] and is it connected;
     * When [expected] is false (the service has never been connected, for example, it has not been set up), it is not a problem.
     */
    fun loss(initial: A11yObservation, connectedSoon: Boolean, expected: Boolean): A11yLoss? = when {
        !expected || initial.connected -> null
        !initial.enabled -> A11yLoss.Removed
        !connectedSoon -> A11yLoss.Unbound
        else -> null
    }
}
