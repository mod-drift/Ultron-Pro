package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.DwellInterrupted
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll
import com.wangzan101.ultronpro.core.screen.uistate.PageLimitReached
import com.wangzan101.ultronpro.core.run.waitOrSteer
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * In a task, press [AppPacing] in the app to pause: record each screen change action ([after]), and make up for the time left before the next one ([before]).
 * [tempo] Give the actual pace of the app based on the package name ([AppTempo]; "Fast" apps are neither remembered nor equal), [capped] which apps limit browsing speed (screen count, cap).
 * When [idle], this time the range is allowed, and the caller has submitted the screen port (the next action does not follow the position on the screen), the dweller gently rolls a few times according to its arrangement ([ScreenPort.idleScroll]).
 * Apps that limit browsing speed in this task have reached the limit for screen switching, [before] no longer waiting, toss [PageLimitReached] (same result as webpage page_limit);
 * During the pause, the user interrupts ([waitOrSteer]), throws [DwellInterrupted]: the caller does not perform this action, and the incomplete pause will be made up next time.
 */
internal class AppDwell(
    private val pacing: AppPacing,
    private val tempo: (String) -> AppTempo = { AppTempo.NORMAL },
    private val capped: (String) -> Boolean = { false },
    private val idle: IdleScroll? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** How long did it pause? During the pause, it gently rolled a few times. */
    class Dwelt(val waitMs: Long, val idleScrolls: Int)

    /** After a brief scroll in the pause, call it (the position of the screen in the model's hand is no longer accurate). */
    var onIdleScroll: () -> Unit = {}

    private val tempos = HashMap<String?, AppTempo>()
    private val caps = HashMap<String, Boolean>()

    val paced: Boolean get() = pacing.paced

    /** After completing a screen modification action in [[app]: [newScreen] switched to a new screen, and [counts] counts as screens counted (see [AppPacing.noteAction]). */
    fun after(app: String?, newScreen: Boolean, counts: Boolean = newScreen) {
        if (!paced) return
        val t = tempoOf(app)
        if (t == AppTempo.FAST) return
        pacing.noteAction(app, clock(), newScreen, t, counts, app?.let(::cappedOf) ?: false)
    }

    /**
     * Before making the next screen change in [app]: if not enough, make up for it. [textChars] is the number of characters on this screen at this moment (the time it takes to add to the new screen).
     * "Fast" apps neither wait nor check limits. [gate] first check the screen limit, then discard [PageLimitReached]. [port] When you give it to Shizheng, you can gently roll a few times.
     */
    suspend fun before(app: String?, textChars: Int, gate: Boolean, port: ScreenPort? = null): Dwelt {
        if (!paced) return Dwelt(0, 0)
        if (tempoOf(app) == AppTempo.FAST) return Dwelt(0, 0)
        val cap = pacing.screenCap
        if (gate && app != null && cap != null && cappedOf(app) && pacing.capReached(app, true)) {
            throw PageLimitReached(app, pacing.screensIn(app), cap, PageLimitReached.Scope.APP_SCREENS)
        }
        val wait = pacing.waitBefore(clock(), textChars)
        if (wait <= 0) return Dwelt(0, 0)
        val plan = idle?.takeIf { port != null && pacing.idleAllowed() }
        val scrolls = if (plan != null) idleWait(port!!, plan, wait) else 0.also { pause(wait) }
        return Dwelt(wait, scrolls)
    }

    /** User replied: The number of screens for each app is recalculated. */
    fun userAnswered() = pacing.userAnswered()

    /** Completing the outward action in [app]; [done] (Once completed), the app no longer has a screen limit. */
    fun outwardEnd(app: String, done: Boolean) {
        if (done) pacing.outwardDone(app)
    }

    /** Stop [ms] milliseconds; Once the user interrupts, it will not stop and will be tossed [DwellInterrupted]. */
    private suspend fun pause(ms: Long) {
        waitOrSteer { sleep(ms) } ?: throw DwellInterrupted()
    }

    /** Pause [wait] milliseconds, then press [plan] to gently roll a few times in between; The port said it's not convenient to scroll (pop-ups, input methods, focus), so it stopped scrolling and still stopped as usual. Went back and rolled a few times. */
    private suspend fun idleWait(port: ScreenPort, plan: IdleScroll, wait: Long): Int {
        val start = clock()
        var done = 0
        for (step in plan.plan(wait)) {
            val left = step.atMs - (clock() - start)
            if (left > 0) pause(left)
            val ok = try { port.idleScroll(step.fraction) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            if (!ok) break
            done++
            onIdleScroll()
        }
        val rest = wait - (clock() - start)
        if (rest > 0) pause(rest)
        return done
    }

    private fun tempoOf(app: String?): AppTempo = if (app == null) AppTempo.NORMAL else synchronized(tempos) { tempos.getOrPut(app) { tempo(app) } }
    private fun cappedOf(app: String): Boolean = synchronized(caps) { caps.getOrPut(app) { capped(app) } }
}
