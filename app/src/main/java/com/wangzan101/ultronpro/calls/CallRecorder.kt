package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.core.model.Pcm16
import android.content.Context
import android.os.SystemClock
import com.wangzan101.ultronpro.settings.KeyCipher
import com.wangzan101.ultronpro.settings.KeystoreKeyCipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Local two-way recording of AI phones (#820, default level in settings). Recording two paths: each other 's voice (for voice services) and AI actually enters the sound of a line on the phone
 * (It will be invalidated when interrupted, and any not written in will not be recorded). The two channels are aligned according to the time after the call started, and silence is added where there is no sound; a two-channel WAV is synthesized after hanging up.
 * (Left channel partner, right channel AI, 16 kHz), block encryption is stored locally ([CallRecordings]).
 * The recording is only queued and written to the disk next to it: when the queue is full, this piece will be discarded and the call will not be blocked.
 */
internal class CallRecorder(private val recordings: CallRecordings, private val id: String,
                            private val callerRate: Int, private val assistantRate: Int) {
    private class Chunk(val assistant: Boolean, val atNs: Long, val pcm: ByteArray)

    private val pending = recordings.begin(id)
    private val startNs = SystemClock.elapsedRealtimeNanos()
    private val queue = Channel<Chunk>(QUEUE_CHUNKS)
    private val callerRaw = File(recordings.dir, "$id.caller.tmp")
    private val assistantRaw = File(recordings.dir, "$id.ai.tmp")

    /** The other side's frame, the moment it was read: the end of the frame is now. */
    fun caller(pcm: ByteArray, count: Int = pcm.size) {
        queue.trySend(Chunk(false, SystemClock.elapsedRealtimeNanos() - durationNs(count, callerRate), pcm.copyOf(count)))
    }

    /** A piece of AI, the moment it starts to write the upward tone: This piece starts playing from now on. */
    fun assistant(pcm: ByteArray, count: Int, atNs: Long) {
        queue.trySend(Chunk(true, atNs, pcm.copyOf(count)))
    }

    /** Keep writing to disk during the call until [finish] closes the queue; then synthesize, encrypt, and delete temporary files. */
    suspend fun record() = withContext(Dispatchers.IO) {
        try {
            recordings.dir.mkdirs()
            Track(callerRaw, callerRate).use { callerOut ->
                Track(assistantRaw, assistantRate).use { assistantOut ->
                    for (c in queue) (if (c.assistant) assistantOut else callerOut).write(c.atNs - startNs, c.pcm)
                }
            }
            if (callerRaw.length() > 0 || assistantRaw.length() > 0) pending.save(callerRaw, callerRate, assistantRaw, assistantRate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UltronProLog.w(TAG, "call recording not saved", e)
        } finally {
            queue.cancel()
            callerRaw.delete()
            assistantRaw.delete()
        }
    }

    fun finish() { queue.close() }

    fun releaseRecording() = pending.close()

    /** Original PCM16 all the way: add mute according to the time and then connect it, no going back to change. */
    private class Track(file: File, private val rate: Int) : Closeable {
        private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
        private var samples = 0L

        fun write(offsetNs: Long, pcm: ByteArray) {
            val at = (offsetNs.coerceAtLeast(0) * rate / 1_000_000_000L)
            if (at > samples) {
                val gap = ByteArray(minOf(at - samples, MAX_GAP_SAMPLES).toInt() * 2)
                out.write(gap)
                samples += gap.size / 2
            }
            out.write(pcm, 0, pcm.size and 1.inv())
            samples += pcm.size / 2
        }

        override fun close() = out.close()
    }

    private companion object {
        const val TAG = "UltronProCallRecorder"
        /** 20 ms frame for about 20 seconds: it will not be lost even if the disk writing is slow for a while, if it is really stuck, it will be lost, and it will not block calls. */
        const val QUEUE_CHUNKS = 2_000
        /** The silence can be supplemented for up to 10 minutes at a time, so that huge files will not be written when the clock is abnormal. */
        const val MAX_GAP_SAMPLES = 24_000L * 600

        fun durationNs(bytes: Int, rate: Int) = bytes / 2 * 1_000_000_000L / rate
    }
}

/** Sound recordings:`call-recordings/<Phone records id>.rec`,The contents are... WAV,Press blocks to encrypt with key in the key library;With the call log. */
internal class CallRecordings(val dir: File, private val cipher: KeyCipher) {
    constructor(context: Context) : this(File(context.filesDir, "call-recordings"), KeystoreKeyCipher("ultronpro-call-recordings"))

    private val lock = Any()
    private val pending = mutableMapOf<String, Pending>()

    inner class Pending internal constructor(internal val id: String) : AutoCloseable {
        // Only read and write when holding lock. After deleting, you still have to wait for the release of the temporary file from the backstage.
        internal var deleted = false

        fun save(callerRaw: File, callerRate: Int, assistantRaw: File, assistantRate: Int) =
            this@CallRecordings.save(this, callerRaw, callerRate, assistantRaw, assistantRate)

        override fun close() {
            synchronized(lock) { if (pending[id] === this) pending.remove(id) }
        }
    }

    fun begin(id: String): Pending = synchronized(lock) {
        check(id !in pending)
        Pending(id).also { pending[id] = it }
    }

    private fun file(id: String) = File(dir, "$id.rec")

    fun exists(id: String) = file(id).isFile

    fun delete(id: String) {
        synchronized(lock) {
            pending[id]?.deleted = true
            file(id).delete()
        }
    }

    fun clear() {
        synchronized(lock) {
            pending.values.forEach { it.deleted = true }
            val inUse = pending.keys.flatMap { listOf("$it.caller.tmp", "$it.ai.tmp", "$it.rec.tmp") }.toSet()
            dir.listFiles()?.filterNot { it.name in inUse }?.forEach { it.delete() }
        }
    }

    /** When call records are squeezed out (exceeding the upper limit of number), the corresponding recordings will be deleted together. */
    fun prune(keep: Set<String>, evicted: Set<String> = emptySet()) {
        synchronized(lock) {
            evicted.forEach { pending[it]?.deleted = true }
            dir.listFiles { f -> f.name.endsWith(".rec") }?.forEach { if (it.name.removeSuffix(".rec") !in keep) it.delete() }
        }
    }

    /** Two-channel synthesis of two-channel WAV (left AI, right AI, [OUT_RATE]), and block encryption and writing to disk while synthesis. */
    private fun save(recording: Pending, callerRaw: File, callerRate: Int, assistantRaw: File, assistantRate: Int) {
        val id = recording.id
        val callerSamples = callerRaw.length() / 2
        val assistantSamples = assistantRaw.length() / 2
        val frames = maxOf(callerSamples * OUT_RATE / callerRate, assistantSamples * OUT_RATE / assistantRate)
        val tmp = File(dir, "$id.rec.tmp")
        try {
            writeEncrypted(tmp, frames, callerRaw, callerRate, assistantRaw, assistantRate)
            // This record was deleted (or replaced): No drop, finally deletes the temporary file
            synchronized(lock) {
                if (!recording.deleted && pending[id] === recording) check(tmp.renameTo(file(id))) { "could not store recording" }
            }
        } finally {
            tmp.delete()
        }
    }

    private fun writeEncrypted(tmp: File, frames: Long, callerRaw: File, callerRate: Int, assistantRaw: File, assistantRate: Int) {
        ChunkedOutput(FileOutputStream(tmp), cipher).use { out ->
            out.write(wavHeader(frames))
            Resampler(callerRaw, callerRate).use { left ->
                Resampler(assistantRaw, assistantRate).use { right ->
                    val buf = ByteArray(4 * 4096)
                    var n = 0
                    for (i in 0 until frames) {
                        val l = left.at(i); val r = right.at(i)
                        buf[n++] = l.toByte(); buf[n++] = (l shr 8).toByte()
                        buf[n++] = r.toByte(); buf[n++] = (r shr 8).toByte()
                        if (n == buf.size) { out.write(buf); n = 0 }
                    }
                    if (n > 0) out.write(buf.copyOf(n))
                }
            }
        }
    }

    /** Decrypt into a temporary WAV (put in the cache directory and delete after playing). Returns null if there is no recording. */
    fun decryptTo(id: String, target: File): File? {
        val source = file(id).takeIf { it.isFile } ?: return null
        DataInputStream(BufferedInputStream(FileInputStream(source))).use { input ->
            FileOutputStream(target).use { out ->
                while (true) {
                    val size = try { input.readInt() } catch (_: EOFException) { break }
                    val block = ByteArray(size).also { input.readFully(it) }
                    out.write(cipher.decrypt(block))
                }
            }
        }
        return target
    }

    /** Read original PCM16, linear interpolation sampling according to output time; only read forward. */
    private class Resampler(file: File, private val rate: Int) : Closeable {
        private val input: InputStream = BufferedInputStream(FileInputStream(file), 64 * 1024)
        private var index = -1L
        private var prev = 0
        private var cur = 0
        private var ended = false

        private fun next() {
            prev = cur
            index++
            if (ended) { cur = 0; return }
            val lo = input.read(); val hi = input.read()
            if (lo < 0 || hi < 0) { ended = true; cur = 0 } else cur = (hi shl 8 or lo).toShort().toInt()
        }

        fun at(frame: Long): Int {
            val pos = frame * rate
            val whole = pos / OUT_RATE
            while (index < whole + 1) next()
            // index == whole + 1:prev is where whole, cur is the next one
            val frac = (pos % OUT_RATE).toInt()
            return prev + (cur - prev) * frac / OUT_RATE
        }

        override fun close() = input.close()
    }

    /** Every [BLOCK] byte encrypted as "Log + Secret"; the key library cannot encrypt the entire recording at one time. */
    private class ChunkedOutput(stream: OutputStream, private val cipher: KeyCipher) : AutoCloseable {
        private val out = DataOutputStream(BufferedOutputStream(stream))
        private val pending = java.io.ByteArrayOutputStream(BLOCK)

        fun write(bytes: ByteArray) {
            var offset = 0
            while (offset < bytes.size) {
                val take = minOf(BLOCK - pending.size(), bytes.size - offset)
                pending.write(bytes, offset, take)
                offset += take
                if (pending.size() == BLOCK) flushBlock()
            }
        }

        private fun flushBlock() {
            if (pending.size() == 0) return
            val sealed = cipher.encrypt(pending.toByteArray())
            out.writeInt(sealed.size)
            out.write(sealed)
            pending.reset()
        }

        override fun close() {
            out.use { flushBlock() }
        }
    }

    companion object {
        const val OUT_RATE = 16_000
        private const val BLOCK = 256 * 1024

        /** Temporary files left behind when the process is killed during a call or synthetic recording; cleared when starting, leaving no unencrypted call audio. */
        fun cleanupTemp(dir: File) {
            dir.listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() }
        }

        /** WAV header for two-channel 16-bit [OUT_RATE], [frames] frames (4 bytes per frame). */
        internal fun wavHeader(frames: Long): ByteArray = Pcm16.wavHeader((frames * 4).toInt(), OUT_RATE, 2)
    }
}
