package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.core.miniapp.ActionResult
import com.wangzan101.ultronpro.core.miniapp.AppOrigin
import com.wangzan101.ultronpro.core.miniapp.IndexApp
import com.wangzan101.ultronpro.core.miniapp.PageCaller
import com.wangzan101.ultronpro.core.miniapp.MiniAppEntry
import com.wangzan101.ultronpro.core.miniapp.MiniAppMark
import com.wangzan101.ultronpro.core.miniapp.MiniAppPort
import com.wangzan101.ultronpro.core.miniapp.SaveOutcome
import com.wangzan101.ultronpro.core.miniapp.SaveRequest
import com.wangzan101.ultronpro.miniapp.ui.MiniAppChatItem
import com.wangzan101.ultronpro.miniapp.ui.miniAppChatItems
import com.wangzan101.ultronpro.miniapp.ui.undoneBy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The small application card in the dialogue: the mission has a record of what was written in ([MiniAppTaskPort]), the dialogue page is spelled in cards and the line "Recorded in...". */
class MiniAppChatMarksTest {
    private val entry = MiniAppEntry("ledger-3f9a", "Recording", 1, 0L, 0L, 0L, AppOrigin.Own)

    private class FakePort(val runResult: ActionResult, val saveResult: SaveOutcome) : MiniAppPort {
        override fun list(): List<IndexApp> = emptyList()
        override fun card(id: String): String? = null
        override fun file(id: String, path: String): String? = null
        override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult = runResult
        override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult = runResult
        override fun undo(id: String, batch: Long, source: String): ActionResult = runResult
        override fun batchOf(id: String, table: String, row: Long): Long? = null
        override suspend fun save(req: SaveRequest): SaveOutcome = saveResult
        override fun boundTo(conversationId: String): String? = null
        override fun signals(id: String, signals: Set<String>) {}
    }

    private val req = SaveRequest(null, null, JsonObject(emptyMap()), null, emptyList(), "", confirmDestructive = false, conversationId = null)

    @Test fun taskPortNotesSavesAndWrites() = runBlocking {
        val marks = mutableListOf<MiniAppMark>()
        val port = MiniAppTaskPort(FakePort(ActionResult.Wrote(7L, "insert", listOf(1L)), SaveOutcome.Saved(entry, true, emptyList())),
            nameOf = { if (it == "ledger-3f9a") "Recording" else null }, onMark = { marks += it })
        port.save(req)
        port.run("ledger-3f9a", "add", JsonObject(emptyMap()), "ultronpro", allowAsk = false)
        // Use a number if you can't find a name
        port.run("gone-1", "add", JsonObject(emptyMap()), "ultronpro", allowAsk = false)
        assertEquals(listOf(MiniAppMark("ledger-3f9a", "Recording"), MiniAppMark("ledger-3f9a", "Recording", 7L), MiniAppMark("gone-1", "gone-1", 7L)), marks)
    }

    @Test fun taskPortIgnoresRejectionsAndReads() = runBlocking {
        val marks = mutableListOf<MiniAppMark>()
        val port = MiniAppTaskPort(FakePort(ActionResult.Rejected("no_app", "no"), SaveOutcome.Invalid(listOf("bad"))), { "Recording" }, { marks += it })
        port.save(req)
        port.run("ledger-3f9a", "add", JsonObject(emptyMap()), "ultronpro", allowAsk = false)
        port.query("ledger-3f9a", "list", null, JsonObject(emptyMap()), forModel = true)
        assertEquals(emptyList<MiniAppMark>(), marks)
    }

    @Test fun chatItemsDedupeSavesAndKeepEachBatch() {
        val marks = listOf(
            MiniAppMark("a", "Account books"),
            MiniAppMark("a", "a", 3L),
            MiniAppMark("a", "Account book"),
            MiniAppMark("a", "a", 3L),
            MiniAppMark("a", "a", 4L),
        )
        assertEquals(
            listOf(MiniAppChatItem.Card("a", "Account book"), MiniAppChatItem.Wrote("a", "a", 3L), MiniAppChatItem.Wrote("a", "a", 4L)),
            miniAppChatItems(marks),
        )
    }

    @Test fun undoCountsAlreadyUndoneAsUndone() {
        assertTrue(undoneBy(ActionResult.Wrote(9L, "undo", listOf(1L))))
        assertTrue(undoneBy(ActionResult.Rejected("already_undone", "x")))
        assertFalse(undoneBy(ActionResult.Rejected("nothing_to_undo", "x")))
        assertFalse(undoneBy(null))
    }
}
