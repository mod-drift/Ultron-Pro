package com.wangzan101.ultronpro.core.run

/** Who initiated this run; Completely separate from the initiator of a single action [com.wangzan101.ultronpro.core.action.Origin]. */
enum class RunOrigin { Ui, Channel, Trigger, Mcp, Child }

/** Whether users can promptly handle questions or confirm during this operation. */
enum class Attendance { Present, Reachable, Unattended }

data class RunProvenance(
    val origin: RunOrigin = RunOrigin.Ui,
    val attendance: Attendance = Attendance.Present,
    /** Tasks started in group chats (or scheduled plans set in group chats that start at a certain time): others are also present in the group, but abilities remain unchanged. False on private chats and mobile phones. */
    val groupChat: Boolean = false,
    /** Sub-mission: The main task assigned to it is the owner's own task. Subtasks follow the identity of the main mission. */
    val ownerParent: Boolean = false,
) {
    /**
     * Owner's own tasks: on the phone, in private chat channels, scheduled tasks (excluding group chats). These task capabilities are the same as on the phone,
     * Irreversible steps are followed, and for questions (dial-up, reset, clear), ask the owner. Sub-tasks assigned by the master mission also count; Computer-delivered (MCP) does not count.
     */
    val ownerTask: Boolean get() = !groupChat && (origin in OWNER_ORIGINS || origin == RunOrigin.Child && ownerParent)

    private companion object {
        val OWNER_ORIGINS = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Trigger)
    }
}
