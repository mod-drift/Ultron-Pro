package com.wangzan101.ultronpro.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Take out when the field is a JSON string; numbers, Boolean, null, objects, and arrays are not included. */
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** When the field is any JSON original value, its text is taken (numbers and Boolean are also counted, and whether it is a string is not checked); null, object, and array are not counted. */
internal fun JsonObject.scalar(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** Use this [Json] configuration to parse it into a JSON object; if it is not a valid JSON, or the top level is not an object, null will be returned. */
internal fun Json.jsonObjectOrNull(text: String): JsonObject? =
    try { parseToJsonElement(text) as? JsonObject } catch (e: Exception) { null }
