package com.wangzan101.ultronpro.device.ui

import android.app.KeyguardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.device.CredentialKind
import com.wangzan101.ultronpro.core.device.DeviceCredential
import com.wangzan101.ultronpro.device.CredentialUnlock
import com.wangzan101.ultronpro.settings.DeviceAccessSettings
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.UltronProSwitch
import com.wangzan101.ultronpro.ui.components.UltronProTextField
import com.wangzan101.ultronpro.ui.components.RowActions
import com.wangzan101.ultronpro.ui.components.SegmentedControl
import com.wangzan101.ultronpro.settings.ui.SettingsFocusKey
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.components.focusHighlightTarget
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The top group of "screen on and unlock" on the mobile phone operation page "when the screen is turned off and locked": a switch manages tasks from all sources (the group and footer are given by ScreenOffGroup).
 * When it is open, the credential status is written below this line. Click this line to save or change the credentials (when it is closed, click it to open).
 * New credentials will not be entered into the recoverable state and old credentials will not be displayed; screenshots are prohibited during editing.
 */
@Composable
fun DeviceAccessSection(settings: DeviceAccessSettings) {
    val config by settings.config.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(CredentialKind.Pin) }
    var value by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun change(action: () -> Unit, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try { withContext(Dispatchers.IO) { action() }; done() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    fun closeEditor() { value = ""; repeat = ""; editing = false }

    val on = config.enabled
    // Mobile phones that slide to unlock or have no lock screen can unlock without credentials; the reminder will only occur if a secure lock screen (PIN, password, pattern) is set. If you can't read it, just set it.
    val deviceSecure = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
    // A lock screen password is set for Android 13 and below: you cannot enter credentials when locking the screen, explain it truthfully, and do not allow you to save unused credentials (saved ones can still be cleared)
    val unsupported = deviceSecure && !CredentialUnlock.supported()
    // When any placeholder is dropped, it says "Suspended": Re-save the credentials to cancel them both.
    val blocked = config.localBlocked || config.blocked
    val missingRequiredCredential = on && deviceSecure && config.kind == null && !blocked && !unsupported
    fun openEditor() { if (!busy) { kind = config.kind ?: CredentialKind.Pin; editing = true } }
    // When it is turned on, write the credential status under the switch line without starting a new line; write ordinary instructions if there is nothing to deal with.
    val sub = when {
        !on -> null
        unsupported -> R.string.device_access_unlock_unsupported
        blocked -> R.string.device_access_blocked
        config.kind == CredentialKind.Pin -> R.string.device_access_pin_saved
        config.kind == CredentialKind.Password -> R.string.device_access_password_saved
        missingRequiredCredential -> R.string.device_local_credential_missing
        else -> null
    }
    ListRow(
        UltronProIcons.Lock, stringResource(R.string.device_local_title),
        subtitle = stringResource(sub ?: R.string.device_local_sub),
        first = true,
        tone = when {
            sub == null -> TileTone.Neutral
            blocked && !unsupported -> TileTone.Bad
            missingRequiredCredential || unsupported -> TileTone.Warn
            else -> TileTone.Neutral
        },
        onClick = if (on) { if (unsupported) null else ({ openEditor() }) } else ({ if (!busy) change({ settings.setEnabled(true) }) }),
        modifier = Modifier.focusHighlightTarget(SettingsFocusKey.LOCK_SCREEN_TASKS)
            // Looking for "lock screen credentials" from the search also fell into this line
            .focusHighlightTarget(SettingsFocusKey.LOCK_SCREEN_CREDENTIAL),
    ) {
        UltronProSwitch(on, { v -> change({ settings.setEnabled(v) }) }, Modifier.testTag("device-access-enabled"), enabled = !busy)
    }
    ListRow(
        UltronProIcons.Screens, stringResource(R.string.device_virtual_display_title),
        subtitle = stringResource(R.string.device_virtual_display_sub),
        tone = TileTone.Neutral,
        modifier = Modifier.testTag("device-virtual-display-locked"),
    ) {
        UltronProSwitch(config.virtualDisplayWhileLocked, { v -> change({ settings.setVirtualDisplayWhileLocked(v) }) },
            Modifier.testTag("device-access-virtual-display-enabled"), enabled = !busy)
    }
    if (on && config.kind != null) RowActions {
        UltronProButton(stringResource(R.string.device_access_clear), { change({ settings.clearCredential() }) }, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy)
    }
    if (failed && !editing) FooterNote(stringResource(R.string.device_access_save_failed))
    if (editing) {
        val keyboard = if (kind == CredentialKind.Pin) KeyboardType.NumberPassword else KeyboardType.Password
        val mismatch = repeat.isNotEmpty() && value != repeat
        UltronProDialog(
            onDismissRequest = { if (!busy) closeEditor() },
            title = { Text(stringResource(R.string.device_access_credential)) },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SegmentedControl(
                        listOf(stringResource(R.string.device_access_pin), stringResource(R.string.device_access_password)),
                        if (kind == CredentialKind.Pin) 0 else 1,
                        onSelect = { idx ->
                            val next = if (idx == 0) CredentialKind.Pin else CredentialKind.Password
                            if (!busy && next != kind) { kind = next; value = ""; repeat = "" }
                        },
                        Modifier.fillMaxWidth(),
                    )
                    UltronProTextField(
                        value = value,
                        onValueChange = { if (!busy) value = it.take(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-credential"),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.device_access_value)) },
                        placeholder = { Text(stringResource(R.string.device_access_value_hint)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    UltronProTextField(
                        value = repeat,
                        onValueChange = { if (!busy) repeat = it.take(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-repeat"),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.device_access_repeat)) },
                        placeholder = { Text(stringResource(R.string.device_access_repeat_hint)) },
                        isError = mismatch,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    Text(
                        stringResource(if (kind == CredentialKind.Pin) R.string.device_access_pin_hint else R.string.device_access_password_hint),
                        style = UltronProType.Hint,
                        color = UltronProTheme.colors.ink3,
                    )
                    if (failed) {
                        Text(
                            stringResource(R.string.device_access_save_failed),
                            style = UltronProType.Hint,
                            color = UltronProTheme.colors.bad,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val k = kind; val v = value
                        change({ settings.setCredential(k, v) }, ::closeEditor)
                    },
                    enabled = !busy && value == repeat && DeviceCredential.valid(kind, value.toCharArray()),
                ) { Text(stringResource(R.string.save), maxLines = 1) }
            },
            dismissButton = {
                TextButton(onClick = ::closeEditor, enabled = !busy) { Text(stringResource(R.string.cancel), maxLines = 1) }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }
}
