package com.wangzan101.ultronpro.voice

import com.wangzan101.ultronpro.core.model.Pcm16

/** 16 mono-channel PCM and standard WAV (44 bytes + small-end data): Up to the service provider's transtext interface or read back the recording. */
object Wav {
    const val RATE = 16_000

    fun encode(pcm16: ShortArray, rate: Int = RATE): ByteArray = Pcm16.wav(Pcm16.toBytes(pcm16), rate)

    /**
     * Extract PCM samples (little endian) from 16-bit mono WAV. Search `data` by block, even if there are other blocks (LIST, etc.) in front of it, it can also be read;
     * When the `data` block is not found, the data after the standard 44-byte header is processed. No resampling or mixing is performed, and the format must be consistent with [encode]. See [Pcm16.rawSamples].
     */
    fun decode(wav: ByteArray): ShortArray = Pcm16.rawSamples(wav)

    /** A silent WAV with all zeros, used to test whether a certain model can convert text (no real recording is required). */
    fun silence(ms: Int, rate: Int = RATE): ByteArray = encode(ShortArray(rate * ms / 1000), rate)
}
