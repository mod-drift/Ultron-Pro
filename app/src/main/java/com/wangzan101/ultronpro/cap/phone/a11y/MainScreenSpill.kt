package com.wangzan101.ultronpro.cap.phone.a11y

import android.view.accessibility.AccessibilityEvent

/**
 * Declare whether a Agent action allows a App to be on the user 's main screen. App is not from its own page on the ULTRON-PRO screen, but from the backstage
 * (Services, notification jumps, system selectors, cross-user transfers) When opening another App, the system puts it on the home screen by default; no changes are visible on the ULTRON-PRO screen.
 * The model will think it has not been clicked and click again and again. Once you recognize it, move it back to the ULTRON-PRO screen (see AndroidScreen).
 *
 * Only look at the tasks that were changed to the top of the main screen within a short period of time after the action started (note by the built-in assistant, see MainScreenLog). Does not count:
 * Not during this period; pages such as desktop and recent tasks, ULTRON-PRO itself, desktop App ([excluded]); moved from other screens (takeover, takeover of other tasks);
 * It is no longer on the home screen at the moment; during this period, the user clicked on something on the home screen, or first returned to the desktop and then opened it from the desktop/notification bar (as if it was opened by the user himself);
 * The task that was at the top of the main screen before the action returns to the top (revealed after removing the one that came out).
 * Before the action, the page was changed in the task at the top of the home screen: the App that the user was using was opened and opened in front of the user without touching it ([InUse]).
 * The user has already clicked on the task that popped up (the window clicked belongs to it): it is also in use by the user and cannot be moved.
 *Pure logic.
 */
internal object MainScreenSpill {
    const val MAIN = 0
    const val NEW = -1

    /** The task that pops up to the top of the home screen; [from] which screen it was on when it was last seen ([NEW] if it has not been seen before), [now] which screen it is on now (-1 if it is no longer there). */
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

    /** The user clicked on the home screen: [at] time, [packageName] is the package where the click was located (null if not read). */
    data class Tap(val at: Long, val packageName: String?)

    sealed interface Verdict { val arrival: Arrival }
    /** Action to open on the main screen: Move back to the ULTRON-PRO screen. */
    data class PullBack(override val arrival: Arrival) : Verdict
    /** Open the app that the user is using on the home screen: leave it alone and tell the model. */
    data class InUse(override val arrival: Arrival) : Verdict

    /** This event on the home screen can prove that the user is operating by hand; system touch and text input events do not require the App to send separate control click events. */
    fun isUserTap(eventType: Int): Boolean = when (eventType) {
        AccessibilityEvent.TYPE_VIEW_CLICKED,
        AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
        AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
        AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        -> true
        else -> false
    }

    /** The main screen interaction count has changed before the action starts or during the late spill check (lateSpill): the ownership is unclear, and it will not be pulled back conservatively. */
    fun userActive(userActiveBefore: Boolean, baselineInteractions: Long, currentInteractions: Long): Boolean =
        userActiveBefore || (baselineInteractions >= 0 && currentInteractions != baselineInteractions)

    /**
     * [since] The moment when the action starts, anything that appears after [windowMs] is not counted as this action; [topBefore] The topmost task on the main screen when the action starts;
     * The time and package of a [userTaps] user to do something on the main screen; the user just moved on the main screen before the [userActiveBefore] action started (see the ScreenSpill count baseline)
     * Don’t pull back when the ownership is unclear. There is only one issue for the same task (take the last one), and they are arranged in order.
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
        /** Move the ULTRON-PRO screen back (only the task is moved, the original App that opens it is still the same). */
        Move,
        /** The system is asking the user which one to open: do not move it, leave it to the user to choose on their own screen, and the task is waiting. */
        LeaveForUser,
    }

    /**
     * What to do if you open this on the home screen: the system package window, and it is the system selector, or the options in the window match two copies of the App ([optionsMatch]),
     * It is asking which one to open and leave it to the user; move the others back. ULTRON-PRO never reopens it for another app.
     */
    fun handling(systemPackage: Boolean, systemPicker: Boolean, optionsMatch: Boolean): Handling =
        if (systemPackage && (systemPicker || optionsMatch)) Handling.LeaveForUser else Handling.Move

    /**
     * The one that opens after the user finishes selecting the selection box on the home screen (the selection box is no longer there when [gone]): the selection box that pops up on the home screen after the selection box (not counting the selection box itself [chooserTask]
     * The user has just ordered options, without pressing the "user click" rule. See the selection box without a window and look at it once
     * Those that appeared in [slackMs] before closing are also counted. None is null.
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
     * The selected App requires users to deal with it manually: there is a password box in the window, or the main screen cannot be read and a screenshot of the main screen is reported to prevent the screenshot window (this is often the case on pages such as payment and password input).
     * Just that the tree cannot be read (some Apps have very few trees) does not count.
     */
    fun needsUser(passwordField: Boolean, readable: Boolean, secureWindow: Boolean): Boolean = passwordField || (!readable && secureWindow)

    /**
     * This package is not a system account login service: in the authenticationer [authenticators], you do not have a desktop icon ([hasLauncher] is false).
     * This kind of package will only show pages such as adding an account, logging in, and verifying on the home screen. The user has to do it manually. The entire screen cannot be moved to the ULTRON-PRO screen without a password box.
     * Authenticator packages with desktop icons (chat apps and email apps that synchronize contacts) only register accounts by the way, and their pages follow other criteria as usual. Pure logic.
     */
    fun authenticatorUi(pkg: String, authenticators: Set<String>, hasLauncher: Boolean): Boolean =
        pkg in authenticators && !hasLauncher

    /** The last startup recorded by the system (mLastStarter of `dumpsys activity starter`): the package that was started and which package was started. */
    data class LastStart(val packageName: String, val launchedFrom: String?)

    /** Read the last startup from the output of `dumpsys activity starter`; if not read, it will be null. Pure logic. */
    fun lastStart(dump: String): LastStart? {
        val block = dump.substringAfter("mLastStarter:", "").substringAfter("mStartActivity:", "")
        if (block.isEmpty()) return null
        val pkg = Regex("""\bpackageName=(\S+)""").find(block)?.groupValues?.get(1) ?: return null
        val from = Regex("""\blaunchedFromPackage=(\S+)""").find(block)?.groupValues?.get(1)?.takeIf { it != "null" }
        return LastStart(pkg, from)
    }

    /**
     * Whether the App to be pulled back was opened by the user from the desktop, notification bar, recent tasks and other system entrances ([launchSurfaces]): the last launch recorded by the system
     * It is it that is activated by the entrance. If so, don’t pull. This is positive evidence, regardless of whether the click event is sent at the entrance (some desktop icons are not sent, #1049). Pure logic.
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
        // Open App first to the main screen desktop or to the non-standard system navigation surface such as the latest mission: does this navigation chain depend on whether the control is used to click on the other event?
        if (homeReturns.any { it in since..a.at }) return null
        if (userTaps.any { it.at in since..a.at }) return null
        // The user just started on the main screen (between two actions, counting and no specific time): this came out with no idea who did it, and it was a very long time ago
        // For the sake of conservatism, do not pull back, report that the user is using it, so as not to take away the app that the user is using (#798/#651)
        if (userActiveBefore) return InUse(a)
        // User has already ordered it (post-emerge on this App window): Leave it to the user, don't move
        if (userTaps.any { it.at >= a.at && it.packageName == pkg }) return InUse(a)
        if (a.taskId == topBefore) return if (a.sameTask) InUse(a) else null
        return PullBack(a)
    }
}
