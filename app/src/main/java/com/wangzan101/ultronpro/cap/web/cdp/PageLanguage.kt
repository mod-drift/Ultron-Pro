package com.wangzan101.ultronpro.cap.web.cdp

import com.wangzan101.ultronpro.i18n.AppLanguage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * The webpage requests in which language. When the user selects the interface language in ULTRON-PRO, the webpage also uses this Accept-Language header,
 * The kernel also has navigator.language(s) follow it); When following the system, stay still; the kernel sends the string given by the system.
 * By using acceptLanguage [`Emulation.setUserAgentOverride`, the desktop version is added to the desktop identity ([[withLanguage]),
 * The mobile version should be replaced with a copy of the default phone identity, only adding language overlay ([mobileOverride]), with UA and UA-CH unchanged.
 * The JS Intl format remains unchanged (`Emulation.setLocaleOverride` is a copy of the entire rendering process; tags compete to be set, and if one tag breaks, it is removed), still following the system system.
 */
object PageLanguage {
    /**
     * Language tags (completed like en-Latn-US) correspond to the language list: with region in it, write "language-region, language",
     * No writing system (many websites only recognize "language-region"); No region, only the language is written. Other languages are not added later.
     * Only provide the list, do not write the q value: The kernel sets navigator.languages for this list and adds q values to each item in the request header; writing this will be duplicated.
     * Android's Locale for Indonesia and several other languages uses old code (in), while the website recognizes the current code (id), which is swapped before writing.
     */
    fun acceptLanguage(tag: String): String {
        val l = Locale.forLanguageTag(tag)
        val lang = AppLanguage.modernCode(l.language.ifEmpty { return tag })
        return if (l.country.isEmpty()) lang else "$lang-${l.country},$lang"
    }

    /** Add language to a UA overlay; [acceptLanguage] returns as is when null (follow system). */
    fun withLanguage(override: JsonObject, acceptLanguage: String?): JsonObject =
        if (acceptLanguage == null) override else JsonObject(override + ("acceptLanguage" to JsonPrimitive(acceptLanguage)))

    /**
     * The mobile version `Emulation.setUserAgentOverride` parameter. When following the system, it is an empty UA, meaning override is revoked and the default identity returned to WebView settings;
     * When a language is selected, the default identity is copied: [defaultUa] is the default UA for WebView, [metadata] is the default UA-CH (like CDP) obtained before changing settings.
     * If the system cannot obtain the default UA-CH (the old WebView), it only uses UA, so the page may not read all UA-CHs.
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
