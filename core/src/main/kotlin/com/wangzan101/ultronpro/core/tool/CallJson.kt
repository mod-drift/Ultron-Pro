package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.net.UrlHost
import com.wangzan101.ultronpro.core.screen.observation.Place
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Calling parameters; if they are not JSON objects, they will be treated as empty parameters (rejected by the tool layer). */
internal fun parseArgs(json: String): JsonObject = try {
    Json.parseToJsonElement(json.ifBlank { "{}" }) as? JsonObject ?: JsonObject(emptyMap())
} catch (e: SerializationException) {
    JsonObject(emptyMap())
}

/** The result is "where": the phone is on the front desk, App, and the web site is on the site (the action is on the screen report); none of it is on null. */
internal fun placeOf(content: JsonObject): Place? {
    val screen = content["screen"] as? JsonObject
    fun f(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull
    (f(content, "currentApp") ?: f(screen, "currentApp"))?.let { return Place.app(it) }
    return (f(content, "currentSite") ?: f(screen, "currentSite"))?.let(Place::site)
}

/** The results contain site actions (currentSite for screen reading, URL for opening web pages and reading pages). */
private val SITE_RESULT_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Navigate, Verb.ReadPage)

/**
 * The mission was not mentioned as a null (pre-renewal). The "where" part phone for App and website: the change of page and site is all changed.
 * The results of opening a web page and reading a page only include the URL: which site is calculated based on the host of the URL (the same algorithm as the currentSite of the screen reading report).
 */
internal fun placeAfter(verb: Verb?, content: JsonObject): Place? =
    placeOf(content) ?: if (verb in SITE_RESULT_VERBS && content["ok"] == JsonPrimitive(true))
        (content["url"] as? JsonPrimitive)?.contentOrNull?.let(UrlHost::of)?.let(Place::site) else null
