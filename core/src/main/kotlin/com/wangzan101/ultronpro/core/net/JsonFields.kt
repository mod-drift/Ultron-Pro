package com.wangzan101.ultronpro.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Fields are extracted when they are JSON strings; Numbers, booleans, nulls, objects, arrays all count. */
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** When a field is any JSON raw value, take its text (numbers and booleans count, but don't check if it's a string); null, object, array count as none. */
internal fun JsonObject.scalar(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** Use this [Json] configuration to parse into a JSON object; If the JSON is not valid or the top layer is not an object, it returns null. */
internal fun Json.jsonObjectOrNull(text: String): JsonObject? =
    try { parseToJsonElement(text) as? JsonObject } catch (e: Exception) { null }
