package com.wangzan101.ultronpro.about

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.wangzan101.ultronpro.R

/** The author's micro-credit 2D code (with App packed and changed only res/drawable-nodpi/wechat_qr.jpg). */
object QrImage {
    val RES = R.drawable.wechat_qr
    private const val FILE_NAME = "ULTRON-PRO-author-wechat.jpg"

    /**
     * Pictures/ULTRON-PRO saved to album. Writing your own newly created pictures through MediaStore does not require storage permissions (this is true from Android 10 onwards, ULTRON-PRO supports Android 11 at least).
     * Mark it as pending before finishing writing. Other apps will not be able to see half of the picture; delete that one if it fails.
     */
    fun saveToPictures(context: Context): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, FILE_NAME)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ULTRON-PRO")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return false
        return runCatching {
            resolver.openOutputStream(uri)!!.use { out -> context.resources.openRawResource(RES).use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            true
        }.getOrElse {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    }
}
