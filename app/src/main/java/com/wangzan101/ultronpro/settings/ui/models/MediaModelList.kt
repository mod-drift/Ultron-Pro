package com.wangzan101.ultronpro.settings.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.Ability
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.InputRow
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.RadioRow
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme

/**
 * List shared by picture and video model pages: Those who can do this among the received service providers are grouped together, and the models in the group can be selected directly.
 * Model name outside the last line of manual fill list;The selected line on the right is "Try the painting." / "Try to create.",It's written on this button.,The reason for failure is written down in that line.
 */
internal class MediaGroup(
    val id: String,
    val name: String,
    /** Models listed directly; if the selected model is not in it, it will be filled in by the caller. */
    val models: List<String>,
    /** Example of hand-filling a line. */
    val example: String,
    /** The service previously added separately on the picture/video page: leave a line under the group and delete it. */
    val onDelete: (() -> Unit)? = null,
)

/** The words on the button: when not trying, when trying. */
internal class MediaTryCopy(val idle: String, val running: String, val deleteService: String)

@Composable
internal fun MediaModelGroups(
    groups: List<MediaGroup>,
    selectedGroup: String?,
    selectedModel: String?,
    onPick: (MediaGroup, String) -> Unit,
    test: MediaTest,
    onTest: () -> Unit,
    copy: MediaTryCopy,
    /** If you haven’t tried it yet, write a sentence below the selected line (Video: Accounting fees, how many minutes it will take). */
    idleNote: String? = null,
) {
    groups.forEach { g ->
        GroupLabel(g.name)
        GroupCard {
            val shown = g.models + listOfNotNull(selectedModel?.takeIf { g.id == selectedGroup && it.isNotBlank() && it !in g.models })
            shown.forEachIndexed { i, m ->
                val on = g.id == selectedGroup && m == selectedModel
                val below = when {
                    !on -> null
                    test is MediaTest.Failed -> test.reason to true
                    test == MediaTest.Idle && idleNote != null -> idleNote to false
                    else -> null
                }
                RadioRow(
                    m, selected = on, first = i == 0, onClick = { onPick(g, m) },
                    below = below?.let { (text, bad) ->
                        { Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = if (bad) UltronProTheme.colors.bad else UltronProTheme.colors.ink3) }
                    },
                    modifier = Modifier.testTag("media-model-$m"),
                ) { if (on) MediaTryPill(test, copy.idle, copy.running, onTest) }
            }
            var name by rememberSaveable(g.id) { mutableStateOf("") }
            InputRow(ModelsCopy.MODEL_NAME, name, { name = it }, g.example, first = shown.isEmpty(),
                modifier = Modifier.testTag("media-manual-${g.id}")) {
                Text(
                    ModelsCopy.USE,
                    Modifier.clickable(enabled = name.isNotBlank()) { onPick(g, name.trim()); name = "" }.testTag("media-manual-use-${g.id}"),
                    color = if (name.isNotBlank()) UltronProTheme.colors.accent else UltronProTheme.colors.ink3, fontSize = 15.sp,
                )
            }
            g.onDelete?.let { delete ->
                ListRow(UltronProIcons.Trash, copy.deleteService, titleColor = UltronProTheme.colors.bad, tone = TileTone.Bad, onClick = delete)
            }
        }
    }
}

/** Select the "tried" on the right of the row: The result is written on the button. [stoppable] is still lit (stopping) when trying. */
@Composable
internal fun MediaTryPill(test: MediaTest, idle: String, running: String, onTest: () -> Unit, stoppable: Boolean = false, tag: String = "media-try") {
    val c = UltronProTheme.colors
    val (bg, fg) = when (test) {
        MediaTest.Ok -> c.ok.copy(alpha = 0.12f) to c.ok
        is MediaTest.Failed -> c.bad.copy(alpha = 0.12f) to c.bad
        else -> c.fill to c.ink
    }
    Row(
        Modifier.clip(RoundedCornerShape(15.dp)).background(bg)
            .clickable(enabled = stoppable || test != MediaTest.Running, onClick = onTest)
            .padding(horizontal = 12.dp, vertical = 6.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (test == MediaTest.Running) CircularProgressIndicator(Modifier.size(12.dp), color = c.ink2, strokeWidth = 1.5.dp)
        Text(
            when (test) {
                MediaTest.Idle -> idle
                MediaTest.Running -> running
                MediaTest.Ok -> tr(R.string.media_test_ok)
                is MediaTest.Failed -> tr(R.string.media_test_failed)
            },
            fontSize = 13.5.sp, color = fg, maxLines = 1,
        )
    }
}

/**
 * At the bottom of the page: a family that does nothing without a "can do it, not answer it" starts with a line "add service provider" (opens the directory, sifts the matter).
 */
@Composable
internal fun MediaAddProvider(
    ability: Ability, filter: VendorFilter, providers: List<Provider>, noneConnected: Boolean, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
    ownKeyPage: (com.wangzan101.ultronpro.settings.Vendor) -> Boolean = { false },
) {
    if (noneConnected) {
        FooterNote(tr(if (ability == Ability.Image) R.string.image_none_connected else R.string.video_none_connected), Modifier.padding(top = 8.dp))
        UnconnectedVendors(ability, providers, onAsk, ownKeyPage)
    }
    GroupCard(Modifier.padding(top = 12.dp)) {
        ListRow(
            UltronProIcons.Plus, tr(R.string.models_add_provider), subtitle = tr(R.string.media_add_provider_sub, filterName(filter)), first = true,
            onClick = { onAsk(VendorDirectoryRequest.Ask(ability)) }, modifier = Modifier.testTag("media-add-provider"),
        ) { RowChevron() }
    }
}
