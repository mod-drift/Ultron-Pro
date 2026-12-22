package com.wangzan101.ultronpro.settings

/** ULTRON-PRO defaults to its dark interface; users can still follow the system or choose light mode. */
enum class ThemeMode {
    System, Light, Dark;

    companion object {
        fun parse(s: String?): ThemeMode = entries.firstOrNull { it.name == s } ?: Dark
    }
}
