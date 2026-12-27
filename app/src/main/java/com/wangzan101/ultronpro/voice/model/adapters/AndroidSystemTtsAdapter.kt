package com.wangzan101.ultronpro.voice.model.adapters

import android.content.Context
import com.wangzan101.ultronpro.core.model.TtsCapabilities
import com.wangzan101.ultronpro.core.model.TtsModel
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.voice.AndroidSystemTtsEngine
import com.wangzan101.ultronpro.voice.SystemTtsEngine
import com.wangzan101.ultronpro.voice.SystemTtsModel
import com.wangzan101.ultronpro.voice.model.ResolvedVoiceModel
import com.wangzan101.ultronpro.voice.model.TtsProtocol
import com.wangzan101.ultronpro.voice.model.VoiceCapability
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import java.io.File

/**
 * Built-in Android system TTS: synthesize a complete WAV at one time, non-streaming, and the capability statement is not handed over to the cloud or a second set of playback paths.
 * Which engine to use? Look at [com.wangzan101.ultronpro.voice.model.TtsBinding.engine] in the binding (empty = mobile phone default engine).
 */
class AndroidSystemTtsAdapter(
    private val engineFactory: (context: Context, enginePackage: String?) -> SystemTtsEngine =
        { context, enginePackage -> AndroidSystemTtsEngine(context, enginePackage) },
) : TtsAdapter {
    override val protocol = TtsProtocol.AndroidSystem

    override fun create(context: Context, model: ResolvedVoiceModel, capabilities: TtsCapabilities): TtsModel {
        val binding = model.model.tts ?: throw VoiceModelError.Unsupported(VoiceCapability.TTS)
        if (binding.protocol != protocol) throw VoiceModelError.Unsupported(VoiceCapability.TTS, binding.protocol.name)
        val app = context.applicationContext
        val engine = binding.engine.trim().ifEmpty { null }
        return SystemTtsModel(
            context = app,
            engineFactory = { engineFactory(it, engine) },
            resolvedLanguage = { AppLanguage.resolved(app) },
            outputDir = { File(app.cacheDir, "voice") },
            maxChars = capabilities.maxChars,
        )
    }
}
