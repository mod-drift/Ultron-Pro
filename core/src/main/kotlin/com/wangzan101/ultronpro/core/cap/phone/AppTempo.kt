package com.wangzan101.ultronpro.core.cap.phone

/**
 * A App that actually works on the rhythm in the task: the global level of the "operational rhythm" in the settings and the results of the analysis by application overlay
 * (See [OperatingPace] and per-app lists in app settings). And the two states in App knowledge [com.wangzan101.ultronpro.core.screen.uistate.PlacePace]
 * Separate: Knowledge only says "this App limits the speed of browsing" ([AppTempo.CAREFUL]), there is no "fast" — fast from user settings.
 */
enum class AppTempo {
    /** Fast: There is no pause between actions in this app, typing is done once, and there is no upper limit on the number of screens. */
    FAST,
    /** Standard: Stop on the same screen for a short while, change screens for a little longer, and type paragraph by paragraph. */
    NORMAL,
    /** Like people/limit browsing speed: pause longer, read by word count, type slower. */
    CAREFUL;

    companion object {
        /** The pace value of the App knowledge header (`careful`; not written or recognized as [NORMAL]). */
        fun of(value: String?): AppTempo = if (value == "careful") CAREFUL else NORMAL
    }
}
