package com.wangzan101.ultronpro.settings

import android.content.Context
import android.content.SharedPreferences
import com.wangzan101.ultronpro.capsule.CapsuleCardScale
import com.wangzan101.ultronpro.capsule.CapsuleDock
import com.wangzan101.ultronpro.capsule.CardDocking
import com.wangzan101.ultronpro.capsule.CapsuleIdleOpacity
import com.wangzan101.ultronpro.capsule.CapsuleLauncher
import com.wangzan101.ultronpro.capsule.CapsuleMode
import com.wangzan101.ultronpro.capsule.DockSide
import com.wangzan101.ultronpro.capsule.LaunchSlot
import com.wangzan101.ultronpro.core.agent.SpeedFlags
import com.wangzan101.ultronpro.core.cap.phone.OperatingPace
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Function switch. The speed increase switch is saved in the format of [SpeedFlags.describe], which can be overridden by parameters on the evaluation runner. */
class FeatureFlags(private val prefs: SharedPreferences) {
    /** Automatically click on the opening screen advertisement when the user opens the app (the app opened in the ULTRON-PRO task will always click on it). On by default. */
    fun splashSkip(): Boolean = prefs.getBoolean(SPLASH_SKIP, true)

    fun setSplashSkip(on: Boolean) {
        prefs.edit().putBoolean(SPLASH_SKIP, on).apply()
    }

    /** Do the default value upgrades that have not been done yet (see [SPEED_UPGRADES]) once each; after the upgrade, the user manually closes it and keeps it closed. */
    fun speedFlags(): SpeedFlags {
        val flags = prefs.getString(SPEED_FLAGS, null)?.let { runCatching { SpeedFlags.parse(it) }.getOrNull() } ?: SpeedFlags.OFF
        val pending = SPEED_UPGRADES.filter { (key, _) -> !prefs.getBoolean(key, false) }
        if (pending.isEmpty()) return flags
        val upgraded = pending.fold(flags) { f, (_, upgrade) -> upgrade(f) }
        setSpeed(upgraded)
        return upgraded
    }

    fun setSpeed(flags: SpeedFlags) {
        val edit = prefs.edit().putString(SPEED_FLAGS, flags.describe())
        SPEED_UPGRADES.forEach { (key, _) -> edit.putBoolean(key, true) }
        edit.commit()
    }

    /** The pace of operating in the App: fast (default), standard, human-like (see [OperatingPace]). */
    fun operatingPace(): OperatingPace = OperatingPace.parse(prefs.getString(OPERATING_PACE, null)) ?: OperatingPace.DEFAULT

    fun setOperatingPace(pace: OperatingPace) {
        prefs.edit().putString(OPERATING_PACE, pace.name).commit()
    }

    /**
     * Overwrite by the applied operational rhythm (package name slot). The list presets the embedded App knowledge label careful to "like" before it is pre-existing
     * (See [GuideCatalog.carefulApps]); Afterwards, only this list will be looked at when running, and the pace of App knowledge will no longer participate.
     * If parsing fails, it will be treated as not initialized (reset again next time it is read).
     */
    fun appPaceOverrides(): Map<String, OperatingPace> {
        val stored = prefs.getString(APP_PACE_OVERRIDES, null)
        if (stored != null) {
            val parsed = runCatching { parseAppPaceOverrides(stored) }.getOrNull()
            if (parsed != null) return parsed
        }
        val seeded = GuideCatalog.loadBundled().carefulApps().associateWith { OperatingPace.HUMAN }
        setAppPaceOverrides(seeded)
        return seeded
    }

    /** The entire table is written back (called after adding, deleting, or modifying the settings page); empty tables are also written to disk (the user deletes them all = it is clear that they will no longer be distinguished by application, and do not preset again). */
    fun setAppPaceOverrides(overrides: Map<String, OperatingPace>) {
        val json = JsonObject(overrides.toSortedMap().mapValues { (_, pace) -> JsonPrimitive(pace.name) })
        prefs.edit().putString(APP_PACE_OVERRIDES, json.toString()).commit()
    }

    private fun parseAppPaceOverrides(json: String): Map<String, OperatingPace> =
        Json.parseToJsonElement(json).let { o ->
            buildMap {
                for ((k, v) in (o as JsonObject)) {
                    OperatingPace.parse((v as JsonPrimitive).content)?.let { pace -> put(k, pace) }
                }
            }
        }

    /** Interface color matching: follow the system, always light, always dark (see [ThemeMode]). The interface changes on the spot following [themeModeChanges] without rebuilding. */
    fun themeMode(): ThemeMode = ThemeMode.parse(prefs.getString(THEME_MODE, null))

    /** The current value of the appearance, it will be sent again every time it is changed (the changes on the settings page and the changes in the task are the same). */
    fun themeModeChanges(): Flow<ThemeMode> = changes(setOf(THEME_MODE), ::themeMode)

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(THEME_MODE, mode.name).commit()
    }

    /** Accent color (see [ThemeAccent]), default blue. Just like the appearance, follow [themeAccentChanges] to change it on the spot without rebuilding. */
    fun themeAccent(): ThemeAccent = ThemeAccent.parse(prefs.getString(THEME_ACCENT, null))

    /** The current value of the accent color, which will be sent again each time it is changed. */
    fun themeAccentChanges(): Flow<ThemeAccent> = changes(setOf(THEME_ACCENT), ::themeAccent)

    fun setThemeAccent(accent: ThemeAccent) {
        prefs.edit().putString(THEME_ACCENT, accent.name).commit()
    }

    /** How to display the background image (see [SkinSpec]); when the stored value exceeds the range, pull it back into the range. Follow [skinChanges] to change on the spot without rebuilding. */
    fun skin(): SkinSpec = SkinSpec(
        version = prefs.getLong(SKIN_VERSION, 0L),
        scrim = prefs.getInt(SKIN_SCRIM, SkinSpec.DEFAULT_SCRIM).coerceIn(SkinSpec.MIN_SCRIM, SkinSpec.MAX_SCRIM),
        blur = SkinBlur.parse(prefs.getString(SKIN_BLUR, null)),
        focus = prefs.getFloat(SKIN_FOCUS, 0f).coerceIn(-1f, 1f),
        accentFromImage = prefs.getBoolean(SKIN_ACCENT_FOLLOW, true),
        hue = if (prefs.contains(SKIN_HUE)) prefs.getFloat(SKIN_HUE, 0f) else null,
    )

    fun skinChanges(): Flow<SkinSpec> = changes(SKIN_KEYS, ::skin)

    fun setSkin(spec: SkinSpec) {
        prefs.edit()
            .putLong(SKIN_VERSION, spec.version)
            .putInt(SKIN_SCRIM, spec.scrim.coerceIn(SkinSpec.MIN_SCRIM, SkinSpec.MAX_SCRIM))
            .putString(SKIN_BLUR, spec.blur.name)
            .putFloat(SKIN_FOCUS, spec.focus.coerceIn(-1f, 1f))
            .putBoolean(SKIN_ACCENT_FOLLOW, spec.accentFromImage)
            .also { e -> if (spec.hue == null) e.remove(SKIN_HUE) else e.putFloat(SKIN_HUE, spec.hue) }
            .commit()
    }

    /** The version number of the custom logo (picture in `files/logo/`, see `ui/theme/LogoImage.kt`); 0 is the default logo. */
    fun logoVersion(): Long = prefs.getLong(LOGO_VERSION, 0L)

    fun logoVersionChanges(): Flow<Long> = changes(setOf(LOGO_VERSION), ::logoVersion)

    fun setLogoVersion(version: Long) {
        prefs.edit().putLong(LOGO_VERSION, version).commit()
    }

    /** Active ability (see [com.wangzan101.ultronpro.proactive.ProactiveRuntime]): Read notifications from the selected App; default is off. */
    fun proactive(): Boolean = prefs.getBoolean(PROACTIVE, false)

    fun setProactive(on: Boolean) {
        prefs.edit().putBoolean(PROACTIVE, on).commit()
    }

    /** The current value of the active switch is sent again every time it is changed (the capsule is used to retrieve the number of "remarkable" bars and does not build the active capacity when it is closed). */
    fun proactiveChanges(): Flow<Boolean> = changes(setOf(PROACTIVE), ::proactive)

    /** Personality: On by default. The switch is left on, and can be turned off entirely when a problem occurs (after turning it off, the interface will not display the entrance, and the task will not read the binding on the dialogue). */
    fun persona(): Boolean = prefs.getBoolean(PERSONA, true)

    fun setPersona(on: Boolean) {
        prefs.edit().putBoolean(PERSONA, on).commit()
    }
    /** Suspended capsule: closed, displayed when there is a task (default), always displayed. */
    fun capsuleMode(): CapsuleMode = CapsuleMode.parse(prefs.getString(CAPSULE_MODE, null))

    fun setCapsuleMode(mode: CapsuleMode) {
        val previous = capsuleMode()
        val edit = prefs.edit().putString(CAPSULE_MODE, mode.name)
        val resume = if (mode != CapsuleMode.Off) mode else previous
        if (resume != CapsuleMode.Off) edit.putString(CAPSULE_RESUME_MODE, resume.name)
        edit.commit()
    }

    /** Quick Settings restores the user's previous non-off mode. */
    fun toggleCapsule() {
        val saved = CapsuleMode.parse(prefs.getString(CAPSULE_RESUME_MODE, null))
        setCapsuleMode(if (capsuleMode() == CapsuleMode.Off) saved.takeIf { it != CapsuleMode.Off } ?: CapsuleMode.Always else CapsuleMode.Off)
    }

    fun capsuleHideAtEdge(): Boolean = prefs.getBoolean(CAPSULE_HIDE_AT_EDGE, false)
    fun setCapsuleHideAtEdge(on: Boolean) { prefs.edit().putBoolean(CAPSULE_HIDE_AT_EDGE, on).commit() }
    fun capsuleHideAtEdgeChanges(): Flow<Boolean> = changes(setOf(CAPSULE_HIDE_AT_EDGE), ::capsuleHideAtEdge)

    fun capsuleHideFullscreen(): Boolean = prefs.getBoolean(CAPSULE_HIDE_FULLSCREEN, false)
    fun setCapsuleHideFullscreen(on: Boolean) { prefs.edit().putBoolean(CAPSULE_HIDE_FULLSCREEN, on).commit() }
    fun capsuleHideFullscreenChanges(): Flow<Boolean> = changes(setOf(CAPSULE_HIDE_FULLSCREEN), ::capsuleHideFullscreen)

    /** The current value of [read], any change in [keys] will be sent again (if the key is null when clearing all settings, it will also be sent). */
    private fun <T> changes(keys: Set<String>, read: () -> T): Flow<T> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in keys) trySend(read())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(read())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    /** The current value of the capsule switch, which will be sent again every time it is changed. */
    fun capsuleModeChanges(): Flow<CapsuleMode> = changes(setOf(CAPSULE_MODE), ::capsuleMode)

    /** The opacity of the capsule after resting; only 20/40/70/100 is recognized, the default is 40. */
    fun capsuleIdleOpacity(): CapsuleIdleOpacity = CapsuleIdleOpacity.parse(prefs.getInt(CAPSULE_IDLE_OPACITY, CapsuleIdleOpacity.DEFAULT.percent))

    fun setCapsuleIdleOpacity(opacity: CapsuleIdleOpacity) {
        prefs.edit().putInt(CAPSULE_IDLE_OPACITY, opacity.percent).commit()
    }

    fun capsuleIdleOpacityChanges(): Flow<CapsuleIdleOpacity> = changes(setOf(CAPSULE_IDLE_OPACITY), ::capsuleIdleOpacity)

    /** The overall zoom level of the expanded capsule card; only 85/100/115/130 is recognized, and the default is 100 (standard). */
    fun capsuleCardScale(): CapsuleCardScale = CapsuleCardScale.parse(prefs.getInt(CAPSULE_CARD_SCALE, CapsuleCardScale.DEFAULT.percent))

    fun setCapsuleCardScale(scale: CapsuleCardScale) {
        prefs.edit().putInt(CAPSULE_CARD_SCALE, scale.percent).commit()
    }

    fun capsuleCardScaleChanges(): Flow<CapsuleCardScale> = changes(setOf(CAPSULE_CARD_SCALE), ::capsuleCardScale)

    /** After clicking on the capsule, the four spaces that can be changed in the sector are arranged in order from top to bottom; if they have not been saved or have been saved incorrectly, the default four are. */
    fun capsuleSlots(): List<LaunchSlot> = CapsuleLauncher.parse(prefs.getString(CAPSULE_SLOTS, null))

    fun setCapsuleSlots(slots: List<LaunchSlot>) {
        prefs.edit().putString(CAPSULE_SLOTS, CapsuleLauncher.format(slots)).commit()
    }

    fun capsuleSlotsChanges(): Flow<List<LaunchSlot>> = changes(setOf(CAPSULE_SLOTS), ::capsuleSlots)

    /** Long press the capsule to speak directly; enabled by default. */
    fun capsuleHoldToTalk(): Boolean = prefs.getBoolean(CAPSULE_HOLD_TO_TALK, true)
    fun setCapsuleHoldToTalk(on: Boolean) { prefs.edit().putBoolean(CAPSULE_HOLD_TO_TALK, on).commit() }
    fun capsuleHoldToTalkChanges(): Flow<Boolean> = changes(setOf(CAPSULE_HOLD_TO_TALK), ::capsuleHoldToTalk)

    /** Where to stop the capsule: left or right, height as a proportion of the swingable range; when it is not dragged, it is in the upper right corner. */
    fun capsuleDock(): CapsuleDock = CapsuleDock(
        if (prefs.getString(CAPSULE_SIDE, null) == DockSide.Left.name) DockSide.Left else DockSide.Right,
        prefs.getFloat(CAPSULE_HEIGHT, 0f).coerceIn(0f, 1f),
    )

    fun setCapsuleDock(dock: CapsuleDock) {
        prefs.edit().putString(CAPSULE_SIDE, dock.side.name).putFloat(CAPSULE_HEIGHT, dock.fraction).apply()
    }

    /**
     * Where the expanded card stops: the proportion of the upper part in the swingable range (see [com.wangzan101.ultronpro.capsule.CardDocking.release]); if not remembered, the highest card is in the center.
     * In the past, the proportion of cards with a fixed height was exactly the proportion above it, so it was still read.
     */
    fun capsuleCardFraction(): Float = prefs.getFloat(CAPSULE_CARD_HEIGHT, CardDocking.DEFAULT_FRACTION).coerceIn(0f, 1f)

    fun setCapsuleCardFraction(fraction: Float) {
        prefs.edit().putFloat(CAPSULE_CARD_HEIGHT, fraction.coerceIn(0f, 1f)).apply()
    }

    companion object {
        const val PREFS = "feature_flags"
        private const val SPEED_FLAGS = "speed_flags"
        /**
         * Upgrade the default value of the speed-up switch, do it once each time (note whether you have done it or not). In the past, v2-v5 opened items one by one, and v6 opened six items (leveled screen reading, continuous operation, picture viewing on demand,
         * Experience playback, division of labor between large and small models, interface elements compressed into tables) will be turned into regular versions together, and those that were previously turned off in the debug version will be turned on together. The previous times have been covered, leaving only this one.
         * (Open the page directly without moving, still experimenting). Afterwards, only the reviewers temporarily turned off them via [setSpeed] for comparison.
         */
        private val SPEED_UPGRADES: List<Pair<String, (SpeedFlags) -> SpeedFlags>> = listOf(
            "speed_defaults_applied_v6" to { f ->
                f.copy(inlineScreen = true, batchSteps = true, adaptiveVision = true, replay = true, lightSteps = true, tablesAtBirth = true)
            },
        )
        private const val OPERATING_PACE = "operating_pace"
        private const val APP_PACE_OVERRIDES = "app_pace_overrides"
        private const val PROACTIVE = "proactive"
        private const val PERSONA = "persona"
        private const val THEME_MODE = "theme_mode"
        private const val SPLASH_SKIP = "splash_skip"
        private const val THEME_ACCENT = "theme_accent"
        private const val SKIN_VERSION = "skin_version"
        private const val SKIN_SCRIM = "skin_scrim"
        private const val SKIN_BLUR = "skin_blur"
        private const val SKIN_FOCUS = "skin_focus"
        private const val SKIN_ACCENT_FOLLOW = "skin_accent_follow"
        private const val SKIN_HUE = "skin_hue"
        private const val LOGO_VERSION = "logo_version"
        private val SKIN_KEYS = setOf(SKIN_VERSION, SKIN_SCRIM, SKIN_BLUR, SKIN_FOCUS, SKIN_ACCENT_FOLLOW, SKIN_HUE)
        private const val CAPSULE_MODE = "capsule_mode"
        private const val CAPSULE_RESUME_MODE = "capsule_resume_mode"
        private const val CAPSULE_HIDE_AT_EDGE = "capsule_hide_at_edge"
        private const val CAPSULE_HIDE_FULLSCREEN = "capsule_hide_fullscreen"
        private const val CAPSULE_IDLE_OPACITY = "capsule_idle_opacity"
        private const val CAPSULE_CARD_SCALE = "capsule_card_scale"
        private const val CAPSULE_SLOTS = "capsule_slots"
        private const val CAPSULE_HOLD_TO_TALK = "capsule_hold_to_talk"
        private const val CAPSULE_SIDE = "capsule_side"
        private const val CAPSULE_HEIGHT = "capsule_height"
        private const val CAPSULE_CARD_HEIGHT = "capsule_card_height"

        fun get(context: Context) = FeatureFlags(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }
}
