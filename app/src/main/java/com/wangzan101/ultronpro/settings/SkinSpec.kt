package com.wangzan101.ultronpro.settings

/** The blur level of the background image. */
enum class SkinBlur {
    Off, Light, Strong;

    companion object {
        fun parse(s: String?): SkinBlur = entries.firstOrNull { it.name == s } ?: Light
    }
}

/**
 * Settings for background images (skins). The image itself is in `files/skin/` (see [`ui/theme/SkinImage.kt`), and here is just how to display it.
 *
 * - [version]: 0 means no image (solid color background); each time the image is changed, a new value is replaced, and the interface reloads the image accordingly.
 * - [scrim]: Page background mask overlaid on the image, percentage, limited to [MIN_SCRIM]–[[MAX_SCRIM], allowing text to be clearly read.
 * - [focus]: The position shown during cropping: -1 at the top, 0 at the center, 1 at the bottom.
 * - [accentFromImage] When opening and importing with a color ([[hue], hue 0–360), the accent color follows the image without needing to set the selected color.
 */
data class SkinSpec(
    val version: Long = 0L,
    val scrim: Int = DEFAULT_SCRIM,
    val blur: SkinBlur = SkinBlur.Light,
    val focus: Float = 0f,
    val accentFromImage: Boolean = true,
    val hue: Float? = null,
) {
    val active: Boolean get() = version != 0L

    /** At this moment, use the image's color as the accent color; otherwise, it is null. */
    val accentHue: Float? get() = hue.takeIf { active && accentFromImage }

    companion object {
        const val MIN_SCRIM = 75
        const val MAX_SCRIM = 92
        const val DEFAULT_SCRIM = 82
    }
}
