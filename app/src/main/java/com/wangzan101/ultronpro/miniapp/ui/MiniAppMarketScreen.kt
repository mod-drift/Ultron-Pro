package com.wangzan101.ultronpro.miniapp.ui

import android.text.format.Formatter
import com.wangzan101.ultronpro.ui.components.ErrorNote
import com.wangzan101.ultronpro.ui.components.LoadingNote
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.miniapp.AppOrigin
import com.wangzan101.ultronpro.miniapp.MarketApp
import com.wangzan101.ultronpro.miniapp.MiniAppImportActivity
import com.wangzan101.ultronpro.miniapp.MiniAppMarket
import com.wangzan101.ultronpro.miniapp.MiniAppTransfer
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.EmptyNote
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.UltronProTextField
import com.wangzan101.ultronpro.ui.components.RowActions
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.SubPage
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Small application page in the main interface: list page ([MiniAppsScreen]) plus "Import" (select a .ultronproapp file) and "Directory" ([MiniAppMarketScreen]),
 * In both cases, the import page is first introduced for people to see.
 */
@Composable
fun MiniAppsPage(onBack: () -> Unit, onNew: () -> Unit) {
    val context = LocalContext.current
    var market by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { MiniAppImportActivity.openUri(context, it) }
    }
    if (market) {
        BackHandler { market = false }
        MiniAppMarketScreen(onBack = { market = false })
        return
    }
    MiniAppsScreen(
        onBack = onBack,
        onNew = onNew,
        extraActions = listOf(
            // The file manager gives various types of .ultronproapp (zip, octet-stream, empty), so it is not filtered by type.
            MiniAppsAction(stringResource(R.string.miniapp_import), UltronProIcons.Download, "miniapps-import") { pick.launch("*/*") },
            MiniAppsAction(stringResource(R.string.miniapp_directory), UltronProIcons.Lines, "miniapps-directory") { market = true },
        ),
    )
}

/**
 * Mini App Directory (Design Draft §12.3): The mini apps listed in miniapps/index.json in the public GitHub repository filled in the settings.
 * "Get" only downloads and checks the size and summary, then hands it to the import page, never installs it directly. If the warehouse does not fill it up, ask someone to fill it in first.
 */
@Composable
internal fun MiniAppMarketScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val market = remember { MiniAppMarket() }
    // null: The setting has not been read yet
    var repo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { repo = withContext(Dispatchers.IO) { MiniAppMarket.repo(context) } }
    var editing by rememberSaveable { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var fetching by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    SubPage(stringResource(R.string.miniapp_market_title), onBack) {
        val current = repo
        GroupLabel(stringResource(R.string.miniapp_market_repo))
        GroupCard {
            ListRow(null, current?.ifEmpty { stringResource(R.string.miniapp_market_repo_none) } ?: "", first = true, onClick = { editing = true }) {
                RowChevron()
            }
        }
        when {
            current == null -> LoadingNote()
            current.isEmpty() -> {
                EmptyNote(stringResource(R.string.miniapp_market_no_repo))
                RowActions { UltronProButton(stringResource(R.string.miniapp_market_set_repo), { editing = true }, size = ButtonSize.Small) }
            }
            else -> {
                val index = key(current, refresh) { load { market.list(current) } }
                GroupLabel(stringResource(R.string.miniapp_market_apps))
                GroupCard {
                    when {
                        index.error != null -> ErrorNote(stringResource(R.string.miniapp_market_failed), onRetry = { refresh++ })
                        index.value == null -> LoadingNote()
                        index.value.isEmpty() -> EmptyNote(stringResource(R.string.miniapp_market_empty))
                        else -> index.value.forEachIndexed { i, app ->
                            ListRow(
                                null, app.title, app.description.ifBlank { null }, first = i == 0,
                                detail = Formatter.formatShortFileSize(context, app.bytes),
                            ) {
                                UltronProButton(
                                    stringResource(R.string.miniapp_market_get),
                                    {
                                        fetching = app.name
                                        problem = null
                                        scope.launch {
                                            get(context, market, current, app)?.let { problem = it }
                                            fetching = null
                                        }
                                    },
                                    Modifier.testTag("miniapp-market-get-${app.name}"),
                                    size = ButtonSize.Small,
                                    enabled = fetching == null,
                                )
                            }
                        }
                    }
                }
                problem?.let { FooterNote(it, color = UltronProTheme.colors.bad) }
                FooterNote(stringResource(R.string.miniapp_market_note))
            }
        }
    }
    if (editing) {
        MiniAppRepoDialog(repo.orEmpty(), onDismiss = { editing = false }) { value ->
            editing = false
            repo = value
            scope.launch(Dispatchers.IO) { MiniAppMarket.setRepo(context, value) }
        }
    }
}

/** After downloading and checking, hand it over to the import page; if it fails, it will be returned to the reason for viewing. */
private suspend fun get(context: android.content.Context, market: MiniAppMarket, repo: String, app: MarketApp): String? = try {
    val bytes = withContext(Dispatchers.IO) { market.download(repo, app) }
    MiniAppImportActivity.openHanded(context, MiniAppTransfer.handoff(bytes, AppOrigin.Directory))
    null
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    context.getString(R.string.miniapp_market_download_failed)
}

private class Load<T>(val value: T? = null, val error: Exception? = null)

@Composable
private fun <T> load(fetch: () -> T): Load<T> = produceState(Load<T>()) {
    value = try {
        Load(value = withContext(Dispatchers.IO) { fetch() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Other people's warehouses may give you anything (OkHttp, various exceptions thrown by decoding). They should always be treated as unread and cannot be allowed to crash out of produceState.
        Load(error = e)
    }
}.value

/** Fill in the directory repository: owner/repository. If it is not compliant, it cannot be saved; clearing it means the directory is not used. */
@Composable
private fun MiniAppRepoDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(initial) }
    val trimmed = value.trim()
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.miniapp_market_repo)) },
        text = {
            UltronProTextField(
                value, { value = it }, Modifier.fillMaxWidth().testTag("miniapp-repo-field"), singleLine = true,
                label = { Text("GitHub") }, placeholder = { Text("owner/repository") },
                supportingText = { Text(stringResource(R.string.miniapp_market_repo_hint)) },
            )
        },
        confirmButton = {
            TextButton({ onSave(trimmed) }, enabled = trimmed.isEmpty() || MiniAppMarket.validRepo(trimmed)) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
