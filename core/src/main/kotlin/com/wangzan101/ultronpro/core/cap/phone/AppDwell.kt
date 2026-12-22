package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.DwellInterrupted
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll
import com.wangzan101.ultronpro.core.screen.uistate.PageLimitReached
import com.wangzan101.ultronpro.core.run.waitOrSteer
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Press [AppPacing] to pause in the App during a task: write down each action to change the screen ([after]), and make up for the insufficient time before the next one ([before]).
 * [tempo] gives this App the actual rhythm by package name ([AppTempo]; "Fast" App doesn't remember and wait), which [capped] says limits the speed of the App view (screen count, upper limit).
 * When [idle] is given, the scope allows this time, and the caller hands over the screen port (the next action is not based on the position on the screen), stay and gently scroll a few times according to its arrangement ([ScreenPort.idleScroll]).
 * App that limits browsing speed. In this task, the screen change reaches the upper limit. [before] No longer wait, throw [PageLimitReached] (the same result as the web page page_limit);
 * If the user interrupts during the stay ([waitOrSteer]), [DwellInterrupted] is thrown: the caller does not perform this action, and the part that is not stopped will be made up next time.
 */
internal class AppDwell(
    private val pacing: AppPacing,
    private val tempo: (String) -> AppTempo = { AppTempo.NORMAL },
    private val capped: (String) -> Boolean = { false },
    private val idle: IdleScroll? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** How long did it stop, and rolled a few times during the stay. */
    class Dwelt(val waitMs: Long, val idleScrolls: Int)

    /** The screen is not exactly where the model is. */
    var onIdleScroll: () -> Unit = {}

    private val tempos = HashMap<String?, AppTempo>()
    private val caps = HashMap<String, Boolean>()

    val paced: Boolean get() = pacing.paced

    /** Completed an action to change the screen in [app]: [newScreen] changed to a new screen, [counts] counts the number of screens entered (see [AppPacing.noteAction]). */
    fun after(app: String?, newScreen: Boolean, counts: Boolean = newScreen) {
        if (!paced) return
        val t = tempoOf(app)
        if (t == AppTempo.FAST) return
        pacing.noteAction(app, clock(), newScreen, t, counts, app?.let(::cappedOf) ?: false)
    }

    /**
     * Before making the next action to change the screen in [app]: make up for it if it has not stopped enough. [textChars] is the number of words on this screen at the moment (press the new screen to add the reading time).
     * "Fast" App does not range and does not look at the ceiling. [gate] first looks at the ceiling of the number of screens, and then throws it. [port] gives the time-suspending a few strokes.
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

    /** The user answered: The number of screens for each App is recalculated. */
    fun userAnswered() = pacing.userAnswered()

    /** When the external action in [app] is completed; when [done] (done), this App no longer sets an upper limit on the number of screens. */
    fun outwardEnd(app: String, done: Boolean) {
        if (done) pacing.outwardDone(app)
    }

    /** Stop [ms] milliseconds; it will not stop after the user interrupts, throw [DwellInterrupted]. */
    private suspend fun pause(ms: Long) {
        waitOrSteer { sleep(ms) } ?: throw DwellInterrupted()
    }

    /** Pause [wait] milliseconds, during which time press [plan] and scroll lightly a few times; if the port says it is not convenient to scroll (pop-up box, input method, focus) at this time, it will stop scrolling, and it is still enough. Go back and roll a few times. */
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
