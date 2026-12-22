package com.wangzan101.ultronpro.proactive.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.proactive.LazyPage
import com.wangzan101.ultronpro.proactive.card
import com.wangzan101.ultronpro.ui.components.AppIcon
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.SearchField
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/**
 * Read notifications › Read which App: to search on, and "Read" below the "other App" groups, ticking the App icons, names and circles for each line.
 * The list is set when the group is clicked into this page: Click on a row to only switch the check. The row will stay in place (click back immediately if you make a mistake), and it will be re-grouped next time you come in.
 * The name "Read" is "All Cancel" to the right, only the group (research is the only one that can be searched); a group cancelled at a time will delete what it has learned, and ask first.
 * The other App is not selected: all the Apps are ticked, all the notifications are sent to the model, and no one really wants to do this.
 * [apps] is an optional App (package name → name). It is null before it is read out. The list is not drawn to avoid flashing the package name on the screen.
 */
@Composable
internal fun ProactiveAppsScreen(
    apps: List<Pair<String, String>>?,
    allowed: Set<String>,
    /** The user has not changed the automatic selection when it is opened, and says, "Reading" */
    auto: Boolean,
    /** The list cannot be read / the changes are not saved: say this at the top of the page. */
    unreadable: Boolean,
    unsaved: Boolean,
    onReading: (String, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var search by rememberSaveable { mutableStateOf("") }
    // Grouping by List when in; then ticking and canceling
    val reading = rememberSaveable { ArrayList(allowed) }.toSet()
    var confirmOff by remember { mutableStateOf<List<String>?>(null) }
    val state = rememberLazyListState()

    val shown = apps.orEmpty().filter { (pkg, name) -> search.isBlank() || name.contains(search, true) || pkg.contains(search, true) }
        .sortedBy { it.second.lowercase() }
    val inReading = shown.filter { it.first in reading }
    val others = shown.filter { it.first !in reading }
    val readingTitle = stringResource(R.string.proactive_apps_reading, inReading.size)
    val othersTitle = stringResource(R.string.proactive_apps_others, others.size)
    val noneLabel = stringResource(R.string.proactive_apps_none)
    val searchHint = stringResource(R.string.proactive_apps_search)
    val unreadableNote = stringResource(R.string.proactive_apps_unreadable)
    val unsavedNote = stringResource(R.string.proactive_apps_unsaved)
    val autoNote = stringResource(R.string.proactive_apps_auto_note)

    LazyPage(stringResource(R.string.proactive_apps_title), onBack, state) {
        item(key = "search", contentType = 3) {
            SearchField(search, { search = it }, searchHint, Modifier.padding(bottom = 4.dp).testTag("proactive-search"))
        }
        if (unreadable) item(key = "unreadable") { FooterNote(unreadableNote) }
        if (unsaved) item(key = "unsaved") { FooterNote(unsavedNote) }
        if (apps == null) return@LazyPage
        section("reading", readingTitle, inReading,
            action = noneLabel.takeIf { inReading.any { it.first in allowed } },
            onAction = { confirmOff = inReading.map { it.first }.filter { it in allowed } },
            allowed = allowed, onReading = onReading,
        )
        if (auto && inReading.isNotEmpty() && search.isBlank()) item(key = "auto") { FooterNote(autoNote) }
        section("others", othersTitle, others, action = null, onAction = {}, allowed = allowed, onReading = onReading)
    }

    confirmOff?.let { pkgs ->
        UltronProDialog(
            onDismissRequest = { confirmOff = null },
            title = { Text(pluralStringResource(R.plurals.proactive_apps_none_q, pkgs.size, pkgs.size)) },
            text = { Text(stringResource(R.string.proactive_apps_none_body)) },
            confirmButton = {
                TextButton({ pkgs.forEach { onReading(it, false) }; confirmOff = null }, Modifier.testTag("proactive-apps-none-confirm")) {
                    Text(stringResource(R.string.proactive_apps_none), color = UltronProTheme.colors.bad)
                }
            },
            dismissButton = { TextButton({ confirmOff = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** A group: group name (the right side is the operation of this group) and each App in a card; if there is no one, the entire group will not be displayed. */
private fun androidx.compose.foundation.lazy.LazyListScope.section(
    id: String, title: String, rows: List<Pair<String, String>>,
    action: String?, onAction: () -> Unit,
    allowed: Set<String>, onReading: (String, Boolean) -> Unit,
) {
    if (rows.isEmpty()) return
    item(key = "label:$id", contentType = 2) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).padding(vertical = 8.dp), style = UltronProType.Label, color = UltronProTheme.colors.ink3)
            if (action != null) {
                Text(
                    action,
                    Modifier.clickable(role = Role.Button, onClick = onAction).padding(horizontal = 4.dp, vertical = 8.dp).testTag("proactive-apps-$id-action"),
                    style = UltronProType.Label, color = UltronProTheme.colors.ink,
                )
            }
        }
    }
    card(id) {
        rows.forEach { (pkg, name) ->
            row(pkg) { first -> AppPickRow(pkg, name, pkg in allowed, first) { onReading(pkg, it) } }
        }
    }
}

/** An App: icon, name, circle check; click on the entire row to switch. */
@Composable
private fun AppPickRow(pkg: String, name: String, on: Boolean, first: Boolean, onChange: (Boolean) -> Unit) {
    val c = UltronProTheme.colors
    val hairStart = with(LocalDensity.current) { 60.dp.toPx() }
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (!first) drawLine(c.hair, Offset(hairStart, 0f), Offset(size.width, 0f), strokeWidth = 1f) }
            .clickable(role = Role.Checkbox) { onChange(!on) }
            .semantics { selected = on }
            .heightIn(min = UltronProSize.RowMin)
            .padding(horizontal = 16.dp)
            .testTag("proactive-app-$pkg"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(pkg)
        Spacer(Modifier.width(14.dp))
        Text(name, Modifier.weight(1f).padding(vertical = 11.dp), style = UltronProType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        CheckCircle(on)
    }
}

/** Multi-selected circles: If selected, it will be a solid black background with a white check mark, if not selected, it will be an open circle. */
@Composable
private fun CheckCircle(on: Boolean) {
    val c = UltronProTheme.colors
    if (on) {
        Box(Modifier.size(24.dp).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
            Icon(UltronProIcons.Check, null, Modifier.size(15.dp), tint = c.surface)
        }
    } else {
        Box(Modifier.size(24.dp).border(1.8.dp, c.ink3.copy(alpha = 0.5f), CircleShape))
    }
}
