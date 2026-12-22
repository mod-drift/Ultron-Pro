package com.wangzan101.ultronpro.backup.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.backup.BackupEngine
import com.wangzan101.ultronpro.backup.BackupException
import com.wangzan101.ultronpro.backup.BackupFromNewerAppException
import com.wangzan101.ultronpro.backup.BackupImportMode
import com.wangzan101.ultronpro.backup.BackupManifest
import com.wangzan101.ultronpro.backup.BackupReplaceRequiredException
import com.wangzan101.ultronpro.backup.BackupTooLargeException
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.StateCard
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import java.io.ByteArrayInputStream
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.settings.ui.models.use

/**
 * Backup & data: export everything to a plain ZIP file, or restore from one.
 *
 * The ZIP is not encrypted on purpose: it is a simple file the user hands to the new install.
 * It contains all secrets in plaintext, so the screen warns to keep it private and delete it
 * after importing. Export only works while this install is still installed: only it holds
 * the KeyStore keys that can decrypt the data. After an import the app must restart, because
 * providers, chats and memory are loaded once at startup and cached in memory; the root shows
 * [BackupRestoredDialog] from the moment an import succeeds until the app is closed.
 */
@Composable
fun BackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { BackupEngine.create(context) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<Pair<Uri, BackupImportMode>?>(null) }
    var showContents by remember { mutableStateOf(false) }

    fun runImport(uri: Uri, mode: BackupImportMode) {
        scope.launch {
            busy = true
            status = null
            try {
                withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IOException("Could not open the backup file")
                    // The import engine has returned the backup to the process after the import was successful, so the root interface leaves only one exit "Close ULTRON-PRO".
                    engine.import(ByteArrayInputStream(bytes), mode)
                }
            } catch (e: BackupReplaceRequiredException) {
                pendingImport = uri to e.mode
            } catch (e: BackupException) {
                status = backupErrorText(context, e)
            } catch (_: Exception) {
                status = context.getString(R.string.backup_import_failed)
            } finally {
                busy = false
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            status = null
            var destinationOpened = false
            try {
                val manifest = withContext(Dispatchers.IO) {
                    engine.export {
                        context.contentResolver.openOutputStream(uri)
                            ?.also { destinationOpened = true }
                            ?: throw IOException("Could not open the file")
                    }
                }
                val skipped = manifest.skippedProviderKeys.size + manifest.skippedPrefs.values.sumOf { it.size }
                status = if (skipped > 0) {
                    context.getString(R.string.backup_exported_skipped, manifest.entries.size, skipped)
                } else {
                    context.getString(R.string.backup_exported, manifest.entries.size)
                }
            } catch (e: Exception) {
                // If you open it, you leave half of the ZIP, delete it; if you do not open it, the user's new file is a 0 byte file built by the file selector
                // Also delete, so as not to leave an empty .zip in the folder; the non-empty ones are old backups selected by the user to overwrite, so leave them as they are.
                withContext(Dispatchers.IO) {
                    if (destinationOpened || isEmptyDocument(context, uri)) {
                        runCatching { context.contentResolver.delete(uri, null, null) }
                    }
                }
                status = if (e is BackupTooLargeException) {
                    context.getString(R.string.backup_export_too_large, e.limitBytes / (1024 * 1024))
                } else {
                    context.getString(R.string.backup_export_failed)
                }
            } finally {
                busy = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runImport(uri, BackupImportMode.UNCONFIRMED)
    }

    PageScaffold(stringResource(R.string.backup_title), onBack) {
        //A card: export (unencrypted reminder is pressed into the line below it), import, and what content it contains; export before uninstalling and write it in the footnote
        GroupCard(note = stringResource(R.string.backup_restart_note)) {
            ListRow(
                UltronProIcons.Share, stringResource(R.string.backup_export), stringResource(R.string.backup_export_sub),
                first = true, onClick = {
                    if (!busy) {
                        val name = "ultronpro-backup-${BuildConfig.VERSION_NAME}-${LocalDate.now()}.zip"
                        exportLauncher.launch(name)
                    }
                },
            ) { RowChevron() }
            ListRow(
                UltronProIcons.Download, stringResource(R.string.backup_import),
                onClick = { if (!busy) importLauncher.launch(arrayOf("application/zip")) },
            ) { RowChevron() }
            ListRow(UltronProIcons.Info, stringResource(R.string.backup_included_label), onClick = { showContents = true }) { RowChevron() }
        }

        status?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = UltronProType.Caption, color = UltronProTheme.colors.ink2)
        }

        Spacer(Modifier.height(12.dp))
        StorageSection()
    }

    if (showContents) {
        UltronProDialog(
            onDismissRequest = { showContents = false },
            title = { Text(stringResource(R.string.backup_included_label)) },
            text = {
                Text(stringResource(R.string.backup_included_body) + "\n\n" + stringResource(R.string.backup_excluded_body))
            },
            confirmButton = { TextButton({ showContents = false }) { Text(stringResource(R.string.ok_got_it)) } },
        )
    }

    pendingImport?.let { (uri, mode) ->
        val replaceAll = mode == BackupImportMode.REPLACE_ALL
        val title = if (replaceAll) R.string.backup_import_confirm_title else R.string.backup_overwrite_confirm_title
        val body = if (replaceAll) R.string.backup_import_confirm_body else R.string.backup_overwrite_confirm_body
        val action = if (replaceAll) R.string.backup_replace else R.string.backup_overwrite
        UltronProDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = {
                TextButton({
                    pendingImport = null
                    runImport(uri, mode)
                }) { Text(stringResource(action)) }
            },
            dismissButton = {
                TextButton({ pendingImport = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/**
 * Import done: show what came back, then close the app so the fresh data loads.
 *
 * Closing ULTRON-PRO is the only way out: there is no Cancel, and neither a tap outside nor the back button
 * dismisses this dialog, because the process still holds the pre-import providers, chats and projects
 * (see [BackupRestoreGate]). Shown by the root above every page, so no page can be reached behind it.
 */
@Composable
fun BackupRestoredDialog(manifest: BackupManifest, onCloseApp: () -> Unit) {
    val context = LocalContext.current
    UltronProDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.backup_imported_title)) },
        text = {
            Column {
                Text(context.getString(R.string.backup_imported_body, manifest.entries.size))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.backup_after_import_body))
            }
        },
        confirmButton = {
            TextButton(onCloseApp) { Text(stringResource(R.string.backup_close_app)) }
        },
    )
}

/** The sentence that you show to the user when you import an error: the backup is from the updated ULTRON-PRO, the localized hint when you exceed the size limit, and the rest follows the description of the engine. */
private fun backupErrorText(context: android.content.Context, e: BackupException): String = when (e) {
    is BackupFromNewerAppException -> context.getString(R.string.backup_from_newer_app)
    is BackupTooLargeException -> context.getString(R.string.backup_import_too_large, e.limitBytes / (1024 * 1024))
    else -> e.message ?: context.getString(R.string.backup_import_failed)
}

/** The file pointed to by [uri] is 0 bytes (if the size cannot be found, it will be regarded as non-empty and will not be deleted). */
private fun isEmptyDocument(context: android.content.Context, uri: Uri): Boolean =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            c.moveToFirst() && !c.isNull(0) && c.getLong(0) == 0L
        }
    }.getOrNull() == true
