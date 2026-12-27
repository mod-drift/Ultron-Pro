package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.chat.ConversationSummary
import com.wangzan101.ultronpro.chat.PageOrigin
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy

/**
 * When asking ULTRON-PRO on a page of browser page, which conversation follows (pure logic). Rules:
 * 1. If you asked on the same page (same URL, excluding the following `#`), then the most recent conversation, no matter how long the time has passed;
 * 2. Otherwise, on the same website (same hostname), if you have asked in [SAME_SITE_MS], then the most recent one—click down all the way to a website (search results → product page → shopping cart)
 *    Still the same thing;
 * 3. Start a new conversation if none of them exist. Users can select "New Dialogue" at any time.
 * If you come back to another page on the same website after a long time, it's usually a different matter, so the second rule has a time limit; There is no time limit on the same page; returning to this page means the next page.
 */
object PageConversations {
    /** Time limit for "Continue Asking" on the same website: the most recent change is within this limit. */
    const val SAME_SITE_MS = 2 * 60 * 60 * 1000L

    /** [all] is the dialogue list (most recently modified first, see [com.wangzan101.ultronpro.chat.ConversationStore.list]); [url] is the page being viewed at this moment. */
    fun pick(all: List<ConversationSummary>, url: String, now: Long): ConversationSummary? {
        val page = pageKey(url)
        val host = WebUrlPolicy.host(url)
        val fromPages = all.filter { it.page != null }.sortedByDescending { it.updatedAt }
        return fromPages.firstOrNull { pageKey(it.page!!.url) == page }
            ?: fromPages.firstOrNull { host != null && it.page!!.host == host && now - it.updatedAt in 0..SAME_SITE_MS }
    }

    /** This page records the origin of the conversation: URL, hostname, title; The web address is not null. */
    fun origin(url: String, title: String): PageOrigin? {
        val host = WebUrlPolicy.host(url)?.takeIf { url.startsWith("http", ignoreCase = true) } ?: return null
        return PageOrigin(url, host, title.trim())
    }

    /** For the URL used for 'Same Page': remove the slashes after and at the end of `#`. */
    fun pageKey(url: String): String = url.substringBefore('#').trimEnd('/')
}
