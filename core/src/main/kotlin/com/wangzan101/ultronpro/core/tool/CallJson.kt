package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.net.UrlHost
import com.wangzan101.ultronpro.core.screen.observation.Place
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Call parameters; If not a JSON object, treat as null (rejected by the tool layer). */
internal fun parseArgs(json: String): JsonObject = try {
    Json.parseToJsonElement(json.ifBlank { "{}" }) as? JsonObject ?: JsonObject(emptyMap())
} catch (e: SerializationException) {
    JsonObject(emptyMap())
}

/** The "location" reported in the results: on the phone, it's the front-end app; on the webpage, it's the site (the action is also reported on the screen); None of them were reported as null. */
internal fun placeOf(content: JsonObject): Place? {
    val screen = content["screen"] as? JsonObject
    fun f(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull
    (f(content, "currentApp") ?: f(screen, "currentApp"))?.let { return Place.app(it) }
    return (f(content, "currentSite") ?: f(screen, "currentSite"))?.let(Place::site)
}

/** The results include site actions (currentSite for screen reading, URLs for opening webpages and reading pages). */
private val SITE_RESULT_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Navigate, Verb.ReadPage)

/**
 * Where is the task after this call? The result was not said to be null (continuing the previous one). "Where" is divided into mobile apps and websites: switching to a webpage or a different site counts as a change of location.
 * Opening a webpage or reading pages only results with URLs: calculate which site was found by the host of the URL (same algorithm as currentSite for reading screen reports).
 */
internal fun placeAfter(verb: Verb?, content: JsonObject): Place? =
    placeOf(content) ?: if (verb in SITE_RESULT_VERBS && content["ok"] == JsonPrimitive(true))
        (content["url"] as? JsonPrimitive)?.contentOrNull?.let(UrlHost::of)?.let(Place::site) else null
