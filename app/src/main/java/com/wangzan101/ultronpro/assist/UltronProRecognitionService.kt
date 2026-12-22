package com.wangzan101.ultronpro.assist

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Placeholder recognition service: Android requires the default digital assistant to also register a recognition service before it can be listed as an optional assistant. ULTRON-PRO does not identify other apps.
 * Requesting to report error immediately; ULTRON-PRO does not use it for its own voice input (see `voice/SystemSpeech.kt`: Skip ULTRON-PRO itself when selecting the identification service).
 * The full name in the list cannot be changed.
 */
class UltronProRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback) {
        runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onStopListening(listener: Callback) = Unit

    override fun onCancel(listener: Callback) = Unit
}
