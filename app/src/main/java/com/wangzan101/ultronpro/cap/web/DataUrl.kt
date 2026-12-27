package com.wangzan101.ultronpro.cap.web

import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * data: Content in the URL: type of header, followed by the main text encoded in Base64 or percent.
 * Before solving, the upper limit is determined by length (Base64 counts 3 bytes for every 4 characters, and the percent sign encoding must have at least 1 character per byte); anything beyond this is unsolved;
 * During the solution, after each section, check the size of the completed solution; if it exceeds the limit, stop immediately, and do not solve the entire content first before rejecting it; After solving the problem, verify the actual size again.
 * If you can't solve (bad Base64, incomplete percent sign), give [BAD].
 */
internal object DataUrl {
    /** The same way as the reason recorded on the download side. */
    const val TOO_LARGE = WebDownloads.TOO_LARGE
    const val BAD = "bad_data_url"

    /** Output buffer should be reserved for this many characters first, not the length of the main text in the URL (the maximum length of the main text can be 60 MiB). */
    private const val INITIAL_CAPACITY = 65_536
    /** Unescaped plain words are written in so many sections as you don't have to create a large UTF-8 temporary array for a whole long body text. */
    private const val PLAIN_CHUNK = 8_192

    sealed interface Content {
        data class Ok(val mime: String?, val bytes: ByteArray) : Content

        /** [mime] Try to extract it from the head to name the failure record. */
        data class Failed(val mime: String?, val error: String) : Content
    }

    fun decode(url: String, maxBytes: Long): Content {
        val comma = url.indexOf(',')
        val header = if (comma < 0) "" else url.substring(0, comma)
        // Protocol names can be in both case (download listeners usually send data:); Remove it and then take the type
        val meta = header.dropWhile { it != ':' }.drop(1)
        val mime = meta.substringBefore(';').ifBlank { null }
        val base64 = header.endsWith(";base64", true)
        val payloadLength = if (comma < 0) 0L else (url.length - comma - 1).toLong()
        val limit = if (base64) maxBytes * 4 / 3 + 8 else maxBytes * 3
        if (payloadLength > limit) return Content.Failed(mime, TOO_LARGE)
        val bytes = try {
            if (base64) {
                Base64.getDecoder().decode(if (comma < 0) "" else url.substring(comma + 1))
            } else {
                // Read directly from the entire website by scope, not copy the main text again
                decodePayload(url, if (comma < 0) url.length else comma + 1, url.length, maxBytes)
            }
        } catch (_: TooLarge) {
            return Content.Failed(mime, TOO_LARGE)
        } catch (_: Exception) {
            return Content.Failed(mime, BAD)
        }
        if (bytes.size > maxBytes) return Content.Failed(mime, TOO_LARGE)
        return Content.Ok(mime, bytes)
    }

    /** If the solution exceeds the limit halfway: [decode] is recorded as [TOO_LARGE], distinguishing it from bad content. */
    private class TooLarge : Exception()

    /**
     * Non-Base64 content: + and spaces are kept as is, %HH directly gives one byte, unescaped Unicode encoded as UTF-8.
     * [from] to [to] (exclusive) is the main text; Size check every time you write a paragraph, and stop immediately if it exceeds [maxBytes].
     */
    private fun decodePayload(url: String, from: Int, to: Int, maxBytes: Long): ByteArray {
        fun hex(c: Char) = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }
        val out = ByteArrayOutputStream(minOf(to - from, INITIAL_CAPACITY))
        fun check() {
            if (out.size().toLong() > maxBytes) throw TooLarge()
        }
        fun write(bytes: ByteArray) {
            out.write(bytes)
            check()
        }
        var start = from
        while (start < to) {
            if (url[start] != '%') {
                val end = url.indexOf('%', start).let { if (it < 0 || it > to) to else it }
                var i = start
                while (i < end) {
                    var j = minOf(end, i + PLAIN_CHUNK)
                    // Proxy pair or not: If split, both halves are encoded separately as ?
                    if (j < end && Character.isHighSurrogate(url[j - 1]) && Character.isLowSurrogate(url[j])) j++
                    write(url.substring(i, j).toByteArray(Charsets.UTF_8))
                    i = j
                }
                start = end
            } else {
                require(start + 2 < to) { "incomplete percent escape" }
                val high = hex(url[start + 1])
                val low = hex(url[start + 2])
                require(high >= 0 && low >= 0) { "invalid percent escape" }
                write(byteArrayOf(((high shl 4) or low).toByte()))
                start += 3
            }
        }
        return out.toByteArray()
    }
}
