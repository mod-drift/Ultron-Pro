package com.wangzan101.ultronpro.miniapp.ui

import androidx.compose.foundation.background
import com.wangzan101.ultronpro.ui.components.UltronProSheet
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.miniapp.Suggestion
import com.wangzan101.ultronpro.ui.components.BarIconButton
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.TopBar
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/**
 * An item in the menu of the mini application page. Version, data source, change record, export, put on desktop, pin to capsule, delete (Design Draft §8.1)
 * The subsequent tasks are added to the menu list of [com.wangzan101.ultronpro.miniapp.MiniAppActivity] respectively; if there is no item, it will not be displayed ⋯.
 * When [destructive] is true (delete) text and icons are in error red.
 */
data class MiniAppMenuItem(
    val label: String,
    val icon: ImageVector,
    val tag: String,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Outer frame of small application page (design draft) §8.1、§11.5: The top bar is the name, "Question." UltronProThe blogger says that the government is not a party to the law.
 * The proposed improvements are to be seen in the context of a ULTRON-PRO proposal:... with "good" "no"; the following is the page.
 */
@Composable
fun MiniAppScaffold(
    title: String,
    suggestion: Suggestion?,
    menu: List<MiniAppMenuItem>,
    onBack: () -> Unit,
    onAsk: () -> Unit,
    onEdit: () -> Unit,
    onAccept: (Suggestion) -> Unit,
    onDismiss: (Suggestion) -> Unit,
    content: @Composable () -> Unit,
) {
    val c = UltronProTheme.colors
    Column(Modifier.fillMaxSize().background(c.bg)) {
        TopBar(
            title = title,
            left = UltronProIcons.Back,
            onLeft = onBack,
            leftLabel = stringResource(R.string.back),
            right = {
                BarIconButton(UltronProIcons.Message, stringResource(R.string.miniapp_ask_ultronpro), onAsk)
                BarIconButton(UltronProIcons.Edit, stringResource(R.string.miniapp_edit), onEdit)
                if (menu.isNotEmpty()) MoreMenu(menu)
            },
        )
        if (suggestion != null) SuggestionStrip(suggestion, onAccept, onDismiss)
        Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding()) { content() }
    }
}

@Composable
private fun SuggestionStrip(s: Suggestion, onAccept: (Suggestion) -> Unit, onDismiss: (Suggestion) -> Unit) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().background(c.accentSoft).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).testTag("miniapp-suggestion"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.miniapp_suggestion, s.text), Modifier.weight(1f), style = UltronProType.Caption, color = c.ink, maxLines = 3)
        UltronProButton(stringResource(R.string.miniapp_suggestion_no), { onDismiss(s) }, kind = ButtonKind.Text, size = ButtonSize.Small)
        UltronProButton(stringResource(R.string.miniapp_suggestion_yes), { onAccept(s) }, size = ButtonSize.Small)
    }
}

@Composable
private fun MoreMenu(items: List<MiniAppMenuItem>) {
    var open by remember { mutableStateOf(false) }
    Box {
        BarIconButton(UltronProIcons.More, stringResource(R.string.more), { open = true })
        DropdownMenu(open, { open = false }) {
            items.forEach { item ->
                val tint = if (item.destructive) UltronProTheme.colors.bad else UltronProTheme.colors.ink
                DropdownMenuItem(
                    text = { Text(item.label, style = UltronProType.Body, color = tint) },
                    onClick = { open = false; item.onClick() },
                    leadingIcon = { Icon(item.icon, null, Modifier.size(UltronProSize.Icon), tint = tint) },
                    modifier = Modifier.testTag(item.tag),
                )
            }
        }
    }
}

/**
 * The bottom panel shared by the management pages (data source, version, change record): a row of titles at the top, the content below slides up and down in the panel, and the title does not move.
 * [tag] is the test tag for the panel content.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MiniAppSheet(title: String, tag: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = UltronProTheme.colors
    UltronProSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag(tag)) {
            Text(title, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = UltronProType.Title, color = c.ink)
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)
        }
    }
}
