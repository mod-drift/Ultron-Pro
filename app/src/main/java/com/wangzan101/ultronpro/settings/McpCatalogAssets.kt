package com.wangzan101.ultronpro.settings

import android.content.Context
import com.wangzan101.ultronpro.core.cap.mcp.McpCatalog
import com.wangzan101.ultronpro.core.cap.mcp.McpCatalogParser

/**
 * MCP service directory packaged with the app: read `assets/mcp/catalog.json`, parse loosely (skip single corrupted entries, do not block other entries).
 * The table of contents contains only declarative, non-secret presets; Secrets are entered by the user only at connection and delivered through encrypted storage.
 */
object McpCatalogAssets {
    const val ASSET_PATH = "mcp/catalog.json"

    /** UI language that the table of contents copy must cover; Service proprietary names are not translated. */
    val REQUIRED_LOCALES: List<String> = listOf("en", "zh", "zh-Hant", "ar", "fa", "ug", "ug-Latn", "ja", "ko", "es", "pt", "ru", "id", "tr", "vi")

    fun load(context: Context): McpCatalog = parse(
        context.assets.open(ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) },
    )

    /** Loose analysis; A single bad preset is skipped, and directory-level errors are thrown as usual. */
    fun parse(text: String): McpCatalog = McpCatalogParser.parseLenient(text)
}
