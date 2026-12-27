package com.wangzan101.ultronpro.about.ui

import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.wangzan101.ultronpro.ui.components.ButtonSize
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.about.ApkDownloadState
import com.wangzan101.ultronpro.about.ApkRejected
import com.wangzan101.ultronpro.about.DownloadPhase
import com.wangzan101.ultronpro.about.ReleaseInfo
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.settings.ui.models.refresh

@Composable
internal fun UpdateDownloadControls(release: ReleaseInfo) {
    val context = LocalContext.current
    val app = context.applicationContext as UltronProApp
    val updater = app.apkUpdater
    val scope = rememberCoroutineScope()
    var state by remember(release.apkUrl) { mutableStateOf(ApkDownloadState()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApkRejected) {
                app.automaticUpdates.dismiss(release)
                error = when (e.reason) {
                    ApkRejected.Reason.Corrupt -> R.string.about_update_bad_file
                    ApkRejected.Reason.NotNewer -> R.string.about_update_not_newer
                    ApkRejected.Reason.Signer -> R.string.about_update_bad_signer
                }
            } catch (_: Exception) {
                error = R.string.about_update_error
            } finally {
                busy = false
                refresh++
            }
        }
    }

    fun install() = run {
        val intent = withContext(Dispatchers.IO) { updater.installIntent(release) }
        context.startActivity(intent)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) install()
    }

    LaunchedEffect(release.apkUrl, refresh) {
        try {
            do {
                state = withContext(Dispatchers.IO) { updater.state(release) }
                if (state.phase !in listOf(DownloadPhase.Downloading, DownloadPhase.Paused)) break
                delay(1000)
            } while (true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = R.string.about_update_error
        }
    }

    val autoOn by app.automaticUpdates.enabled.collectAsState()
    // Once you delete this version of the download, you won't download it yourself again, and won't say 'Connect to Wi-Fi and it will download automatically'
    val autoOnWifi = remember(autoOn, state, refresh) { app.automaticUpdates.willFetch(release) }
    UpdateDownloadActions(state, busy, error, size = release.apkSize, autoOnWifi = autoOnWifi,
        onDownload = { run { withContext(Dispatchers.IO) { updater.download(release) } } },
        onCancel = {
            run {
                withContext(Dispatchers.IO) { updater.cancel() }
                app.automaticUpdates.dismiss(release)
            }
        },
        onInstall = {
            if (context.packageManager.canRequestPackageInstalls()) install()
            else run {
                permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            }
        },
    )
}

@Composable
internal fun UpdateDownloadActions(
    state: ApkDownloadState,
    busy: Boolean,
    /** Instructions for the last operation that failed; Display installation prompts when empty. */
    error: Int?,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    /** Installation package size (in bytes), written under "Download Update"; If you don't know, then don't write about it. */
    size: Long? = null,
    /** Automatic updates on: Before the update is off, it prompts Wi-Fi to shut down automatically. */
    autoOnWifi: Boolean = false,
) {
    val context = LocalContext.current
    val downloading = state.phase == DownloadPhase.Downloading
    val active = downloading || state.phase == DownloadPhase.Paused
    if (downloading && !busy) {
        DownloadProgress(state.percent)
    } else {
        val text = when {
            busy -> stringResource(R.string.about_update_working)
            state.phase == DownloadPhase.Ready -> stringResource(R.string.about_update_install)
            state.phase == DownloadPhase.Paused || state.phase == DownloadPhase.Failed -> stringResource(R.string.about_update_retry)
            size != null && size > 0 -> stringResource(R.string.about_update_download_size, Formatter.formatShortFileSize(context, size))
            else -> stringResource(R.string.about_update_download_in_app)
        }
        UltronProButton(text, if (state.phase == DownloadPhase.Ready) onInstall else onDownload,
            Modifier.fillMaxWidth().padding(top = 14.dp), enabled = !busy)
    }
    // You can delete it halfway through (a line of gray text, not competing with progress); Once installed, all that's left are 'Install updates' and pop-ups like 'We'll talk later'.
    if (active) {
        Text(
            stringResource(R.string.about_update_cancel),
            Modifier.fillMaxWidth().padding(top = 6.dp).clip(UltronProShapes.Tile)
                .clickable(enabled = !busy, role = Role.Button, onClick = onCancel).padding(vertical = 8.dp),
            style = UltronProType.Caption, color = UltronProTheme.colors.ink3, textAlign = TextAlign.Center,
        )
    }
    val note = error ?: when {
        state.phase == DownloadPhase.Failed -> R.string.about_update_error
        state.phase == DownloadPhase.Idle && autoOnWifi -> R.string.about_update_wifi_hint
        state.phase == DownloadPhase.Ready -> R.string.about_update_install_hint
        else -> null
    }
    note?.let {
        Text(stringResource(it), Modifier.fillMaxWidth().padding(top = 8.dp), style = UltronProType.Caption,
            color = UltronProTheme.colors.ink3, textAlign = TextAlign.Center)
    }
}

/** Downloading: The button itself acts as a progress bar, with a light gray background where a darker gray section extends to the right. */
@Composable
private fun DownloadProgress(percent: Int?) {
    val c = UltronProTheme.colors
    val shape = ButtonSize.Large.shape
    Box(
        Modifier.padding(top = 14.dp).fillMaxWidth().height(ButtonSize.Large.height).clip(shape).background(c.fill, shape)
            .testTag("update-progress"),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(((percent ?: 0) / 100f).coerceIn(0f, 1f))
            .background(c.ink.copy(alpha = 0.10f)))
        Text(
            percent?.let { stringResource(R.string.about_update_progress, it) } ?: stringResource(R.string.about_update_downloading),
            style = ButtonSize.Large.text, color = c.ink,
        )
    }
}
