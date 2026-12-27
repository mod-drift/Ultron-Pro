package com.wangzan101.ultronpro.browser

/** The type given by the web file selection box → the MIME type of the system selector. */
object ChooserMimeTypes {
    /**
     * Give the extension (starting with `.`) to [mimeOf] and replace it with MIME, leaving everything else as is; Throw away the empty ones; If none exist, use all types.
     */
    fun of(acceptTypes: List<String>, mimeOf: (String) -> String?): List<String> {
        val types = acceptTypes.mapNotNull { raw ->
            val t = raw.trim()
            when {
                t.isEmpty() -> null
                t.startsWith(".") -> mimeOf(t.removePrefix(".").lowercase())
                else -> t
            }
        }.distinct()
        return types.ifEmpty { listOf("*/*") }
    }
}
