package com.wangzan101.ultronpro.task.ui

import com.wangzan101.ultronpro.ui.components.LocalFocusTarget
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.device.CredentialUnlock
import com.wangzan101.ultronpro.device.ui.DeviceAccessSection
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.trPlural
import com.wangzan101.ultronpro.settings.DeviceAccessSettings
import com.wangzan101.ultronpro.settings.ui.SettingsFocusKey
import com.wangzan101.ultronpro.task.TriggerRuntime
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.ValueTone
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.components.focusHighlightTarget
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme

/**
 * Settings › A group of "screen off and screen lock" in mobile phone operation: screen on and unlock (all sources share a switch, switch and lock screen credentials are in one line, see [DeviceAccessSection]).
 * What matters is whether ULTRON-PRO can still work when the screen is turned off or locked. All tasks are shared, not just scheduled tasks. Battery and accurate alarm clock are system permissions, turn them on in Settings › Permissions;
 * Here, there is only a line of prompts when it is restricted or not enabled. Click [onOpenPermission] to jump to the line on the permissions page.
 * The scheduled task page only puts a line [ScreenOffSummaryRow] when there are items to be processed, click to jump here.
 */
@Composable
internal fun ScreenOffGroup(settings: DeviceAccessSettings, onOpenPermission: (String) -> Unit) {
    val readiness = rememberScreenOffReadiness(settings)
    val missing = buildList {
        if (readiness.battery == PlanBatteryPolicy.Restricted) add(SettingsFocusKey.SCREEN_OFF_BATTERY)
        if (!readiness.exactAlarm) add(SettingsFocusKey.SCREEN_OFF_ALARM)
    }

    GroupLabel(tr(R.string.plans_screen_off_title))
    GroupCard(note = tr(R.string.plans_screen_off_foot)) {
        DeviceAccessSection(settings)
        if (missing.isNotEmpty()) ListRow(
            UltronProIcons.Exclaim, trPlural(R.plurals.perm_screen_off_hint, missing.size), tone = TileTone.Warn,
            onClick = { onOpenPermission(missing.first()) },
            modifier = Modifier.testTag("plan-screen-off-permissions"),
        ) {
            RowValue(tr(R.string.perm_go), ValueTone.Link)
            RowChevron()
        }
    }
}

/** Read the three conditions; read it again when you come back from the system settings. The newly changed permissions, battery policy, and lock screen method should be reflected immediately. */
@Composable
private fun rememberScreenOffReadiness(settings: DeviceAccessSettings): ScreenOffReadiness {
    val context = LocalContext.current
    val config by settings.config.collectAsState()
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    val system = remember(resumes) { readSystem(context) }
    return ScreenOffReadiness(
        system.exactAlarm, system.battery,
        unlockReadiness(config, system.deviceSecure, CredentialUnlock.supported()),
        config.virtualDisplayWhileLocked,
    )
}

/** A line at the bottom of the scheduled task page: There are several items to be processed when the screen is turned off; they will not be displayed if they are all done. Click it to jump to [ScreenOffGroup] for mobile operations. */
@Composable
internal fun ScreenOffSummaryRow(settings: DeviceAccessSettings, onClick: () -> Unit) {
    val pending = rememberScreenOffReadiness(settings).pending
    if (pending == 0) return
    GroupCard(Modifier.padding(top = 12.dp)) {
        ListRow(UltronProIcons.Alarm, tr(R.string.plans_screen_off_row), first = true, onClick = onClick, modifier = Modifier.testTag("plan-screen-off")) {
            RowValue(trPlural(R.plurals.plans_screen_off_pending, pending), ValueTone.Warn)
            RowChevron()
        }
    }
}

private data class SystemState(val exactAlarm: Boolean, val battery: PlanBatteryPolicy, val deviceSecure: Boolean)

private fun readSystem(context: Context): SystemState {
    val battery = runCatching {
        val activity = context.getSystemService(ActivityManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        when {
            activity?.isBackgroundRestricted == true -> PlanBatteryPolicy.Restricted
            power == null -> PlanBatteryPolicy.Unknown
            power.isIgnoringBatteryOptimizations(context.packageName) -> PlanBatteryPolicy.Unrestricted
            else -> PlanBatteryPolicy.Managed
        }
    }.getOrDefault(PlanBatteryPolicy.Unknown)
    // If you can’t read it, you should assume that you have set a lock screen password: I would rather prompt you to save the credentials than falsely report “Ready”
    val secure = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
    return SystemState(TriggerRuntime.canScheduleExactly(context), battery, secure)
}
