package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.core.agent.AttachmentLines
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage
import com.wangzan101.ultronpro.chat.ui.AttachmentMessage
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.ChatTarget
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/**
 * One hit. [inTitle] means there are words in the title; the fragment is taken from the text, and it is null when there is no suitable text fragment.
 * [target] is the chat message where the text is hit; it is null when only the title is hit.
 */
data class ConversationHit(
    val id: String,
    val inTitle: Boolean,
    val snippet: String?,
    val score: Int,
    val target: ChatTarget? = null,
)

/** The result of a text search; [truncated] is true to indicate that there are more hits that have not been returned. */
data class SearchResult(val hits: List<ConversationHit>, val truncated: Boolean = false)

/**
 * Sidebar search: look at the words that can be seen in the dialogue title and dialogue (as indicated on the bubble by user words and plug-ins, see [shown]; assistant ' s answer).
 *
 * The text is cached according to the modification time of the conversation file: the file will not be parsed if it does not change. Read the file through [turnsOf] (which is the analysis of [ConversationStore]),
 * Without taking the store lock, the background task will not be blocked by the search when it is added to the conversation at the end.
 */
class ConversationSearch(
    private val fileOf: (String) -> File,
    private val turnsOf: (File) -> List<Turn>?,
) {
    /** A cached text. [updatedAt] is [ConversationSummary.updatedAt], reread if it changes. */
    private data class Entry(val updatedAt: Long, val body: Body)

    /** A visible text and its corresponding message in the chat page. */
    private data class Segment(val text: String, val target: ChatTarget)

    /** Visible text in a conversation, in order of appearance; fragments are taken from one of the paragraphs. */
    private data class Body(val segments: List<Segment>, val firstUser: String?)

    private val lock = Any()
    private val cache = HashMap<String, Entry>()

    /**
     * Only check the title (pure memory), it will be displayed immediately when input. The title only counts if all the words are in it;
     * There is a word that is only in the main text and will not be displayed until [search] scans the main text.
     */
    fun titleMatches(query: String, candidates: List<ConversationSummary>): List<ConversationHit> {
        val terms = termsOf(query)
        if (terms.isEmpty()) return emptyList()
        val hits = candidates.mapNotNull { c ->
            val inTitle = terms.map { c.title.contains(it, ignoreCase = true) }
            if (inTitle.any { !it }) return@mapNotNull null
            ConversationHit(
                c.id, inTitle = true, snippet = null,
                score = score(titleAll = true, bodyAll = false, titleCount = terms.size, titlePrefix = prefix(c.title, terms.first())),
            )
        }
        return ranked(hits, candidates).take(MAX_HITS)
    }

    /** Check the title and text. Called on the IO thread; check once for cancellation after reading each dialogue, and stop early if the input changes. */
    suspend fun search(query: String, candidates: List<ConversationSummary>): SearchResult {
        val terms = termsOf(query)
        if (terms.isEmpty()) return SearchResult(emptyList())
        val hits = ArrayList<ConversationHit>(candidates.size)
        val alive = HashSet<String>(candidates.size)
        for (c in candidates) {
            currentCoroutineContext().ensureActive()
            alive += c.id
            val body = if (c.updatedAt == 0L) Body(emptyList(), null) else body(c)
            val inTitle = terms.map { c.title.contains(it, ignoreCase = true) }
            val inBody = terms.map { t -> body.segments.any { it.text.contains(t, ignoreCase = true) } }
            // Each word appears in at least one of the headings or the body of the text
            if (inTitle.indices.any { !inTitle[it] && !inBody[it] }) continue
            val titleAll = inTitle.all { it }
            val best = bestSegment(body.segments, terms)
            // The title is the first sentence (or the name of the document when only one document is issued) and the same sentence is not repeated as a stub when the title has been struck;
            // The title is a good or modified one, and the first sentence is not the same as the other
            val sameAsTitle = { text: String -> text == c.title || (text == body.firstUser && ChatCopy.plainTitle(text) == c.title) }
            val snippet = best?.takeIf { !(titleAll && sameAsTitle(it.text)) }?.let(::window)
            hits += ConversationHit(
                c.id, inTitle = inTitle.any { it }, snippet = snippet,
                score = score(titleAll, inBody.all { it }, inTitle.count { it }, prefix(c.title, terms.first())),
                target = best?.target,
            )
        }
        synchronized(lock) { cache.keys.retainAll(alive) }
        val sorted = ranked(hits, candidates)
        return SearchResult(sorted.take(MAX_HITS), truncated = sorted.size > MAX_HITS)
    }

    /** Clear the text cache; called when the sidebar is closed, so as not to occupy the text of all conversations after one search. */
    fun clear() {
        synchronized(lock) { cache.clear() }
    }

    private fun body(c: ConversationSummary): Body {
        val cached = synchronized(lock) { cache[c.id] }
        if (cached != null && cached.updatedAt == c.updatedAt) return cached.body
        val turns = runCatching { turnsOf(fileOf(c.id)) }.getOrNull().orEmpty()
        val segments = ArrayList<Segment>()
        turns.forEachIndexed { index, turn -> segments += visibleText(turn, index) }
        // Just watch the first round: the first one only sends the attachment, it types empty on the screen, not tops the next round
        val firstUser = turns.firstOrNull()?.let { shown(it.userText).first() }?.takeIf(String::isNotBlank)
        val body = Body(segments, firstUser)
        synchronized(lock) { cache[c.id] = Entry(c.updatedAt, body) }
        return body
    }

    /**
     * Words that the user and assistant can see in the round; only one copy is left in the same round. Users' words and plug-ins are taken by [shown];
     * [Turn.result] is the determined ending code (done, partial...). It is not displayed on the dialogue page and is not used for search.
     */
    private fun visibleText(t: Turn, turnIndex: Int): List<Segment> = buildList {
        fun put(s: String?, target: ChatTarget) {
            s?.takeIf(String::isNotBlank)?.let { add(Segment(it, target)) }
        }
        shown(t.userText).forEach { put(it, ChatTarget.Message(turnIndex, null)) }
        t.steers.forEachIndexed { index, steer ->
            shown(steer).forEach { put(it, ChatTarget.Message(turnIndex, index)) }
        }
        t.finishedReplies.forEachIndexed { index, reply ->
            put(reply, ChatTarget.Reply(turnIndex, index, interrupted = false))
        }
        t.interruptedReplies.forEachIndexed { index, reply ->
            put(reply, ChatTarget.Reply(turnIndex, index, interrupted = true))
        }
        val status = ChatTarget.Status(turnIndex, t.runId.takeIf { t.status == DeskTurn.REPORT_STATUS })
        put(t.outcome, status)
        put(t.note, status)
    }.distinctBy { it.text }

    /**
     * The words that the user says (opening words, interpolations) are displayed on the bubble, the same way they are removed: the web page shows the site and the selected word, the quote is the quote, and the text is not used
     * The file card displays the file name (photos only display images), and the screen displays screenshots. The page description lines, the reference header, the path in the attachment line, and the screen line are not displayed.
     * The search is not done (the column headings are also removed); the document size card is not searched, so that the KB is not searched for every conversation with the attachment.
     * The first item is the word typed by the user this time, which may be an empty string.
     */
    private fun shown(text: String): List<String> {
        val paged = AttachedPage.parse(PageValues.plain(text))
        val quoted = QuoteMessage.parse(paged.words)
        val attached = AttachmentLines.parse(quoted.words)
        val words = UserScreenMessage.parse(attached.words).words
        val page = paged.page
        val files = attached.files.map { (path, _) -> path.substringAfterLast('/') }.filterNot(AttachmentMessage::isPhoto)
        return listOf(words) + listOfNotNull(page?.let { WebUrlPolicy.host(it.url) ?: it.url }, page?.selection, quoted.quote?.text) + files
    }

    /** The paragraph with the most hit words; if there are the same number of words, the one with the highest hit position will be used. */
    private data class Best(val text: String, val target: ChatTarget, val index: Int, val length: Int)

    private fun bestSegment(segments: List<Segment>, terms: List<String>): Best? {
        var best: Best? = null
        var bestCount = 0
        for (seg in segments) {
            var count = 0
            var first = -1
            var firstLength = 0
            for (term in terms) {
                val i = seg.text.indexOf(term, ignoreCase = true)
                if (i < 0) continue
                count++
                if (first < 0 || i < first) {
                    first = i
                    firstLength = term.length
                }
            }
            if (count == 0) continue
            if (count > bestCount || (count == bestCount && (best == null || first < best.index))) {
                best = Best(seg.text, seg.target, first, firstLength)
                bestCount = count
            }
        }
        return best
    }

    /** Leave a paragraph before and after the hit, wrap the line into a space; add an ellipsis at the truncation point. */
    private fun window(best: Best): String {
        val text = best.text
        val start = (best.index - SNIPPET_BEFORE).coerceAtLeast(0)
        val end = (best.index + best.length + SNIPPET_AFTER).coerceAtMost(text.length)
        val head = if (start > 0) "…" else ""
        val tail = if (end < text.length) "…" else ""
        val piece = text.substring(safeStart(text, start), safeEnd(text, end)).replace(SPACE, " ").trim()
        return head + piece + tail
    }

    /** Don’t cut the emoji proxy pair in half: when the starting point falls on the lower proxy, move it forward one position. */
    private fun safeStart(text: String, index: Int): Int {
        var i = index.coerceIn(0, text.length)
        if (i in 1 until text.length && Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) i--
        return i
    }

    /** When the end point falls on the low agent, move back one position to keep this pair intact. */
    private fun safeEnd(text: String, index: Int): Int {
        var i = index.coerceIn(0, text.length)
        if (i in 1 until text.length && Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) i++
        return i
    }

    private fun score(titleAll: Boolean, bodyAll: Boolean, titleCount: Int, titlePrefix: Boolean): Int =
        (if (titleAll) 100 else if (titleCount > 0) 40 else 0) +
            (if (bodyAll) 30 else 0) +
            titleCount * 5 +
            (if (titlePrefix) 15 else 0)

    private fun prefix(title: String, term: String): Boolean = title.startsWith(term, ignoreCase = true)

    /** The one with the highest score is in front; the one with the same time score that is on top is in front, and then the most recently modified ranking is ranked. */
    private fun ranked(hits: List<ConversationHit>, candidates: List<ConversationSummary>): List<ConversationHit> {
        val byId = candidates.associateBy { it.id }
        return hits.sortedWith(
            compareByDescending<ConversationHit> { it.score }
                .thenByDescending { byId[it.id]?.pinnedAt != null }
                .thenByDescending { byId[it.id]?.updatedAt ?: 0L }
                .thenBy { it.id },
        )
    }

    companion object {
        /** The maximum number of items returned at one time; any more items will only be displayed. */
        const val MAX_HITS = 100

        private const val MAX_TERMS = 8
        private const val SNIPPET_BEFORE = 24
        private const val SNIPPET_AFTER = 48
        // Java It's... \s Only admit it. ASCII Space,Full-angle spaces and paste from the Chinese input method NBSP And it's a separation.
        private val SPACE = Regex("[\\s\\u3000\\u00A0]+")

        /** Query is divided into keywords: separated by white space, empty and repeated ones are not counted, up to 8. */
        fun termsOf(query: String): List<String> =
            query.trim().split(SPACE).filter(String::isNotEmpty).distinct().take(MAX_TERMS)
    }
}
