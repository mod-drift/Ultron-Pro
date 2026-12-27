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

/** The interface form of the image service. Save the name, you can only add it later, not rename or delete it; only old settings can be read back. */
enum class ImageProtocol(val wire: String) {
    /** OpenAI Images: `/images/generations` and `/images/edits`. */
    OpenAiImages("openai-images"),

    /** Gemini Image Model: generateContent + responseModalities. */
    GeminiImage("gemini-image"),

    /** For each company's own output interface, see [com.wangzan101.ultronpro.core.model.ImageDialect]. */
    DashScope("dashscope-image"),
    Seedream("ark-seedream"),
    Zhipu("zhipu-images"),
    SiliconFlow("siliconflow-images"),
    MiniMax("minimax-image"),
    Xai("xai-images");

    /** Not OpenAI/Gemini ones, posted by [com.wangzan101.ultronpro.core.model.VendorImageModel]. */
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

/** Users generate selected services and models for images. [providerId] is the added service provider ID, or a previously added [ImageService.id] on the picture page. */
data class ImageChoice(val providerId: String, val model: String, val protocol: ImageProtocol)

/**
 * Previously, services added only for images: services and transit stations that only handled raw images. Do not enter the chat service provider list; keys are encrypted and stored separately.
 * No new additions are added now; old data can still be read and deleted; The id starts with `image-service-`, which is separate from the service provider ID.
 */
data class ImageService(val id: String, val name: String, val baseUrl: String, val protocol: ImageProtocol)

/**
 * Image-related settings exist in the [FeatureFlags] settings, one key, a segment of JSON; If it cannot be read, it is always treated as the default value.
 * Select a service and fill in the model to generate an image; [choice] is null means "not used."
 * Editing images are always provided, each task can be up to [MAX_PER_TASK] photos, and album saving is something users can say in conversations, but none of these are any longer set.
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

    /** What the service/model I chose this time can do: provide according to the interface, and continuously provide image modifications. */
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
        /** The JSON of the "Service ID → Key ciphertext" is decrypted and re-encrypted item by item according to the registration of [com.wangzan101.ultronpro.backup.BackupPrefs]. */
        internal const val KEYS_KEY = "image_service_keys"

        fun get(context: Context) = ImageModelSettings(
            context.applicationContext.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE),
            KeystoreKeyCipher(),
        )
    }
}
