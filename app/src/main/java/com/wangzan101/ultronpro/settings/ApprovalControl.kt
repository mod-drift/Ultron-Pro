package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.action.ApprovalSettings
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate

/**
 * The approval of a task itself: autonomy is a global exercise at the start of work, and then changes with the "autonomy mode" ([set]) in the mobile phone operation.
 * Only low-risk actions are allowed independently; actions that require confirmation such as payment, phone calls, external sending, deletion, uninstall/clear, permission changes, etc. always ask the user first.
 */
class RunApproval(startAutonomous: Boolean) : ApprovalSettings {
    /** It is autonomous when starting work. It is only used for non-safety purposes such as model size division; the confirmation level is still provided. */
    val startedAutonomous: Boolean = startAutonomous
    @Volatile private var auto = startAutonomous
    private val confirmations = ConfirmationGate()

    override fun autonomous(): Boolean = auto

    fun set(autonomous: Boolean) {
        auto = autonomous
    }

    /** The confirmation level used by this task (and its subtasks): each mode has it, and it asks the user for the step that must be confirmed. */
    fun gate(): ConfirmationGate = confirmations
}

/**
 * Ask/Autonomous is a global switch, exists [ApprovalStore.autonomous], and asks by default. Get your own copy when each task starts ([start]);
 * Change switch ([setAutonomous]): Save and manage future tasks, and the running tasks will also be changed accordingly; actions that must be confirmed must be asked in both modes.
 */
class ApprovalControl(private val store: ApprovalStore) {
    private val runs = mutableSetOf<RunApproval>()

    /**
     * Tasks with [alwaysAsk] set to true will always start by asking, regardless of the switch, and will not change with the switch (the words written by others cannot be started by ULTRON-PRO without asking). Two types:
     * - Tasks handed over by the computer via MCP: the payment step will never be done in this type of task (the review will reject all requests initiated by non-mobile phones), and there is no way for the remote end to let it go.
     * - Tasks with notification reminders in the conversation (see [com.wangzan101.ultronpro.core.agent.NoticeTurn]): If there are words written by others in the conversation, payments, phone calls, etc. will still be asked to the user first.
     */
    @Synchronized fun start(alwaysAsk: Boolean = false): RunApproval =
        if (alwaysAsk) RunApproval(false) else RunApproval(store.autonomous.value).also { runs += it }

    @Synchronized fun end(run: RunApproval) {
        runs -= run
    }

    @Synchronized fun setAutonomous(on: Boolean) {
        store.setAutonomous(on)
        runs.forEach { it.set(on) }
    }
}
