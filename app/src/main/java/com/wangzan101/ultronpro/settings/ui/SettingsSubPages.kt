package com.wangzan101.ultronpro.settings.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import com.wangzan101.ultronpro.settings.ThemeAccent
import com.wangzan101.ultronpro.settings.ThemeMode
import com.wangzan101.ultronpro.ui.components.SegmentedControl
import com.wangzan101.ultronpro.settings.SkinBlur
import com.wangzan101.ultronpro.settings.SkinSpec
import com.wangzan101.ultronpro.ui.components.UltronProSwitch
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.RowValue
import kotlin.math.roundToInt

// ---------- Mobile phone operation ----------

// ---------- Advanced ----------

/** Settings › Advanced › Files and Computing Environment: Allow script networking, used space (clear workspace by conversation), reset running environment. */
@Composable
fun SandboxScreen(onBack: () -> Unit) {
    PageScaffold(stringResource(R.string.settings_sandbox), onBack) { AdvancedSettings() }
}

/** The current argument for the appearance (used both on the settings page and this line). */
fun appearanceLabel(mode: ThemeMode): String = tr(
    when (mode) {
        ThemeMode.System -> R.string.appearance_system
        ThemeMode.Light -> R.string.appearance_light
        ThemeMode.Dark -> R.string.appearance_dark
    },
)

/**
 * The regulation of background pictures: mask concentrations, image locations, blurry, emphasis on colour and failure to follow the picture (returning pure colours under the line of "background pictures").
 * This picture is at the bottom of the page. You can see the effect on the spot when you drag it; only write the settings when the value changes (integer percentage, position in 5% steps), not every frame.
 */
@Composable
internal fun SkinControls(skin: SkinSpec, onChange: (SkinSpec) -> Unit) {
    val scrimLabel = stringResource(R.string.skin_scrim)
    ListRow(null, scrimLabel) { RowValue("${skin.scrim}%") }
    Slider(
        value = skin.scrim.toFloat(),
        onValueChange = { v -> v.roundToInt().let { if (it != skin.scrim) onChange(skin.copy(scrim = it)) } },
        valueRange = SkinSpec.MIN_SCRIM.toFloat()..SkinSpec.MAX_SCRIM.toFloat(),
        modifier = Modifier.padding(horizontal = 16.dp).semantics { contentDescription = scrimLabel }.testTag("skin-scrim"),
    )
    val positionLabel = stringResource(R.string.skin_position)
    ListRow(null, positionLabel)
    Slider(
        value = skin.focus,
        onValueChange = { v -> ((v * 20).roundToInt() / 20f).let { if (it != skin.focus) onChange(skin.copy(focus = it)) } },
        valueRange = -1f..1f,
        modifier = Modifier.padding(horizontal = 16.dp).semantics { contentDescription = positionLabel }.testTag("skin-position"),
    )
    ListRow(null, stringResource(R.string.skin_blur))
    SegmentedControl(
        listOf(stringResource(R.string.skin_blur_off), stringResource(R.string.skin_blur_light), stringResource(R.string.skin_blur_strong)),
        selected = skin.blur.ordinal,
        onSelect = { onChange(skin.copy(blur = SkinBlur.entries[it])) },
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    )
    ListRow(
        null, stringResource(R.string.skin_accent_follow), note = stringResource(R.string.skin_accent_follow_sub),
        onClick = { onChange(skin.copy(accentFromImage = !skin.accentFromImage)) },
    ) {
        UltronProSwitch(skin.accentFromImage, { onChange(skin.copy(accentFromImage = it)) }, Modifier.testTag("skin-accent-follow"))
    }
}

fun accentLabel(accent: ThemeAccent): String = tr(
    when (accent) {
        ThemeAccent.Blue -> R.string.accent_blue
        ThemeAccent.Indigo -> R.string.accent_indigo
        ThemeAccent.Purple -> R.string.accent_purple
        ThemeAccent.Pink -> R.string.accent_pink
        ThemeAccent.Teal -> R.string.accent_teal
        ThemeAccent.Graphite -> R.string.accent_graphite
    },
)
