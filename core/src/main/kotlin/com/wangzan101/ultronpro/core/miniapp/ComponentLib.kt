package com.wangzan101.ultronpro.core.miniapp

/**
 * Contract for the small application component library included with the APK (Design Draft §8.2): version number corresponds to ultronpro-ui.js, ultronpro-ui.css under `[[[0]]]>/`,
 * [TAGS] are all custom elements defined in this version. Mini app interfaces should only use these tags; Examples of built-in miniapp-authoring skills are checked here.
 */
object ComponentLib {
    const val VERSION = 1

    val TAGS: Set<String> = setOf(
        "ultronpro-list",
        "ultronpro-form",
        "ultronpro-stat",
        "ultronpro-chart",
        "ultronpro-checklist",
        "ultronpro-calendar",
        "ultronpro-empty",
        "ultronpro-ask",
        "ultronpro-run",
        "ultronpro-source-badge",
    )
}
