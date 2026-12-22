package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.chat.ConversationSummary
import com.wangzan101.ultronpro.chat.PageOrigin
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy

/**
 * Which dialogue to follow when asked about ULTRON-PRO on a browser page (pure logic). Rules:
 * 1. Asked on the same page (the same URL, excluding the `#` after it), continue the most recent conversation, no matter how long it takes;
 * 2. Otherwise, if you have asked in [SAME_SITE_MS] on the same website (same host name), then the most recent one - click all the way through a website (search results → product page → shopping cart)
 * Still the same thing;
 * 3. does not open a new conversation.
 * Coming back to another page of the same website after a long time is probably for another matter, so Article 2 has a time limit; there is no time limit for the same page. Returning to this page is just the continuation of this page.
 */
object PageConversations {
    /** The time frame for "go on" on the same website: the last change is in here. */
    const val SAME_SITE_MS = 2 * 60 * 60 * 1000L

    /** [all] is the conversation list (most recently modified first, see [com.wangzan101.ultronpro.chat.ConversationStore.list]); [url] is the page you are looking at at the moment. */
    fun pick(all: List<ConversationSummary>, url: String, now: Long): ConversationSummary? {
        val page = pageKey(url)
        val host = WebUrlPolicy.host(url)
        val fromPages = all.filter { it.page != null }.sortedByDescending { it.updatedAt }
        return fromPages.firstOrNull { pageKey(it.page!!.url) == page }
            ?: fromPages.firstOrNull { host != null && it.page!!.host == host && now - it.updatedAt in 0..SAME_SITE_MS }
    }

    /** This page is recorded as the source of the conversation: URL, host name, title; if it is not a web page address, it is null. */
    fun origin(url: String, title: String): PageOrigin? {
        val host = WebUrlPolicy.host(url)?.takeIf { url.startsWith("http", ignoreCase = true) } ?: return null
        return PageOrigin(url, host, title.trim())
    }

    /** The site is used to identify "same page": remove the slash behind and at the end of `#`. */
    fun pageKey(url: String): String = url.substringBefore('#').trimEnd('/')
}
