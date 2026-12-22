package com.wangzan101.ultronpro.core.model

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 16-bit little-endian PCM and WAV gadgets, only one in the entire warehouse: sound model (TTS), call engine, speech recognition, recording and system sound collection are shared.
 * WAV always writes standard 44 bytes (PCM format 1, 16 bits); while reading, click block to search for `fmt ` and `data`, other blocks can be read in front.
 */
object Pcm16 {
    /** The length of the standard WAV header. */
    const val WAV_HEADER = 44

    fun toBytes(samples: ShortArray, count: Int = samples.size): ByteArray {
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val s = samples[i].toInt()
            out[2 * i] = (s and 0xFF).toByte()
            out[2 * i + 1] = (s shr 8 and 0xFF).toByte()
        }
        return out
    }

    fun toSamples(bytes: ByteArray, count: Int = bytes.size): ShortArray {
        val n = count / 2
        return ShortArray(n) { i -> ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }
    }

    /** Linear-interpolation resampling; good enough for speech between 8 and 48 kHz. */
    fun resample(samples: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to || samples.isEmpty()) return samples
        val outSize = (samples.size.toLong() * to / from).toInt().coerceAtLeast(1)
        val step = from.toDouble() / to
        return ShortArray(outSize) { i ->
            val pos = i * step
            val left = pos.toInt().coerceAtMost(samples.size - 1)
            val right = (left + 1).coerceAtMost(samples.size - 1)
            val frac = pos - left
            (samples[left] * (1 - frac) + samples[right] * frac).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    /**
     * Streaming from 16 kHz to 24 kHz: three out of every two input samples, integer linear interpolation, spanning blocks following the tail of the previous block.
     * Different from [resample] algorithm (integer rounding, stateful), it can be used for real-time calls while being collected and transferred.
     */
    class Upsampler16To24 {
        private var previous = 0
        private var first: Int? = null

        fun convert(bytes: ByteArray, count: Int): ByteArray {
            val pairs = (count / 2 + if (first == null) 0 else 1) / 2
            val output = ByteArray(pairs * 6)
            var offset = 0
            fun write(value: Int) {
                output[offset++] = value.toByte()
                output[offset++] = (value shr 8).toByte()
            }
            for (i in 0 until count step 2) {
                val sample = (bytes[i].toInt() and 255) or (bytes[i + 1].toInt() shl 8)
                val a = first
                if (a == null) first = sample else {
                    write((previous * 2 + a) / 3)
                    write(a)
                    write((a + 2 * sample) / 3)
                    previous = sample
                    first = null
                }
            }
            return output
        }
    }

    /** Averages interleaved channels down to mono. */
    fun downmix(samples: ShortArray, channels: Int): ShortArray {
        if (channels <= 1) return samples
        return ShortArray(samples.size / channels) { i ->
            var sum = 0
            for (c in 0 until channels) sum += samples[i * channels + c]
            (sum / channels).toShort()
        }
    }

    /**
     * The root mean square of the first [count] samples, divided by [fullScale], falls within 0..1 (press 1 if exceeded). [fullScale] Default is 16 bits full scale;
     * The volume bars on the interface each use a smaller scale (the sound of speech is usually far away from the full scale), and the scale is determined by the caller.
     */
    fun level(samples: ShortArray, count: Int = samples.size, fullScale: Double = FULL_SCALE): Float {
        if (count <= 0) return 0f
        var sum = 0.0
        for (i in 0 until count) sum += samples[i].toDouble() * samples[i]
        return (kotlin.math.sqrt(sum / count) / fullScale).coerceIn(0.0, 1.0).toFloat()
    }

    /** Same as [level], input is little-endian PCM of the first [byteCount] bytes. */
    fun level(pcm: ByteArray, byteCount: Int, fullScale: Double = FULL_SCALE): Float {
        val samples = byteCount / 2
        if (samples <= 0) return 0f
        var sum = 0.0
        for (i in 0 until samples) {
            val sample = ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
            sum += sample.toDouble() * sample
        }
        return (kotlin.math.sqrt(sum / samples) / fullScale).coerceIn(0.0, 1.0).toFloat()
    }

    /** 16-bit full scale. */
    const val FULL_SCALE = 32768.0

    /** Standard 44-byte WAV header: PCM, 16-bit, [channels] channel, [sampleRate], followed by [dataBytes] bytes of data. */
    fun wavHeader(dataBytes: Int, sampleRate: Int, channels: Int = 1): ByteArray {
        val block = channels * 2
        return ByteBuffer.allocate(WAV_HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(ascii("RIFF")); putInt(36 + dataBytes); put(ascii("WAVE"))
            put(ascii("fmt ")); putInt(16); putShort(1); putShort(channels.toShort()); putInt(sampleRate)
            putInt(sampleRate * block); putShort(block.toShort()); putShort(16)
            put(ascii("data")); putInt(dataBytes)
        }.array()
    }

    /** Little-endian PCM packet into WAV (standard 44-byte header + data). */
    fun wav(pcm: ByteArray, sampleRate: Int, channels: Int = 1): ByteArray = wavHeader(pcm.size, sampleRate, channels) + pcm

    /** Decoded 16-bit PCM WAV: mono samples and their rate. */
    class Decoded(val samples: ShortArray, val sampleRate: Int)

    /** Reads a 16-bit PCM WAV (any channel count, tolerant of streaming sizes); null when it is not one. */
    fun parseWav(bytes: ByteArray): Decoded? {
        if (bytes.size < 12 || String(bytes, 0, 4, Charsets.ISO_8859_1) != "RIFF" ||
            String(bytes, 8, 4, Charsets.ISO_8859_1) != "WAVE") return null
        val c = chunks(bytes) ?: return null
        if (c.rate <= 0 || c.bits != 16 || (c.format != 1 && c.format != 0xFFFE)) return null
        val length = c.dataLength
        val end = if (length == 0xFFFF_FFFFL || length == 0L || c.dataStart + length > bytes.size) bytes.size else (c.dataStart + length).toInt()
        return Decoded(downmix(toSamples(bytes.copyOfRange(c.dataStart, end)), c.channels), c.rate)
    }

    /**
     * Only take the samples in the `data` block and read them out as they are: no formatting, no mixing, no resampling, for the 16-bit mono WAV you recorded.
     * When the `data` block cannot be found, the data after the standard 44-byte header is processed; the block length exceeds the file (the length is not written back during recording, or the file is truncated) and is read to the end of the file.
     */
    fun rawSamples(wav: ByteArray): ShortArray {
        val c = chunks(wav)
        val start = c?.dataStart?.toLong() ?: WAV_HEADER.toLong()
        val end = wav.size.toLong()
        val stop = if (c == null || start + c.dataLength > end) end else start + c.dataLength
        if (start >= stop) return ShortArray(0)
        return toSamples(wav.copyOfRange(start.toInt(), stop.toInt()))
    }

    /** From 12 byte to `data`:[dataLength] is the length (unsigned) written in the block, formatting the last full `fmt ` before `data`. */
    private class Chunks(val format: Int, val channels: Int, val rate: Int, val bits: Int, val dataStart: Int, val dataLength: Long)

    /** `data` block not found is null. The offset is calculated as Long: the block length is unsigned 32 bits, and the large length in the bad file cannot overflow into a negative number or exceed the bounds. */
    private fun chunks(bytes: ByteArray): Chunks? {
        fun u32(at: Int): Long = (0..3).fold(0L) { acc, k -> acc or ((bytes[at + k].toLong() and 0xFF) shl (8 * k)) }
        fun u16(at: Int): Int = (bytes[at].toInt() and 0xFF) or (bytes[at + 1].toInt() and 0xFF shl 8)
        var format = 1
        var channels = 1
        var rate = 0
        var bits = 16
        var offset = 12L
        while (offset + 8 <= bytes.size) {
            val at = offset.toInt()
            val id = String(bytes, at, 4, Charsets.ISO_8859_1)
            val length = u32(at + 4)
            val start = at + 8
            if (id == "fmt " && start + 16 <= bytes.size) {
                format = u16(start)
                channels = u16(start + 2).coerceAtLeast(1)
                rate = u32(start + 4).toInt()
                bits = u16(start + 14)
            } else if (id == "data") {
                return Chunks(format, channels, rate, bits, start, length)
            }
            offset = start + length + (length and 1L)
        }
        return null
    }

    private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1)
}
