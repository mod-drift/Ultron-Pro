package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceCallConversationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val parents = mapOf("task-1" to "main")

    @Test fun `The chat page is open to a regular session.,Get on with it.`() {
        assertEquals("main", VoiceCallConversation.pick("main", parents::get) { error("It shouldn't be new") })
    }

    @Test fun `Chat pages in the desk assignment sessions,Get back to his reception.,The previous call was still in.`() {
        assertEquals("main", VoiceCallConversation.pick("task-1", parents::get) { error("It shouldn't be new") })
    }

    @Test fun `Chat page is a blank new dialogue,Take the next one.,And the chat pages are on this.,Next time, it's still it.`() {
        var showing: String? = null
        val claim = { "fresh".also { showing = it } }
        val first = VoiceCallConversation.pick(showing, parents::get, claim)
        assertEquals("fresh", first)
        assertTrue(showing == "fresh")
        assertEquals(first, VoiceCallConversation.pick(showing, parents::get) { error("We shouldn't start new again") })
    }

    @Test fun `Father's conversation was deleted and the conversation started in the retention dialogue.,I'm not talking to you.`() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("child", "parent")
        // When the first round of fatherly dialogue is not set, the task assigned to this process remains with the father
        assertEquals("parent", VoiceCallConversation.pick("child", store::availableDeskParent) { error("It shouldn't be new") })

        store.append("parent", Turn("Check the car number for me", "We've got backstage on it", "succeeded"))
        store.append("child", Turn("Identification of early cars", "- We're leaving at 7:00", "succeeded"))
        store.delete("parent")

        val picked = VoiceCallConversation.pick("child", store::availableDeskParent) { error("It shouldn't be new") }
        assertEquals("child", picked)
        store.append(picked, Turn("I'll check the day after tomorrow", "I've got it", "succeeded"))
        assertFalse(store.exists("parent"))
        assertEquals(listOf("child"), store.list().map { it.id })
    }
}
