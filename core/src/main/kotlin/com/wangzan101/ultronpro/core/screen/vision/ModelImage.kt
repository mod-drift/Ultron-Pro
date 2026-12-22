package com.wangzan101.ultronpro.core.screen.vision

import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.prompt.Feedback
import kotlinx.coroutines.CancellationException
import java.util.Base64
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pictures sent to any model (screen reading, screenshots, review of the main model, image viewing model, checker) are encoded in this way:
 * JPEG, long side does not exceed [MAX_SIDE], quality [QUALITY]. A full-resolution PNG costs several thousand tokens and MB, and reading the screen relies on the control tree.
 *As long as the layout and text can be clearly seen on the screen. JPEG is also a format that can be interpreted by various model services (including local services running on mobile phones); the original image may be WebP, HEIC, etc.
 * Many services cannot be unlocked. Which screens cannot be sent (protected pages, payment pages) are decided by the caller, only coding is done here.
 */
object ModelImage {
    const val MAX_SIDE = 1280
    const val QUALITY = 80

    /**
     *Image processing implementation in process, installed when app starts. Use it when the caller does not pass [ImageOps]: which path (subagent, verifier, new one added in the future)
     * If it is missed, it will still be sent as JPEG, and the original image will not be sent as is. It is not installed in the pure JVM environment (unit test) and is empty.
     */
    @Volatile var installed: ImageOps? = null

    /**
     * Encoded into a picture sent to the model; use [installed] when [ops] is empty. [screenshotId]: Which time the screen is read; if it is not a screen image, it is null.
     * When there is an encoder but cannot be decoded (damaged, format not recognized by the system), instead of sending the original image (send it in the original format, the service often reports an error in the entire request), replace it with a description to let the model tell the user truthfully.
     * When neither of them is available (unit test), send it as it is, identify mime according to the file header, and bring it if the size can be read.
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

    /** Size after scaling according to [MAX_SIDE] (same algorithm as [ImageOps.toJpeg]); used for estimation. */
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

    /** PNG read directly wide height in the IHDR; not PNG is null. */
    private fun pngSize(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 24 || b[0] != 0x89.toByte() || b[1] != 'P'.code.toByte() || b[2] != 'N'.code.toByte() || b[3] != 'G'.code.toByte()) return null
        fun int(at: Int) = ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
        return int(16) to int(20)
    }
}
