package com.wangzan101.ultronpro.settings

/**
 * Accent colors (main button, select, switch, user message, link): default blue, paired freely with dark and light colors ([ThemeMode]).
 * Do not offer green, orange, or red: they already indicate success, need of you, and mistakes. The values for each color are shown in [`ui/theme/Colors.kt` in `palette`.
 */
enum class ThemeAccent {
    Blue, Indigo, Purple, Pink, Teal, Graphite;

    companion object {
        fun parse(s: String?): ThemeAccent = entries.firstOrNull { it.name == s } ?: Blue
    }
}
