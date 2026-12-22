package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance

/**
 * Mission source → What abilities can be obtained are only defined here. [RunToolStage] Check this table when installing tools,
 * This condition is superimposed and not related to the source (conditional check, read-only, functional switch, user language).
 * The owner's own mission ([RunProvenance.ownerTask]: on the phone, in the owner's private chat channel, on the scheduled schedule) is the same as the ability to use the phone
 * Only the / operation ULTRON-PRO has its own interface left on the cell phone; group chats, computers (MCP), and subtasks are kept.
 *
 * | Source | Regardless of autonomous control | Subagent | Own port | Device file | Build timing | Management timing | Original notification text | Main push channel | Pictures, audio and video |
 * |-------------|------------|-------|---------|---------|-------|-------|---------|-----------|-----------|
 * | Ui          |            | ✓     | ✓       | ✓       | ✓     | ✓     | ✓       | ✓         | ✓         |
 * | Channel Private Chat | | ✓ | | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |
 * | Trigger     |            | ✓     |         | ✓       |       |       | ✓       | ✓         | ✓         |
 * | Channel group chat | | | | | ✓ | ✓ | | | |
 * | Mcp         | ✓          | ✓     |         |         |       |       |         |           |           |
 * | Child       |            |       |         |         |       |       |         |           |           |
 */
data class OriginCapabilities(
    /** spawn_agent subagent. */
    /** The "autonomy" model is open, and payments, phone calls, and unloading of empty photos are first asked (computers handing over tasks: someone else can get ULTRON-PRO to do it). */
    val alwaysAsk: Boolean = false,
    val childAgents: Boolean = false,
    /** Look at / operations. ULTRON-PRO own interface. */
    val selfPort: Boolean = false,
    /** Read device files and import into workspace from device files and authorized folders (photo album import does not look at the source). */
    val deviceImports: Boolean = false,
    /** Create a scheduled plan; note the source of the channel, and send back the results at the end. */
    val schedule: Boolean = false,
    /** List, pause, and delete scheduled plans. */
    val scheduleAdmin: Boolean = false,
    /** The original text and summary of the notification on active ability accumulation. */
    val notices: Boolean = false,
    /** channel_send_owner: pushed the results to the owner's source (the owner tied the channel to the truth). */
    val channelOwner: Boolean = false,
    /** Pictures, sounds, videos, transcription (generating, saving to album, etc.) are only available when their respective function switches are turned on. */
    val media: Boolean = false,
) {
    companion object {
        fun of(run: RunProvenance): OriginCapabilities = when {
            run.ownerTask -> OriginCapabilities(childAgents = true, selfPort = run.origin == RunOrigin.Ui, deviceImports = true,
                schedule = run.origin != RunOrigin.Trigger, scheduleAdmin = run.origin != RunOrigin.Trigger,
                notices = true, channelOwner = true, media = true)
            run.origin == RunOrigin.Channel -> OriginCapabilities(schedule = true, scheduleAdmin = true)
            run.origin == RunOrigin.Mcp -> OriginCapabilities(alwaysAsk = true, childAgents = true)
            else -> OriginCapabilities()
        }
    }
}
