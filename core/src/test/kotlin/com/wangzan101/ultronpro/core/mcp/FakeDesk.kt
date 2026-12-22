package com.wangzan101.ultronpro.core.mcp

import com.wangzan101.ultronpro.core.remote.ExternalDesk
import com.wangzan101.ultronpro.core.remote.RemoteUploads
import com.wangzan101.ultronpro.core.remote.Upload

/** Front desk for testing: record the words handed in, the cursor read, and the upload started; [refuse] will be rejected if it is not empty. */
class FakeDesk : ExternalDesk {
    private val latest = mutableMapOf<String, String>()
    private var nextId = 1
    val sent = mutableListOf<List<Any?>>()
    val reads = mutableListOf<List<Any?>>()
    var refuse: String? = null
    val created = mutableListOf<Pair<String, Long>>()

    override suspend fun send(caller: ExternalDesk.Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long): ExternalDesk.Reply {
        refuse?.let { throw ExternalDesk.Refused(it) }
        sent += listOf(caller, text, conversation, new, attachments, waitMs)
        val id = conversation ?: (if (new) null else latest[caller.key]) ?: "c${nextId++}"
        latest[caller.key] = id
        return ExternalDesk.Reply(id, "User (via ${caller.label}): $text\nUltronPro: Okay.,I'll check.", "cur1")
    }

    override suspend fun read(caller: ExternalDesk.Caller, conversation: String, cursor: String?, waitMs: Long): ExternalDesk.Reply {
        reads += listOf(caller, conversation, cursor, waitMs)
        return ExternalDesk.Reply(conversation, "", "cur2")
    }

    override fun list(caller: ExternalDesk.Caller) = listOf(
        ExternalDesk.Line("c1", "It's a bit more sweeping", "Claude", 1L, "- task_id t1 Compared to running"),
        ExternalDesk.Line("c2", "Morning alarm", null, 2L, null),
    )

    override fun file(conversation: String, id: String, offset: Long) =
        if (id == "img") ExternalDesk.FileChunk("Figure png", "image/png", 3, null, 0, byteArrayOf(1, 2, 3), null)
        else ExternalDesk.FileChunk("md comparison", "text/markdown", 10, null, offset, "hello".toByteArray(), 5)

    override val uploads = object : RemoteUploads {
        override fun create(name: String, size: Long) = "u1".also { created += name to size }
        override fun append(id: String, offset: Long, bytes: ByteArray) = offset + bytes.size
        override fun discard(id: String) {}
        override fun <T> consume(ids: List<String>, use: (List<Upload>) -> T): T = use(emptyList())
    }
}
