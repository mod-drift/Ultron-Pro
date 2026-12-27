package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.action.ApprovalSettings
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate

/**
 * A task's own approval settings: autonomy is set globally at startup, then changes according to the "autonomy mode" in the phone's operation ([set]).
 * Ask before paying, calling, uninstalling, or clearing the app when asking; When on your own, you don't ask about these things.
 */
class RunApproval(startAutonomous: Boolean) : ApprovalSettings {
    /** Starting work is autonomous: this task does not confirm the level and does not provide request_confirmation; Turn off autonomy midway and leave it for the next task. */
    val startedAutonomous: Boolean = startAutonomous
    @Volatile private var auto = startAutonomous

    override fun autonomous(): Boolean = auto

    fun set(autonomous: Boolean) {
        auto = autonomous
    }

    /** This task (and its subtasks) uses payment confirmation levels: you only get one by inquiry at the start, and each time you get a new one. */
    fun gate(): ConfirmationGate? = if (startedAutonomous) null else ConfirmationGate()
}

/**
 * Query / Autonomy is a global switch with [ApprovalStore.autonomous], default autonomy. At the start of each task, take one of your own ([[start]);
 * Switch switch ([setAutonomous]): Save and manage tasks after management; tasks currently running will also be changed (change from asking to autonomous, and from next step onward, payment will no longer be asked).
 */
class ApprovalControl(private val store: ApprovalStore) {
    private val runs = mutableSetOf<RunApproval>()

    /**
     * Tasks set to true [alwaysAsk] ignore the switch, always start work as prompted, and do not change with the switch (writing by others cannot be done without ULTRON-PRO asking). Two types:
     * - Tasks handed over by the computer via MCP: The payment step is never done in these types of tasks (the review will reject all non-mobile initiations), and the remote cannot allow it to pass.
     * - Tasks with notifications and reminders in conversations (see [com.wangzan101.ultronpro.core.agent.NoticeTurn]): Conversations include handwriting by others, and payments or calls are still asked first for users.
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
