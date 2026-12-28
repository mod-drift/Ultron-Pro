package com.wangzan101.ultronpro.core.run

import java.util.Locale

/**
 * The entire command sent by the channel owner was a complete message. Only recognize a few completely consistent sentence forms (remove the first and last spaces, no case difference),
 * Ordinary messages containing these words in sentences are treated as new tasks as usual, so that tasks like "stop playing music" don't become commands.
 * A separate "cancel" does not count: it often responds to ULTRON-PRO's options.
 */
object ChannelCommands {
    private val STOP = setOf("停止", "停止任务", "取消任务", "全部停止", "/停止", "Stop", "Stop the task", "Cancel the task", "Stop everything", "/Stop", "stop", "/stop", "/cancel")

    fun isStop(text: String): Boolean = text.trim().lowercase(Locale.ROOT) in STOP

    /** When ULTRON-PRO waits for consent in the channel (dial-up, reset or clear), only "1" is counted as consent; Any other reply or non-reply counts as disagreement. */
    fun isApproval(text: String): Boolean = text.trim() in APPROVE

    private val APPROVE = setOf("1", "１", "١", "۱")
}
