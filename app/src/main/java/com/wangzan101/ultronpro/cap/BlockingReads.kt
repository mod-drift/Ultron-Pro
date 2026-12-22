package com.wangzan101.ultronpro.cap

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CompletableFuture

// The small tool to block the output of the reading process: Read cannot be cancelled, so it is on its own line of dæmon and is limited to a long period.

/** Do blocking work on a separate daemon thread [name] (does not occupy the public thread pool); the result or thrown exception is handed over to the returned future. */
internal fun <T> onDaemonThread(name: String, block: () -> T): CompletableFuture<T> = CompletableFuture<T>().also { f ->
    Thread({ runCatching(block).fold({ f.complete(it) }, { f.completeExceptionally(it) }) }, name).apply { isDaemon = true }.start()
}

/** Read [stream] to the end, leaving at most [limit] bytes. Any more will be read and discarded and counted; if there is a read error, it will stop there, and what has been read will still be returned. */
internal fun drainBounded(stream: InputStream, limit: Int): Pair<ByteArray, Long> =
    OutputCollector(limit).also { runCatching { it.drain(stream) } }.snapshot()

/** Read the end of the stream; leave at most [limit] bytes, read more and discard them and count them (the command will be stuck on the write output if the command is not finished). Snapshots can also be taken while reading. */
internal class OutputCollector(private val limit: Int) {
    private val kept = ByteArrayOutputStream(minOf(limit, READ_CHUNK))
    private var dropped = 0L

    fun drain(input: InputStream) {
        val buf = ByteArray(READ_CHUNK)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            synchronized(this) {
                val room = limit - kept.size()
                if (room > 0) kept.write(buf, 0, minOf(n, room))
                if (n > room) dropped += n - maxOf(room, 0)
            }
        }
    }

    @Synchronized fun snapshot(): Pair<ByteArray, Long> = kept.toByteArray() to dropped

    private companion object {
        const val READ_CHUNK = 64 * 1024
    }
}
