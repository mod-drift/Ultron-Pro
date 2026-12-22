package com.wangzan101.ultronpro.core.device

/**
 * What is this phone: manufacturer, model, system version, supported ABI (sorted by preference), all come from the Build field exposed by the system.
 * Feedback templates, diagnostic information, and compatibility self-tests are all taken from the same copy (see `DeviceProfiles.identity` on the app side).
 */
data class DeviceIdentity(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdk: Int,
    val abis: List<String>,
) {
    /** Model, see [modelName]. */
    val modelName: String get() = modelName(manufacturer, model)

    companion object {
        /** Type: Only the model is written when the manufacturer's name is in the model, otherwise the "manufacturer's model" is written. */
        fun modelName(manufacturer: String, model: String): String =
            if (model.startsWith(manufacturer, ignoreCase = true)) model.trim() else "$manufacturer $model".trim()
    }
}
