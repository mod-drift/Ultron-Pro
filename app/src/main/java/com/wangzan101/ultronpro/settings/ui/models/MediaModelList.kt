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
 * Shared list on the image and video model pages: For those with accepted service providers who can do this, each person forms a group, and models within the group are directly selected.
 * The last line is filled in with the model name outside the list; The selected line to the right is "Trial Drawing / Trial Generation," and the result is written on this button, with the reason for failure written below that line.
 */
internal class MediaGroup(
    val id: String,
    val name: String,
    /** Directly listed models; If the selected model is not inside, the caller will add it. */
    val models: List<String>,
    /** Example of hand-filled one-line. */
    val example: String,
    /** Services previously added separately on picture/video pages: Leave a line under the group for deletion. */
    val onDelete: (() -> Unit)? = null,
)

/** Words on the button: not during the test, during the test. */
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
    /** If you haven't tried it, write a sentence below the selected line (Video: Accounting fees, how many minutes does it take). */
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

/** Select the "Try" button to the right of that line: the result will be written on the button. [stoppable] When trying it, you can still tap (stop). */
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
 * At the bottom of the page: when a company that can do something but hasn't taken a contract, first list the few "can do it, haven't taken yet" first, and always end with a line saying "Add service provider" (open the directory and filter by this item).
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
