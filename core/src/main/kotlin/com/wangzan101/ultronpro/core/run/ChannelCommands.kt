package com.wangzan101.ultronpro.core.run

import java.util.Locale

/**
 * The entire command sent by the owner in the channel. Only recognize several ways of writing the entire sentence that are completely consistent (remove leading and trailing blanks, regardless of case),
 * The ordinary message in the sentence is always new, so that the "stop playing music" kind of mission is not used as a command.
 * The individual "cancellation" does not count: it is often answering the ULTRON-PRO option.
 */
object ChannelCommands {
    private val STOP = setOf("Stop", "Stop Task", "Cancel Task", "Stop All", "/ stop", "stop", "/stop", "/cancel")

    fun isStop(text: String): Boolean = text.trim().lowercase(Locale.ROOT) in STOP

    /** When ULTRON-PRO waits for consent (dial, reset empty) in the channel, only "1" will count; otherwise, no response, no response. */
    fun isApproval(text: String): Boolean = text.trim() in APPROVE

    private val APPROVE = setOf("1", "１", "١", "۱")
}
