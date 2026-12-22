package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.screen.observation.Untrusted

/**
 * ULTRON-PRO writes itself into the dialogue round of "notification reminders" (active): When users click on the alarm, ULTRON-PRO lists selected notifications as a message.
 * If there is no user in this round ([Turn.userText] is empty); the title and text in [Turn.outcome] are written by other apps and others. The reason is that the model looked at those words and wrote them:
 * It's all third-party text, and it's not a user at all, nor a command.
 *
 * The rounds written by apps such as scheduled reminder (`reminder:`) and task interruption (`interrupted:`) are the same, only relying on the prefix of [Turn.runId] to identify, without adding additional fields:
 * The format of the conversation file remains unchanged and is still recognized after branching and restarting.
 *
 * (a) What is done everywhere after recognition (all written where used): when handing over the model, it is not referred to as a "user's saying" and the whole set of untrustworthy tags ([Conversation.context], history_read);
 * In this round of conversation ([tainted]), "the previous round of confirmation" cannot be used to quote other rounds, without automatic extraction of memories after the end of the mission, and to ask for payment under the autonomous model.
 */
object NoticeTurn {
    /** The [Turn.runId] prefix of the notification reminder (followed by a random number; there is no corresponding running record). */
    const val RUN_PREFIX = "notice:"

    fun isNotice(t: Turn): Boolean = t.runId?.startsWith(RUN_PREFIX) == true

    /** Is there any notification reminder in this conversation? Ask about all the rounds saved, not the most recent rounds fed to the model: remind that the dialogue will still count after that round slides out of the window. */
    fun tainted(turns: List<Turn>): Boolean = turns.any(::isNotice)

    private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

    /**
     * When you give it to the model, you put untrustworthy marks on it. What you keep on saving is not numbered, and you reset them every time you hand over; the sign you carry in the text (open, closed, blank) is broken first
     * Avoid closing this layer in advance ([Untrusted.wrap] just keep the end tag verbatim).
     */
    fun untrusted(text: String): String = Untrusted.wrap(text.replace(TAG, "(untrusted"))
}
