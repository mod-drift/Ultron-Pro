package com.wangzan101.ultronpro.voice.model

import com.wangzan101.ultronpro.core.agent.FailoverPolicy
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.settings.movedFallbacks
import kotlinx.coroutines.CancellationException

/**
 * How to change the voice backup chain ([VoiceSelections.sttFallbacks] / [VoiceSelections.ttsFallbacks]). pure function,
 * [VoiceCatalogStore] and the interface are calculated according to it; the rules are the same as the fallback chain of the dialogue model ([com.wangzan101.ultronpro.settings.setFallback]).
 */
object VoiceFallbacks {
    /** The maximum number of backups for a chain. The voice is spoken while waiting. If the chain is too long, it will take a long time at worst. */
    const val MAX = 3

    /**
     * Only the models that have been uploaded and recognized will be collected: after letting go, hand over the entire recording for transcription. If it fails, you can hand over the same recording to the next one.
     * The flow recognition (and system recognition) of speaking while speaking is connected to the service during the speaking process. It cannot be changed in the middle, and it will not be used as the link head if it is not entered into the chain.
     */
    val UTTERANCE_STT_PROTOCOLS: Set<SttProtocol> = setOf(
        SttProtocol.AudioTranscriptions,
        SttProtocol.ChatInputAudio,
        SttProtocol.GeminiInline,
        SttProtocol.ElevenLabsUpload,
        SttProtocol.DeepgramUpload,
        SttProtocol.AzureShortAudio,
        SttProtocol.TencentSentence,
        SttProtocol.XfyunDictation,
        SttProtocol.BailianQwenAsr,
        // The voice bag is also a whole spin-off: it's a chain, it's a cloud model
        SttProtocol.OnDevice,
    )

    /** Whether [model] can enter the backup chain of [capability] (also whether this chain can be hung behind it). There is no fallback chain for live calls. */
    fun eligible(model: VoiceModel, capability: VoiceCapability): Boolean = when (capability) {
        VoiceCapability.STT -> model.stt?.protocol in UTTERANCE_STT_PROTOCOLS
        VoiceCapability.TTS -> model.tts != null
        VoiceCapability.REALTIME -> false
    }

    /**
     * Changing the [slot] bit: [ref] to null means removing this bit (the following bits will be added to the front); the bit already in the chain will be moved to the target bit (no repeated occupancy);
     * The new one is replaced when the target position is occupied, and is connected to the end when the chain is not full. Returns null if out of bounds or the chain is full.
     */
    fun set(chain: List<VoiceModelRef>, slot: Int, ref: VoiceModelRef?): List<VoiceModelRef>? {
        if (slot < 0 || slot >= MAX) return null
        return when {
            ref == null -> if (slot in chain.indices) chain.toMutableList().apply { removeAt(slot) } else chain
            ref in chain -> {
                val rest = chain.filter { it != ref }
                rest.toMutableList().apply { add(minOf(slot, rest.size), ref) }
            }
            slot in chain.indices -> chain.toMutableList().apply { this[slot] = ref }
            chain.size < MAX -> chain + ref
            else -> null
        }
    }

    /** The [from] position is moved to the [to] position; the same algorithm as the dialogue backup chain. Out of bounds is null. */
    fun moved(chain: List<VoiceModelRef>, from: Int, to: Int): List<VoiceModelRef>? = movedFallbacks(chain, from, to)

    /**
     * Clean up before saving: remove duplicates, remove link headers [primary] yourself, those with incorrect capabilities, [usable] that are no longer in the directory or cannot be linked, cut off to [MAX].
     */
    fun normalized(
        chain: List<VoiceModelRef>,
        primary: VoiceModelRef?,
        capability: VoiceCapability,
        usable: (VoiceModelRef) -> Boolean,
    ): List<VoiceModelRef> = chain
        .asSequence()
        .distinct()
        .filter { it.capability == capability && it != primary && usable(it) }
        .take(MAX)
        .toList()
}

/**
 * After the voice step fails, should you change to the next one in the chain: This is the only place to judge. Error returned by the service provider ([ModelError], may be wrapped by the voice layer)
 * Give the same judgment to the dialogue model chain [FailoverPolicy.canFailover] (current limit, 5xx, network, authentication, quota, model is not... change;
 * If the content is rejected, the request is incorrect, or the reply cannot be parsed, it will not be changed). In the voice category: timeout, network, current limit, authentication, this model is not configured properly.
 * (Missing credentials, missing address), the engine on the device is not there, it is all about this model/account, change it; if the cancellation or reply cannot be parsed, do not change it.
 */
object VoiceFailover {
    fun canTryNext(error: Throwable): Boolean {
        if (error is CancellationException || error is VoiceModelError.Cancelled) return false
        val modelError = generateSequence(error) { it.cause }.take(8).firstOrNull { it is ModelError }
        if (modelError != null) return FailoverPolicy.canFailover(modelError)
        return when (VoiceModelError.from(error).category) {
            VoiceErrorCategory.TIMEOUT,
            VoiceErrorCategory.NETWORK,
            VoiceErrorCategory.RATE_LIMITED,
            VoiceErrorCategory.AUTH_FAILED,
            VoiceErrorCategory.MISSING_CREDENTIALS,
            VoiceErrorCategory.INCOMPLETE_CONFIG,
            VoiceErrorCategory.SYSTEM_UNAVAILABLE -> true
            VoiceErrorCategory.UNSUPPORTED,
            VoiceErrorCategory.PROTOCOL_ERROR,
            VoiceErrorCategory.CANCELLED -> false
        }
    }

    /**
     * Try in the order of [candidates]: first [resolve] (read the account number; if the backup is not configured, skip it directly, if the link head is not configured, throw it away as usual), and then [attempt].
     * If [canTryNext] fails, it says to change, and [mayContinue] is still allowed (for example, streaming reading has not handed over the sound) before trying the next one;
     * It is not possible to throw the error of the last request actually sent, only the configuration error will be thrown if it has not been sent.
     */
    suspend fun <C, M, T> run(
        candidates: List<C>,
        resolve: (C) -> M,
        mayContinue: () -> Boolean = { true },
        attempt: suspend (model: M, index: Int) -> T,
    ): T {
        require(candidates.isNotEmpty())
        var lastAttemptError: Throwable? = null
        var lastConfigError: Throwable? = null
        for ((index, candidate) in candidates.withIndex()) {
            val model = try {
                resolve(candidate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (index == 0) throw e
                lastConfigError = e
                continue
            }
            try {
                return attempt(model, index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastAttemptError = e
                if (!canTryNext(e) || !mayContinue()) throw e
            }
        }
        throw lastAttemptError ?: lastConfigError!!
    }
}
