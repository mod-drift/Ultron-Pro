package com.wangzan101.ultronpro.core.cap.phone

/**
 * Which rhythm does an app actually follow in a task: the global level of "Operation Rhythm" in the settings and the results parsed by app coverage
 * (See [OperatingPace] and the app settings in the app list). and the two states in App knowledge [[com.wangzan101.ultronpro.core.screen.uistate.PlacePace]
 * Separation: Knowledge only says "this app limits browsing speed" ([AppTempo.CAREFUL]), not "fast"—speed comes from the user's settings.
 */
enum class AppTempo {
    /** Fast: In this app, actions don't pause, you can type in one go, and there's no screen limit. */
    FAST,
    /** Standard: Pause briefly on the same screen, switch slightly longer, type segments one by one. */
    NORMAL,
    /** Like people/restricting browsing speed: pause longer, read by word count, type slower. */
    CAREFUL;

    companion object {
        /** The pace value of the App knowledge header (`careful`; Not written or unrecognizable as [NORMAL]). */
        fun of(value: String?): AppTempo = if (value == "careful") CAREFUL else NORMAL
    }
}
