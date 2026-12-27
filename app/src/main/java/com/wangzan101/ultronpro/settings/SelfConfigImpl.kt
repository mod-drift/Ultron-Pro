package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.cap.phone.OperatingPace
import com.wangzan101.ultronpro.core.self.SelfConfig

/**
 * The few settings the model can modify. [FeatureFlags] is storage, where only reversible preferences are selected and given to the model:
 *
 * **Not given**: Model and Key (swapping your own brain, spending users' money), any deleted data (cleaning workspaces, resetting runtime environment, deleting conversations)—irreversible.
 * **Also not provided**: Container networking and proxy—data may leave the phone after opening, and this thread must be decided by the user in the settings.
 * You can easily change back whatever you give me.
 */
class SelfConfigImpl(
    private val flags: FeatureFlags,
) : SelfConfig {
    override fun options(): List<SelfConfig.Option> = listOf(
        SelfConfig.Option(KEY_PACE, "Operating rhythm", flags.operatingPace().name.lowercase(), listOf("fast", "standard", "human")),
        SelfConfig.Option(KEY_THEME, "Appearance", flags.themeMode().name.lowercase(), listOf("system", "light", "dark")),
        SelfConfig.Option(KEY_ACCENT, "Accent color", flags.themeAccent().name.lowercase(), ACCENTS),
        SelfConfig.Option(KEY_CAPSULE, "Suspension capsules", flags.capsuleMode().name.lowercase(), listOf("off", "duringtasks", "always")),
    )

    override fun set(key: String, value: String): String? {
        val v = value.trim().lowercase()
        return when (key) {
            KEY_PACE -> {
                val pace = OperatingPace.entries.firstOrNull { it.name.equals(v, true) }
                    ?: return "operating pace is one of fast, standard, human"
                flags.setOperatingPace(pace)
                null
            }
            KEY_THEME -> {
                val mode = ThemeMode.entries.firstOrNull { it.name.equals(v, true) }
                    ?: return "appearance is one of system, light, dark"
                flags.setThemeMode(mode)
                null
            }
            KEY_ACCENT -> {
                val accent = ThemeAccent.entries.firstOrNull { it.name.equals(v, true) }
                    ?: return "accent color is one of ${ACCENTS.joinToString(", ")}"
                flags.setThemeAccent(accent)
                null
            }
            KEY_CAPSULE -> {
                val mode = com.wangzan101.ultronpro.capsule.CapsuleMode.entries.firstOrNull { it.name.equals(v, true) }
                    ?: return "capsule is one of off, duringtasks, always"
                flags.setCapsuleMode(mode)
                null
            }
            else -> "there is no such setting"
        }
    }

    private companion object {
        const val KEY_PACE = "operating_pace"
        const val KEY_THEME = "appearance"
        const val KEY_ACCENT = "accent_color"
        val ACCENTS = ThemeAccent.entries.map { it.name.lowercase() }
        const val KEY_CAPSULE = "capsule"
    }
}
