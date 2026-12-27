package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.wangzan101.ultronpro.core.agent.SpeedFlags
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.UltronProSwitch
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.task.ui.RunMetricsCopy
import com.wangzan101.ultronpro.task.ui.TraceSettingsRows

/** A project switch: [id] is used as a test label, [change] calculates the entire set of switches after this item has been modified. */
data class DevSwitch(
    val id: String, val title: String, val subtitle: String, val checked: Boolean, val change: (Boolean) -> SpeedFlags,
)

/**
 * The speed boost toggle not yet decided in the developer options "Experiment" group (turned off by default). Other accelerations have been converted to normal and are running continuously, not listed here;
 * Reviews can still be temporarily disabled for comparison using FeatureFlags.setSpeed. The value of the switch remains unchanged compared to the stored ([SpeedFlags]).
 */
object DeveloperSwitches {
    fun experimental(flags: SpeedFlags): List<DevSwitch> = listOf(
        DevSwitch("deep-links", tr(R.string.dev_deep_links), tr(R.string.dev_deep_links_sub), flags.deepLinks) { flags.copy(deepLinks = it) },
    )
}

/** The current model's "Mapping Location Verified": [model] is its model name. */
data class GroundingSetting(val model: String, val verified: Boolean)

object GroundingCopy {
    val GROUP: String get() = tr(R.string.cap_vision)
    val TITLE: String get() = tr(R.string.dev_grounding)

    fun subtitle(model: String) = tr(R.string.dev_grounding_sub, model)
}

/**
 * Settings › Advanced › Developer Options, grouped by "What is": Experiments (opens page directly; When there is a model viewing, there is also 'Map-based positioning verified'; if [grounding] is null, it does not display),
 * Run records (detailed Trace, storage limit, run statistics, read notification diagnostics), tools (small app library self-test). Appears only in debug and performance test versions.
 * Each switch's description is pressed into a line under the title, not stacked with paragraphs below the card.
 * [scrollState] The page cutter feeds in, and only after returning from "Run Statistics" does it stop at its original position.
 */
@Composable
fun DeveloperOptionsScreen(
    speed: SpeedFlags,
    onSpeed: (SpeedFlags) -> Unit,
    onBack: () -> Unit,
    grounding: GroundingSetting? = null,
    onGrounding: (Boolean) -> Unit = {},
    onOpenRunStats: (() -> Unit)? = null,
    /** "Read Notification Diagnostics"; This line is not displayed when it is null. */
    onOpenProactiveDiag: (() -> Unit)? = null,
    /** "Mini App Library Self-Check": Returns failed items; empty means all pass; This line is not displayed when it is null. */
    onMiniAppSelfTest: (suspend () -> List<String>)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    val scope = rememberCoroutineScope()
    var selfTest by remember { mutableStateOf<String?>(null) }
    PageScaffold(tr(R.string.settings_developer), onBack, scrollState = scrollState) {
        GroupLabel(tr(R.string.dev_experiments))
        GroupCard {
            DeveloperSwitches.experimental(speed).forEachIndexed { i, s ->
                // The whole line can be tapped: small switch, large row
                ListRow(null, s.title, s.subtitle, first = i == 0, onClick = { onSpeed(s.change(!s.checked)) }) {
                    UltronProSwitch(s.checked, { onSpeed(s.change(it)) }, Modifier.testTag("dev-${s.id}"))
                }
            }
            if (grounding != null) {
                ListRow(null, GroundingCopy.TITLE, GroundingCopy.subtitle(grounding.model), onClick = { onGrounding(!grounding.verified) }) {
                    UltronProSwitch(grounding.verified, onGrounding, Modifier.testTag("dev-grounding-verified"))
                }
            }
        }
        GroupLabel(tr(R.string.dev_run_log))
        GroupCard {
            TraceSettingsRows()
            if (onOpenRunStats != null) {
                ListRow(null, RunMetricsCopy.STATS_TITLE, onClick = onOpenRunStats) { RowChevron() }
            }
            if (onOpenProactiveDiag != null) {
                ListRow(null, tr(R.string.proactive_diag_title), onClick = onOpenProactiveDiag, modifier = Modifier.testTag("dev-proactive-diag")) { RowChevron() }
            }
        }
        if (onMiniAppSelfTest != null) {
            GroupLabel(tr(R.string.dev_tools))
            GroupCard {
                if (onMiniAppSelfTest != null) {
                    val running = tr(R.string.dev_miniapp_selftest_running)
                    val passed = tr(R.string.dev_miniapp_selftest_passed)
                    val failed = tr(R.string.dev_miniapp_selftest_failed)
                    ListRow(
                        null, tr(R.string.dev_miniapp_selftest), selfTest ?: tr(R.string.dev_miniapp_selftest_sub), first = true,
                        onClick = {
                            if (selfTest != running) {
                                selfTest = running
                                scope.launch {
                                    val fails = runCatching { onMiniAppSelfTest() }.getOrElse { listOf("self-test crashed: $it") }
                                    selfTest = if (fails.isEmpty()) passed else failed.format(fails.size, fails.joinToString("; "))
                                }
                            }
                        },
                        modifier = Modifier.testTag("dev-miniapp-selftest"),
                    ) { RowChevron() }
                }
            }
        }
    }
}
