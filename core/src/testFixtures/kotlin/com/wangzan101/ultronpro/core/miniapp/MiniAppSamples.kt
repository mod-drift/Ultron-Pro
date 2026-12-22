package com.wangzan101.ultronpro.core.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Three sample small applications for testing (Design Draft §17). The only source is the built-in skill miniapp-authoring example
 * (Three copies of JSON under `skills/miniapp-authoring/examples/`, each copy is a miniapp_save parameter for a new creation): The ledger copies the list in §6.2,
 * The other two photos are written in the same way; here only the list and interface entry files are taken out.
 */
object MiniAppSamples {
    private val pretty = Json { prettyPrint = true }

    private fun example(name: String): JsonObject {
        val path = "skills/miniapp-authoring/examples/$name.json"
        val text = MiniAppSamples::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("missing resource $path")
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun manifest(e: JsonObject): String = pretty.encodeToString(JsonObject.serializer(), e.getValue("manifest").jsonObject)

    private fun ui(e: JsonObject): String = e.getValue("files").jsonArray.map { it.jsonObject }
        .single { it.getValue("path").jsonPrimitive.content == "ui/index.html" }.getValue("content").jsonPrimitive.content

    private val ledger = example("ledger")
    private val priceWatch = example("price-watch")
    private val parcel = example("parcel-codes")

    /** Ledger: Record expenses, summarize by category, and automatically record bank deduction notices. */
    val LEDGER_JSON: String = manifest(ledger)
    val LEDGER_HTML: String = ui(ledger)

    /** Price tracking (Design Draft §17 No. 2): Remember the products you want to track, send ULTRON-PRO regularly to see the current price and write it into the library, and draw the price trend on the interface. */
    val PRICE_WATCH_JSON: String = manifest(priceWatch)
    val PRICE_WATCH_HTML: String = ui(priceWatch)

    /** Pickup code panel (3rd in Design Draft §17): Take out the pickup code from the express notification and cross it out after taking it. */
    val PARCEL_JSON: String = manifest(parcel)
    val PARCEL_HTML: String = ui(parcel)
}
