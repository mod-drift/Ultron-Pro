package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.Pace
import kotlin.random.Random
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll

/**
 * The rhythm of the step-by-step operation in the App (pure logic, without touching the clock and interface): people always have to take a look before clicking the next one, and they have to look at the new screen for a while.
 * After each action to change the screen ([noteAction]), click whether it has changed to a new screen to determine the minimum interval until the next action; ask [waitBefore] before the next action:
 * If the interval is not enough, make up the remaining time.
 *
 * - Continue doing things on the same screen (typing, flipping switches, only changing one or two elements): stop a random section in [Limits.sameScreenMs];
 * - Switched to a new screen (interface changed drastically, changed App): Stop a paragraph in [Limits.newScreenMs], and press the number of words on this screen to add a period of reading time
 * ([Limits.readMsPerChar], at most [Limits.maxReadMs]);
 * - Occasionally ([Limits.pauseChance]) pause for a while longer ([Limits.pauseMs]); stay no more than [Limits.maxDwellMs] at a time;
 * - The pause is calculated from the completion of the previous action, including the time spent on model thinking and screen reading, and only the insufficient part is made up.
 * - The actual rhythm of this App is [AppTempo.CAREFUL] (like people in settings, press application coverage, App knowledge says it limits browsing speed), press [careful] to stop (longer);
 * [AppTempo.FAST] The actions completed in the App do not remember the stops, and the previously recorded ones are cleared: it does not wait inside, and the old stops are not made up when going out.
 * - Apps that limit browsing speed ([capped] is true) will still remember the number of times they switch to a new screen; when [screenCap] is given, the screen can be changed at most so many times in one task, and after that, [capReached] will be true.
 * The caller will no longer change the screen; the count will be restarted after the user answers ([userAnswered]); this task has been done in this App as an external action ([outwardDone], a category of sending and submitting)
 * There will be no upper limit after this. There is no upper limit by default ([screenCap] is null): Stopping to ask someone will make tasks such as reading and summarizing and tasks where no one is around can be completed.
 * The risk of being stopped can be reduced by staying longer. It is the same statement as the rhythm of reading web pages page by page ([com.wangzan101.ultronpro.core.cap.web.PagePacing]).
 *
 * [Off] never waits, does not set a ceiling ( "quick " , test, does not need rhythm callers).
 */
class AppPacing(
    private val random: Random?,
    val limits: Limits = Limits(),
    val careful: Limits = Limits.CAREFUL,
    /** Limits the maximum number of times the browsing speed of an App can be changed to a new screen in one task (between user responses); null means no upper limit (default). */
    val screenCap: Int? = null,
) {
    /** Duration in milliseconds. */
    data class Limits(
        /** The staying range when continuing on the same screen. */
        val sameScreenMs: LongRange = 500L..1_200L,
        /** The stay range after switching to a new screen (excluding reading time). */
        val newScreenMs: LongRange = 900L..2_000L,
        /** How much reading time is added to each word on the new screen; 0 means no addition. */
        val readMsPerChar: Long = 0L,
        /** The upper limit of reading time. */
        val maxReadMs: Long = 0L,
        /** An opportunity to stop for a while. */
        val pauseChance: Double = 0.05,
        /** Additional range when stopping for a while. */
        val pauseMs: LongRange = 600L..1_500L,
        /** The upper limit of one stay. */
        val maxDwellMs: Long = 3_500L,
        /** When you stay on the new screen for a long enough time, you can gently scroll a few times while staying (see [com.wangzan101.ultronpro.core.screen.uistate.IdleScroll]). */
        val idleScroll: Boolean = false,
    ) {
        companion object {
            /** The only way to stop the fast-moving App (and "like-man" all of App): stop longer, read in word, and stay in the middle and roll a few times. */
            val CAREFUL = Limits(
                sameScreenMs = 900L..2_200L, newScreenMs = 2_500L..5_000L, readMsPerChar = 15L, maxReadMs = 8_000L,
                pauseChance = 0.1, pauseMs = 2_000L..5_000L, maxDwellMs = 15_000L, idleScroll = true,
            )
        }
    }

    private class Last(val app: String?, val atMs: Long, val newScreen: Boolean, val baseMs: Long, val limits: Limits)

    private var last: Last? = null

    /** In this task (since the last time the user answered), various apps that limit browsing speed have been changed to new screens several times. */
    private val screens = HashMap<String, Int>()

    /** The App: screen ceiling for external actions in this task is no longer counted for them; user answers are unclear. */
    private val outward = HashSet<String>()

    /** Rhythmic (not [Off]). */
    val paced: Boolean get() = random != null

    /**
     * Completed an action to change the screen in [app] (package name; I don’t know if it is null): [newScreen] is changed to a new screen.
     * [counts] When this screen is included in the number of screens of the app that limits browsing speed (scrolling down to read the rest of the same page does not count).
     * [tempo] is the actual rhythm of this App ([AppTempo.FAST] does not remember to stay), [capped] says whether it limits the browsing speed (counting screens, subject to upper limit).
     */
    @Synchronized
    fun noteAction(app: String?, nowMs: Long, newScreen: Boolean, tempo: AppTempo = AppTempo.NORMAL, counts: Boolean = newScreen, capped: Boolean = false) {
        val r = random ?: return
        // The "Fast" App moves clear the last stop: it doesn't wait, it doesn't go out and make up the old ones
        if (tempo == AppTempo.FAST) {
            last = null
            return
        }
        val l = limitsFor(tempo)
        var base = Pace.pick(r, if (newScreen) l.newScreenMs else l.sameScreenMs)
        if (r.nextDouble() < l.pauseChance) base += Pace.pick(r, l.pauseMs)
        last = Last(app, nowMs, newScreen, base.coerceAtMost(l.maxDwellMs), l)
        if (newScreen && counts && capped && app != null) screens[app] = (screens[app] ?: 0) + 1
    }

    /**
     * How long to wait before the next action: the remaining time if there is not enough stop after the previous action, otherwise 0.
     * [textChars] is the number of words on this screen at the moment: when the previous action changes to a new screen, press it to add the reading time. [Off] is always 0.
     */
    @Synchronized
    fun waitBefore(nowMs: Long, textChars: Int = 0): Long {
        val l = last ?: return 0
        val read = if (l.newScreen) (textChars.coerceAtLeast(0) * l.limits.readMsPerChar).coerceAtMost(l.limits.maxReadMs) else 0L
        val dwell = (l.baseMs + read).coerceAtMost(l.limits.maxDwellMs)
        return (dwell - (nowMs - l.atMs)).coerceIn(0, l.limits.maxDwellMs)
    }

    /** You can scroll a few times during this stay: the previous action has changed to a new screen, and the pressing range allows. */
    @Synchronized
    fun idleAllowed(): Boolean = last?.let { it.newScreen && it.limits.idleScroll } == true

    /** In this task (since the last time the user answered) [app] has changed to a new screen several times. */
    @Synchronized
    fun screensIn(app: String): Int = screens[app] ?: 0

    /** [app] The number of times to switch to a new screen has reached the upper limit (check only for [capped] Apps): Stop before changing the screen again (check again after the user agrees). Ordinary apps, apps that have performed external actions, and [Off] are always false. */
    @Synchronized
    fun capReached(app: String?, capped: Boolean): Boolean =
        random != null && app != null && capped && app !in outward && screenCap != null && screensIn(app) >= screenCap

    /** This task performed an external action (send, submit) in [app]: there will no longer be a screen limit for this app for the rest of the time. */
    @Synchronized
    fun outwardDone(app: String) {
        if (random != null) outward += app
    }

    /** The user has answered the question (answered the follow-up question and handed over the takeover): the number of screens for each App will be recalculated. */
    @Synchronized
    fun userAnswered() = screens.clear()

    private fun limitsFor(tempo: AppTempo) = if (tempo == AppTempo.CAREFUL) careful else limits

    companion object {
        /** Never wait. */
        val Off = AppPacing(null)

        /** Like the rhythm of a person operating step by step in the App; [random] can be replaced with a fixed seed (test). */
        fun human(random: Random = Random.Default, limits: Limits = Limits(), careful: Limits = Limits.CAREFUL) =
            AppPacing(random, limits, careful)
    }
}
