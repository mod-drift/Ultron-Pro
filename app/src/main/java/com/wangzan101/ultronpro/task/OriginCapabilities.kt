package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance

/**
 * Mission source → What abilities can be obtained are only defined here. [RunToolStage] Check this table when installing the tool,
 * Then superimpose the current conditions that have nothing to do with the source (condition check, read-only, function switch, user's original words).
 * The owner's own tasks ([RunProvenance.ownerTask]: on the mobile phone, in the owner's private chat channel, and scheduled) capabilities are the same as on the mobile phone.
 * Only viewing/operating ULTRON-PRO's own interface is left for tasks on the mobile phone; group chat, computer (MCP), and subtasks are still kept.
 *
 * | Source | Regardless of autonomous control | Subagent | Own port | Device file | Build time | Management time | Original notification text | Main push channel | Pictures, audio and video |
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
    /** Regardless of whether the "autonomous mode" is turned on or not, you still need to ask first when making payments, making phone calls, and uninstalling and clearing (tasks assigned by the computer: the entrance for others to let ULTRON-PRO do it). */
    val alwaysAsk: Boolean = false,
    val childAgents: Boolean = false,
    /** See/operate ULTRON-PRO's own interface. */
    val selfPort: Boolean = false,
    /** Read device files and import into workspace from device files and authorized folders (photo album import does not look at the source). */
    val deviceImports: Boolean = false,
    /** Establish a time plan; note the source of the channel, and send back the results at the end. */
    val schedule: Boolean = false,
    /** List, pause, and delete scheduled plans. */
    val scheduleAdmin: Boolean = false,
    /** The original text and summary of the notice on active ability accumulation. */
    val notices: Boolean = false,
    /** channel_send_owner: Push the results to the owner's message channel (the owner only binds the channel). */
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
