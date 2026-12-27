package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.action.OutwardPacing

/**
 * The "operation rhythm" parsed at the start of a task: global mode + the list covered by app in settings (uncovered apps follow the global version).
 * Apps with the built-in app knowledge tag carefully are preset to [OperatingPace.HUMAN] when the list is first initialized (see app settings side), and only this parsing is seen at runtime.
 */
class AppPacePlan(
    /** Global Gear (Settings › While Working › Operation Rhythm; When the evaluation hook is set to a gear, the hook value is set and the override is empty). */
    val global: OperatingPace,
    /** Override by application: Package name → tier. */
    val overrides: Map<String, OperatingPace> = emptyMap(),
) {
    /** [pkg] actual gear: if overrided, override; otherwise, global; Unknown package name (null) is global. */
    fun of(pkg: String?): OperatingPace = overrides[pkg] ?: global

    /** [pkg] Whether to limit browsing speed (screen count, cap): Only check the user's explicit "resemble" settings; global resemblance does not have an additional limit (consistent with the old version: limit only applies to Careful App). */
    fun capped(pkg: String?): Boolean = pkg != null && overrides[pkg] == OperatingPace.HUMAN

    /** All apps are set to "fast" (globally fast with no slower overrides): dwelling can be completely closed ([AppPacing.Off]). */
    val allFast: Boolean get() = global == OperatingPace.FAST && overrides.values.all { it == OperatingPace.FAST }

    /** This task follows a step-by-step rhythm in the app: when overridden, you can't use the global gear to deform; instead, you can use two sets of limits and speed according to the app. */
    fun appPacing(random: kotlin.random.Random = kotlin.random.Random.Default): AppPacing =
        if (allFast) AppPacing.Off else AppPacing.human(random)

    /**
     * The interval between sending and submitting within the same website or app: only separated where the user has selected a slower tier than "fast";
     * The "fast" part does not wait between two (just waiting for the screen to stabilize). The website does not cover by app but follows global tiers.
     */
    fun outwardPacing(random: kotlin.random.Random = kotlin.random.Random.Default): OutwardPacing =
        if (allFast) OutwardPacing.Off else OutwardPacing.human(random, pacedAt = { of(it) != OperatingPace.FAST })
}
