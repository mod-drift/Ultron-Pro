package com.wangzan101.ultronpro.core.miniapp

/**
 * Whatever. APK Small application assembly library with a designer §8.2) of the contract: version number corresponding to `https://lib.ultronpro.local/<Version>/` Down ultronpro-ui.js、ultronpro-ui.css，
 * [TAGS] are all custom elements defined in this version. Mini app interfaces should only use these tags; check the example of the built-in skill miniapp-authoring against it.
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
