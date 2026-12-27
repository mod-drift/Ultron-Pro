package com.wangzan101.ultronpro.voice.model

import java.net.URI
import java.time.LocalDate

/**
 * The service provider has announced two types of offline voice models:
 * - [table]: old id → official replacement id, separated by requested host and capabilities. When loading the voice directory, replace the old saved IDs at once.
 * ([VoiceCatalogStore.retireModels]); Before sending a request, press this table again to change it (transcription, real-time call), and keep the old configuration that has not been entered into the directory.
 * Instead of using another reading interface, [Retirement.ttsProtocol] writes a new interface, and changes the reading configuration together during migration.
 * - [shutdowns]: There is no replacement on the same interface, and the entire model will be stopped when it expires. Use it as usual before expiration; after expiration, this ability will be removed from the directory.
 * Select its return built-in (read aloud to return the system to read aloud), and write down the name to prompt the voice model page once; presets and chat account derivation are no longer provided.
 * In the future, additional models will be added to these two tables when they are offline.
 */
object RetiredVoiceModels {
    data class Retirement(
        val host: String, val capability: VoiceCapability, val from: String, val to: String,
        /** The reading interface of the replacement model; null means the same interface as the old model, only the id is changed. */
        val ttsProtocol: TtsProtocol? = null,
    )

    /** [host] doing [ids] on [capability] is deprecated as of [date], with no replacement for the same interface. */
    data class Shutdown(val host: String, val capability: VoiceCapability, val ids: Set<String>, val date: LocalDate)

    const val OPENAI_HOST = "api.openai.com"

    /** Source:https://developers.openai.com/api/docs/deprecations */
    val table: List<Retirement> = buildList {
        // Offline on 2027-02-26; gpt-live-transcribe is an independent real-time transcription session, and the entire segment of ULTRON-PRO is uploaded to gpt-transcribe
        listOf("gpt-4o-transcribe", "gpt-4o-mini-transcribe", "gpt-4o-mini-transcribe-2025-12-15", "whisper-1").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.STT, it, "gpt-transcribe"))
        }
        // 2027-01-20 Offline
        listOf("gpt-realtime", "gpt-realtime-2025-08-28").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.REALTIME, it, "gpt-realtime-2.1"))
        }
        listOf("gpt-realtime-mini", "gpt-realtime-mini-2025-12-15", "gpt-realtime-mini-2025-10-06").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.REALTIME, it, "gpt-realtime-2.1-mini"))
        }
        // 2027-01-06 Offline; official replacement gpt-realtime-2.1-mini does not support /v1/audio/speech, read aloud and use Realtime instead
        listOf("gpt-4o-mini-tts", "gpt-4o-mini-tts-2025-03-20", "gpt-4o-mini-tts-2025-12-15", "tts-1", "tts-1-hd").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.TTS, it, "gpt-realtime-2.1-mini", TtsProtocol.OpenAiRealtimeSpeech))
        }
    }

    /** There are currently no models that have expired and have no replacements; if there are any in the future, they will be added here. */
    val shutdowns: List<Shutdown> = emptyList()

    /** [id] on [host] do [capability] to [today] if it is deactivated (no override). */
    fun shutDown(
        host: String?, capability: VoiceCapability, id: String, today: LocalDate = LocalDate.now(), list: List<Shutdown> = shutdowns,
    ): Boolean {
        if (host == null) return false
        return list.any {
            it.capability == capability && id in it.ids && it.host.equals(host, ignoreCase = true) && !today.isBefore(it.date)
        }
    }

    /** [id] does the replacement when [capability] is offline on [host]; does not return null in the table. */
    fun retirement(host: String?, capability: VoiceCapability, id: String): Retirement? {
        if (host == null) return null
        return table.firstOrNull { it.capability == capability && it.from == id && it.host.equals(host, ignoreCase = true) }
    }

    /** [id] The replacement id when [capability] is offline when doing [host] on [host]; returns null if not in the table. */
    fun replacement(host: String?, capability: VoiceCapability, id: String): String? = retirement(host, capability, id)?.to

    /** Does the id exist in the table (regardless of the host); used to eliminate host queries for irrelevant models. */
    fun listed(capability: VoiceCapability, id: String, list: List<Shutdown> = shutdowns): Boolean =
        table.any { it.capability == capability && it.from == id } || list.any { it.capability == capability && id in it.ids }

    /** If it is offline, replace it with an alternative ID, otherwise it will remain the same. */
    fun current(host: String?, capability: VoiceCapability, id: String): String = replacement(host, capability, id) ?: id

    /** The host of the interface address (either https / wss); if it cannot be resolved, null will be returned. */
    fun hostOf(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()
}
