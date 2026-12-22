package com.wangzan101.ultronpro.settings

import android.content.Context
import android.content.SharedPreferences
import com.wangzan101.ultronpro.core.model.ImageAspect
import com.wangzan101.ultronpro.core.model.ImageCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The interface form of the picture service. When saving a name, you can only add it later and cannot change or delete it. Only the old settings can be read back. */
enum class ImageProtocol(val wire: String) {
    /** OpenAI Images: `/images/generations` and `/images/edits`. */
    OpenAiImages("openai-images"),

    /** Gemini image model: generateContent + responseModalities. */
    GeminiImage("gemini-image"),

    /** For each company’s own drawing interface, see [com.wangzan101.ultronpro.core.model.ImageDialect]. */
    DashScope("dashscope-image"),
    Seedream("ark-seedream"),
    Zhipu("zhipu-images"),
    SiliconFlow("siliconflow-images"),
    MiniMax("minimax-image"),
    Xai("xai-images");

    /** The ones that are not OpenAI/Gemini, issued by [com.wangzan101.ultronpro.core.model.VendorImageModel]. */
    val dialect: com.wangzan101.ultronpro.core.model.ImageDialect?
        get() = when (this) {
            OpenAiImages, GeminiImage -> null
            DashScope -> com.wangzan101.ultronpro.core.model.ImageDialect.DashScope
            Seedream -> com.wangzan101.ultronpro.core.model.ImageDialect.Seedream
            Zhipu -> com.wangzan101.ultronpro.core.model.ImageDialect.Zhipu
            SiliconFlow -> com.wangzan101.ultronpro.core.model.ImageDialect.SiliconFlow
            MiniMax -> com.wangzan101.ultronpro.core.model.ImageDialect.MiniMax
            Xai -> com.wangzan101.ultronpro.core.model.ImageDialect.Xai
        }

    companion object {
        fun of(wire: String?): ImageProtocol? = entries.firstOrNull { it.wire == wire }
    }
}

/** The service and model selected by the user for image generation. [providerId] is the service provider id that has been added, or [ImageService.id] that was previously added on the image page. */
data class ImageChoice(val providerId: String, val model: String, val protocol: ImageProtocol)

/**
 * Services previously added only for pictures: services and transfer stations that only provide raw pictures. If you do not enter the dialogue service provider list, the Key will be encrypted and stored separately.
 * No new ones are added now, old data can still be read and deleted; the id starts with `image-service-` and is separated from the service provider id.
 */
data class ImageService(val id: String, val name: String, val baseUrl: String, val protocol: ImageProtocol)

/**
 * Image-related settings exist in the [FeatureFlags] setting. A key and a piece of JSON; if they cannot be read, they will be used as the default value.
 * The selection of the service and the filling of the model generate pictures; [choice] is "no" for null.
 * Changing pictures is always provided, each task has a maximum of [MAX_PER_TASK] pictures, and saving photo albums is determined by the user in the conversation, and is no longer a setting.
 */
data class ImageSettingsState(
    val choice: ImageChoice? = null,
    val services: List<ImageService> = emptyList(),
) {
    /** Select the service and fill in the model. */
    val active: Boolean get() = choice != null && choice.model.isNotBlank()

    companion object {
        const val MAX_PER_TASK = 8
    }
}

class ImageModelSettings(private val prefs: SharedPreferences, private val cipher: KeyCipher? = null) {
    private val keys = MediaServiceKeys(prefs, KEYS_KEY, cipher)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ImageSettingsState> = _state.asStateFlow()

    fun setChoice(choice: ImageChoice?) = update { copy(choice = choice) }

    fun service(id: String): ImageService? = _state.value.services.firstOrNull { it.id == id }

    fun removeService(id: String) {
        keys.set(id, null)
        update { copy(services = services.filterNot { it.id == id }, choice = choice?.takeIf { it.providerId != id }) }
    }

    fun serviceKey(id: String): String? = keys.get(id)

    /** What can the service/model selected this time do: Provide it according to the interface, and it will always be provided when the picture is changed. */
    fun capabilities(): ImageCapabilities? {
        val choice = _state.value.choice ?: return null
        choice.protocol.dialect?.let { return it.capabilities(choice.model) }
        return when (choice.protocol) {
            ImageProtocol.OpenAiImages -> ImageCapabilities(
                supportsEdit = true, maxReferences = 4, maxCount = 4,
                aspects = setOf(ImageAspect.Square, ImageAspect.Portrait, ImageAspect.Landscape),
            )
            else -> ImageCapabilities(
                supportsEdit = true, maxReferences = 4, maxCount = 4,
                aspects = ImageAspect.entries.toSet(),
            )
        }
    }

    private fun update(block: ImageSettingsState.() -> ImageSettingsState) {
        val next = _state.value.block()
        prefs.edit().putString(KEY, encode(next).toString()).apply()
        _state.value = next
    }

    private fun read(): ImageSettingsState {
        val raw = prefs.getString(KEY, null) ?: return ImageSettingsState()
        return runCatching { decode(Json.parseToJsonElement(raw).jsonObject) }.getOrNull() ?: ImageSettingsState()
    }

    private fun encode(state: ImageSettingsState): JsonObject = buildJsonObject {
        state.choice?.let { choice ->
            put("providerId", choice.providerId)
            put("model", choice.model)
            put("protocol", choice.protocol.wire)
        }
        put("services", buildJsonArray {
            state.services.forEach { s ->
                add(buildJsonObject {
                    put("id", s.id)
                    put("name", s.name)
                    put("baseUrl", s.baseUrl)
                    put("protocol", s.protocol.wire)
                })
            }
        })
    }

    private fun decode(obj: JsonObject): ImageSettingsState {
        fun str(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
        val providerId = str(obj, "providerId")
        val model = str(obj, "model")
        val protocol = ImageProtocol.of(str(obj, "protocol"))
        val choice = if (providerId.isNullOrBlank() || model == null || protocol == null) null
        else ImageChoice(providerId, model, protocol)
        val services = (obj["services"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = str(o, "id") ?: return@mapNotNull null
            val url = str(o, "baseUrl") ?: return@mapNotNull null
            val p = ImageProtocol.of(str(o, "protocol")) ?: return@mapNotNull null
            ImageService(id, str(o, "name").orEmpty(), url, p)
        }
        return ImageSettingsState(choice = choice, services = services)
    }

    companion object {
        private const val KEY = "image_settings"
        /** JSON for "service to id → Key" with a backup to decrypt and reencrypt the [com.wangzan101.ultronpro.backup.BackupPrefs] registration item by item. */
        internal const val KEYS_KEY = "image_service_keys"

        fun get(context: Context) = ImageModelSettings(
            context.applicationContext.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE),
            KeystoreKeyCipher(),
        )
    }
}
