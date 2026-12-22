package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.core.miniapp.ActionResult
import com.wangzan101.ultronpro.core.miniapp.AppOrigin
import com.wangzan101.ultronpro.core.miniapp.IndexApp
import com.wangzan101.ultronpro.core.miniapp.PageCaller
import com.wangzan101.ultronpro.core.miniapp.MiniAppEntry
import com.wangzan101.ultronpro.core.miniapp.MiniAppPort
import com.wangzan101.ultronpro.core.miniapp.SaveOutcome
import com.wangzan101.ultronpro.core.miniapp.SaveRequest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The dialogue that was tied to small applications (the design of §11.2) was in front of the desk: the dialogue that was built by small applications was tied to the sub-conversation, and the "change" opened up the conversation with the front desk to which it belongs
 * What the user says there will be handled by the front desk opening a new sub-dialogue. The new sub-conversation must also start according to the bound conversation (pre-expanded, with business card).
 */
class MiniAppBoundConversationTest {
    private fun entry(id: String, conversation: String?) = MiniAppEntry(id, id, 1, 0L, 0L, 0L, AppOrigin.Own, conversation)

    // - Quiet. - Quiet
    private val parents = mapOf("child-1" to "desk", "child-2" to "desk", "other-child" to "other")

    @Test fun aNewDeskChildFindsTheAppBoundToItsSibling() {
        val entries = listOf(entry("ledger-3f9a", "child-1"))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-2", parents::get))
        // The front desk talks themselves
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "desk", parents::get))
    }

    @Test fun aNewDeskChildFindsTheAppBoundToItsDesk() {
        // "Reform" was never tied: a new conversation was tied up and the user's words were passed to the desk
        val entries = listOf(entry("ledger-3f9a", "desk"))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-1", parents::get))
    }

    @Test fun otherConversationsStayUnbound() {
        val entries = listOf(entry("ledger-3f9a", "child-1"), entry("price-8c21", null))
        assertNull(MiniApps.boundInDesk(entries, "other-child", parents::get))
        assertNull(MiniApps.boundInDesk(entries, "plain", parents::get))
    }

    @Test fun ownBindingWinsThenTheLatestInTheDesk() {
        val entries = listOf(entry("ledger-3f9a", "child-2"), entry("price-8c21", "child-1"))
        // The priority of being tied to yourself
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-2", parents::get))
        // It's all in the same desk conversation: take the last one in the register
        assertEquals("price-8c21", MiniApps.boundInDesk(entries, "desk", parents::get))
    }

    @Test fun theTaskPortAnswersBoundToThroughTheDesk() {
        val base = object : MiniAppPort {
            override fun list(): List<IndexApp> = emptyList()
            override fun card(id: String): String? = null
            override fun file(id: String, path: String): String? = null
            override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult = error("unused")
            override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult = error("unused")
            override fun undo(id: String, batch: Long, source: String): ActionResult = error("unused")
            override fun batchOf(id: String, table: String, row: Long): Long? = null
            override suspend fun save(req: SaveRequest): SaveOutcome = error("unused")
            override fun boundTo(conversationId: String): String? = null
            override fun signals(id: String, signals: Set<String>) {}
        }
        val port = MiniAppTaskPort(base, { null }, { }, bound = { if (it == "child-2") "ledger-3f9a" else null })
        assertEquals("ledger-3f9a", port.boundTo("child-2"))
        assertNull(port.boundTo("plain"))
    }
}
