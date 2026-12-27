package com.wangzan101.ultronpro.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.wangzan101.ultronpro.settings.FeatureFlags
import java.io.File
import java.io.IOException
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A square centered from a picture: top-left corner and side length (pixels). */
data class LogoCrop(val left: Int, val top: Int, val side: Int)

/**
 * Custom logo: A photo selected by the user from the album, centered and cropped into a square, with sides not exceeding [SIDE], and contains `files/logo/logo.webp`.
 * Re-encode, the original image's EXIF is not brought in. The version number is [FeatureFlags.logoVersion], where 0 is the default logo.
 * The logo within the app and the floating capsule will be updated accordingly; About pages always use the original logo.
 */
object LogoImage {
    const val SIDE = 512
    private const val DIR = "logo"
    private const val FILE = "logo.webp"

    private fun file(context: Context) = File(File(context.filesDir, DIR), FILE)

    fun squareCrop(width: Int, height: Int): LogoCrop {
        val side = min(width, height)
        return LogoCrop((width - side) / 2, (height - side) / 2, side)
    }

    /** Read the image, crop it into a square, save it, and after success, switch to a new version so the interface is updated on the spot. Cannot read and returns false, the original remains unchanged. */
    suspend fun import(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val decoded = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                // When decoding, shrink the size, with the short side not extending beyond the SIDE: large photos will not be stored in memory entirely
                val scale = min(1f, SIDE.toFloat() / min(w, h))
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: IOException) {
            return@withContext false
        } catch (e: RuntimeException) {
            return@withContext false
        }
        val crop = squareCrop(decoded.width, decoded.height)
        val square = Bitmap.createBitmap(decoded, crop.left, crop.top, crop.side, crop.side)
        if (square !== decoded) decoded.recycle()
        val target = file(context)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$FILE.tmp")
        val written = try {
            tmp.outputStream().use { square.compress(lossyWebp(), 90, it) }
        } catch (e: IOException) {
            false
        } finally {
            square.recycle()
        }
        if (!written || !tmp.renameTo(target)) {
            tmp.delete()
            return@withContext false
        }
        cached = null
        FeatureFlags.get(context).setLogoVersion(System.currentTimeMillis())
        true
    }

    /** Restore the default logo and delete the saved image. */
    fun clear(context: Context) {
        FeatureFlags.get(context).setLogoVersion(0L)
        file(context).delete()
        cached = null
    }

    /** Only one decoded image (by version) is left in the process, shared everywhere. */
    @Volatile private var cached: Pair<Long, ImageBitmap>? = null

    fun cachedFor(version: Long): ImageBitmap? = cached?.takeIf { it.first == version }?.second

    /** If the version number is 0 or the file cannot be read, it is null; the caller uses the default logo. */
    fun load(context: Context, version: Long): ImageBitmap? {
        if (version == 0L) return null
        cachedFor(version)?.let { return it }
        val bitmap = BitmapFactory.decodeFile(file(context).path) ?: return null
        return bitmap.asImageBitmap().also { cached = version to it }
    }
}
