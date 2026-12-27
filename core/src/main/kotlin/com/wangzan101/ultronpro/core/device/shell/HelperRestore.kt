package com.wangzan101.ultronpro.core.device.shell

/**
 * The wish ULTRON-PRO entrusted to the built-in assistant: whether to pull up its own process after it is killed ([revive]), and whether to write ULTRON-PRO's accessibility services back to the system list before pulling it up ([[accessibility]).
 * The assistant cannot read ULTRON-PRO's settings and only recognizes the last copy ULTRON-PRO submitted by Binder (see [RestoreWishSender]).
 */
data class RestoreWish(val revive: Boolean, val accessibility: Boolean) {
    /** An integer passed through AIDL. */
    val flags: Int get() = (if (revive) REVIVE else 0) or (if (accessibility) ACCESSIBILITY else 0)

    companion object {
        const val REVIVE = 1
        const val ACCESSIBILITY = 2

        /** When the assistant just wakes up and ULTRON-PRO hasn't delivered the wish yet: do nothing. */
        val NONE = RestoreWish(revive = false, accessibility = false)

        fun fromFlags(flags: Int) = RestoreWish(flags and REVIVE != 0, flags and ACCESSIBILITY != 0)

        /**
         * Restore the user's abilities when dying abnormally: capsules always displayed, tasks running, or accessibility services enabled.
         * The last option also restores service authorization, so it cannot only be repaired when the capsule is resident or when there is a task.
         * Accessibility services only work if the user has not turned off "Enable Accessible for Me" in ULTRON-PRO ([accessibilityWanted]).
         * And only when ULTRON-PRO ([accessibilityOn]) is in the system list do you write: If the user closed ULTRON-PRO in the system settings while it was still alive, don't open it for them.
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
 * ULTRON-PRO side: entrusting your wishes to your assistant. Submit only after changing assistants (new Binder) or changing wishes; If you fail, don't record it; submit it again next time.
 * [send] Returns whether it was delivered.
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

/** During handover, the assistant told ULTRON-PRO the following time: the last time it was pulled up, how many times it was pulled in the most recent window, and the last time it was abandoned because it was pulled too frequently (the wall clock is milliseconds, 0 means none). */
data class HelperRestoreReport(val lastRestoredAtMs: Long, val recent: Int, val gaveUpAtMs: Long) {
    val empty: Boolean get() = lastRestoredAtMs == 0L && gaveUpAtMs == 0L
}

/**
 * Assistant side: When the ULTRON-PRO process is lost or passes [GRACE_MS] and hasn't returned yet, decide whether to pull it up.
 * Just look at the final [RestoreWish] delivered by ULTRON-PRO and whether the system marks the package as a forced stop; [windowMs] can pull [maxAttempts] at most, then if you pull it up and die immediately, stop and wait for the window to pass.
 */
class HelperRestorePolicy(
    private val maxAttempts: Int = MAX_ATTEMPTS,
    private val windowMs: Long = WINDOW_MS,
) {
    enum class Decision {
        Restore,
        /** ULTRON-PRO was not accepted (the user explicitly quit or lacked the ability to use it or need recovery). */
        NotWanted,
        /** The user forcibly stopped ULTRON-PRO in the system; This death cannot be automatically pulled back like an abnormal death. */
        ForceStopped,
        /** While I was waiting, ULTRON-PRO returned on its own (or was in the process of handing over). */
        AppBack,
        /** I've been pulling too often lately: the ULTRON-PRO dies again as soon as I pull it, and I stopped pulling. */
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
        // Clear it when the clock goes back: if you can't see clearly, it doesn't count
        while (attempts.isNotEmpty() && (now - attempts.first() >= windowMs || now < attempts.first())) attempts.removeFirst()
    }

    companion object {
        /** ULTRON-PRO waits so long after death: the system or user might immediately reboot it, so there's no need for assistants to do anything. */
        const val GRACE_MS = 8_000L
        const val MAX_ATTEMPTS = 3
        const val WINDOW_MS = 10 * 60_000L
    }
}

/** Before the assistant pulls ULTRON-PRO up, it writes back to the accessibility service command (the original Android settings format). */
object RestoreCommands {
    const val ENABLE_ACCESSIBILITY = "settings put secure accessibility_enabled 1"

    /** If ULTRON-PRO is not in the list, add it (leave no other services); if it does, just turn on the main switch; [current] is the output as read by `settings get`. */
    fun accessibility(current: String?, component: String): List<String> =
        if (AccessibilityList.contains(current, component)) listOf(ENABLE_ACCESSIBILITY)
        else PermissionCommands.writeAccessibility(AccessibilityList.with(current, component))
}

/** Accessibility service issues seen when ULTRON-PRO starts: removed from the system list or never bound in the list. */
enum class A11yLoss { Removed, Unbound }

/** The last accessibility service issue and time seen during ULTRON-PRO launch (wall clock milliseconds). */
data class A11yLossRecord(val loss: A11yLoss, val atMs: Long)

object A11yStartCheck {
    /** Time to connect to the service: When a process starts, the system usually binds within seconds. */
    const val CONNECT_WAIT_MS = 5_000L

    /**
     * [initial] is what ULTRON-PRO looks like when it first started, [connectedSoon] is whether [CONNECT_WAIT_MS] is connected or not;
     * [expected] is false (the service has never been connected, for example, not set yet) and is not a problem.
     */
    fun loss(initial: A11yObservation, connectedSoon: Boolean, expected: Boolean): A11yLoss? = when {
        !expected || initial.connected -> null
        !initial.enabled -> A11yLoss.Removed
        !connectedSoon -> A11yLoss.Unbound
        else -> null
    }
}
