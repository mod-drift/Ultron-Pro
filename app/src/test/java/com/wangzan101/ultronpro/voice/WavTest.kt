package com.wangzan101.ultronpro.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WavTest {
    private fun ascii(b: ByteArray, off: Int) = String(b, off, 4, Charsets.US_ASCII)

    @Test
    fun `One second. 16k Mono-coding 44 Byte Add 32000 Byte Data`() {
        val wav = Wav.encode(ShortArray(16000))
        assertEquals(44 + 32000, wav.size)
        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", ascii(wav, 0))
        assertEquals(36 + 32000, buf.getInt(4))
        assertEquals("WAVE", ascii(wav, 8))
        assertEquals("fmt ", ascii(wav, 12))
        assertEquals(16, buf.getInt(16))
        assertEquals(1, buf.getShort(20).toInt())
        assertEquals(1, buf.getShort(22).toInt())
        assertEquals(16000, buf.getInt(24))
        assertEquals(32000, buf.getInt(28))
        assertEquals(2, buf.getShort(32).toInt())
        assertEquals(16, buf.getShort(34).toInt())
        assertEquals("data", ascii(wav, 36))
        assertEquals(32000, buf.getInt(40))
    }

    @Test
    fun `Samping by small end`() {
        val wav = Wav.encode(shortArrayOf(0x0102, -2))
        assertArrayEquals(byteArrayOf(0x02, 0x01, 0xFE.toByte(), 0xFF.toByte()), wav.copyOfRange(44, 48))
    }

    @Test
    fun `Mute is the same length and zero data.`() {
        val wav = Wav.silence(1000)
        assertEquals(44 + 32000, wav.size)
        assertTrue(wav.drop(44).all { it == 0.toByte() })
    }

    @Test
    fun decodeRoundTripsEncode() {
        val pcm = shortArrayOf(0, 1, -1, 0x0102, Short.MAX_VALUE, Short.MIN_VALUE)
        assertArrayEquals(pcm, Wav.decode(Wav.encode(pcm)))
    }

    @Test
    fun `Decoding Skipped data Other pieces before`() {
        val wav = Wav.encode(shortArrayOf(7, -7))
        val extra = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put("LIST".toByteArray(Charsets.US_ASCII)).putInt(4).put("INFO".toByteArray(Charsets.US_ASCII)).array()
        val withList = wav.copyOfRange(0, 36) + extra + wav.copyOfRange(36, wav.size)
        assertArrayEquals(shortArrayOf(7, -7), Wav.decode(withList))
    }

    @Test
    fun `data Read to end of file when block length exceeds file`() {
        for (len in intArrayOf(Int.MAX_VALUE, -1, 1_000)) {
            val wav = Wav.encode(shortArrayOf(1, 2, 3))
            ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN).putInt(40, len)
            assertArrayEquals("len=$len", shortArrayOf(1, 2, 3), Wav.decode(wav))
        }
    }

    @Test
    fun `The other blocks don't cross when they're too long.`() {
        val wav = Wav.encode(shortArrayOf(5))
        val junk = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .put("JUNK".toByteArray(Charsets.US_ASCII)).putInt(-8).array()
        val bad = wav.copyOfRange(0, 36) + junk + wav.copyOfRange(36, wav.size)
        Wav.decode(bad)    // No anomaly: press 44 after byte if data blocks cannot be found
        assertArrayEquals(ShortArray(0), Wav.decode(ByteArray(10)))
    }
}
