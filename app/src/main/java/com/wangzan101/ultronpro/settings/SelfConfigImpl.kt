package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.cap.phone.OperatingPace
import com.wangzan101.ultronpro.core.self.SelfConfig

/**
 * Several settings that can be changed on the model. [FeatureFlags] is storage, here only reversible preferences are selected and handed over to the model:
 *
 * ** does not give **: Models and Key (replacement of their brain, spending money), any deleted data (cleaning of workspaces, re-engineering of running environments, deleting conversations) - irreversible.
 * **Not given**: Container networking and proxy - data may leave the phone after opening. This line must be decided by the user in the settings.
 * Everything given can be changed back at will.
 */
class SelfConfigImpl(
    private val flags: FeatureFlags,
) : SelfConfig {
    override fun options(): List<SelfConfig.Option> = listOf(
        SelfConfig.Option(KEY_PACE, "Operation rhythm", flags.operatingPace().name.lowercase(), listOf("fast", "standard", "human")),
        SelfConfig.Option(KEY_THEME, "Appearance", flags.themeMode().name.lowercase(), listOf("system", "light", "dark")),
        SelfConfig.Option(KEY_ACCENT, "Emphasis on Colour", flags.themeAccent().name.lowercase(), ACCENTS),
        SelfConfig.Option(KEY_CAPSULE, "Suspended capsules", flags.capsuleMode().name.lowercase(), listOf("off", "duringtasks", "always")),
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
