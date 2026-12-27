package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.wangzan101.ultronpro.i18n.uiLocale
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import java.util.Locale
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.ThemeAccent
import com.wangzan101.ultronpro.settings.ThemeMode
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import com.wangzan101.ultronpro.ui.theme.accentTone
import com.wangzan101.ultronpro.ui.theme.SkinImage
import com.wangzan101.ultronpro.ui.theme.LogoImage
import com.wangzan101.ultronpro.ui.components.UltronProLogo
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.wangzan101.ultronpro.i18n.AppLanguage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Icon
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.RadioRow
import com.wangzan101.ultronpro.ui.components.focusHighlightTarget
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/**
 * Settings › Language and Appearance: Appearance, accent color (a row of color blocks), and images (background image, logo) each in one group; The language is a single line; click in and select [LanguagePickScreen].
 */
@Composable
fun LanguageScreen(language: AppLanguage, onLanguage: (AppLanguage) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val flags = remember { FeatureFlags.get(context) }
    // Follow the settings: the appearance was changed in the quest, and this page matches accordingly
    val themeMode by remember(flags) { flags.themeModeChanges() }.collectAsState(flags.themeMode())
    val themeAccent by remember(flags) { flags.themeAccentChanges() }.collectAsState(flags.themeAccent())
    val skin by remember(flags) { flags.skinChanges() }.collectAsState(flags.skin())
    val scope = rememberCoroutineScope()
    val pickSkin = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            if (!SkinImage.import(context, uri)) Toast.makeText(context, R.string.skin_failed, Toast.LENGTH_SHORT).show()
        }
    }
    val logoVersion by remember(flags) { flags.logoVersionChanges() }.collectAsState(flags.logoVersion())
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            if (!LogoImage.import(context, uri)) Toast.makeText(context, R.string.skin_failed, Toast.LENGTH_SHORT).show()
        }
    }
    var languageOpen by rememberSaveable { mutableStateOf(false) }
    if (languageOpen) {
        BackHandler { languageOpen = false }
        return LanguagePickScreen(language, onLanguage, onBack = { languageOpen = false })
    }
    PageScaffold(stringResource(R.string.appearance_title), onBack) {
        GroupLabel(stringResource(R.string.appearance_group))
        GroupCard {
            Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.APPEARANCE)) {
                ThemeMode.entries.forEachIndexed { idx, m ->
                    RadioRow(
                        appearanceLabel(m), selected = m == themeMode, first = idx == 0,
                        note = if (m == ThemeMode.System) stringResource(R.string.appearance_system_detail) else null,
                        onClick = {
                            // The interface changes colors on the spot according to settings, without rebuilding, and the page and scroll positions remain intact
                            if (m != themeMode) flags.setThemeMode(m)
                        },
                    )
                }
            }
        }
        GroupLabel(stringResource(R.string.accent_group))
        GroupCard {
            // For background images, when used as an accent color, choose it here for now, and the color blocks will fade
            AccentSwatches(themeAccent, enabled = skin.accentHue == null, onPick = { if (it != themeAccent) flags.setThemeAccent(it) })
        }
        GroupLabel(stringResource(R.string.appearance_images_group))
        GroupCard {
            Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.BACKGROUND_SKIN)) {
                ListRow(
                    null, stringResource(R.string.skin_group), first = true,
                    onClick = { pickSkin.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                ) {
                    RowValue(stringResource(if (skin.active) R.string.skin_change else R.string.settings_not_set))
                    RowChevron()
                }
                // Switch back to solid colors that follow directly below the "background image," not stuck behind the adjustment options
                if (skin.active) {
                    ListRow(null, stringResource(R.string.skin_clear), onClick = { SkinImage.clear(context) }, modifier = Modifier.testTag("skin-clear"))
                    SkinControls(skin, flags::setSkin)
                }
            }
        }
        // Logos are set separately; Group names duplicate the line below, no addition
        Spacer(Modifier.height(12.dp))
        GroupCard {
            Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.CUSTOM_LOGO)) {
                // Replacing the floating capsule and the in-app logo with a user's image; About Page and desktop icons remain unchanged
                ListRow(
                    null, stringResource(R.string.logo_group), first = true,
                    note = stringResource(R.string.logo_about),
                    onClick = { pickLogo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                ) {
                    UltronProLogo(28.dp)
                    RowChevron()
                }
                if (logoVersion != 0L) ListRow(null, stringResource(R.string.logo_reset), onClick = { LogoImage.clear(context) })
            }
        }
        GroupLabel(stringResource(R.string.language_title))
        GroupCard {
            ListRow(
                null, stringResource(R.string.language_title), first = true, onClick = { languageOpen = true },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.APP_LANGUAGE).testTag("language-row"),
            ) {
                RowValue(languageLabel(AppLanguage.English))
                RowChevron()
            }
        }
    }
}

/** Accent color: a row of color blocks, switch with a single tap; Circle the selected ones with a loop, check the box, and write its name below. */
@Composable
private fun AccentSwatches(selected: ThemeAccent, enabled: Boolean, onPick: (ThemeAccent) -> Unit) {
    val c = UltronProTheme.colors
    val dark = c.isDark
    Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.ACCENT_COLOR).alpha(if (enabled) 1f else 0.4f)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ThemeAccent.entries.forEach { a ->
                val on = a == selected
                val label = accentLabel(a)
                // The color block is drawn according to the current shade, matching what you see after selection
                Box(
                    Modifier.size(36.dp)
                        .then(if (on) Modifier.border(2.dp, c.ink, CircleShape).padding(4.dp) else Modifier)
                        .clip(CircleShape).background(accentTone(a, dark).first)
                        .selectable(on, enabled = enabled, role = Role.RadioButton, onClick = { onPick(a) })
                        .semantics { contentDescription = label }
                        .testTag("accent-${a.name.lowercase()}"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (on) Icon(UltronProIcons.Check, null, Modifier.size(16.dp), tint = Color.White)
                }
            }
        }
        val name = accentLabel(selected)
        Text(
            if (selected == ThemeAccent.Blue) "$name · ${stringResource(R.string.accent_default)}" else name,
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            style = UltronProType.Caption, color = c.ink3,
        )
    }
}

/** Language and Appearance › Language: Each language uses its own wording; below is what it is called in the current interface language; If you choose, change immediately. */
@Composable
private fun LanguagePickScreen(language: AppLanguage, onLanguage: (AppLanguage) -> Unit, onBack: () -> Unit) {
    val ui = uiLocale()
    PageScaffold(stringResource(R.string.language_title), onBack) {
        GroupCard {
            Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.APP_LANGUAGE)) {
                filterLanguages("").forEachIndexed { i, l ->
                    RadioRow(
                        languageLabel(l), selected = l == language, first = i == 0,
                        subtitle = languageHint(l, ui),
                        onClick = { if (l != language) onLanguage(l) },
                    )
                }
            }
        }
    }
}

/** What is a language called in the current interface language (Arabic, Japanese...); Do not write when the interface is in the same language. */
internal fun languageHint(l: AppLanguage, ui: Locale): String? {
    val tag = l.tag ?: return null
    val loc = Locale.forLanguageTag(tag)
    if (loc.language == ui.language) return null
    return loc.getDisplayName(ui).replaceFirstChar { it.titlecase(ui) }
}

/** Language names: Each language always uses its own spelling (Japanese, Español...), and the "follow system" is written according to the current language. */
@Composable
fun languageLabel(l: AppLanguage): String = stringResource(
    when (l) {
        AppLanguage.System -> R.string.language_system
        AppLanguage.SimplifiedChinese -> R.string.language_simplified_chinese
        AppLanguage.TraditionalChinese -> R.string.language_traditional_chinese
        AppLanguage.Uyghur -> R.string.language_uyghur
        AppLanguage.UyghurLatin -> R.string.language_uyghur_latin
        AppLanguage.Arabic -> R.string.language_arabic
        AppLanguage.Persian -> R.string.language_persian
        AppLanguage.English -> R.string.language_english
        AppLanguage.Japanese -> R.string.language_japanese
        AppLanguage.Korean -> R.string.language_korean
        AppLanguage.Spanish -> R.string.language_spanish
        AppLanguage.Portuguese -> R.string.language_portuguese
        AppLanguage.Russian -> R.string.language_russian
        AppLanguage.Indonesian -> R.string.language_indonesian
        AppLanguage.Turkish -> R.string.language_turkish
        AppLanguage.Vietnamese -> R.string.language_vietnamese
    },
)

// ---------- Privacy and Data ----------
