package com.wangzan101.ultronpro.cap.web.cdp

import com.wangzan101.ultronpro.i18n.AppLanguage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * In which language the web page is requested. When the user selects the interface language in ULTRON-PRO, the web page also follows this requirement (Accept-Language request header,
 * The kernel also lets navigator.language(s) follow it); it does not move when following the system, and the kernel sends the string given by the system.
 * Set the acceptLanguage of `Emulation.setUserAgentOverride`: the desktop version is added to the desktop identity ([withLanguage]),
 * The mobile version needs to be replaced with one that copies the default mobile phone identity, only with additional language coverage ([mobileOverride]). UA and UA-CH remain unchanged.
 * The Intl format of JS does not change (`Emulation.setLocaleOverride` is a copy of the entire rendering process, each label rushes to set it, and it is removed when a label is disconnected), and it still depends on the system.
 */
object PageLanguage {
    /**
     * Language labels (completed, like en-Latn-US) are the corresponding list of languages: the language of the region is "Language-area, language"
     * The text system does not write (many of the websites only read "languages-regions"); no area is available.
     * Only give the list, do not write the q value: The kernel sets navigator.languages according to this list at the same time, and adds the q value to the request header one by one. If you write it, it will be repeated.
     * The Android Locale for several languages such as Indonesian is the old code (in), and the website recognizes the current code (id), which should be changed before writing.
     */
    fun acceptLanguage(tag: String): String {
        val l = Locale.forLanguageTag(tag)
        val lang = AppLanguage.modernCode(l.language.ifEmpty { return tag })
        return if (l.country.isEmpty()) lang else "$lang-${l.country},$lang"
    }

    /** Add language to a UA coverage; return as is when [acceptLanguage] is null (follow the system). */
    fun withLanguage(override: JsonObject, acceptLanguage: String?): JsonObject =
        if (acceptLanguage == null) override else JsonObject(override + ("acceptLanguage" to JsonPrimitive(acceptLanguage)))

    /**
     * `Emulation.setUserAgentOverride` parameter for mobile version. When following the system, the UA is empty, that is, the override is cancelled, and the identity returns to the default identity in the WebView settings;
     * Copy the default identity when the language is selected: [defaultUa] is the default UA of WebView, [metadata] is the default UA-CH (like CDP) obtained before changing the settings.
     * When the system cannot obtain the default UA-CH (old WebView), only UA is provided. At this time, the UA-CH read on the page may be incomplete.
     */
    fun mobileOverride(defaultUa: String, metadata: JsonObject?, acceptLanguage: String?): JsonObject = buildJsonObject {
        if (acceptLanguage == null || defaultUa.isEmpty()) {
            put("userAgent", "")
            return@buildJsonObject
        }
        put("userAgent", defaultUa)
        put("acceptLanguage", acceptLanguage)
        metadata?.let { put("userAgentMetadata", it) }
    }
}
