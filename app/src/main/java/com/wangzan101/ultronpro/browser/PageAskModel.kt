package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.task.TaskGate
import com.wangzan101.ultronpro.task.TaskService.Companion.isActive

/** What is at the bottom of the browser page at the moment: the usual input bar, the half-screen dialogue panel, and the folded small card. */
enum class PageAskMode { Bar, Panel, Card }

/**
 * Ask ULTRON-PRO how to display that piece on the browser page (pure logic). [state] is the status of the thing in the conversation on this page at this moment (not null),
 * [open] means the panel is open (open when the user asks, clicks on the small card, or ULTRON-PRO wants you to reply; closed when the user closes it, or when you do something on the page).
 * - The panel is the panel when it is open;
 * - Hold on, that's not over: a little card at the bottom (says what it is doing right now); "Put on the page" when you paused, and the last one, "You're on, ULTRON-PRO is on the line."
 * - The rest (no tasks, completed and put away): the usual input bar.
 */
object PageAskModel {
    fun mode(state: TaskState?, open: Boolean): PageAskMode = when {
        open -> PageAskMode.Panel
        state != null && state.isActive() -> PageAskMode.Card
        else -> PageAskMode.Bar
    }

    /** You're on the page, ULTRON-PRO, standing there waiting for you to "go on." */
    fun pausedForUser(state: TaskState?): Boolean =
        state is TaskState.Held && state.reason.code == "paused" && state.reason.why == TaskGate.USER_ON_PAGE

    /** A light border lights up around the page: ULTRON-PRO is working (not waiting for you, not paused). */
    fun glow(state: TaskState?): Boolean = state is TaskState.Running

    /** ULTRON-PRO wants you to reply (answer, agree, take over, move your hands): The panel opens by itself when entering here from other states. */
    fun needsYou(state: TaskState?): Boolean = when (state) {
        is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> true
        is TaskState.Held -> state.reason.needsYou
        else -> false
    }

    /**
     * How should the panel change when the status changes from [before] to [after]: true to open, false to close, and null to remain unchanged.
     * When you are on the page and paused, it is folded into a small card (get out of the way of the page); ULTRON-PRO opens when you want to reply.
     */
    fun follow(before: TaskState?, after: TaskState?): Boolean? = when {
        pausedForUser(after) && !pausedForUser(before) -> false
        needsYou(after) && !needsYou(before) -> true
        else -> null
    }
}
