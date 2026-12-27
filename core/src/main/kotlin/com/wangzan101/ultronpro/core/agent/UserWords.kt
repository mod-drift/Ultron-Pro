package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage
import com.wangzan101.ultronpro.core.tool.ToolDispatcher

/**
 * A user's own words in a sentence (starting off, interrupting, answering follow-up questions, front desk verifying dispatch orders—one of the same caliber). Language prompts and language checks for answers only look at the handwriting they typed this time ([typed]);
 * Memory and skill quotes, the original words checked during front desk dispatches still recognize the words they quoted themselves ([said]), but ULTRON-PRO's answers do not count.
 * On the mini app page, enter the value of the dispatch target ([PageValues]) and remove it here without fail regardless of the caller (in the task, front end, or the section where you are invoked).
 */
object UserWords {
    /**
     * [text] is the sentence after the screen description is removed (see [UserScreenTurns]); Then delete the browser page description ([ToolDispatcher.userWords]),
     * The first paragraph quoted ([QuoteMessage]) and the last attachment line ([AttachmentLines]). When none exist, it is the exact words; If only a paragraph is quoted, only words are selected, and only attachments are included, it is empty.
     */
    fun typed(text: String, tools: ToolDispatcher): String = typed(tools.userWords(text))

    /** [typed] refers to the passage the user has said and counts together with the quoted part (on talk pages, quotes are the words typed at the time), placed at the front; The reference is that ULTRON-PRO's response only contains [typed]. */
    fun said(text: String, tools: ToolDispatcher): String = said(tools.userWords(text))

    /**
     * Front-end caliber: The front-end does not have a tool distributor; remove the on-screen instructions ([UserScreenMessage]) and the browser page descriptions ([AttachedPage]), then proceed with [said].
     * The ULTRON-PRO's response and attachment line do not count as user statements, and the front desk cannot verify the order during dispatch.
     */
    fun saidToDesk(text: String): String = said(AttachedPage.words(UserScreenMessage.parse(text).words))

    /** [text] Descriptions of each ability have been removed. */
    private fun typed(text: String): String = AttachmentLines.words(QuoteMessage.words(PageValues.ownWords(text)))

    private fun said(text: String): String {
        val words = PageValues.ownWords(text)
        val own = QuoteMessage.parse(words).quote?.takeIf { it.from == QuoteMessage.From.You }?.text
        return listOfNotNull(own, typed(words)).filter { it.isNotBlank() }.joinToString("\n")
    }
}
