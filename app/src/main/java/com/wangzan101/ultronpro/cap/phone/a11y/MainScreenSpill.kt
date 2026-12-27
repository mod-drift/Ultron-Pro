package com.wangzan101.ultronpro.cap.phone.a11y

import android.view.accessibility.AccessibilityEvent

/**
 * Determine whether an action by the agent causes an app to open onto the user's home screen. The app does not come from your own page on the ULTRON-PRO screen, but from the background
 * (Service and notification redirects, system selectors, cross-user transfers) When opening another app, the system defaults to the home screen; No changes are visible on the ULTRON-PRO screen,
 * The model thinks it didn't click and keeps clicking over and over. Once recognized, move back to the ULTRON-PRO screen (see AndroidScreen).
 *
 * Only look at the tasks that appear at the top of the main screen for a short period after the action starts (the built-in assistant notes them out, see MainScreenLog). Not included:
 * Not during this period; Desktop, recent tasks pages, ULTRON-PRO itself, desktop app ([excluded]); Moved from another screen (taking over, taking over other tasks);
 * At this moment, it was no longer on the home screen; During this period, the user clicked on the home screen or returned to the home screen and then opened it from the desktop/notification bar (as if the user opened it themselves);
 * Before the action, the quest at the top of the main screen is already back on top (the one that appeared after moving away).
 * Before the action, the top task page on the home screen switched: the app the user is using has been opened, right in front of the user, and no one is touching it ([[InUse]).
 * The task that popped up was already tapped by the user (the window it clicked belongs to it): it was also in use, no move.
 * Pure logic.
 */
internal object MainScreenSpill {
    const val MAIN = 0
    const val NEW = -1

    /** A task that pops up at the top of the main screen; [from] Last seen on which screen (previously not seen [[NEW]), [now] which screen is it on now (if not present, it is -1). */
    data class Arrival(
        val taskId: Int,
        val packageName: String?,
        val userId: Int,
        val at: Long,
        val from: Int,
        val sameTask: Boolean,
        val standard: Boolean,
        val now: Int,
        val topActivity: String? = null,
    )

    /** When the user taps on the home screen: [at] moment, [packageName] is the package located at that time (unreadable as null). */
    data class Tap(val at: Long, val packageName: String?)

    sealed interface Verdict { val arrival: Arrival }
    /** Move to the main screen: Move back to the ULTRON-PRO screen. */
    data class PullBack(override val arrival: Arrival) : Verdict
    /** Open the app the user is using on the home screen: don't touch it, tell the model. */
    data class InUse(override val arrival: Arrival) : Verdict

    /** This incident on the main screen proves that the user is operating it manually; System touch and text input events do not require the app to send control click events. */
    fun isUserTap(eventType: Int): Boolean = when (eventType) {
        AccessibilityEvent.TYPE_VIEW_CLICKED,
        AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
        AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
        AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        -> true
        else -> false
    }

    /** Before or late at lateSpill, the main screen interaction count has changed: unclear attribution, conservative and not pulled back. */
    fun userActive(userActiveBefore: Boolean, baselineInteractions: Long, currentInteractions: Long): Boolean =
        userActiveBefore || (baselineInteractions >= 0 && currentInteractions != baselineInteractions)

    /**
     * [since] The moment the action begins, [[windowMs] and the moments that appear afterward are not considered part of the action; [topBefore] The task at the top of the main screen at the start of the action;
     * [userTaps] The moment and package when the user taps on the home screen; [userActiveBefore] Before the action starts, the user has just made a move on the home screen (see ScreenSpill's counting baseline),
     * When belonging is unclear, don't pull back. Only one item is given for the same task (take the last one), arranged in order of order.
     */
    fun decide(
        arrivals: List<Arrival>,
        since: Long,
        windowMs: Long,
        topBefore: Int,
        excluded: Set<String>,
        userTaps: List<Tap>,
        homePackages: Set<String> = emptySet(),
        userActiveBefore: Boolean = false,
    ): List<Verdict> {
        val ordered = arrivals.sortedBy { it.at }
        val navReturns = ordered
            .filter { (it.packageName in homePackages || !it.standard) && (it.from == NEW || it.from == MAIN) }
            .map { it.at }
        val out = LinkedHashMap<Int, Verdict>()
        for (a in ordered) {
            val v = verdict(a, since, windowMs, topBefore, excluded, userTaps, navReturns, userActiveBefore) ?: continue
            out.remove(a.taskId)
            out[a.taskId] = v
        }
        return out.values.toList()
    }

    enum class Handling {
        /** Move back to the ULTRON-PRO screen (only move tasks; open the original app). */
        Move,
        /** The system asks the user which one to open: don't move, leave it to the user to choose on their own screen, and the task waits. */
        LeaveForUser,
    }

    /**
     * What to do about the one that opens on the main screen: the system package window, and it's the system selector, or the options in the window match two copies of the app ([[optionsMatch]),
     * It's about asking which one to open and leave it to the user; The rest were moved back. ULTRON-PRO never reopens it for other apps.
     */
    fun handling(systemPackage: Boolean, systemPicker: Boolean, optionsMatch: Boolean): Handling =
        if (systemPackage && (systemPicker || optionsMatch)) Handling.LeaveForUser else Handling.Move

    /**
     * The one that appears after the user has selected the selection box on the home screen (which is no longer there when it was [gone]): the selection box that appears on the home screen (excluding the selection box itself [[chooserTask]
     * and the top [topBefore]) on the main screen before it appears); If the user has just clicked the option and does not click "User Clicked," it is excluded. Check if the selection box is off or not; check every so often,
     * Turn off the previously sprung up [slackMs] and also count. Not null.
     */
    fun picked(
        arrivals: List<Arrival>,
        chooserTask: Int,
        gone: Long,
        slackMs: Long,
        waitMs: Long,
        topBefore: Int,
        excluded: Set<String>,
        homePackages: Set<String> = emptySet(),
    ): Arrival? =
        decide(arrivals.filter { it.taskId != chooserTask }, gone - slackMs, waitMs + slackMs, topBefore, excluded, emptyList(), homePackages)
            .filterIsInstance<PullBack>().lastOrNull()?.arrival

    /**
     * The selected app must be handled by the user themselves: if there is a password box in the window, or if something cannot be read in the tree, the main screen screenshot is reported as screenshot protection (often on pages like payment or password entry).
     * It's just that the tree can't read (some apps have very few trees to begin with), so it doesn't count.
     */
    fun needsUser(passwordField: Boolean, readable: Boolean, secureWindow: Boolean): Boolean = passwordField || (!readable && secureWindow)

    /**
     * Is this package the system account login service? In the authenticator [authenticators], there is no desktop icon ([hasLauncher] is false).
     * This kind of package only appears on the main screen for adding accounts, logging in, and verifying pages, which users have to do manually. The entire screen is full, and there is no password box, so it cannot be moved onto the ULTRON-PRO screen.
     * The authenticator package with desktop icons (chat apps or email apps for syncing contacts) only registers accounts incidentally; their pages proceed as usual. Pure logic.
     */
    fun authenticatorUi(pkg: String, authenticators: Set<String>, hasLauncher: Boolean): Boolean =
        pkg in authenticators && !hasLauncher

    /** The last startup recorded by the system (mLastStarter for `dumpsys activity starter`): The package that started and which package started it. */
    data class LastStart(val packageName: String, val launchedFrom: String?)

    /** Read the last startup from the output of `dumpsys activity starter`; Cannot read as null. Pure logic. */
    fun lastStart(dump: String): LastStart? {
        val block = dump.substringAfter("mLastStarter:", "").substringAfter("mStartActivity:", "")
        if (block.isEmpty()) return null
        val pkg = Regex("""\bpackageName=(\S+)""").find(block)?.groupValues?.get(1) ?: return null
        val from = Regex("""\blaunchedFromPackage=(\S+)""").find(block)?.groupValues?.get(1)?.takeIf { it != "null" }
        return LastStart(pkg, from)
    }

    /**
     * Is the app you want to pull back the last time the user opened it from the desktop, notification bar, or recent tasks system entry ([[launchSurfaces]): the last time the system remembers to launch
     * It is precisely this that starts from the entrance. If it's true, then don't pull. This is positive evidence. Regardless of the entry point, whether a click event was posted (some desktop icons are not posted, #1049). Pure logic.
     */
    fun userLaunched(pkg: String, last: LastStart?, launchSurfaces: Set<String>): Boolean =
        last != null && last.packageName == pkg && last.launchedFrom in launchSurfaces

    private fun verdict(
        a: Arrival,
        since: Long,
        windowMs: Long,
        topBefore: Int,
        excluded: Set<String>,
        userTaps: List<Tap>,
        homeReturns: List<Long>,
        userActiveBefore: Boolean,
    ): Verdict? {
        if (a.at < since || a.at > since + windowMs) return null
        val pkg = a.packageName ?: return null
        if (!a.standard || pkg in excluded) return null
        if (a.from != NEW && a.from != MAIN) return null
        if (a.now != MAIN) return null
        // Users first return to the home screen desktop or open the app via non-standard system navigation such as recent tasks: this navigation link does not depend on whether the control sends a new click event
        if (homeReturns.any { it in since..a.at }) return null
        if (userTaps.any { it.at in since..a.at }) return null
        // Before the action started, the user had just made a move on the main screen (between actions, only counting, no specific moment): this time, it's hard to say who opened it,
        // To be conservative, don't pull back; report the user as active, so as not to steal the app they are using (#798/#651)
        if (userActiveBefore) return InUse(a)
        // The user is already tapping it (after appearing, tapping on this app window): leave it to the user, don't move
        if (userTaps.any { it.at >= a.at && it.packageName == pkg }) return InUse(a)
        if (a.taskId == topBefore) return if (a.sameTask) InUse(a) else null
        return PullBack(a)
    }
}
