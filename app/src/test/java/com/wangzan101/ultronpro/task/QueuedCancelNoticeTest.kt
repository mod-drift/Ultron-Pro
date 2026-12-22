package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.cap.telegram.TelegramAccount
import com.wangzan101.ultronpro.core.cap.telegram.TelegramApi
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.DeliveryState
import com.wangzan101.ultronpro.core.run.Outbox
import com.wangzan101.ultronpro.core.run.RunDeliveryIds
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.settings.KeyCipher
import com.wangzan101.ultronpro.telegram.TelegramChannel
import com.wangzan101.ultronpro.telegram.TelegramStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

/** The canceled channel task in the queue owes the channel ([queuedCancelDelivery]). */
class QueuedCancelNoticeTest {
    @get:Rule val texts = ChineseTexts()
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var channel: TelegramChannel
    private lateinit var peer: ChannelPeer

    private val testAccount = TelegramAccount(
        botToken = "123456:ABCdefGHIjklMNOpqrsTUVwxyz",
        botId = 123456L,
        botUsername = "ultronpro_test_bot",
        botName = "ULTRON-PRO",
        ownerUserId = 777L,
        ownerChatId = 777L,
        ownerUsername = "owner",
        ownerDisplayName = "Owner",
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val store = TelegramStore(tmp.newFolder("tg"), object : KeyCipher {
            override fun encrypt(plain: ByteArray): ByteArray = plain
            override fun decrypt(cipher: ByteArray): ByteArray = cipher
        })
        store.saveAccount(testAccount)
        store.setEnabled(true)
        peer = store.messagePeer(testAccount)!!
        channel = TelegramChannel(store, TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/')), log = {})
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    /** Get the next request; if the one you are waiting for is not sent, it will be regarded as failed after a while and will not hang all the time. */
    private fun request(what: String): RecordedRequest =
        checkNotNull(server.takeRequest(10, TimeUnit.SECONDS)) { "no $what request reached Telegram" }

    private fun RecordedRequest.messageId() = Json.parseToJsonElement(body.readUtf8()).jsonObject["message_id"]!!.jsonPrimitive.long

    @Test
    fun `a task cancelled while queued owes the channel a stopped result carrying its run key`() {
        val owed = queuedCancelDelivery(ChannelPeer("telegram", "owner", "c1"), "run-7", "c1")

        // The description is the same as the one that stopped when he ran; the number was the same job, and the registration confirmed that it was the same job
        assertEquals(TaskService.resultDelivery("result:run-7", "c1", TaskState.Cancelled, null), owed)
        assertEquals("Task stopped", owed.title)
        assertEquals("You stopped this mission", owed.text)
        assertEquals(RunDeliveryIds.runKey(Delivery.Notice(RunDeliveryIds.accepted("run-7"), "c1", "")), RunDeliveryIds.runKey(owed))
    }

    @Test
    fun `the stopped result deletes that task's own placeholder and leaves the earlier task's alone`() = runBlocking {
        fun sent(id: Int) = MockResponse().setBody("""{"ok":true,"result":{"message_id":$id,"chat":{"id":777,"type":"private"}}}""")
        fun deleted() = MockResponse().setBody("""{"ok":true,"result":true}""")
        val outbox = Outbox()
        val thinking = "ULTRON-PRO is thinking.."

        // Two tasks were registered in the same dialogue (the same one in line was confirmed) and one in each
        server.enqueue(sent(101)); server.enqueue(sent(102))
        outbox.deliver(channel, peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, thinking))
        outbox.deliver(channel, peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, thinking))
        request("first accepted"); request("second accepted")

        // The one that was in the back was canceled before running: a new "stop" was sent, and its own position was deleted, not registered 101
        server.enqueue(sent(103)); server.enqueue(deleted())
        assertEquals(DeliveryState.Delivered, outbox.deliver(channel, peer, queuedCancelDelivery(peer, "run-2", peer.threadId)).state)
        val result = request("stopped result")
        assertTrue(result.path!!, result.path!!.endsWith("/sendMessage"))
        assertEquals("You stopped this mission", Json.parseToJsonElement(result.body.readUtf8()).jsonObject["text"]!!.jsonPrimitive.content)
        val delete = request("placeholder delete")
        assertTrue(delete.path!!, delete.path!!.endsWith("/deleteMessage"))
        assertEquals(102L, delete.messageId())

        // First one's still in place: it's only been deleted
        server.enqueue(sent(104)); server.enqueue(deleted())
        outbox.deliver(channel, peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "It's done"))
        request("first task's result")
        assertEquals(101L, request("first task's placeholder delete").messageId())
    }
}
