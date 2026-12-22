package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage

/**
 * Can the [turn] round (starting from 0) be used as a branch point at this moment: the round is within the range, the round has ended, the dialogue is not blocked ([blocked]: there are tasks running or queued,
 * Deletes, enters a box busy, etc., and is calculated by the caller. The menu does not show " branch from here" and does not do it after the dot, but only looks at it.
 */
internal fun canBranchAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    !blocked && turn in exchanges.indices && exchanges[turn].status.branchable

/** The [turn] wheel can be asked here and can it be edited and reproduced: the branch ([canBranchAt]) and the user's words are not empty. The menu and the actions are only about it. */
internal fun canRetryAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    canBranchAt(exchanges, turn, blocked) && exchanges[turn].goal.isNotBlank()

/** Message Key `<prefix><Round>` The wheel in.;Not when this type of message is null。 */
private fun turnOf(key: String, prefix: String): Int? =
    if (key.startsWith(prefix)) key.removePrefix(prefix).toIntOrNull() else null

/**
 * Is this long-pressed message a branch point?:Only UltronPro Answer(`r<Round>`)and [canBranchAt] Return rotations when set up,Otherwise... null。
 * User words, interruptions, status cards, and process lines are not counted.
 */
internal fun branchableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "r")?.takeIf { canBranchAt(exchanges, it, blocked) }

/** This round has ended (success, failure, and being stopped are all counted); those running, waiting for you to process, and queued are not counted. */
internal val ExchangeStatus.branchable: Boolean
    get() = when (this) {
        is ExchangeStatus.Done, is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> true
        else -> false
    }

/** The result of the "Require from here": new dialogue numbers, prefilled text, whether the original message contains the attached / screen to be re-added. */
data class BranchRetry(
    val conversationId: String,
    val prefill: String,
    val needsReattach: Boolean,
    val failures: List<com.wangzan101.ultronpro.chat.RetryAttachmentResult> = emptyList(),
    val screenNeedsReattach: Boolean = false,
)

/**
 * Which user would "recall" it?:`u<Round>` and [canRetryAt] Return rotations when set up,Otherwise... null。
 * Interruptions (`m…`), answers, and status cards do not count.
 */
internal fun retryableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "u")?.takeIf { canRetryAt(exchanges, it, blocked) }

/** The text in the original sentence that can be asked again: remove the web page description, quotation, attachment line and screen line; it will be empty when only attachments/screens are sent. */
internal fun retryText(raw: String): String =
    UserScreenMessage.parse(AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(PageValues.plain(raw)))).words).words.trim()

/** The original message contains attachments or screens: they will not be automatically attached when you ask again, and the interface will prompt you to re-add them accordingly. */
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

    /** After modification, the web page, quotation, attachment, and screen will be spelled back as they are; the modified words will be the same as those sent in the input box, removing the mark of the page value of the mini-application (see [PageValues]). */
    fun compose(newWords: String, newQuote: QuoteMessage.Quote?): String =
        composeWithQuotes(newWords, newQuote?.let { QuoteMessage.Quotes(it.from, listOf(QuoteMessage.AnnotatedQuote(it.text))) })

    /**
     * Put the quote in the to-be-sent list in the editing interface (you can write comments and have multiple paragraphs): press [QuoteMessage.compose] to spell it back in multiple paragraphs,
     * You can only read it back if you save it; when there is only one paragraph and no comments, it is the same as the writing method of a single paragraph byte by byte.
     */
    fun composeWithQuotes(newWords: String, newQuotes: QuoteMessage.Quotes?): String {
        var body = screens.foldRight(PageValues.plain(newWords).trim()) { id, acc -> UserScreenMessage.compose(id, acc) }
        if (files.isNotEmpty()) body = com.wangzan101.ultronpro.core.agent.AttachmentLines.compose(body, files)
        body = if (newQuotes != null) QuoteMessage.compose(newQuotes, body) else body
        if (page != null) body = AttachedPage.compose(page, body)
        return body
    }

    /** This sentence does not include the attachment line (when resending, the attachment will be sent separately with the attachment, which will take the file line back). */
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
