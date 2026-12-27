package com.wangzan101.ultronpro.settings.ui

import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.ultronpro.ui.components.SegmentedControl
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.prompt.PersonaPrompt
import com.wangzan101.ultronpro.core.prompt.PersonaStyle
import com.wangzan101.ultronpro.settings.PersonaStore
import com.wangzan101.ultronpro.settings.changesNothing
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.InputRow
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.RadioRow
import com.wangzan101.ultronpro.ui.components.keepsKeyboard
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.settings.ui.models.pick

/**
 * Settings › Personality. Page to the end, just like the current setup: options saved when clicked, salutation and commands saved when leaving the page (or the app reverted to the background).
 * Effective for all conversations starting from the next message. Before using it, the page displays all defaults; only the first change was a set (named "My Style") and set as active.
 * Only one set: stores stored multiple times before, leaving the rest in storage and not displayed.
 */
@Composable
fun PersonaScreen(store: PersonaStore, onBack: () -> Unit) {
    val c = UltronProTheme.colors
    val active = remember { store.personas.value.firstOrNull { it.id == store.activeId.value } }
    val context = LocalContext.current
    val myStyle = stringResource(R.string.persona_my_style)
    val saveFailed = stringResource(R.string.persona_save_failed)

    // Values on the page: Retrieved once when entering the page, then only changed on that page. Do not follow storage retakes: the first change will create a new set of IDs, and the IDs in use will change accordingly.
    // Retaking replaces these states, and when leaving, the saved value becomes the previous value
    var style by remember { mutableStateOf(active?.style ?: PersonaStyle.DEFAULT) }
    var prompt by remember { mutableStateOf(active?.prompt.orEmpty()) }
    var nickname by remember { mutableStateOf(active?.nickname.orEmpty()) }

    val tooLong = prompt.length > PersonaPrompt.MAX_PROMPT_CHARS
    val nicknameOk = PersonaPrompt.nicknameAccepted(nickname)
    // Save the value on the page: if the command is too long or the naming is incorrect, don't save the item (just keep the saved one as usual); the page will prompt it
    fun persist() {
        val cur = store.personas.value.firstOrNull { it.id == store.activeId.value }
        val p = if (tooLong) cur?.prompt.orEmpty() else prompt.trim()
        val n = if (nicknameOk) nickname.trim() else cur?.nickname.orEmpty()
        if (cur != null && cur.style == style && cur.prompt == p && cur.nickname == n) return
        if (cur == null && style == PersonaStyle.DEFAULT && p.isEmpty() && n.isEmpty()) return
        if (store.editActive(myStyle) { it.copy(style = style, prompt = p, nickname = n) }.isFailure) {
            Toast.makeText(context, saveFailed, Toast.LENGTH_SHORT).show()
        }
    }
    val latestPersist by rememberUpdatedState(::persist)
    // Save salutations and commands when leaving the page or backing to the background
    LifecycleResumeEffect(Unit) { onPauseOrDispose { latestPersist() } }

    PageScaffold(stringResource(R.string.persona_title), onBack) {
        // Name: ULTRON-PRO's self-designation, which is simply ULTRON-PRO; Only accept characters that should be in the name; other prompts are prompted on the spot, not deleted quietly
        GroupCard(
            note = if (nicknameOk) stringResource(R.string.persona_nickname_about)
            else stringResource(R.string.persona_nickname_invalid, PersonaPrompt.MAX_NICKNAME),
            noteColor = if (nicknameOk) Color.Unspecified else c.bad,
        ) {
            InputRow(
                stringResource(R.string.persona_nickname), nickname, { nickname = it.replace('\n', ' ') },
                placeholder = PersonaPrompt.DEFAULT_NICKNAME, first = true, modifier = Modifier.testTag("persona-nickname"),
            )
        }

        GroupLabel(stringResource(R.string.persona_style_base))
        GroupCard {
            PersonaStyle.Base.entries.forEachIndexed { i, base ->
                RadioRow(
                    title = stringResource(baseLabel(base)), selected = style.base == base,
                    onClick = { style = style.copy(base = base); persist() },
                    note = stringResource(baseAbout(base)), first = i == 0,
                )
            }
        }

        // Three levels: Third gear on the spot, click and save
        GroupCard {
            levelOptions(style).forEachIndexed { i, o ->
                ListRow(null, stringResource(o.title), first = i == 0)
                SegmentedControl(
                    o.choices.map { stringResource(it) }, selected = o.selected,
                    onSelect = { style = o.pick(style, it); persist() },
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("persona-opt-${o.tag}"),
                )
            }
        }

        GroupLabel(stringResource(R.string.persona_prompt))
        // The card itself is the shape of the input box: inside is an input area without strokes (the same input line as the card), no longer wrapped in a right-angle box
        val nearLimit = prompt.length > PersonaPrompt.MAX_PROMPT_CHARS * 9 / 10
        val promptNote = listOfNotNull(
            if (tooLong) stringResource(R.string.persona_prompt_too_long, PersonaPrompt.MAX_PROMPT_CHARS)
            else if (nearLimit) stringResource(R.string.persona_counter, prompt.length) else null,
            stringResource(R.string.persona_applies_note),
        ).joinToString("\n")
        GroupCard(note = promptNote, noteColor = if (tooLong) c.bad else Color.Unspecified) {
            Box(Modifier.fillMaxWidth().heightIn(min = 132.dp).padding(horizontal = 16.dp, vertical = 14.dp)) {
                if (prompt.isEmpty()) Text(stringResource(R.string.persona_prompt_hint), style = UltronProType.Body, color = c.ink3)
                BasicTextField(
                    prompt, { prompt = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp).keepsKeyboard().testTag("persona-prompt"),
                    textStyle = UltronProType.Body.copy(color = c.ink, textDirection = TextDirection.Content),
                    cursorBrush = SolidColor(c.accent),
                )
            }
        }
    }
}

/** Set the value at the end of the "Personality" line on the homepage: default / when multiple sets are saved, use the name of the set / name of the basic style / adjusted. */
@Composable
internal fun personaSummaryValue(store: PersonaStore): String {
    val personas by store.personas.collectAsState()
    val activeId by store.activeId.collectAsState()
    val active = personas.firstOrNull { it.id == activeId }
    return when {
        active == null || active.changesNothing -> stringResource(R.string.persona_default)
        active.style.base != PersonaStyle.Base.Default -> stringResource(baseLabel(active.style.base))
        else -> stringResource(R.string.persona_adjusted)
    }
}

/** A three-tier option appears on the interface: title, (optional) a description, the name of the third-tier, which tier is currently selected, and the [[PersonaStyle] after selecting the i-th tier. */
private class StyleOption(
    val tag: String,
    val title: Int,
    val about: Int?,
    val choices: List<Int>,
    val selected: Int,
    val pick: (PersonaStyle, Int) -> PersonaStyle,
)

/** Three three-tier options: emojis, response length, and progress notes, all placed on a card. */
private fun levelOptions(style: PersonaStyle): List<StyleOption> {
    val levels = PersonaStyle.Level.entries
    val scale = listOf(R.string.persona_level_less, R.string.persona_level_default, R.string.persona_level_more)
    fun level(
        tag: String, title: Int, about: Int?, value: PersonaStyle.Level, labels: List<Int> = scale,
        set: (PersonaStyle, PersonaStyle.Level) -> PersonaStyle,
    ) = StyleOption(tag, title, about, labels, levels.indexOf(value)) { s, i -> set(s, levels[i]) }
    return listOf(
        level("emoji", R.string.persona_opt_emoji, null, style.emoji) { s, v -> s.copy(emoji = v) },
        level(
            "length", R.string.persona_opt_length, R.string.persona_opt_length_about, style.length,
            listOf(R.string.persona_length_less, R.string.persona_level_default, R.string.persona_length_more),
        ) { s, v -> s.copy(length = v) },
        level(
            "progress", R.string.persona_opt_progress, R.string.persona_opt_progress_about, style.progress,
            listOf(R.string.persona_progress_less, R.string.persona_level_default, R.string.persona_progress_more),
        ) { s, v -> s.copy(progress = v) },
    )
}

private fun baseLabel(base: PersonaStyle.Base): Int = when (base) {
    PersonaStyle.Base.Default -> R.string.persona_level_default
    PersonaStyle.Base.Crisp -> R.string.persona_base_crisp
    PersonaStyle.Base.Warm -> R.string.persona_base_warm
    PersonaStyle.Base.Playful -> R.string.persona_base_playful
}

/** For each basic style, the explanation below is written according to the sentence actually received by the model in style.md. */
private fun baseAbout(base: PersonaStyle.Base): Int = when (base) {
    PersonaStyle.Base.Default -> R.string.persona_default_sub
    PersonaStyle.Base.Crisp -> R.string.persona_base_crisp_sub
    PersonaStyle.Base.Warm -> R.string.persona_base_warm_sub
    PersonaStyle.Base.Playful -> R.string.persona_base_playful_sub
}
