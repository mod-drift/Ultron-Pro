package com.wangzan101.ultronpro.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PersonalHistoryImportTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun personalFile(files: File, body: String) =
        File(files, "personal/main-v1.json").apply { parentFile!!.mkdirs(); writeText(body) }

    /** The old PAB conversation was moved to a normal conversation: each user round, followed by the responses (including the results of the mission that was later delivered) and the old directory was removed. */
    @Test fun oldPersonalHistoryBecomesOneOrdinaryConversation() {
        val files = tmp.newFolder("files")
        personalFile(files, """{"messages":[
            "id": "0", "role": "assistant"; "text": "Welcome"; "at":1"
            "id": "1", "role": "user", "text": "at": "10", "taskId":null"
            "id": "2", "role": "assistant": "text": "All right, I'll check it out." "at":11"
            {id: < 3: < role: < text: < 80: < at: 20: taskId: }
            "id": "4", "role": "user", "text": "Thank you," "at":30"
        "tasks": ["id": "t1", "conversationId": "c1"; "title": "goal": "goal": "1", "at": "10"], "summary": "x"; "covered":0"""")
        File(files, "personal/replays/t1").mkdirs()
        val store = ConversationStore(tmp.newFolder("chats"))

        assertTrue(PersonalHistoryImport.run(files, store, "Personal assistant"))

        val turns = store.turns(PersonalHistoryImport.CONVERSATION_ID)
        assertEquals(listOf("Check my power", "Thank you"), turns.map { it.userText })
        assertEquals("Welcome.\n\nOkay, I'll check.\n\nElectricity 80%", turns[0].outcome)
        assertEquals(10L, turns[0].atMs)
        assertEquals("Personal assistant", store.title(PersonalHistoryImport.CONVERSATION_ID))
        assertFalse(File(files, "personal").exists())
    }

    /** Running it again (such as being killed halfway through the move, or restoring an old backup) will not overwrite the conversation that has been moved. */
    @Test fun runningAgainNeverOverwritesTheImportedConversation() {
        val files = tmp.newFolder("files")
        val store = ConversationStore(tmp.newFolder("chats"))
        personalFile(files, """♪ "messages": ["id": "1", "role": "user", "text": "First": "at": "1"]""")
        PersonalHistoryImport.run(files, store, "Personal assistant")
        personalFile(files, """♪ "messages": ["id": "1", "role": "user", "text": "Second": "at": "1"]""")

        assertFalse(PersonalHistoryImport.run(files, store, "Personal assistant"))
        assertEquals(listOf("First time"), store.turns(PersonalHistoryImport.CONVERSATION_ID).map { it.userText })
        assertFalse(File(files, "personal").exists())
    }

    @Test fun recoveryCopySurvivesImportAndLaterStartupWithoutHistory() {
        val files = tmp.newFolder("files")
        val store = ConversationStore(tmp.newFolder("chats"))
        val history = personalFile(files, """♪ "messages": ["role": "user", "text": "New Record" ]""")
        val recovery = File(history.path + ".unreadable-111").apply { writeText("Old record") }
        val replay = File(files, "personal/replays/t1").apply { mkdirs() }

        assertTrue(PersonalHistoryImport.run(files, store, "Personal assistant"))
        assertFalse(history.exists())
        assertFalse(replay.exists())
        assertEquals("Old record", recovery.readText())
        assertFalse(PersonalHistoryImport.run(files, store, "Personal assistant"))
        assertEquals("Old record", recovery.readText())
    }

    @Test fun nothingToImportLeavesConversationsAlone() {
        val files = tmp.newFolder("files")
        val store = ConversationStore(tmp.newFolder("chats"))
        assertFalse(PersonalHistoryImport.run(files, store, "Personal assistant"))
        assertFalse(store.exists(PersonalHistoryImport.CONVERSATION_ID))
    }
}
