package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.learn.knowledge.ChannelFacts
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.learn.knowledge.entry
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.cap.web.FakeWebPort
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

class AgentLoopWebKnowledgeTest {
    private var n = 0
    private fun call(name: String, args: String = "{}") = Part.ToolCall("w${++n}", name, args)
    private fun reply(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
    private fun go(url: String) = reply(call("web_navigate", """{"url":"$url"}"""))
    private val observe get() = reply(call("phone_observe"))
    private val finish get() = com.wangzan101.ultronpro.core.testing.answerReply("ok")

    private fun List<Message>.userTexts() = filter { it.role == Role.User }.map { it.plainText() }
    private fun List<Message>.refs() = contextBodies(ContextKind.AppKnowledge, ContextKind.SiteKnowledge)

    private val shop = entry("shop", "Nice store", domains = listOf("shop.example.com"))
    private val news = entry("news", "Public information", domains = listOf("news.example.org"))

    private suspend fun run(task: String, store: KnowledgeStore, vararg script: ModelReply, web: FakeWebPort? = FakeWebPort(),
                            facts: (suspend () -> ChannelFacts)? = null): FakeModel {
        val m = FakeModel(*script)
        AgentLoop(m, toolDispatcher(FakeScreen(), web = web), "BASE", knowledge = store, channelFacts = facts).run(task)
        return m
    }

    @Test fun domainKnowledgeInjectedOnFirstVisit() = runTest {
        val m = run("Look at that", KnowledgeStore(listOf(shop)), go("https://shop.example.com/a"), observe, finish)
        assertTrue(m.requests[0].refs().isEmpty())
        // Opens the web page with a site and immediately follows the injection; then observe does not repeat the same site
        assertEquals(1, m.requests[1].refs().size)
        assertEquals(1, m.requests[2].refs().size)
        assertTrue(m.requests[2].refs()[0].contains("Text shop"))
    }

    @Test fun injectedFromNavigateAndReadPageResults() = runTest {
        // The result of opening the web page is a site: no need to wait for observe
        val nav = run("Look at that", KnowledgeStore(listOf(shop)), go("https://shop.example.com/a"), finish)
        assertEquals(1, nav.requests[1].refs().size)
        // The result of the page is that the page can recognize the new site after url: has cut the label
        val web = FakeWebPort().apply { page = page.copy(url = "https://news.example.org/today") }
        val read = run("Look at that", KnowledgeStore(listOf(shop, news)), go("https://shop.example.com/a"), reply(call("web_read_page")), finish, web = web)
        assertTrue(read.requests[2].refs().any { "Text news" in it })
    }

    @Test fun sameSiteNotInjectedTwice() = runTest {
        val web = FakeWebPort()
        val m = run("Look at that", KnowledgeStore(listOf(shop)), go("https://shop.example.com/a"), observe,
            go("https://m.shop.example.com/b"), observe, finish, web = web)
        assertEquals(1, m.requests.last().refs().size)
    }

    @Test fun sharesQuotaWithPackages() = runTest {
        // The task text hits two copies (mobile phone), and there are two more sites on the web page: up to 3 copies for each task
        val a = entry("a", "App", packages = listOf("com.a")); val b = entry("b", "Ethytkökt", packages = listOf("com.b"))
        val m = run("Armour.AppAnd BApp", KnowledgeStore(listOf(a, b, shop, news)),
            go("https://shop.example.com/"), observe, go("https://news.example.org/"), observe, finish)
        val refs = m.requests.last().refs()
        assertEquals(3, refs.size)
        assertFalse(refs.any { "Text news" in it })
    }

    @Test fun channelLineBeforeTask() = runTest {
        val xhs = entry("xhs", "Little Red Book", listOf("com.xingin.xhs"), listOf("xiaohongshu.com"))
        val m = run("Searching for camping plans on Little Red", KnowledgeStore(listOf(xhs)), finish,
            facts = { ChannelFacts(setOf("com.xingin.xhs"), emptySet(), true) })
        val texts = m.requests[0].userTexts()
        val line = texts.single { it.startsWith("Available channels: ") }
        assertEquals("Available channels: Small Red Book - app: installed (com.xingin.xhs); web: xiaohongshu.com", line)
        // Channels are in place at the first call to the model, and are ahead of reference
        val kinds = m.requests[0].map { ContextBuilder.kindOf(it) }
        assertTrue(kinds.indexOf(ContextKind.Channel) in 0 until kinds.indexOf(ContextKind.AppKnowledge))
        val none = run("Searching for camping plans on Little Red", KnowledgeStore(listOf(xhs)), finish)
        assertTrue(none.requests[0].userTexts().none { it.startsWith("Available channels: ") })
    }

    @Test fun webPromptOnlyWhenWebAvailable() = runTest {
        val groups = { offered: Set<String> -> com.wangzan101.ultronpro.core.capability.PromptEnv(offered, false).gate(SystemPrompt.read("groups")) }
        val phone = SystemPrompt.read("phone").lines().filterNot { "<!-- needs: phone_open_link -->" in it || "<!-- needs: phone_find_visually -->" in it }.joinToString("\n")
        val web = SystemPrompt.read("web").lines().filterNot { "<!-- needs: share_file -->" in it || "<!-- needs: web_run_site_command -->" in it || "<!-- needs: web_fetch -->" in it }.joinToString("\n")
        // Both groups are collected: only the entrance section and the channel selection section
        val collapsed = run("t", KnowledgeStore(emptyList()), finish)
        val entries = groups(setOf("phone_launch_app", "phone_set_alarm", "phone_system_command", "web_read_page", "web_navigate"))
        assertEquals("BASE\n\n$entries\n\n" + SystemPrompt.read("channels"), collapsed.system)
        // Open the web page, open the App: group, and expand the paragraphs in fixed order
        val withWeb = run("t", KnowledgeStore(emptyList()), go("https://shop.example.com/a"), reply(call("phone_launch_app", """{"package":"com.x"}""")), finish)
        assertEquals("BASE\n\n$entries\n\n" + SystemPrompt.read("channels") + "\n\n" + SystemPrompt.read("handover") + "\n\n" + phone + "\n\n" + web, withWeb.system)
        val phoneOnly = run("t", KnowledgeStore(emptyList()), reply(call("phone_launch_app", """{"package":"com.x"}""")), finish, web = null)
        assertEquals("BASE\n\n" + groups(setOf("phone_launch_app", "phone_set_alarm", "phone_system_command")) + "\n\n" + SystemPrompt.read("handover") + "\n\n" + phone, phoneOnly.system)
    }
}
