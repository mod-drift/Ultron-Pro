package com.wangzan101.ultronpro.voice

import android.content.Context
import android.content.SharedPreferences
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.KeyCipher
import com.wangzan101.ultronpro.settings.KeystoreKeyCipher
import com.wangzan101.ultronpro.voice.model.LegacySpeechSnapshot
import com.wangzan101.ultronpro.voice.model.VoiceCredentials
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** User selections for Speech to Text, and its access in settings. The specific engine to use is determined by [SpeechResolver] combined with the capabilities of the mobile phone. */
sealed interface SpeechChoice {
    /** Not selected: If there is a mobile phone with built-in recognition, use it. */
    data object Auto : SpeechChoice

    /** Explicitly select the built-in identification of the mobile phone. */
    data object System : SpeechChoice

    /** No voice input is required. */
    data object Off : SpeechChoice

    /** Use a certain model of a certain service provider to transcribe, [method] determines how to send the request. */
    data class Provider(val providerId: String, val model: String, val method: TranscribeMethod) : SpeechChoice

    /** Native streaming ASR, with credentials stored separately from this non-secret selection. */
    data class Doubao(val resourceId: String = "volc.seedasr.sauc.duration") : SpeechChoice

    /** Self-built Fun-ASR real-time service; [url] is a standardized ws(s) address (see [FunAsrProtocol.normalize]), without a key. */
    data class FunAsr(val url: String, val language: AsrLanguage = AsrLanguage.Auto) : SpeechChoice

    /**
     * Alibaba Cloud Bailian real-time speech recognition; API Key is separately encrypted and stored by region. There are only model, region and business space ID ([workspace],
     * Standardized, see [BailianProtocol.workspace]; empty string uses universal access point).
     */
    data class Bailian(
        val model: String = BailianProtocol.DEFAULT_MODEL,
        val region: BailianRegion = BailianRegion.Beijing,
        val workspace: String = "",
        val language: AsrLanguage = AsrLanguage.Auto,
    ) : SpeechChoice
}

/**
 * Interface form for service providers to transcribe audio. What is saved is the name, which can only be added later and cannot be renamed or deleted. Only the old settings can be read back.
 * The three types with ChatInputAudio prefix are all input_audio in the dialogue interface, but they are written in different ways. When selecting a model for trial transfer, try them all in sequence:
 * The data of [ChatInputAudio] is exposed to base64 and a transliteration instruction is attached; the data of [ChatInputAudioUri] is replaced with
 * `data:audio/wav;base64,...` data URI (some services only recognize this); [ChatInputAudioOnly] also uses data URI,
 * But only audio is sent without instructions (models specializing in transcription do not accept text blocks).
 */
enum class TranscribeMethod { AudioTranscriptions, ChatInputAudio, GeminiInline, ChatInputAudioUri, ChatInputAudioOnly }

/**
 * Select the setting that exists in [FeatureFlags], a key and a piece of JSON; if it cannot be read, it will be treated as [SpeechChoice.Auto].
 * And a "Cyberphone ID" doesn't respond.([systemSilent]):I kept my service quiet when I was holding on to my speech.,It's connected. [SILENT_STRIKES] I'll write it down again.
 * (A stuck time is probably due to the slow cold start of the recognition service, and this path should not be closed from now on); if there is a reply in the middle, count again.
 * The user has cleared the number and number of times in the settings for "automatic" or "modephones" so that the cell phone that has been replaced with the ID service and updated the system can be retested.
 */
class SpeechSettings(private val prefs: SharedPreferences, private val cipher: KeyCipher = KeystoreKeyCipher("ultronpro-speech-keys")) {
    private val _choice = MutableStateFlow(read())
    val choice: StateFlow<SpeechChoice> = _choice.asStateFlow()

    val hasDoubaoCredentials: Boolean get() = prefs.contains(DOUBAO_KEY)

    /** Save without making a billable network request. Both authentication generations are supported. */
    internal fun saveDoubao(credentials: DoubaoCredentials, resourceId: String) {
        require(credentials.valid && resourceId in DoubaoProtocol.resources)
        val json = buildJsonObject {
            put("apiKey", JsonPrimitive(credentials.apiKey))
            put("appId", JsonPrimitive(credentials.appId))
            put("accessKey", JsonPrimitive(credentials.accessKey))
        }.toString().toByteArray(Charsets.UTF_8)
        val encrypted = Base64.getEncoder().encodeToString(cipher.encrypt(json))
        val selected = SpeechChoice.Doubao(resourceId)
        prefs.edit().putString(DOUBAO_KEY, encrypted).putString(KEY, encode(selected).toString()).apply()
        _choice.value = selected
    }

    internal fun doubaoCredentials(): DoubaoCredentials? = runCatching {
        val encrypted = prefs.getString(DOUBAO_KEY, null) ?: return null
        val obj = Json.parseToJsonElement(String(cipher.decrypt(Base64.getDecoder().decode(encrypted)), Charsets.UTF_8)).jsonObject
        DoubaoCredentials(
            obj["apiKey"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            obj["appId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            obj["accessKey"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        ).takeIf { it.valid }
    }.getOrNull()

    fun clearDoubao() {
        prefs.edit().remove(DOUBAO_KEY).apply()
        if (_choice.value is SpeechChoice.Doubao) set(SpeechChoice.Off)
    }

    /** The self-built Fun-ASR service address that was used last time. There is no need to refill it after changing to another engine and selecting it again. */
    val funAsrUrl: String? get() = prefs.getString(FUNASR_URL, null)?.let(FunAsrProtocol::normalize)

    /** The recognition language selected for the self-built service last time. */
    val funAsrLanguage: AsrLanguage get() = AsrLanguage.of(prefs.getString(FUNASR_LANGUAGE, null))

    /** Select this self-built Fun-ASR service (the address must be passed [FunAsrProtocol.normalize] first). */
    fun saveFunAsr(url: String, language: AsrLanguage = AsrLanguage.Auto) {
        val choice = SpeechChoice.FunAsr(requireNotNull(FunAsrProtocol.normalize(url)), language)
        prefs.edit().putString(FUNASR_URL, choice.url).putString(FUNASR_LANGUAGE, language.code).putString(KEY, encode(choice).toString())
            .putString(LIVE_LAST, encode(choice).toString()).apply()
        _choice.value = choice
    }

    /** Is there any Bailian API Key saved in this region (the Keys in Beijing and Singapore are not universal, so one copy is saved for each). */
    fun hasBailianKey(region: BailianRegion): Boolean = prefs.contains(bailianKeyName(region))

    /** Encrypt and save the Bailian API Key of this region and use it; when [apiKey] is empty, the existing one of this region will be used (only the model is changed). Not connected to the Internet. */
    internal fun saveBailian(apiKey: String, choice: SpeechChoice.Bailian) {
        require(BailianProtocol.validModel(choice.model) && BailianProtocol.workspace(choice.workspace) == choice.workspace)
        val edit = prefs.edit()
        if (apiKey.isNotBlank()) {
            val encrypted = Base64.getEncoder().encodeToString(cipher.encrypt(apiKey.trim().toByteArray(Charsets.UTF_8)))
            edit.putString(bailianKeyName(choice.region), encrypted)
        } else require(hasBailianKey(choice.region))
        val json = encode(choice).toString()
        edit.putString(KEY, json).putString(LIVE_LAST, json).putString(bailianModelName(choice.region), choice.model)
            .putString(bailianWorkspaceName(choice.region), choice.workspace)
            .putString(bailianLanguageName(choice.region), choice.language.code).apply()
        _choice.value = choice
    }

    /** The Bailian model last used in this area; it is the default if it is not available. */
    fun bailianModel(region: BailianRegion): String =
        prefs.getString(bailianModelName(region), null)?.takeIf(BailianProtocol::validModel) ?: BailianProtocol.DEFAULT_MODEL

    /** The last recognition language selected for this region. */
    fun bailianLanguage(region: BailianRegion): AsrLanguage = AsrLanguage.of(prefs.getString(bailianLanguageName(region), null))

    /** The last filled-in business space ID of this region; if it has not been filled in before, it will be an empty string. */
    fun bailianWorkspace(region: BailianRegion): String =
        prefs.getString(bailianWorkspaceName(region), null)?.let(BailianProtocol::workspace).orEmpty()

    internal fun bailianKey(region: BailianRegion): String? = runCatching {
        val encrypted = prefs.getString(bailianKeyName(region), null) ?: return null
        String(cipher.decrypt(Base64.getDecoder().decode(encrypted)), Charsets.UTF_8).takeIf(String::isNotBlank)
    }.getOrNull()

    /** Delete the Bailian Key of this area; turn off voice input when using this area. */
    fun clearBailian(region: BailianRegion) {
        prefs.edit().remove(bailianKeyName(region)).remove(bailianModelName(region)).remove(bailianWorkspaceName(region)).remove(bailianLanguageName(region)).apply()
        if ((_choice.value as? SpeechChoice.Bailian)?.region == region) set(SpeechChoice.Off)
    }

    /**
     * The last line of "validated voice recognition" (self-built or refined in a particular area) was used in the dot circle;
     * If it is no longer used (the address cannot be read, the Key is deleted) or has never been selected, it will be null, and the interface will be changed to the settings page.
     */
    val lastLive: SpeechChoice? get() = runCatching {
        // I don't remember the last time I was using it
        val stored = prefs.getString(LIVE_LAST, null)?.let { decode(Json.parseToJsonElement(it).jsonObject) } ?: _choice.value
        when (val c = stored) {
            is SpeechChoice.FunAsr -> c
            is SpeechChoice.Bailian -> c.takeIf { hasBailianKey(it.region) }
            else -> null
        }
    }.getOrNull()

    /** Is this line considered to have been set? There are some that can be used. */
    val hasLive: Boolean get() = lastLive != null

    /** Reads all still-addressable legacy choices without changing the rollback store. */
    internal fun legacySnapshot(): LegacySpeechSnapshot {
        val selected = _choice.value
        val storedDoubao = doubaoCredentials()
        check(!hasDoubaoCredentials || storedDoubao != null) { "Legacy Doubao credentials are unreadable" }
        val doubao = storedDoubao?.let { VoiceCredentials(it.apiKey, it.appId, it.accessKey) }
        val bailianCredentials = mutableMapOf<BailianRegion, VoiceCredentials>()
        val bailianChoices = BailianRegion.entries.mapNotNull { region ->
            val active = (selected as? SpeechChoice.Bailian)?.takeIf { it.region == region }
            val hasKey = hasBailianKey(region)
            val key = if (hasKey) bailianKey(region) else null
            check(!hasKey || key != null) { "Legacy Bailian credentials are unreadable" }
            if (key != null) bailianCredentials[region] = VoiceCredentials(apiKey = key)
            if (active == null && !hasKey) return@mapNotNull null
            active ?: SpeechChoice.Bailian(
                model = bailianModel(region),
                region = region,
                workspace = bailianWorkspace(region),
                language = bailianLanguage(region),
            )
        }
        val savedFunAsr = funAsrUrl?.let { SpeechChoice.FunAsr(it, funAsrLanguage) }
        return LegacySpeechSnapshot(
            selection = selected,
            savedChoices = (listOfNotNull(savedFunAsr) + bailianChoices + listOfNotNull(lastLive)).distinct(),
            doubaoCredentials = doubao,
            bailianCredentials = bailianCredentials,
        )
    }

    private val _systemSilent = MutableStateFlow(prefs.getBoolean(SILENT, false))
    val systemSilent: StateFlow<Boolean> = _systemSilent.asStateFlow()

    fun set(choice: SpeechChoice) {
        // Both go to the phone and identify themselves: the user chooses, and then gives it another chance
        val retry = choice == SpeechChoice.System || choice == SpeechChoice.Auto
        val edit = prefs.edit().putString(KEY, encode(choice).toString())
        if (retry) edit.remove(SILENT).remove(STRIKES)
        edit.apply()
        _choice.value = choice
        if (retry) _systemSilent.value = false
    }

    /** Only the health mark is cleared when retrying system identification; the old selection remains read-only after migration. */
    fun retrySystem() {
        prefs.edit().remove(SILENT).remove(STRIKES).apply()
        _systemSilent.value = false
    }

    /** The built-in recognition of the mobile phone did not give a callback this time: it was recorded as not responding until the [SILENT_STRIKES]th time. */
    fun noteSystemSilent() {
        val strikes = prefs.getInt(STRIKES, 0) + 1
        val edit = prefs.edit().putInt(STRIKES, strikes)
        if (strikes >= SILENT_STRIKES) edit.putBoolean(SILENT, true)
        edit.apply()
        if (strikes >= SILENT_STRIKES) _systemSilent.value = true
    }

    /**
     * If the identification service passes the roll call test (the system does not reply by default, it will reply), try it first next time; null means it does not exist, or the system will reply by default.
     * See [SystemSpeech.attempts].
     */
    val systemService: String? get() = prefs.getString(SERVICE, null)

    /** The mobile phone comes with the recognition that the call has been answered this time ([service] is the one that answered the call, null is the system default): the previous times of no response are invalid, and the service of the call is remembered. */
    fun noteSystemAnswered(service: String? = null) {
        val edit = prefs.edit()
        var changed = false
        if (prefs.getInt(STRIKES, 0) != 0) { edit.remove(STRIKES); changed = true }
        if (service != systemService) {
            if (service == null) edit.remove(SERVICE) else edit.putString(SERVICE, service)
            changed = true
        }
        if (changed) edit.apply()
    }

    private fun read(): SpeechChoice {
        val raw = prefs.getString(KEY, null) ?: return SpeechChoice.Auto
        return runCatching { decode(Json.parseToJsonElement(raw).jsonObject) }.getOrNull() ?: SpeechChoice.Auto
    }

    private fun encode(choice: SpeechChoice): JsonObject = buildJsonObject {
        when (choice) {
            SpeechChoice.Auto -> put(TYPE, JsonPrimitive("auto"))
            SpeechChoice.System -> put(TYPE, JsonPrimitive("system"))
            SpeechChoice.Off -> put(TYPE, JsonPrimitive("off"))
            is SpeechChoice.Doubao -> {
                put(TYPE, JsonPrimitive("doubao"))
                put("resourceId", JsonPrimitive(choice.resourceId))
            }
            is SpeechChoice.FunAsr -> {
                put(TYPE, JsonPrimitive("funasr"))
                put("url", JsonPrimitive(choice.url))
                if (choice.language != AsrLanguage.Auto) put("language", JsonPrimitive(choice.language.code))
            }
            is SpeechChoice.Bailian -> {
                put(TYPE, JsonPrimitive("bailian"))
                put("model", JsonPrimitive(choice.model))
                put("region", JsonPrimitive(choice.region.name))
                if (choice.workspace.isNotEmpty()) put("workspace", JsonPrimitive(choice.workspace))
                if (choice.language != AsrLanguage.Auto) put("language", JsonPrimitive(choice.language.code))
            }
            is SpeechChoice.Provider -> {
                put(TYPE, JsonPrimitive("provider"))
                put("providerId", JsonPrimitive(choice.providerId))
                put("model", JsonPrimitive(choice.model))
                put("method", JsonPrimitive(choice.method.name))
            }
        }
    }

    /** If the field is missing, the type is not recognized, or the method name does not exist, null will be returned, and it will be returned automatically by the calling place. */
    private fun decode(obj: JsonObject): SpeechChoice? = when (obj[TYPE]?.jsonPrimitive?.contentOrNull) {
        "auto" -> SpeechChoice.Auto
        "system" -> SpeechChoice.System
        "off" -> SpeechChoice.Off
        "doubao" -> obj["resourceId"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it in DoubaoProtocol.resources }?.let { SpeechChoice.Doubao(it) }
        "funasr" -> obj["url"]?.jsonPrimitive?.contentOrNull?.let(FunAsrProtocol::normalize)
            ?.let { SpeechChoice.FunAsr(it, AsrLanguage.of(obj["language"]?.jsonPrimitive?.contentOrNull)) }
        "bailian" -> {
            val model = obj["model"]?.jsonPrimitive?.contentOrNull?.takeIf(BailianProtocol::validModel)
            val region = BailianRegion.entries.firstOrNull { it.name == obj["region"]?.jsonPrimitive?.contentOrNull }
            val workspace = BailianProtocol.workspace(obj["workspace"]?.jsonPrimitive?.contentOrNull.orEmpty())
            val language = AsrLanguage.of(obj["language"]?.jsonPrimitive?.contentOrNull)
            if (model == null || region == null || workspace == null) null else SpeechChoice.Bailian(model, region, workspace, language)
        }
        "provider" -> {
            val id = obj["providerId"]?.jsonPrimitive?.contentOrNull
            val model = obj["model"]?.jsonPrimitive?.contentOrNull
            val method = TranscribeMethod.entries.firstOrNull { it.name == obj["method"]?.jsonPrimitive?.contentOrNull }
            if (id == null || model == null || method == null) null else SpeechChoice.Provider(id, model, method)
        }
        else -> null
    }

    companion object {
        private const val KEY = "speech_choice"
        private const val DOUBAO_KEY = "speech_doubao_credentials_encrypted"
        private const val FUNASR_URL = "speech_funasr_url"
        private const val LIVE_LAST = "speech_live_last"

        private fun bailianKeyName(region: BailianRegion) = "speech_bailian_key_encrypted_${region.name.lowercase()}"
        private fun bailianModelName(region: BailianRegion) = "speech_bailian_model_${region.name.lowercase()}"
        private fun bailianWorkspaceName(region: BailianRegion) = "speech_bailian_workspace_${region.name.lowercase()}"
        private fun bailianLanguageName(region: BailianRegion) = "speech_bailian_language_${region.name.lowercase()}"
        private const val FUNASR_LANGUAGE = "speech_funasr_language"
        private const val TYPE = "type"
        private const val SILENT = "speech_system_silent"
        private const val STRIKES = "speech_system_silent_strikes"
        private const val SERVICE = "speech_system_service"

        /** Note down after not responding for so many times. */
        const val SILENT_STRIKES = 2

        fun get(context: Context) = SpeechSettings(
            context.applicationContext.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE),
        )
    }
}
