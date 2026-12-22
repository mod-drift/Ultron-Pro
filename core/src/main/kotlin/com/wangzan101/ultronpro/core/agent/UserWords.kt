package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage
import com.wangzan101.ultronpro.core.tool.ToolDispatcher

/**
 * The user will use his own words in one sentence (start, interpolation, reply to queries, front desk check, and a caliber)
 * Quotations of memory, skills, and the original words checked by the front desk when dispatching orders are also recognized as what he said ([said]), and the answers of ULTRON-PRO quoted are not counted.
 * The values ​​([PageValues]) filled in the dispatch target in the small application page are all removed here, and it is the same for any caller (in the task, the front desk, and the self-introduction section).
 */
object UserWords {
    /**
     * [text] is the sentence after removing the screen description (see [UserScreenTurns]); then remove the page description of the browser page ([ToolDispatcher.userWords]),
     * The first quoted paragraph ([QuoteMessage]) and the last attachment line ([AttachmentLines]). If there are none, it means the original words; if only a paragraph is quoted, only words are selected, and only attachments are included, it is empty.
     */
    fun typed(text: String, tools: ToolDispatcher): String = typed(tools.userWords(text))

    /** Beyond [typed], the paragraph quoted by the user (the dialogue page refers to the type he typed at the time) is quoted together, and is placed in front; the answer given by ULTRON-PRO is only [typed]. */
    fun said(text: String, tools: ToolDispatcher): String = said(tools.userWords(text))

    /**
     * The caliber used by the front desk: The front desk does not have a tool distributor. The screen description ([UserScreenMessage]) and the page description of the browser page ([AttachedPage]) are removed first, and then [said] is used.
     * The answers and attachment lines cited by ULTRON-PRO are not counted as what the user said and cannot be verified by the front desk when dispatching orders.
     */
    fun saidToDesk(text: String): String = said(AttachedPage.words(UserScreenMessage.parse(text).words))

    /** [text] The description of each ability has been removed. */
    private fun typed(text: String): String = AttachmentLines.words(QuoteMessage.words(PageValues.ownWords(text)))

    private fun said(text: String): String {
        val words = PageValues.ownWords(text)
        val own = QuoteMessage.parse(words).quote?.takeIf { it.from == QuoteMessage.From.You }?.text
        return listOfNotNull(own, typed(words)).filter { it.isNotBlank() }.joinToString("\n")
    }
}
