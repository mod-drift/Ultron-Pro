package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.Pace
import kotlin.random.Random
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll

/**
 * The step-by-step rhythm of operation in the app (pure logic, without touching the clock or interface): after tapping, you have to glance at it before tapping, and when you reach a new screen, you have to look a bit longer.
 * After completing an action to change the screen ([noteAction]), determine whether it has switched to the new screen and at least how long it is between the next action; Before the next move, ask [waitBefore]:
 * Before the gap was sufficient, he made up for the remaining time.
 *
 * - On the same screen, continue (typing, toggling switches, only changing one or two elements): pause a randomly selected segment from [Limits.sameScreenMs];
 * - Switched to a new screen (major interface changes, changed apps): pause a segment in [Limits.newScreenMs], then add a reading time to the number of characters on that screen
 *   ([Limits.readMsPerChar], up to [Limits.maxReadMs]);
 * - Occasionally ([Limits.pauseChance]) pause a bit longer ([[Limits.pauseMs]); A single stay shall not exceed [Limits.maxDwellMs];
 * - Stop counting from the previous action completed; the time spent on model thinking and screen reading is included, only filling in the missing parts.
 * - The actual rhythm of this app is [AppTempo.CAREFUL] (set to 'human', use app override, App knowledge says it limits browsing speed), pause within the [careful] range (for longer);
 *   [AppTempo.FAST] Actions completed in the app are not remembered, and previous notes are cleared: 'Inside is not waiting, going out is not filling in the old lingering.'
 * - Apps that limit browsing speed ([capped] are true) are still recorded the same number of times they switch to a new screen; When given [screenCap], you can change screens this many times per task, and when it comes to [capReached], it becomes true.
 *   The caller no longer switches screens; After the user answers ([userAnswered]), count again; This task has been performed externally in this app ([outwardDone], such as sending and submitting).
 *   No more upper limit will be set afterward. By default, there is no limit ([screenCap] is null): forcibly stopping to ask will cause tasks like reading and summarizing, as well as tasks when no one is nearby, to be unfinished.
 *   The risk of being blocked depends on staying longer to suppress it. This is the same logic as the rhythm of reading pages one by one on a webpage ([com.wangzan101.ultronpro.core.cap.web.PagePacing]).
 *
 * [Off] Never waits, nor does it have limits (use it for "fast," testing, and calls that don't require rhythm).
 */
class AppPacing(
    private val random: Random?,
    val limits: Limits = Limits(),
    val careful: Limits = Limits.CAREFUL,
    /** Limiting browsing speed in apps: how many times a new screen can be switched between user responses in a single task; null means no limit (default). */
    val screenCap: Int? = null,
) {
    /** Duration: milliseconds. */
    data class Limits(
        /** The range of stays when continuing on the same screen. */
        val sameScreenMs: LongRange = 500L..1_200L,
        /** The dwell range after switching to a new screen (excluding reading time). */
        val newScreenMs: LongRange = 900L..2_000L,
        /** How much time to read each character on the new screen; 0 means no addition. */
        val readMsPerChar: Long = 0L,
        /** The upper limit of the reading time. */
        val maxReadMs: Long = 0L,
        /** A chance to pause a little longer. */
        val pauseChance: Double = 0.05,
        /** Additional range when pausing for a while. */
        val pauseMs: LongRange = 600L..1_500L,
        /** The maximum limit for one stay. */
        val maxDwellMs: Long = 3_500L,
        /** When you hover long enough on a new screen, you can gently roll a few times in the pause (see [com.wangzan101.ultronpro.core.screen.uistate.IdleScroll]). */
        val idleScroll: Boolean = false,
    ) {
        companion object {
            /** Apps that limit browsing speed (and all apps when "human"): pause longer, read by word count, and gently scroll a few times while pausing in the room. */
            val CAREFUL = Limits(
                sameScreenMs = 900L..2_200L, newScreenMs = 2_500L..5_000L, readMsPerChar = 15L, maxReadMs = 8_000L,
                pauseChance = 0.1, pauseMs = 2_000L..5_000L, maxDwellMs = 15_000L, idleScroll = true,
            )
        }
    }

    private class Last(val app: String?, val atMs: Long, val newScreen: Boolean, val baseMs: Long, val limits: Limits)

    private var last: Last? = null

    /** In this task (since the last user reply), apps that restricted browsing speed have been switched to the new screen several times. */
    private val screens = HashMap<String, Int>()

    /** Apps that have performed external actions in this task: the screen count limit will no longer be counted against them; The user's response was unclear. */
    private val outward = HashSet<String>()

    /** Rhythmic (not [Off]). */
    val paced: Boolean get() = random != null

    /**
     * In [app](package name; Not sure if it was null) that completed a screen modification action: [[newScreen] It was replaced with a new screen,
     * [counts] This screen counts toward the number of screens in apps that limit browsing speed (scrolling down to the rest of the same page does not count).
     * [tempo] is the actual rhythm of the app ([AppTempo.FAST] does not record pause), [capped] indicates whether it limits browsing speed (screen count, cap).
     */
    @Synchronized
    fun noteAction(app: String?, nowMs: Long, newScreen: Boolean, tempo: AppTempo = AppTempo.NORMAL, counts: Boolean = newScreen, capped: Boolean = false) {
        val r = random ?: return
        // The actions completed in the "Quick" app clear away the previous lingering notes: "Inside is not waiting, going out is not filling the old gap."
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
     * How much longer do you have to wait before the next action? If you haven't stopped enough after the previous move, that's the remaining time; otherwise, it's 0.
     * [textChars] is the number of characters on the current screen: when the previous action switched to a new screen, press the time it reads. [Off] is always 0.
     */
    @Synchronized
    fun waitBefore(nowMs: Long, textChars: Int = 0): Long {
        val l = last ?: return 0
        val read = if (l.newScreen) (textChars.coerceAtLeast(0) * l.limits.readMsPerChar).coerceAtMost(l.limits.maxReadMs) else 0L
        val dwell = (l.baseMs + read).coerceAtMost(l.limits.maxDwellMs)
        return (dwell - (nowMs - l.atMs)).coerceIn(0, l.limits.maxDwellMs)
    }

    /** During this pause, you can gently roll a few times: the previous action switches to a new screen, and the press range allows. */
    @Synchronized
    fun idleAllowed(): Boolean = last?.let { it.newScreen && it.limits.idleScroll } == true

    /** In this task (since the last user reply), [app] has switched to a new screen several times. */
    @Synchronized
    fun screensIn(app: String): Int = screens[app] ?: 0

    /** [app] The limit for switching to a new screen has been reached (only checked by the [[capped] app): You must stop before switching screens again (user agrees to check later). Normal apps, apps that have performed external actions, and [Off] are always set to false. */
    @Synchronized
    fun capReached(app: String?, capped: Boolean): Boolean =
        random != null && app != null && capped && app !in outward && screenCap != null && screensIn(app) >= screenCap

    /** This task performed one external action (send, submit) in [app]: the app no longer has a screen limit for the rest of the time. */
    @Synchronized
    fun outwardDone(app: String) {
        if (random != null) outward += app
    }

    /** User has answered (answered follow-up questions, returned to takeover): The number of screens for each app is recalculated. */
    @Synchronized
    fun userAnswered() = screens.clear()

    private fun limitsFor(tempo: AppTempo) = if (tempo == AppTempo.CAREFUL) careful else limits

    companion object {
        /** Never wait. */
        val Off = AppPacing(null)

        /** Like a person navigating the app step by step; [random] Can be replaced with fixed seeds (testing). */
        fun human(random: Random = Random.Default, limits: Limits = Limits(), careful: Limits = Limits.CAREFUL) =
            AppPacing(random, limits, careful)
    }
}
