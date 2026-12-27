package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.task.TaskGate
import com.wangzan101.ultronpro.task.TaskService.Companion.isActive

/** At the bottom of the browser page, what is it at this moment: the usual input bar, the half-screen chat panel, and the small cards that are tucked away. */
enum class PageAskMode { Bar, Panel, Card }

/**
 * On the browser page, ask how to display the ULTRON-PRO section (pure logic). [state] is the current state of the event in the dialogue on this page (not null),
 * [open] The panel is open (when the user asks, opens the small card, or ULTRON-PRO asks for a reply; Collapse by the user, or when you are working on the page.
 * - The panel is open as the panel;
 * - Put away, the matter isn't over yet: a small card at the bottom (describing what it is doing at that moment); When you pause your hand on the page, the card says "Paused," and above it is a note reading "You are operating, ULTRON-PRO is paused · continue";
 * - Others (no tasks, already finished and then put away): usual input bars.
 */
object PageAskModel {
    fun mode(state: TaskState?, open: Boolean): PageAskMode = when {
        open -> PageAskMode.Panel
        state != null && state.isActive() -> PageAskMode.Card
        else -> PageAskMode.Bar
    }

    /** You operate manually on the page, and ULTRON-PRO will stop waiting for you to click "Continue." */
    fun pausedForUser(state: TaskState?): Boolean =
        state is TaskState.Held && state.reason.code == "paused" && state.reason.why == TaskGate.USER_ON_PAGE

    /** A glazed border is lit around the page: ULTRON-PRO is at work (not waiting for you, not pausing). */
    fun glow(state: TaskState?): Boolean = state is TaskState.Running

    /** ULTRON-PRO asks you to reply (answer, agree, take over, or take action): when entering from another state, the panel opens automatically. */
    fun needsYou(state: TaskState?): Boolean = when (state) {
        is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> true
        is TaskState.Held -> state.reason.needsYou
        else -> false
    }

    /**
     * How the panel changes when the status changes from [[before] to [after]: true open, false to close, null to stay.
     * When you pause on the page, fold it into a small card (move aside from the page); ULTRON-PRO New Turns on when you need to reply.
     */
    fun follow(before: TaskState?, after: TaskState?): Boolean? = when {
        pausedForUser(after) && !pausedForUser(before) -> false
        needsYou(after) && !needsYou(before) -> true
        else -> null
    }
}
