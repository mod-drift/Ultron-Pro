package com.wangzan101.ultronpro.about

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.wangzan101.ultronpro.R

/** The author's WeChat QR code (bundled with the app; only change the code to res/drawable-nodpi/wechat_qr.jpg). */
object QrImage {
    val RES = R.drawable.wechat_qr
    private const val FILE_NAME = "ULTRON-PRO-author-wechat.jpg"

    /**
     * Pictures/ULTRON-PRO saved to the album. Do not allow saving permissions for newly created images created by MediaStore (this applies from Android 10; ULTRON-PRO supports at least Android 11).
     * Before finishing, mark it as pending, so other apps won't see half an image; If you fail, delete that one.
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
