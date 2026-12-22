package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.PlacePace
import kotlin.random.Random

/**
 * The "operational rhythm" in the settings: fast or human operation in App. The gestures themselves (finger stop, hold down, time out, arc) are all human. See [GesturePacing].
 *
 * - [FAST](Default):Do not stop between actions, type to write the whole text once, and do not set screen ceilings;Limit the speed of browsing App Presets "like" in the application-based coverage,Slow down as usual.;
 * - [STANDARD]: Type one paragraph at a time, pausing for a short time between actions (about 0.5–1.2 seconds for the same screen, about 1–2 seconds for a new screen),
 * Apps that limit browsing speed are the ones that are slower (pause longer, read by the number of words, have an upper limit on the number of screens, and type slower);
 * - [HUMAN]: All apps use the slower one to pause and type; the upper limit on the number of screens is still only for apps that limit browsing speed.
 *
 * Global gearing and per-app coverage ([AppPacePlan]) together determine the actual pace of each app.
 */
enum class OperatingPace {
    FAST, STANDARD, HUMAN;

    /** The rhythm of the step-by-step operation of this task in the App (what it looks like when it is not covered by the application; if it is covered, see [AppPacePlan]). */
    fun appPacing(random: Random = Random.Default): AppPacing = when (this) {
        FAST -> AppPacing.Off
        STANDARD -> AppPacing.human(random)
        HUMAN -> AppPacing.human(random, limits = AppPacing.Limits.CAREFUL)
    }

    /** Which rhythm to operate in the App in this gear (stay and type; see [AppTempo]). */
    val tempo: AppTempo
        get() = when (this) {
            FAST -> AppTempo.FAST
            STANDARD -> AppTempo.NORMAL
            HUMAN -> AppTempo.CAREFUL
        }

    /** The rhythm of typing in App Knowledge Talk [pace]. */
    fun typing(pace: PlacePace, random: Random = Random.Default): TypingPacing = when {
        this == FAST -> TypingPacing.Instant
        this == HUMAN || pace == PlacePace.CAREFUL -> TypingPacing.human(random, TypingPacing.Limits.CAREFUL)
        else -> TypingPacing.human(random)
    }

    /** The rhythm of typing in the app according to the [tempo] rhythm (faster to write, careful to type slower). */
    fun typing(tempo: AppTempo, random: Random = Random.Default): TypingPacing = when (tempo) {
        AppTempo.FAST -> TypingPacing.Instant
        AppTempo.CAREFUL -> TypingPacing.human(random, TypingPacing.Limits.CAREFUL)
        AppTempo.NORMAL -> TypingPacing.human(random)
    }

    /** The rhythm of typing in the App in this gear (faster to write once, slower like human/careful; press the gear after the application is overwritten to use it). */
    fun typing(random: Random = Random.Default): TypingPacing = typing(tempo, random)

    companion object {
        val DEFAULT = FAST

        /** The saved name (regardless of case); if not recognized, it is null. */
        fun parse(value: String?): OperatingPace? = entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}
