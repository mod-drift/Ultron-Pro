package com.wangzan101.ultronpro.chat.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import com.wangzan101.ultronpro.ui.theme.UltronProTheme

/** One-stage painting method: words, word color, capsule background color in small capsules, list and dot color in small labels. */
internal data class DeskPhaseStyle(val label: String, val fg: Color, val bg: Color, val dot: Color)

@Composable
internal fun deskPhaseStyle(view: DeskTaskView): DeskPhaseStyle = deskPhaseStyle(view.state, view.position)

@Composable
internal fun deskPhaseStyle(phase: DeskTaskPhase, position: Int? = null): DeskPhaseStyle {
    val c = UltronProTheme.colors
    return when (phase) {
        DeskTaskPhase.Running -> DeskPhaseStyle(stringResource(R.string.desk_phase_running), c.accent, c.accentSoft, c.accent)
        DeskTaskPhase.Queued -> DeskPhaseStyle(
            position?.let { stringResource(R.string.desk_phase_queued_at, it) } ?: stringResource(R.string.desk_phase_queued),
            c.ink2, c.fill, c.ink3,
        )
        DeskTaskPhase.NeedsYou -> DeskPhaseStyle(stringResource(R.string.desk_phase_needs_you), c.warn, c.warnSoft, c.warn)
        DeskTaskPhase.Done -> DeskPhaseStyle(stringResource(R.string.desk_phase_done), c.ok, c.okSoft, c.ok)
        DeskTaskPhase.Failed -> DeskPhaseStyle(stringResource(R.string.desk_phase_failed), c.bad, c.badSoft, c.bad)
        DeskTaskPhase.Cancelled -> DeskPhaseStyle(stringResource(R.string.desk_phase_cancelled), c.ink3, c.fill, c.ink3)
    }
}

/** It's also a "work in progress" phase: doing, waiting, asking you to handle it. */
internal val DeskTaskView.inProgress: Boolean
    get() = state == DeskTaskPhase.Running || state == DeskTaskPhase.Queued || state == DeskTaskPhase.NeedsYou
