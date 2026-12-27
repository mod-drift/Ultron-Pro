package com.wangzan101.ultronpro.miniapp

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/**
 * "Share" and "open" a file under data/files in the mini application page: first copy it to 'cache/miniapp-share/<Random>/' and then hand it over with a read-only address.
 * The applet's own data directory is never directly exposed to the outside world. The copies will be cleared along with the system cache clearing, and the ones from one day ago will also be deleted when [copy].
 */
class MiniAppFilesProvider : FileProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r") throw SecurityException("read-only")
        return super.openFile(uri, mode)
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private const val DIR = "miniapp-share"
        private const val KEEP_MS = 24 * 60 * 60 * 1000L

        /**
         * Make a copy of [file] and hand it over as a read-only address. The copy is called [name] (default original name; add .txt when viewing the text);
         * Files no longer throw [java.io.FileNotFoundException].
         */
        fun copy(context: Context, file: File, name: String = file.name): Uri {
            if (!file.isFile) throw java.io.FileNotFoundException(file.name)
            return write(context, name) { file.copyTo(it) }
        }

        /** Write a file called [name] from [fill] in a new random directory and return its read-only address (exported packages also go here). */
        fun write(context: Context, name: String, fill: (File) -> Unit): Uri {
            val root = File(context.cacheDir, DIR)
            val cutoff = System.currentTimeMillis() - KEEP_MS
            root.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
            val out = File(root, UUID.randomUUID().toString()).apply { mkdirs() }.resolve(name)
            fill(out)
            return getUriForFile(context, "${context.packageName}.miniappfiles", out)
        }
    }
}
