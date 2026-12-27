package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.PlacePace
import kotlin.random.Random

/**
 * "Operation Rhythm" in settings: Is it faster to operate in the app or more human-like? The gesture itself (pause of the finger, duration of hold, deviation of the landing point, arc) all resemble a person, see [GesturePacing].
 *
 * - [FAST] (default): no pauses between actions, typed in one stroke to write the entire text, no screen limit; Apps that limit browsing speed are preset as "human-like" in the app overlay and continue to slow down as before;
 * - [STANDARD]: Type segments one by one, pausing briefly between actions (about 0.5–1.2 seconds on the same screen, about 1–2 seconds on a new screen),
 *   Apps that limit browsing speed should be set to the slower ones (longer pause, read by word count, screen limit, slower typing);
 * - [HUMAN]: All apps pause and type in the slow mode; The screen limit still applies only to apps that limit browsing speed.
 *
 * Global gear and app coverage ([AppPacePlan]) together determine the actual pace of each app.
 */
enum class OperatingPace {
    FAST, STANDARD, HUMAN;

    /** This task operates step-by-step within the app (not as it does when overwritten by the app; If overridden, see [AppPacePlan]). */
    fun appPacing(random: Random = Random.Default): AppPacing = when (this) {
        FAST -> AppPacing.Off
        STANDARD -> AppPacing.human(random)
        HUMAN -> AppPacing.human(random, limits = AppPacing.Limits.CAREFUL)
    }

    /** At this level, the app operates at which rhythm (pause and type; See [AppTempo]). */
    val tempo: AppTempo
        get() = when (this) {
            FAST -> AppTempo.FAST
            STANDARD -> AppTempo.NORMAL
            HUMAN -> AppTempo.CAREFUL
        }

    /** The rhythm of typing in an app that says [pace]. */
    fun typing(pace: PlacePace, random: Random = Random.Default): TypingPacing = when {
        this == FAST -> TypingPacing.Instant
        this == HUMAN || pace == PlacePace.CAREFUL -> TypingPacing.human(random, TypingPacing.Limits.CAREFUL)
        else -> TypingPacing.human(random)
    }

    /** Typing rhythm in an app that follows the [tempo] rhythm (write quickly, slow down with careful). */
    fun typing(tempo: AppTempo, random: Random = Random.Default): TypingPacing = when (tempo) {
        AppTempo.FAST -> TypingPacing.Instant
        AppTempo.CAREFUL -> TypingPacing.human(random, TypingPacing.Limits.CAREFUL)
        AppTempo.NORMAL -> TypingPacing.human(random)
    }

    /** At this level, the typing rhythm in the app (fast type, like human/careful is slower; Use it according to the override of the app). */
    fun typing(random: Random = Random.Default): TypingPacing = typing(tempo, random)

    companion object {
        val DEFAULT = FAST

        /** Saved names (case-wise); Cannot recognize as null. */
        fun parse(value: String?): OperatingPace? = entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}
