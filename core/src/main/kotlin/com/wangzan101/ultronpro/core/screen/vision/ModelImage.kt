package com.wangzan101.ultronpro.core.screen.vision

import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.prompt.Feedback
import kotlinx.coroutines.CancellationException
import java.util.Base64
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Images sent to any model (screen reading, screenshots, playback, image model, verifier) for the main model are encoded in this way:
 * JPEG, long side not exceeding [MAX_SIDE], quality [QUALITY]. A full-resolution PNG costs thousands of tokens and over MB, while screen reading relies on a control tree,
 * As long as the layout and text are clearly visible, the screen is clear. JPEG is also a format that can be decoded by all modeling services (including local services running on phones); The original image might be WebP, HEIC, etc.,
 * Many services remain unsolvable. Which images cannot be sent (protected pages, payment pages) are decided by the caller; here only encoding is concerned.
 */
object ModelImage {
    const val MAX_SIDE = 1280
    const val QUALITY = 80

    /**
     * Image processing in the process is implemented when the app starts. Use it when the caller has not passed [ImageOps]: which path (sub-agent, checker, or later addition)
     * If you miss a photo, you still send it as JPEG, so you won't send the original image as is. Not installed in the pure JVM environment (unit testing), so it is empty.
     */
    @Volatile var installed: ImageOps? = null

    /**
     * Encode it into a diagram sent to the model; [ops] is empty, use [installed]. [screenshotId]: The screen is being read during the first reading; Null when not on screen.
     * If the encoder cannot be decoded (corrupted, system unrecognized format), do not send the original image (sending it in the original format, but the service often causes errors on the entire request). Instead, it is replaced with a single explanation to let the model truthfully inform the user.
     * If neither is available (unit test), send it as-is, recognize the MIME by the file header, and bring it when the dimensions can be read.
     */
    fun part(img: ByteArray, ops: ImageOps?, screenshotId: Int? = null): Part {
        val encoder = ops ?: installed ?: return raw(img, screenshotId)
        val jpeg = attempt { encoder.toJpeg(img, MAX_SIDE, QUALITY) } ?: return Part.Text(Feedback["image_unreadable"])
        val size = attempt { encoder.size(jpeg) }
        return Part.Image(Base64.getEncoder().encodeToString(jpeg), "image/jpeg", size?.first ?: 0, size?.second ?: 0, screenshotId)
    }

    private fun raw(img: ByteArray, screenshotId: Int?): Part.Image {
        val size = pngSize(img)
        return Part.Image(Base64.getEncoder().encodeToString(img), mimeOf(img), size?.first ?: 0, size?.second ?: 0, screenshotId)
    }

    /** Size scaled by [MAX_SIDE] (same algorithm as [[ImageOps.toJpeg]); Estimate it. */
    fun scaled(width: Int, height: Int): Pair<Int, Int> {
        val f = MAX_SIDE.toDouble() / max(width, height)
        if (f >= 1.0) return width to height
        return max(1, (width * f).roundToInt()) to max(1, (height * f).roundToInt())
    }

    private inline fun <T> attempt(block: () -> T): T? = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    private fun mimeOf(b: ByteArray): String = when {
        b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> "image/jpeg"
        b.size >= 12 && String(b, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "image/webp"
        b.size >= 4 && String(b, 0, 4, Charsets.ISO_8859_1) == "GIF8" -> "image/gif"
        else -> "image/png"
    }

    /** PNG's IHDR reads width and height directly; PNG is not null. */
    private fun pngSize(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 24 || b[0] != 0x89.toByte() || b[1] != 'P'.code.toByte() || b[2] != 'N'.code.toByte() || b[3] != 'G'.code.toByte()) return null
        fun int(at: Int) = ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
        return int(16) to int(20)
    }
}
