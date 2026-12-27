package com.wangzan101.ultronpro.backup.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.backup.StorageEntry
import com.wangzan101.ultronpro.backup.StorageItem
import com.wangzan101.ultronpro.backup.StorageUsage
import com.wangzan101.ultronpro.browser.UserBrowser
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.SandboxUsageReader
import com.wangzan101.ultronpro.cap.sandbox.WorkspaceConversation
import com.wangzan101.ultronpro.cap.sandbox.WorkspaceProject
import com.wangzan101.ultronpro.chat.WorkspaceResolver
import com.wangzan101.ultronpro.settings.ui.SandboxCopy
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.record.DetailedTraces
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Storage usage: sum by directory, counted once by IO thread when entering the page. Items with cleanup actions (dialogue workspace, screenshots, webpage data)
 * You can clean it directly and measure again after cleaning; The rest only display size.
 */
@Composable
fun StorageSection() {
    val context = LocalContext.current
    val app = context.applicationContext as UltronProApp
    val scope = rememberCoroutineScope()
    val workspaces = remember {
        SandboxUsageReader(
            SandboxDirs(context),
            { app.conversations.list(includeArchived = true).map { WorkspaceConversation(it.id, it.title, it.projectId) } },
            { app.taskState.activeConversations.value },
            { app.projects.projects.value.map { WorkspaceProject(it.id, it.name) } },
            WorkspaceResolver.resolver(context),
        )
    }
    var entries by remember { mutableStateOf<List<StorageEntry>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<StorageItem?>(null) }
    LaunchedEffect(reload) {
        entries = withContext(Dispatchers.IO) { StorageUsage.measure(StorageUsage.dirs(context), StorageUsage.roots(context)) }
    }

    fun clear(item: StorageItem) {
        scope.launch {
            entries = null
            runCatching {
                when (item) {
                    StorageItem.WORKSPACES -> workspaces.clearAll()
                    StorageItem.RUNS -> withContext(Dispatchers.IO) { (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).runRecords.clearScreens() }
                    StorageItem.WEBVIEW -> UserBrowser.of(context).clearBrowsingData(history = false, siteData = true, cache = true)
                    else -> Unit
                }
            }
            reload++
        }
    }

    GroupLabel(stringResource(R.string.storage_label))
    val list = entries
    // Total is full occupancy; Only a few items with content and understanding are listed (see StorageUsage.shown).
    GroupCard(note = list?.let { stringResource(R.string.storage_total, SandboxCopy.size(it.sumOf { e -> e.bytes })) }) {
        if (list == null) {
            ListRow(null, stringResource(R.string.storage_measuring), first = true) { }
        } else {
            StorageUsage.shown(list, showTraces = DetailedTraces.supportedBuild).forEachIndexed { i, e ->
                val action = clearAction(e.item)
                ListRow(null, stringResource(titleOf(e.item)), first = i == 0) {
                    // Uppercase and lowercase are on the right, just like other settings pages; If you can clear it, add a button after the size
                    RowValue(SandboxCopy.size(e.bytes))
                    if (action != null) {
                        TextButton({ confirm = e.item }) { Text(stringResource(action), style = UltronProType.Caption, color = UltronProTheme.colors.ink) }
                    }
                }
            }
        }
    }

    confirm?.let { item ->
        val (title, body) = confirmCopy(item)
        UltronProDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = {
                TextButton({ confirm = null; clear(item) }) { Text(stringResource(R.string.sandbox_usage_clear), color = UltronProTheme.colors.bad) }
            },
            dismissButton = { TextButton({ confirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun titleOf(item: StorageItem): Int = when (item) {
    StorageItem.CONVERSATIONS -> R.string.storage_conversations
    StorageItem.RUNS -> R.string.storage_runs
    StorageItem.WORKSPACES -> R.string.storage_workspaces
    StorageItem.SANDBOX -> R.string.storage_sandbox
    StorageItem.VOICE_PACKS -> R.string.storage_voice_packs
    StorageItem.MINI_APPS -> R.string.storage_mini_apps
    StorageItem.WEBVIEW -> R.string.storage_webview
    StorageItem.TRACES -> R.string.storage_traces
    StorageItem.CACHE, StorageItem.OTHER -> R.string.storage_other
}

/** Items with ready-made cleanup actions are given button text; If not, return null, only display the size. */
private fun clearAction(item: StorageItem): Int? = when (item) {
    StorageItem.WORKSPACES, StorageItem.WEBVIEW -> R.string.sandbox_usage_clear
    StorageItem.RUNS -> R.string.storage_clear_screens
    else -> null
}

private fun confirmCopy(item: StorageItem): Pair<Int, Int> = when (item) {
    StorageItem.WORKSPACES -> R.string.sandbox_usage_clear_all_title to R.string.sandbox_usage_clear_all_body
    StorageItem.RUNS -> R.string.storage_clear_screens_title to R.string.storage_clear_screens_body
    else -> R.string.storage_clear_web_title to R.string.storage_clear_web_body
}
