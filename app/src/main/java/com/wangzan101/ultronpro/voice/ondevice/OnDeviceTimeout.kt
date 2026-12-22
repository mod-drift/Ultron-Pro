package com.wangzan101.ultronpro.voice.ondevice

import com.wangzan101.ultronpro.voice.Wav

/** The time budget for local recognition: [FACTOR] times the audio duration of a recording, at least [MIN_MS]; additional calculations for loading the model [LOAD_TIMEOUT_MS]. */
object OnDeviceTimeout {
    const val MIN_MS = 30_000L
    const val FACTOR = 3
    const val LOAD_TIMEOUT_MS = 60_000L

    fun budgetMs(samples: Int, rate: Int = Wav.RATE): Long =
        maxOf(MIN_MS, samples.toLong() * 1000L * FACTOR / rate)
}
