package com.wangzan101.ultronpro.settings

import android.content.Context
import com.wangzan101.ultronpro.core.cap.mcp.McpCatalog
import com.wangzan101.ultronpro.core.cap.mcp.McpCatalogParser

/**
 * MCP service catalog packaged with the App: read `assets/mcp/catalog.json`, loose parsing (single damaged items will be skipped, and other items will not be blocked).
 * Directory contains only declarative, secret-free defaults; secrets are entered by the user at connection time and are stored and delivered encrypted.
 */
object McpCatalogAssets {
    const val ASSET_PATH = "mcp/catalog.json"

    /** UI language that catalog copy must cover; service distinguished names are not translated. */
    val REQUIRED_LOCALES: List<String> = listOf("en", "zh", "zh-Hant", "ar", "fa", "ug", "ug-Latn", "ja", "ko", "es", "pt", "ru", "id", "tr", "vi")

    fun load(context: Context): McpCatalog = parse(
        context.assets.open(ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) },
    )

    /** Loose parsing; single bad presets are skipped, directory-level errors are thrown as usual. */
    fun parse(text: String): McpCatalog = McpCatalogParser.parseLenient(text)
}
