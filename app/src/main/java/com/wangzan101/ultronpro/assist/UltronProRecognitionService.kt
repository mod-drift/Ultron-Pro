package com.wangzan101.ultronpro.assist

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Placeholder recognition service: Android requires the default digital assistant to register one recognition service simultaneously before it is added to the optional assistant list. ULTRON-PRO does not recognize other apps,
 * When a request arrives, report an error immediately; ULTRON-PRO's own voice input does not require it (see `voice/SystemSpeech.kt`: skipping ULTRON-PRO itself when selecting recognition services).
 * The full name on the list cannot be changed.
 */
class UltronProRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback) {
        runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onStopListening(listener: Callback) = Unit

    override fun onCancel(listener: Callback) = Unit
}
