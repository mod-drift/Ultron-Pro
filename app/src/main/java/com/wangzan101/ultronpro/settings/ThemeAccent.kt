package com.wangzan101.ultronpro.settings

/**
 * Accent color (main button, selection, switch, user message, link): default blue, and any combination of dark and light colors ([ThemeMode]).
 * Green, orange, and red are not provided: they already indicate success, need you, and error. See the `palette` of `ui/theme/Colors.kt` for the values ​​of various colors.
 */
enum class ThemeAccent {
    Blue, Indigo, Purple, Pink, Teal, Graphite;

    companion object {
        fun parse(s: String?): ThemeAccent = entries.firstOrNull { it.name == s } ?: Blue
    }
}
