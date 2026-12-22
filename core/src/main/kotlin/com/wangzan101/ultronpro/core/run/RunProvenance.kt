package com.wangzan101.ultronpro.core.run

/** Who initiates this run; completely separate from the initiator of the individual action [com.wangzan101.ultronpro.core.action.Origin]. */
enum class RunOrigin { Ui, Channel, Trigger, Mcp, Child }

/** Whether the user can handle questions or confirmations in a timely manner during this run. */
enum class Attendance { Present, Reachable, Unattended }

data class RunProvenance(
    val origin: RunOrigin = RunOrigin.Ui,
    val attendance: Attendance = Attendance.Present,
    /** Tasks started in the group chat (or tasks started in the group chat at the scheduled time): Others in the group are also there, so the ability can be kept as usual. False for private chat and mobile phone. */
    val groupChat: Boolean = false,
    /** Submission: The main mission is the pilot's own mission. The submission follows the main mission's identity. */
    val ownerParent: Boolean = false,
) {
    /**
     * The main players have their own tasks: on their phones, in their private channels, and on schedule (except in group conversations)
     * Follow the steps that are irreversible, and ask the owner if you have any questions (dial, reset and clear). Subtasks sent by the host task are also counted; subtasks handed over by the computer (MCP) are not counted.
     */
    val ownerTask: Boolean get() = !groupChat && (origin in OWNER_ORIGINS || origin == RunOrigin.Child && ownerParent)

    private companion object {
        val OWNER_ORIGINS = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Trigger)
    }
}
