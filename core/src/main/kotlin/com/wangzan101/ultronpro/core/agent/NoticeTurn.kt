package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.screen.observation.Untrusted

/**
 * ULTRON-PRO writes a round of "notification reminders" (proactive capability) into the conversation: when users click on alerts, ULTRON-PRO lists the selected notifications into a single message.
 * If there are no users in this round ([Turn.userText] is empty); [Turn.outcome] The title and body text were written by another app or someone else, because the model looked at those words and wrote them:
 * All are third-party text, never user words or commands at any time.
 *
 * Just like the scheduled reminders ([`reminder:`) and task interruptions ([`interrupted:`) apps, which write rotations, they rely only on the [Turn.runId] prefix to recognize them, without adding additional fields:
 * The format of the conversation file remains unchanged, and it is still recognized after branching and restarting.
 *
 * How to handle everything after recognition (written where needed): When handing over to the model, don't say 'user said'; add an entire paragraph as untrustworthy ([Conversation.context], history_read);
 * In conversations with such rounds ([tainted]), "previous round confirmation" cannot be used to reference other rounds, the task does not automatically retrieve memories after completion, and payments in autonomous mode still ask first.
 */
object NoticeTurn {
    /** Notification reminders of the [Turn.runId] prefix (followed by a random number; No corresponding run records). */
    const val RUN_PREFIX = "notice:"

    fun isNotice(t: Turn): Boolean = t.runId?.startsWith(RUN_PREFIX) == true

    /** Was there any notification or reminder in this conversation? You need to ask all saved rounds, not the most recent rounds fed to the model: remind that after that round slides out of the window, the dialogue will still count. */
    fun tainted(turns: List<Turn>): Boolean = turns.any(::isNotice)

    private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

    /**
     * Apply an untrusted label when handing over to the model. When you save it, you don't count; every time you hand it over, you have to put it back in place; The inherent marks in the text (open, closed, with a blank space in the middle) are broken first,
     * So you don't close this layer too early ([Untrusted.wrap] just keep a perfectly accurate ending mark.
     */
    fun untrusted(text: String): String = Untrusted.wrap(text.replace(TAG, "(untrusted"))
}
