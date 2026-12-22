package com.wangzan101.ultronpro.wechat

import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.run.ChannelGateway
import com.wangzan101.ultronpro.core.run.ChannelInput
import com.wangzan101.ultronpro.core.run.ChannelInputSink
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.MemoryOwnerIdentity
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.SendOutcome
import com.wangzan101.ultronpro.core.cap.wechat.WechatAccount
import com.wangzan101.ultronpro.core.cap.wechat.WechatApi
import com.wangzan101.ultronpro.settings.KeyCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class WechatChannelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val cipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }

    private fun response(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Test fun imageReplyWhoseQuestionChangesDuringImportIsDiscarded() = runBlocking {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            store.setEnabled(true)
            val peer = store.peer("owner")
            val original = Delivery.Ask("first", peer.threadId, "first", Delivery.Ask.Kind.Input, "Which photo?")
            var active = original
            var imported: Boolean? = null
            val images = object : WechatImageFiles {
                override suspend fun receive(peer: ChannelPeer, images: List<WechatImageSource>,
                    accept: (List<SavedWechatImage>) -> Boolean): Boolean {
                    active = original.copy(id = "replacement", askId = "replacement")
                    return accept(emptyList()).also { imported = it }
                }

                override suspend fun read(image: Delivery.Image): ByteArray = error("Unexpected image export")
            }
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "test"), { active }, {}, images)
            rejectUnexpectedRouting(peer) { active }.start(channel).use {
                server.enqueue(response("""{"get_updates_buf":"next","msgs":[{
                    "message_id":"image-reply","from_user_id":"owner","message_type":1,"context_token":"ctx",
                    "item_list":[{"type":1,"text_item":{"text":"this one"}},{"type":2,"image_item":{}}]}]}"""))
                channel.pollOnce()
            }

            assertEquals(false, imported)
            assertTrue(store.hasMessage("image-reply"))
            assertTrue(store.pending().isEmpty())
            assertEquals("next", store.cursor())
        }
    }

    @Test fun journaledImageReplyFromBeforeUpgradeDoesNotStartAnotherTaskOnReplay() = runBlocking {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val dir = tmp.newFolder()
            val original = WechatStore(dir, cipher)
            original.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            original.setEnabled(true)
            val peer = original.peer("owner")
            assertTrue(original.journal("image-reply", peer, "Annex: /workspace/inbox/wechat-1 (2).jpg (25 B)", "old"))
            val store = WechatStore(dir, cipher)
            val active = Delivery.Ask("current", peer.threadId, "current", Delivery.Ask.Kind.Input, "Which photo?")
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "test"), { active }, {})

            rejectUnexpectedRouting(peer) { active }.start(channel).use {
                server.enqueue(response("""{"get_updates_buf":"next"}"""))
                channel.pollOnce()
            }

            assertTrue(store.hasMessage("image-reply"))
            assertTrue(store.pending().isEmpty())
        }
    }

    private fun rejectUnexpectedRouting(peer: ChannelPeer, activeAsk: () -> Delivery.Ask) =
        ChannelGateway(MemoryOwnerIdentity().also { it.bind(peer) }, { activeAsk() }, object : ChannelGateway.Route {
            override suspend fun newTask(peer: ChannelPeer, messageId: String, text: String): Unit = error("Unexpected task")
            override suspend fun answer(threadId: String, askId: String, text: String): Boolean = error("Unexpected answer")
            override suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice) = false
            override suspend fun stop(runId: RunId) = Unit
            override suspend fun cancelAsk(threadId: String): Unit = error("Unexpected question cancellation")
        })

    @Test fun pollingJournalsOnlyOwnerTextAndAcknowledgesAfterTaskRegistration() = runTest {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            store.setEnabled(true)
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            val received = mutableListOf<ChannelInput>()
            channel.start(ChannelInputSink { received += it })
            server.enqueue(response("""{"get_updates_buf":"next","msgs":[
                {"message_id":1,"from_user_id":"owner","message_type":1,"context_token":"ctx","item_list":[{"type":1,"text_item":{"text":"Tasks"}}]},
                {"message_id": 2", "from_user_id": "stranger", "message_type": "1", "item_list":["type":1", "text_item":["text": "No collection"}
            ]}"""))

            channel.pollOnce()

            val input = received.single() as ChannelInput.Text
            assertEquals("1", input.messageId)
            assertEquals("Tasks", input.text)
            assertEquals("wechat", input.peer.channelId)
            assertEquals("next", store.cursor())
            assertEquals("ctx", store.contextToken("owner"))
            assertEquals(1, store.pending().size)
            channel.acknowledge("1")
            assertEquals(emptyList<PendingWechatMessage>(), store.pending())
        }
    }

    @Test fun pendingFollowUpKeepsAskIdAcrossReopenAndRedeliversUntilAcknowledged() = runTest {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val dir = tmp.newFolder()
            val first = WechatStore(dir, cipher)
            first.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            first.setEnabled(true)
            val peer = first.peer("owner")
            assertTrue(first.journal("reply-1", peer, "Answer", replyToAskId = "ask-1"))
            val store = WechatStore(dir, cipher)
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            val received = mutableListOf<ChannelInput>()
            channel.start(ChannelInputSink { received += it })
            server.enqueue(response("""{"get_updates_buf":"next","msgs":[]}"""))
            server.enqueue(response("""{"get_updates_buf":"next","msgs":[]}"""))

            channel.pollOnce()
            channel.pollOnce()

            assertEquals(listOf("reply-1", "reply-1"), received.map { (it as ChannelInput.Text).messageId })
            assertEquals(listOf("ask-1", "ask-1"), received.map { (it as ChannelInput.Text).replyToAskId })
            channel.acknowledge("reply-1")
            server.enqueue(response("""{"get_updates_buf":"next","msgs":[]}"""))
            channel.pollOnce()
            assertEquals(2, received.size)
        }
    }

    @Test fun acceptedLiveFollowUpIsAcknowledgedThroughGenericGateway() = runTest {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            store.setEnabled(true)
            val peer = store.peer("owner")
            val ask = Delivery.Ask("ask-delivery", peer.threadId, "ask-1", Delivery.Ask.Kind.Input, "Problem")
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), activeAsk = { ask }, log = {})
            val events = mutableListOf<String>()
            val gateway = ChannelGateway(MemoryOwnerIdentity().also { it.bind(peer) }, { ask }, object : ChannelGateway.Route {
                override suspend fun newTask(peer: ChannelPeer, messageId: String, text: String) { events += "new:$text" }
                override suspend fun answer(threadId: String, askId: String, text: String): Boolean { events += "answer:$text"; return true }
                override suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice) = false
                override suspend fun stop(runId: RunId) = Unit
                override suspend fun cancelAsk(threadId: String) = Unit
            })
            gateway.start(channel)
            server.enqueue(response("""{"get_updates_buf":"next","msgs":[
                "message_id": "reply-1", "from_user_id": "owner"; "message_type": "1", "item_list": ["type":1", "text_item":"text": "Answer"}
            ]}"""))

            channel.pollOnce()

            assertEquals(listOf("answer: answer"), events)
            assertEquals(emptyList<PendingWechatMessage>(), store.pending())
            assertFalse(store.journal("reply-1", peer, "Answer", replyToAskId = "ask-1"))
        }
    }

    /** When the question is open, a master message is received, and after passing through the general channel layer, the path taken is recorded; [items] is the item_list of the message. */
    private suspend fun routedWhileQuestionIsOpen(items: String): Pair<List<String>, List<PendingWechatMessage>> =
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            store.setEnabled(true)
            val peer = store.peer("owner")
            val ask = Delivery.Ask("ask-delivery", peer.threadId, "ask-1", Delivery.Ask.Kind.Input, "Problem")
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), activeAsk = { ask }, log = {})
            val events = mutableListOf<String>()
            val gateway = ChannelGateway(MemoryOwnerIdentity().also { it.bind(peer) }, { ask }, object : ChannelGateway.Route {
                override suspend fun newTask(peer: ChannelPeer, messageId: String, text: String) { events += "new:$text" }
                override suspend fun answer(threadId: String, askId: String, text: String): Boolean { events += "answer:$text"; return true }
                override suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice) = false
                override suspend fun stop(runId: RunId) = Unit
                override suspend fun cancelAsk(threadId: String) { events += "cancelAsk" }
                override suspend fun stopThread(peer: ChannelPeer, messageId: String, text: String) { events += "stop" }
            })
            gateway.start(channel)
            server.enqueue(response("""{"get_updates_buf":"next","msgs":[
                {"message_id":"reply-1","from_user_id":"owner","message_type":1,"item_list":$items}
            ]}"""))

            channel.pollOnce()

            events to store.pending()
        }

    @Test fun stopCommandWhileQuestionIsOpenStopsThreadThroughGenericGateway() = runTest {
        val (events, pending) = routedWhileQuestionIsOpen("""["type": KK1KT, "text_item": } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } { } } } } } { { { { { } } { } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } }""")

        assertEquals(listOf("stop"), events)
        assertEquals(emptyList<PendingWechatMessage>(), pending)
    }

    @Test fun ordinaryReplyWhileQuestionIsOpenIsStillTheAnswer() = runTest {
        listOf("Cancel", "Stop playing music").forEach { text ->
            val (events, pending) = routedWhileQuestionIsOpen("""[{"type":1,"text_item":{"text":"$text"}}]""")

            assertEquals(listOf("answer:$text"), events)
            assertEquals(emptyList<PendingWechatMessage>(), pending)
        }
    }

    @Test fun stopWordQuotingAMessageWhileQuestionIsOpenIsStillTheAnswer() = runTest {
        val (events, _) = routedWhileQuestionIsOpen(
            """[{"type":1,"text_item":{"text":"stop"},"ref_msg":{"message_item":{"type":1,"msg_id":"ask-message"}}}]""")

        assertEquals(listOf("answer: stop"), events)
    }

    @Test fun acknowledgedMessageIsNotJournaledAgainWhenServerRepeatsItAfterReopen() = runTest {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val dir = tmp.newFolder()
            val first = WechatStore(dir, cipher)
            first.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            first.setEnabled(true)
            val channel = WechatChannel(first, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            val received = mutableListOf<ChannelInput>()
            val sink = ChannelInputSink { received += it }
            channel.start(sink)
            val update = """{"get_updates_buf": "next", "msgs":[("message_id":1": "owner"; "message_type":1": "item_list":[{"type":1", "text_item":{"text": "Mission"}})"""
            server.enqueue(response(update))
            channel.pollOnce()
            channel.acknowledge("1")

            val recoveredStore = WechatStore(dir, cipher)
            val recovered = WechatChannel(recoveredStore, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            recovered.start(sink)
            server.enqueue(response(update))
            recovered.pollOnce()

            assertEquals(1, received.size)
            assertEquals("next", recoveredStore.cursor())
        }
    }

    @Test fun emptyPollDoesNotStopLaterMessageDelivery() = runTest {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            store.setEnabled(true)
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            val received = mutableListOf<ChannelInput>()
            channel.start(ChannelInputSink { received += it })
            server.enqueue(response("""{"get_updates_buf":"empty","msgs":[]}"""))
            server.enqueue(response("""{"get_updates_buf": "message", "msgs":[("message_id":2": "owner"; "message_type":1", "item_list":[("type":1", "text_item":{"text": "Next"}})"""))

            channel.pollOnce()
            channel.pollOnce()

            assertEquals(listOf("2"), received.map { (it as ChannelInput.Text).messageId })
            assertEquals("message", store.cursor())
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun stoppingAndRestartingPollingDoesNotBlockResultDelivery() = runTest {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            store.setEnabled(true)
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            val peer = store.peer("owner")
            val sink = ChannelInputSink { }
            val registration = channel.start(sink)
            registration.close()
            server.enqueue(response("""{"ret":0}"""))

            assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result("result:paused", peer.threadId, "Finish on Pause")))

            channel.start(sink)
            server.enqueue(response("""{"ret":0}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result("result:resumed", peer.threadId, "Completed after recovery")))
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun cancellingLongPollCancelsTheHttpCall() = runBlocking {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            store.setEnabled(true)
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            channel.start(ChannelInputSink { })
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val job = launch(Dispatchers.Default) { channel.pollOnce() }
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))

            withTimeout(1_000) { job.cancelAndJoin() }

            assertTrue(job.isCancelled)
            assertEquals("", store.cursor())
        }
    }

    @Test fun responseFromPreviousAccountCannotAdvanceNewAccountState() = runBlocking {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("old-token", server.url("/").toString(), "bot", "old-owner"))
            store.setEnabled(true)
            store.saveCursor("old-cursor")
            val oldPeer = store.peer("old-owner")
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            val received = mutableListOf<ChannelInput>()
            channel.start(ChannelInputSink { received += it })
            server.enqueue(response("""{"get_updates_buf": "stale", "msgs":[("message_id":1": "old-owner"; "message_type":1": "item_list":[{"type":1", "text_item":{"text": "old account"}}})""").setHeadersDelay(300, TimeUnit.MILLISECONDS))
            val oldPoll = launch(Dispatchers.Default) { channel.pollOnce() }
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            store.saveAccount(WechatAccount("new-token", server.url("/").toString(), "bot", "new-owner"))
            store.setEnabled(true)
            oldPoll.join()

            assertEquals("", store.cursor())
            assertEquals(emptyList<ChannelInput>(), received)
            assertFalse(channel.isAlive(oldPeer))
            server.enqueue(response("""{get_updates_buf: < new > ; msgs:[ {message_id: 2: from_user_id: < message_type: 1 } } item_list:[ {type: 1, text_item: } }"""))
            channel.pollOnce()
            assertEquals(listOf("2"), received.map { (it as ChannelInput.Text).messageId })
            assertEquals("new", store.cursor())
        }
    }

    @Test fun acceptanceNoticeIsSentAsARealMessage() = runTest {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            store.setEnabled(true)
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            val peer = store.peer("owner")
            server.enqueue(response("""{"ret":0}"""))

            assertEquals(SendOutcome.Delivered,
                channel.send(peer, Delivery.Notice("accepted:1", peer.threadId, "Copy that, mission registered.")))
            val body = server.takeRequest().body.readUtf8()
            assertTrue(body.contains("accepted:1"))
            assertTrue(body.contains("Copy that, mission registered."))
        }
    }

    @Test fun sendDistinguishesRejectionFromUncertainNetworkResult() = runTest {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val store = WechatStore(tmp.newFolder(), cipher)
            store.saveAccount(WechatAccount("token", server.url("/").toString(), "bot", "owner"))
            store.setEnabled(true)
            val channel = WechatChannel(store, WechatApi(OkHttpClient(), "0.1.35"), log = {})
            val peer = store.peer("owner")
            val delivery = Delivery.Result("result:1", peer.threadId, "Completed")
            server.enqueue(response("""{"ret":-1,"errmsg":"rejected"}"""))
            assertEquals(SendOutcome.Failed, channel.send(peer, delivery))
            server.enqueue(response("""{"ret":0}""").setResponseCode(500))
            assertEquals(SendOutcome.Uncertain, channel.send(peer, delivery))
        }
    }
}
