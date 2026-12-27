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

        /** Whether the initial/update language selection prompt has been shown to the user. */
        fun hasPrompted(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PROMPTED, false)

        /** The mark has been prompted or set, and the prompt will no longer pop up. */
        fun markPrompted(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PROMPTED, true).apply()
        }

        /** The selected language for Android 12 and earlier; null means follow the system. Read once in the process and update when changing. */
        @Volatile
        private var legacyTag: String? = null
        @Volatile
        private var legacyLoaded = false

        /** Resources created in Android 12 and earlier according to the selected language will be changed according to the language. */
        @Volatile
        private var cached: Pair<String, Resources>? = null

        private val systemManaged get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        fun current(context: Context): AppLanguage = fromTag(
            if (systemManaged) {
                context.getSystemService(LocaleManager::class.java).applicationLocales.takeUnless { it.isEmpty }?.get(0)?.toLanguageTag()
            } else {
                legacy(context)
            },
        )

        /**
         * Actual language in effect: The selected language is returned directly; when following the system, it is mapped to a supported item according to the current language of the system.
         * (Chinese is divided into simplified and traditional according to the writing system, and English is not supported). Used to write parking instructions, language commands, etc. on the interface.
         * Determine the language label, and do not get the place where the user explicitly selects it, so as to avoid treating "following the system" as Chinese.
         */
        fun resolved(context: Context): AppLanguage {
            val cur = current(context)
            if (cur != System) return cur
            return fromTag(Locale.getDefault().toLanguageTag())
        }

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

        /** Change the language and rebuild the interface. Hand it over to the system starting from Android 13 (the system rebuilds itself); previously recorded locally, rebuild the interface where [context] is located. */
        fun set(context: Context, language: AppLanguage) {
            markPrompted(context)
            if (systemManaged) {
                context.getSystemService(LocaleManager::class.java).applicationLocales =
                    language.tag?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
                return
            }
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TAG, language.tag).commit()
            legacyTag = language.tag
            legacyLoaded = true
            cached = null
            applyDefaultLocale(context)
            context.activity()?.recreate()
        }

        /** When restoring the backup, write the language tags in the backup back to the system (Android 13+) or clear the memory cache so that the old configuration can be reread at next startup. */
        fun restoreTag(context: Context, tag: String?) {
            if (systemManaged) {
                context.getSystemService(LocaleManager::class.java).applicationLocales =
                    tag?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
                return
            }
            legacyLoaded = false
            cached = null
        }

        /** Adjust when app starts: When selecting a language in Android 12 and before, change the default Locale of the process (date and number format) to it. */
        fun applyDefaultLocale(context: Context) {
            if (systemManaged) return
            val locales = legacyLocales(context) ?: Resources.getSystem().configuration.locales
            Locale.setDefault(locales[0])
        }

        /** Apply App language Context: Used in Activity's attachBaseContext and non-Activity interfaces. Returns as is since Android 13. */
        fun wrap(base: Context): Context {
            val locales = legacyLocales(base) ?: return base
            return base.createConfigurationContext(Configuration().apply { setLocales(locales) })
        }

        /**
         * Resources for fetching text outside the interface: Follow the App language. Starting from Android 13, another copy will be created according to the application language recorded by the system.
         * Application resources are not used directly: when the process is not started normally by the system according to the App (such as test startup), the resources are still the system language.
         */
        fun resources(app: Context): Resources {
            val tag = if (systemManaged) {
                app.getSystemService(LocaleManager::class.java).applicationLocales.takeUnless { it.isEmpty }?.toLanguageTags()
            } else {
                legacy(app)
            }
            if (tag == null) return app.resources
            cached?.takeIf { it.first == tag }?.let { return it.second }
            val r = app.createConfigurationContext(Configuration().apply { setLocales(LocaleList.forLanguageTags(tag)) }).resources
            cached = tag to r
            return r
        }

        private fun legacyLocales(context: Context): LocaleList? =
            if (systemManaged) null else legacy(context)?.let(LocaleList::forLanguageTags)

        private fun legacy(context: Context): String? {
            if (!legacyLoaded) {
                legacyTag = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TAG, null)
                legacyLoaded = true
            }
            return legacyTag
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
