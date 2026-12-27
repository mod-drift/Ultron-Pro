package com.wangzan101.ultronpro.cap.web

/**
 * Blob content returned by page segments (base64). I don't trust the page length, each segment length, or the cumulative length:
 * If the report length exceeds [maxBytes] converted to the base64 limit (4 words per 3 bytes, plus padding margin), it will be rejected before allocation;
 * Do not pre-allocate according to the reported length; Each paragraph contains up to [chunk] characters, with a total not exceeding the reported length.
 */
internal class BlobChunks(private val declared: Int, private val maxBytes: Long, private val chunk: Int = CHUNK) {
    sealed interface Outcome {
        class Ok(val bytes: ByteArray) : Outcome
        class Failed(val error: String) : Outcome
    }

    private val sb = StringBuilder()

    /** Can the length of the report be accepted; Unable to provide reasons in time. */
    fun refusal(): String? = when {
        declared < 0 -> UNREADABLE
        declared > maxBase64(maxBytes) -> WebDownloads.TOO_LARGE
        else -> null
    }

    val received: Int get() = sb.length
    val complete: Boolean get() = sb.length >= declared

    /** Accept the next section; If the length is too long or exceeds the reported length, it is a failure reason. */
    fun add(part: String): String? {
        if (part.length > chunk) return UNREADABLE
        if (sb.length.toLong() + part.length > declared) return UNREADABLE
        sb.append(part)
        return null
    }

    fun finish(): Outcome {
        val bytes = runCatching { java.util.Base64.getDecoder().decode(sb.toString()) }.getOrNull() ?: return Outcome.Failed(UNREADABLE)
        if (bytes.size > maxBytes) return Outcome.Failed(WebDownloads.TOO_LARGE)
        return Outcome.Ok(bytes)
    }

    companion object {
        /** Consistent with page.js BLOB_CHUNK. */
        const val CHUNK = 1 shl 20
        const val UNREADABLE = "unreadable"

        fun maxBase64(maxBytes: Long): Long = maxBytes * 4 / 3 + 8
    }
}
