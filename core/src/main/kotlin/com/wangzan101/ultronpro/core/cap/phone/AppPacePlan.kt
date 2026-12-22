package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.action.OutwardPacing

/**
 * An unsolved App follows the global.
 * Apps with built-in App knowledge label careful are preset to [OperatingPace.HUMAN] when the list is first initialized (see the app settings side), and only this analysis is viewed during runtime.
 */
class AppPacePlan(
    /** Global gear (Settings › Working › Operation rhythm; when the evaluation hook is set to a gear, it is the hook value and the coverage is empty). */
    val global: OperatingPace,
    /** Override by application: package name → gear. */
    val overrides: Map<String, OperatingPace> = emptyMap(),
) {
    /** The actual gear of [pkg]: if overwritten, use override, otherwise global; I don’t know that the package name (null) is global. */
    fun of(pkg: String?): OperatingPace = overrides[pkg] ?: global

    /** [pkg] limits browsing speed (screen count, ceiling): read only the "like person" specified by the user, and the whole body is like a person without a ceiling (in line with the old version: the ceiling is only given to careful App). */
    fun capped(pkg: String?): Boolean = pkg != null && overrides[pkg] == OperatingPace.HUMAN

    /** All Apps press "Quick" (global speed and no slower coverage): Stay can be shut down ([AppPacing.Off]). */
    val allFast: Boolean get() = global == OperatingPace.FAST && overrides.values.all { it == OperatingPace.FAST }

    /** The rhythm of the step-by-step operation of this task in the App: when there is coverage, the entire deformation cannot be based on the global gear. Unify the two sets of limits, and the speed is divided according to the App. */
    fun appPacing(random: kotlin.random.Random = kotlin.random.Random.Default): AppPacing =
        if (allFast) AppPacing.Off else AppPacing.human(random)

    /**
     * The same website, App, links between sending and submitting: only where users choose a slower slot than "fast" is separated
     * The "fast" place is not equal (stable screens are steady).
     */
    fun outwardPacing(random: kotlin.random.Random = kotlin.random.Random.Default): OutwardPacing =
        if (allFast) OutwardPacing.Off else OutwardPacing.human(random, pacedAt = { of(it) != OperatingPace.FAST })
}
