package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class FileFollowUpStoreTest {
    private fun item(id: String, conversation: String = "c", text: String = id,
        source: QueuedSource = QueuedSource.Explicit) = QueuedFollowUp(id, conversation, text, 1L, source)

    @Test fun saveAndReloadKeepsOrderTextAndSource() {
        val dir = Files.createTempDirectory("ultronpro-followups").toFile()
        try {
            val file = dir.resolve("followups.json")
            val queue = FollowUpQueue(FileFollowUpQueueStore(file))
            queue.add(item("a1", "a", "First"))
            queue.add(item("b1", "b", "Second", QueuedSource.Fallback))
            queue.add(item("a2", "a", "Third"))
            val reopened = FollowUpQueue(FileFollowUpQueueStore(file))
            assertEquals(listOf("a1", "b1", "a2"), reopened.changes.value.map { it.id })
            assertEquals(listOf("First", "Second", "Third"), reopened.changes.value.map { it.text })
            assertEquals(QueuedSource.Fallback, reopened.changes.value[1].source)
            assertEquals(1L, reopened.changes.value[0].createdAt)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun channelFollowUpKeepsItsIdentityAndUnlockPolicyAfterReload() {
        val dir = Files.createTempDirectory("ultronpro-followups").toFile()
        try {
            val file = dir.resolve("followups.json")
            val peer = ChannelPeer("slack", "owner", "thread", group = "group", replyReference = "123.1")
            val item = QueuedFollowUp(
                "message-2", "thread", "Second item", 2L, QueuedSource.Fallback,
                provenance = RunProvenance(RunOrigin.Channel, Attendance.Reachable),
                channelPeer = peer, channelMessageId = "message-2",
            )
            assertTrue(FollowUpQueue(FileFollowUpQueueStore(file)).add(item))

            val restored = FollowUpQueue(FileFollowUpQueueStore(file)).changes.value.single()

            assertEquals(item, restored)
            val authorized = taskUnlockAuthorization(restored.provenance.origin, restored.channelPeer, unlockEnabled = { true }) { channelId ->
                { candidate: com.wangzan101.ultronpro.core.run.ChannelPeer -> candidate == peer }.takeIf { channelId == peer.channelId }
            }
            assertTrue(requireNotNull(authorized).invoke())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun claimedIsNotPersistedSoACrashRequeuesIt() {
        val dir = Files.createTempDirectory("ultronpro-followups").toFile()
        try {
            val file = dir.resolve("followups.json")
            val queue = FollowUpQueue(FileFollowUpQueueStore(file))
            queue.add(item("a1", text = "Don't throw it"))
            assertEquals(1, queue.claimNext({ true }).size)
            assertEquals(1, queue.changes.value.count { it.claimed })
            // Process is being killed at this moment: reopening, this one is still pending and will not disappear in silence
            val reopened = FollowUpQueue(FileFollowUpQueueStore(file))
            assertEquals(listOf("a1"), reopened.changes.value.map { it.id })
            assertFalse(reopened.changes.value.single().claimed)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun corruptFileIsPreservedAndQueueStartsEmpty() {
        val dir = Files.createTempDirectory("ultronpro-followups").toFile()
        try {
            val file = dir.resolve("followups.json")
            file.writeText("not json")
            val queue = FollowUpQueue(FileFollowUpQueueStore(file))
            assertTrue(queue.changes.value.isEmpty())
            // Move original file to .corrupt-*, not empty queue over
            assertFalse(file.exists())
            assertTrue(dir.listFiles().orEmpty().any { it.name.startsWith("followups.json.corrupt-") })
            // You can write as usual afterwards
            queue.add(item("a1"))
            assertEquals(listOf("a1"), FollowUpQueue(FileFollowUpQueueStore(file)).changes.value.map { it.id })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun dropConversationPersists() {
        val dir = Files.createTempDirectory("ultronpro-followups").toFile()
        try {
            val file = dir.resolve("followups.json")
            val queue = FollowUpQueue(FileFollowUpQueueStore(file))
            queue.add(item("a1", "a"))
            queue.add(item("b1", "b"))
            queue.dropConversation("a")
            assertEquals(listOf("b1"), FollowUpQueue(FileFollowUpQueueStore(file)).changes.value.map { it.id })
        } finally {
            dir.deleteRecursively()
        }
    }
}
