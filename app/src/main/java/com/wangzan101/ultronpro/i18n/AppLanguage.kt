package com.wangzan101.ultronpro.i18n

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.icu.util.ULocale
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * App interface language: Follow the system, or select one of the following. In the resources, English is the default (`values/`), Simplified Chinese is in `values-zh/`, Traditional Chinese is in `values-b+zh+Hant/`,
 * Uyghur is divided into two parts according to characters: Arabic letters are in `values-ug/`, Latin letters (ULY) are in `values-b+ug+Latn/`, Arabic is in `values-ar/`, and other languages are in 'values-<Language>/' (Indonesian follows Android's old code 'values-in/'). Android selects resources according to language and writing system,
 * Therefore, when "following the system", if the system language has a translation, it will be displayed, if not, it will be displayed in English; if a certain language is missing, that one will also be displayed in English.
 *
 * Starting from Android 13, it is managed by the system's "Application Language" (LocaleManager): the system remembers the selection, applies it to the entire process, and rebuilds the interface.
 * The "Application Language" in the system settings and the switch here have the same value. Android 11 and 12 do not have this item, so remember it locally.
 * Pass [wrap] to the Context of the interface, pass [resources] to the place where text is taken outside the interface, and rebuild the current interface after changing it.
 */
enum class AppLanguage(val tag: String?, val speechTag: String?) {
    System(null, null),
    SimplifiedChinese("zh-Hans", "zh-CN"),
    TraditionalChinese("zh-Hant", "zh-TW"),
    Uyghur("ug", "ug-CN"),
    UyghurLatin("ug-Latn", "ug-CN"),
    Arabic("ar", "ar-MA"),
    Persian("fa", "fa-IR"),
    English("en", "en-US"),
    Japanese("ja", "ja-JP"),
    Korean("ko", "ko-KR"),
    Spanish("es", "es-ES"),
    Portuguese("pt", "pt-BR"),
    Russian("ru", "ru-RU"),
    Indonesian("id", "id-ID"),
    Turkish("tr", "tr-TR"),
    Vietnamese("vi", "vi-VN");

    /** Language code (without script and region); null when following a system. */
    val language: String? get() = tag?.let { Locale.forLanguageTag(it).language.let(::modernCode) }

    companion object {
        private const val PREFS = "app_language"
        private const val KEY_TAG = "tag"
        private const val KEY_PROMPTED = "language_prompted"
        private const val UI_TAG = "en"

        /** UI languages supported by this build. Spoken and voice-recognition languages remain separate. */
        val uiEntries: List<AppLanguage> = listOf(English)

        private val uiLocaleList: LocaleList by lazy { LocaleList.forLanguageTags(UI_TAG) }

        /** Device locale independent of the English-only app UI override, used for voice/spoken-language defaults. */
        fun deviceLocale(): Locale =
            runCatching { Resources.getSystem().configuration.locales.takeUnless { it.isEmpty }?.get(0) }.getOrNull()
                ?: Locale.getDefault()

        /** Whether the initial/update language selection prompt has been shown to the user. */
        fun hasPrompted(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PROMPTED, false)

        /** The mark has been prompted or set, and the prompt will no longer pop up. */
        fun markPrompted(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PROMPTED, true).apply()
        }

        /** Cached English-configured Resources for non-Activity lookups. */
        @Volatile
        private var cached: Pair<String, Resources>? = null

        private val systemManaged get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        /** Current UI language. This build exposes an English-only UI regardless of device locale. */
        fun current(context: Context): AppLanguage = English

        /** Effective UI language. Always English in this build; use [spokenTag] with [deviceLocale] for voice. */
        fun resolved(context: Context): AppLanguage = English

        /**
         * Language tags for "speaking" scenarios such as phone calls and voice briefings: tags for the selected language when selecting a language;
         * When following the system, directly give the system the current language (instead of mapping to the 15 interfaces like [resolved]),
         * In this way, interfaces such as Hebrew do not have translations, but the languages that the model can speak can still be spoken, without falling back to English.
         */
        fun spokenTag(language: AppLanguage, system: Locale = Locale.getDefault()): String =
            if (language != System) language.tag ?: English.tag!!
            else system.toLanguageTag().takeIf { it.isNotBlank() } ?: English.tag!!

        /** Which item the language tag corresponds to: see [fromTag]; if the text system is not written in the tag, fill it in according to the common writing method of ICU. */
        fun fromTag(tag: String?): AppLanguage = fromTag(tag) { ULocale.addLikelySubtags(ULocale.forLanguageTag(it)).script }

        /**
         * Chinese is divided according to the writing system: Hant is written or [likelyScript] is supplemented, which is Traditional Chinese, and other Chinese is Simplified Chinese;
         * Uyghur is divided into writing systems: Latn is Latin Uyghur, others are Arabic Uyghur;
         * For other languages, match the previous item according to the language code (regardless of region). The one that does not match is English. The zh-Hans saved by selecting "Chinese" before are still in Simplified Chinese.
         */
        internal fun fromTag(tag: String?, likelyScript: (String) -> String): AppLanguage {
            if (tag.isNullOrEmpty()) return System
            val l = Locale.forLanguageTag(tag)
            val code = modernCode(l.language)
            if (code == "zh") return if (l.script.ifEmpty { likelyScript(tag) } == "Hant") TraditionalChinese else SimplifiedChinese
            // In Uyghur, only Latn is written in Latin letters, and everything else is written in Arabic letters.
            if (code == "ug") return if (l.script == "Latn") UyghurLatin else Uyghur
            return entries.firstOrNull { it.tag != null && it.language == code } ?: English
        }

        /** On Android, java.util.Locale still uses old codes for several languages (Indonesian is in, Hebrew is iw...), and is unified into the current code for comparison. */
        internal fun modernCode(language: String): String = when (language) {
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            else -> language
        }

        /** Keep the app UI in English; any legacy or unsupported selection falls back to [English]. */
        fun set(context: Context, language: AppLanguage) {
            markPrompted(context)
            val uiLanguage = English
            if (systemManaged) {
                context.getSystemService(LocaleManager::class.java)?.applicationLocales = uiLocaleList
                return
            }
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TAG, uiLanguage.tag).commit()
            cached = null
            applyDefaultLocale(context)
            context.activity()?.recreate()
        }

        /** When restoring a backup, normalize the app UI language back to English. */
        fun restoreTag(context: Context, tag: String?) {
            if (systemManaged) {
                context.getSystemService(LocaleManager::class.java)?.applicationLocales = uiLocaleList
                return
            }
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TAG, UI_TAG).commit()
            cached = null
        }

        /** Ensure the Android 13+ per-app UI locale stays English without overwriting the device's spoken locale. */
        fun applyDefaultLocale(context: Context) {
            if (systemManaged) {
                val manager = context.getSystemService(LocaleManager::class.java) ?: return
                if (manager.applicationLocales.toLanguageTags() != UI_TAG) {
                    manager.applicationLocales = uiLocaleList
                }
                return
            }
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TAG, UI_TAG).apply()
            cached = null
        }

        /** Wrap Activity and overlay contexts so UI strings always render in English regardless of device locale. */
        fun wrap(base: Context): Context {
            val config = Configuration(base.resources.configuration).apply { setLocales(uiLocaleList) }
            return base.createConfigurationContext(config)
        }

        /** Return English-configured resources for text lookups outside an Activity. */
        fun resources(app: Context): Resources {
            cached?.takeIf { it.first == UI_TAG }?.let { return it.second }
            val r = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocales(uiLocaleList) }).resources
            cached = UI_TAG to r
            return r
        }

        private fun Context.activity(): Activity? {
            var c: Context? = this
            while (c is ContextWrapper) {
                if (c is Activity) return c
                c = c.baseContext
            }
            return null
        }
    }
}
