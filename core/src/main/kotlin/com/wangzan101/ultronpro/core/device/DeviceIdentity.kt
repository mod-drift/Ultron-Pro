package com.wangzan101.ultronpro.core.device

/**
 * What is this phone: manufacturer, model, system version, supported ABI (sorted by preference)—all from the Build field published by the system.
 * Feedback templates, diagnostic information, and compatibility self-checks are all taken from the same set (see `DeviceProfiles.identity`) on the app side).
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
        /** Model: If the manufacturer name is included in the model, only the model number is used; otherwise, write "Manufacturer Model Number". */
        fun modelName(manufacturer: String, model: String): String =
            if (model.startsWith(manufacturer, ignoreCase = true)) model.trim() else "$manufacturer $model".trim()
    }
}
