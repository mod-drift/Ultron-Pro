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
 * App interface language: follow the system, or select one of the following. In the resource, English is the default (`values/`), Simplified Chinese is in `values-zh/`, Traditional Chinese is in `values-b+zh+Hant/`,
 * Uighur by text:The Arabic letters are in `values-ug/`Latin letters(ULY)Yes. `values-b+ug+Latn/`,Arabic `values-ar/`,The other languages are all spoken. `values-<Languages>/`(Indonesian follows the old Andre code. `values-in/`). Andre selects resources by language and text system,
 * So if there is a translation of the system language, it is not in English; if there is one missing, it is in English.
 *
 * Anjo 13 started with the system 'Applicable Language' (LocaleManager): System remembers selection, fits the whole process, re-engineers the interface, and then the system goes to the next level
 * The "applied language" in the system settings is the same value as the switch here. Andre 11, 12 does not have this, it is recorded here
 * Apply [wrap] to the Context of the interface, and [resources] to the place where text is taken outside the interface. Rebuild the current interface after changing it.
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

    /** Language code (without writing system and region); null when following the system. */
    val language: String? get() = tag?.let { Locale.forLanguageTag(it).language.let(::modernCode) }

    companion object {
        private const val PREFS = "app_language"
        private const val KEY_TAG = "tag"
        private const val KEY_PROMPTED = "language_prompted"

        /** Whether initial/update language selection prompts have been shown to the user. */
        fun hasPrompted(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PROMPTED, false)

        /** The mark has been prompted or set, and the query will no longer pop up automatically. */
        fun markPrompted(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PROMPTED, true).apply()
        }

        /** The language selected for Android 12 and earlier; null means follow the system. Read once in the process and update when changing. */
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
         * (Chinese is divided into simplified and traditional according to the writing system, and those that are not supported are in English). Used to write parking instructions, language commands, etc. on the interface.
         * To identify the language labels that do not allow users to choose clearly, and to avoid using the "following system" as Chinese.
         */
        fun resolved(context: Context): AppLanguage {
            val cur = current(context)
            if (cur != System) return cur
            return fromTag(Locale.getDefault().toLanguageTag())
        }

        /**
         * Language labels for "spoken" scenes such as telephones, voice briefs: labels for selected languages when selecting them;
         * Following the system directly to the system's current language (not the 15 species that are shown with interfaces like [resolved])
         * In this way, interfaces such as Hebrew do not have translations, but the languages that the model can speak can still be spoken, without falling back to English.
         */
        fun spokenTag(language: AppLanguage, system: Locale = Locale.getDefault()): String =
            if (language != System) language.tag ?: English.tag!!
            else system.toLanguageTag().takeIf { it.isNotBlank() } ?: English.tag!!

        /** Which item the language tag corresponds to: see [fromTag]; if the text system is not written in the tag, fill it in according to the common writing method of ICU. */
        fun fromTag(tag: String?): AppLanguage = fromTag(tag) { ULocale.addLikelySubtags(ULocale.forLanguageTag(it)).script }

        /**
         * Chinese is divided according to the writing system: Hant is written or [likelyScript] is added, which is Traditional Chinese, and other Chinese is Simplified Chinese;
         * Uyghur is divided into writing systems: Latn is Latin Uyghur, others are Arabic Uyghur;
         * The other languages are in English by language code (no region) and are not English. The zh-Hans that was previously left in Chinese is still Chinese.
         */
        internal fun fromTag(tag: String?, likelyScript: (String) -> String): AppLanguage {
            if (tag.isNullOrEmpty()) return System
            val l = Locale.forLanguageTag(tag)
            val code = modernCode(l.language)
            if (code == "zh") return if (l.script.ifEmpty { likelyScript(tag) } == "Hant") TraditionalChinese else SimplifiedChinese
            // Only the Uighur script is clearly written, and the other letters are Arabic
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

        /** Change language and rebuild the interface. From Android 13, it is handed over to the system (the system rebuilds itself); it was previously recorded locally and the interface where [context] is reconstructed. */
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

        /** When restoring the backup, write the language tags in the backup back to the system (Android 13+) or clear the memory cache so that the old configuration can be reread next time. */
        fun restoreTag(context: Context, tag: String?) {
            if (systemManaged) {
                context.getSystemService(LocaleManager::class.java).applicationLocales =
                    tag?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
                return
            }
            legacyLoaded = false
            cached = null
        }

        /** App startup adjustment: When the language is selected in Android 12 and before, the default Locale of the process (date and number format) is also changed to it. */
        fun applyDefaultLocale(context: Context) {
            if (systemManaged) return
            val locales = legacyLocales(context) ?: Resources.getSystem().configuration.locales
            Locale.setDefault(locales[0])
        }

        /** Context: with App language is used to build interfaces between attachBaseContext and non-Activity. Andre 13 returns as it is. */
        fun wrap(base: Context): Context {
            val locales = legacyLocales(base) ?: return base
            return base.createConfigurationContext(Configuration().apply { setLocales(locales) })
        }

        /**
         * Resources used to retrieve text outside the interface: Follow the App language. Starting from Android 13, another copy will be created according to the application language recorded by the system.
         * Do not use Application resources directly: When the process is not started normally by the system by App (such as test startup), the resources are still in the system language.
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
