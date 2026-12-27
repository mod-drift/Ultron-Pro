package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage

/**
 * Can the [turn] round (starting from 0) be used as a branch point at this moment: the round is within the range, the round has ended, the dialogue is not blocked ([blocked]: there are tasks running or queued,
 * Deleting, the input box is busy, etc. are calculated by the caller). Whether the menu shows "branch from here" and whether to do something after clicking it, just look at it.
 */
internal fun canBranchAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    !blocked && turn in exchanges.indices && exchanges[turn].status.branchable

/** In the [turn] round, is it possible to "ask again from here", or is it possible to edit in place and repost after editing: it is possible to branch ([canBranchAt]), and what the user said in this round is not empty. Just look at it for menus and actions. */
internal fun canRetryAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    canBranchAt(exchanges, turn, blocked) && exchanges[turn].goal.isNotBlank()

/** The round in the message key '<prefix><Turn>'; null if it is not a message of this type. */
private fun turnOf(key: String, prefix: String): Int? =
    if (key.startsWith(prefix)) key.removePrefix(prefix).toIntOrNull() else null

/**
 * Can this message of long press be used as a branch point: only ULTRON-PRO's answer ('r<Turn>') and [canBranchAt] returns the round when it is established, otherwise null.
 * User words, interruptions, status cards, and process lines do not count.
 */
internal fun branchableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "r")?.takeIf { canBranchAt(exchanges, it, blocked) }

/** This round has ended (success, failure, and being stopped are all counted); those that are running, waiting for you to process, and queued are not counted. */
internal val ExchangeStatus.branchable: Boolean
    get() = when (this) {
        is ExchangeStatus.Done, is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> true
        else -> false
    }

/** The results of "ask again from here": new conversation number, pre-filled text, whether the original message has attachments/screens to be re-added. */
data class BranchRetry(
    val conversationId: String,
    val prefill: String,
    val needsReattach: Boolean,
    val failures: List<com.wangzan101.ultronpro.chat.RetryAttachmentResult> = emptyList(),
    val screenNeedsReattach: Boolean = false,
)

/**
 * Which of the user's own words can be "asked again from here" by long-pressing: 'u<Turn>' and [canRetryAt] returns the round when it is established, otherwise it is null.
 * Interruptions (`m…`), replies, and status cards do not count.
 */
internal fun retryableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "u")?.takeIf { canRetryAt(exchanges, it, blocked) }

/** The original text in that sentence could be re-asked: remove the webpage description, citations, attachment lines, and screen lines; Empty when only attachments/screens are sent. */
internal fun retryText(raw: String): String =
    UserScreenMessage.parse(AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(PageValues.plain(raw)))).words).words.trim()

/** Original message with attachment or screen: When asking again, it will not be automatically added; the interface prompts you to add it again. */
internal fun needsReattach(raw: String): Boolean {
    val attached = AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(raw)))
    return attached.hasAttachments || UserScreenMessage.parse(attached.words).hasScreen
}

/**
 * Decomposes a sent user message `goal` into its editable text + quote and any attached
 * web-page / attachment / screen metadata that must be preserved across in-place edits.
 */
internal data class EditableMessageParts(
    val page: AttachedPage.Page?,
    val quote: QuoteMessage.Quote?,
    val files: List<Pair<String, String>>,
    val screens: List<String>,
    val words: String,
) {
    val hasNonTextPayload: Boolean
        get() = page != null || files.isNotEmpty() || screens.isNotEmpty()

    fun canSave(newWords: String): Boolean = newWords.trim().isNotEmpty() || hasNonTextPayload

    /** If corrected, reassemble the webpage, citations, attachments, and screen as before; The modified text is the same as sending in the input box, removing the tags from the mini app page values (see [PageValues]). */
    fun compose(newWords: String, newQuote: QuoteMessage.Quote?): String =
        composeWithQuotes(newWords, newQuote?.let { QuoteMessage.Quotes(it.from, listOf(QuoteMessage.AnnotatedQuote(it.text))) })

    /**
     * The editing interface places references in the pending list (you can write comments and multiple paragraphs): then rephrase them using the multi-paragraph format of [QuoteMessage.compose].
     * Only by saving can you read them back; When there is only a paragraph without annotations, the writing style is consistent byte-by-character compared to a single note.
     */
    fun composeWithQuotes(newWords: String, newQuotes: QuoteMessage.Quotes?): String {
        var body = screens.foldRight(PageValues.plain(newWords).trim()) { id, acc -> UserScreenMessage.compose(id, acc) }
        if (files.isNotEmpty()) body = com.wangzan101.ultronpro.core.agent.AttachmentLines.compose(body, files)
        body = if (newQuotes != null) QuoteMessage.compose(newQuotes, body) else body
        if (page != null) body = AttachedPage.compose(page, body)
        return body
    }

    /** This sentence without attachment lines (when resending, attachments are sent separately with attachments, and it picks up the file lines back). */
    fun withoutFiles(): String = copy(files = emptyList()).compose(words, quote)

    companion object {
        fun canSave(rawGoal: String, newWords: String): Boolean = parse(rawGoal).canSave(newWords)

        fun parse(raw: String): EditableMessageParts {
            val paged = AttachedPage.parse(raw)
            val quoted = QuoteMessage.parse(paged.words)
            val attached = com.wangzan101.ultronpro.core.agent.AttachmentLines.parse(quoted.words)
            val screened = UserScreenMessage.parse(attached.words)
            return EditableMessageParts(
                page = paged.page,
                quote = quoted.quote,
                files = attached.files,
                screens = screened.screens,
                words = PageValues.plain(screened.words),
            )
        }
    }
}
