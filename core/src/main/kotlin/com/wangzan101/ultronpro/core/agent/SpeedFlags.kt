package com.wangzan101.ultronpro.core.agent

/** The visible full level of the speed switch; the first default value for App is determined by FeatureFlags. */
data class SpeedFlags(
    val inlineScreen: Boolean = false,
    val batchSteps: Boolean = false,
    val replay: Boolean = false,
    val deepLinks: Boolean = false,
    val lightSteps: Boolean = false,
    /** Elements take priority, and the main model screen will only be given if it is unclear or actively requested by the model. */
    val adaptiveVision: Boolean = false,
    val tablesAtBirth: Boolean = false,
) {
    private fun on(): Map<String, Boolean> = mapOf(
        "inlineScreen" to inlineScreen, "batchSteps" to batchSteps,
        "replay" to replay, "deepLinks" to deepLinks, "lightSteps" to lightSteps,
        "adaptiveVision" to adaptiveVision, "tablesAtBirth" to tablesAtBirth,
    )

    /** Open switch names are connected in alphabetical order with commas; all off are "none". [parse] can be read back. */
    fun describe(): String = on().filterValues { it }.keys.sorted().joinToString(",").ifEmpty { NONE }

    companion object {
        private const val NONE = "none"
        val OFF = SpeedFlags()
        private val KEYS = OFF.on().keys
        /** Switches that have been turned positive or removed: There may still be some in the saved settings and evaluation parameters, just skip them if you read them. */
        private val RETIRED = setOf("cacheFriendlyPrune", "parallelTasks", "structuredCompaction")

        /** "none"(Or empty)= All off;Otherwise, comma separates. `Keys=on|off` Or write only a keyname(= on). Unknown key or value throw [IllegalArgumentException]。 */
        fun parse(spec: String): SpeedFlags {
            val s = spec.trim()
            if (s.isEmpty() || s == NONE) return OFF
            val set = mutableMapOf<String, Boolean>()
            for (item in s.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                val key = item.substringBefore('=').trim()
                val value = if ('=' in item) item.substringAfter('=').trim() else "on"
                if (key in RETIRED) continue
                require(key in KEYS) { "unknown speed flag: $key" }
                set[key] = when (value) {
                    "on" -> true
                    "off" -> false
                    else -> throw IllegalArgumentException("speed flag $key must be on or off, got $value")
                }
            }
            fun f(k: String) = set[k] ?: false
            return SpeedFlags(f("inlineScreen"), f("batchSteps"), f("replay"), f("deepLinks"), f("lightSteps"), f("adaptiveVision"), f("tablesAtBirth"))
        }
    }
}
