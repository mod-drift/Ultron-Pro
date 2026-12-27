package com.wangzan101.ultronpro.ui.theme

import android.content.Context
import android.provider.Settings
import android.view.View
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.ThemeAccent
import com.wangzan101.ultronpro.settings.ThemeMode
import com.wangzan101.ultronpro.ui.components.LocalGlassHaze
import dev.chrisbanes.haze.HazeState

/** Animations: duration and curves. When the system turns off the animation ([UltronProTheme.reduceMotion]), it goes directly into place. */
object UltronProMotion {
    const val PAGE_MS = 220
    const val SWITCH_MS = 200
    const val NAV_PARALLAX = 4
    /** Deceleration curve: fast start, slow landing. */
    val Decelerate: Easing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

    fun <T> page(reduceMotion: Boolean): AnimationSpec<T> = if (reduceMotion) snap() else tween(PAGE_MS, easing = Decelerate)
    fun <T> switch(reduceMotion: Boolean): AnimationSpec<T> = if (reduceMotion) snap() else tween(SWITCH_MS, easing = Decelerate)
}

/** The system is true when "Remove Animation" (animation duration scaled to 0); ULTRON-PRO is temporarily turned off for work and does not count; follow the user's original settings. */
fun animationsOff(context: Context): Boolean =
    (com.wangzan101.ultronpro.task.TaskRecovery.userAnimatorScale(context)
        ?: Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)) == 0f

val LocalReduceMotion = staticCompositionLocalOf { false }

object UltronProTheme {
    val colors: UltronProColors
        @Composable @ReadOnlyComposable get() = LocalUltronProColors.current

    val reduceMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalReduceMotion.current
}

/**
 * Appearance in settings: Follow the system to view the system; always light or dark colors as set up. Change settings (changes made on the settings page or tasks) on the spot, without recreating the interface.
 * So the page, input, and scroll positions are all preserved.
 */
@Composable
fun appearanceDark(): Boolean {
    val context = LocalContext.current
    val flags = remember(context) { FeatureFlags.get(context) }
    val mode by remember(flags) { flags.themeModeChanges() }.collectAsState(flags.themeMode())
    return when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
}

/** Accent colors in Settings (see [ThemeAccent]); Just like the exterior, you change it on the spot without recreating the interface. */
@Composable
fun appearanceAccent(): ThemeAccent {
    val context = LocalContext.current
    val flags = remember(context) { FeatureFlags.get(context) }
    val accent by remember(flags) { flags.themeAccentChanges() }.collectAsState(flags.themeAccent())
    return accent
}

/** The icon shades in the status and navigation bars match the interface level: when the interface forces a light color and the system uses dark, the icons must also be dark to be visible. */
fun ComponentActivity.systemBarsFor(dark: Boolean) {
    val transparent = android.graphics.Color.TRANSPARENT
    // On the old system, the navigation bar couldn't be fully transparent; a semi-transparent background was added; The value matches the default enableEdgeToEdge
    val lightScrim = android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
    val darkScrim = android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    enableEdgeToEdge(
        statusBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
        navigationBarStyle = if (dark) SystemBarStyle.dark(darkScrim) else SystemBarStyle.light(lightScrim, darkScrim),
    )
}

/**
 * Dark and light colors follow the appearance in the settings ([[appearanceDark]), accent colors follow the highlighted colors ([appearanceAccent], background images should follow the main color on the image);
 * At the same time, match the colors of the Material components (pop-ups, input boxes, bottom panels).
 */
@Composable
fun UltronProTheme(
    dark: Boolean = appearanceDark(),
    accent: ThemeAccent = appearanceAccent(),
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    // When the background image is set to "Accent Color Follow Image," the main color on the image replaces the selected accent color
    val imageHue = appearanceSkin().accentHue
    val colors = remember(dark, accent, imageHue) {
        val base = palette(dark, accent)
        if (imageHue == null) base else SkinAccent.tone(imageHue, dark).let { (color, on) -> base.withAccent(color, on) }
    }
    val materialColors = remember(colors) { scheme(colors) }
    val layoutDirection = if (LocalContext.current.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }
    // The app-wide glass state: PageBackground records itself as a fuzzy source, and each glass surface is taken nearby, so you don't need to pass haze cards individually
    val haze = remember { HazeState() }
    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalUltronProColors provides colors,
        LocalReduceMotion provides reduceMotion,
        LocalGlassHaze provides haze,
    ) {
        MaterialTheme(colorScheme = materialColors, typography = UltronProTypography) {
            CompositionLocalProvider(LocalContentColor provides colors.ink, content = content)
        }
    }
}

/**
 * Change the Material font size table to [UltronProType]: Text without style (default is bodyLarge), and the built-in text of the Material component (buttons, menus, input boxes, date selection).
 * Pages that directly take `MaterialTheme.typography` will be placed on the same font size, and the default 16sp/14sp for Material will no longer appear.
 */
internal val UltronProTypography = Typography(
    displayLarge = UltronProType.Display,
    displayMedium = UltronProType.Display,
    displaySmall = UltronProType.Display,
    headlineLarge = UltronProType.LargeTitle,
    headlineMedium = UltronProType.LargeTitle,
    headlineSmall = UltronProType.Title,
    titleLarge = UltronProType.Title,
    titleMedium = UltronProType.BodyStrong,
    titleSmall = UltronProType.BodyStrong,
    bodyLarge = UltronProType.Body,
    bodyMedium = UltronProType.Body,
    bodySmall = UltronProType.Caption,
    labelLarge = UltronProType.Body.copy(fontWeight = FontWeight.Medium),
    labelMedium = UltronProType.Label,
    labelSmall = UltronProType.Micro,
)

private fun scheme(c: UltronProColors): ColorScheme {
    val base = if (c.isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        // All built-in buttons, sliders, and input box outlines in Material are black and white; Accent colors are only used where c.accent is explicitly written in dialogue
        primary = c.ink, onPrimary = c.surface, primaryContainer = c.fill, onPrimaryContainer = c.ink,
        secondary = c.ink, onSecondary = c.surface,
        background = c.bg, onBackground = c.ink,
        surface = c.surface, onSurface = c.ink, surfaceVariant = c.fill, onSurfaceVariant = c.ink2,
        surfaceContainerLowest = c.surface, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
        surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surface, surfaceTint = c.surface,
        outline = c.ink3, outlineVariant = c.hair,
        // Characters in the wrong color do not change color with the emphasis color (dark graphite accents are dark)
        error = c.bad, onError = Color.White,
    )
}
