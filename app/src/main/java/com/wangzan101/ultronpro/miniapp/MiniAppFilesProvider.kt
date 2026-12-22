package com.wangzan101.ultronpro.miniapp

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/**
 * "Share" "Open" in small application pages data/files Other Organiser `cache/miniapp-share/<Random>/` The first one is the "Lands" ("Lands") and the second one is "Lands" ("Lands").
 * A small application of its own data directory never goes directly out. A copy is removed with the system's cache and a [copy] is deleted from the previous day.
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
         * Make a copy of [file] and hand it over to the read-only address. The copy is called [name] (default original name; add .txt when viewing text);
         * File no longer throws [java.io.FileNotFoundException].
         */
        fun copy(context: Context, file: File, name: String = file.name): Uri {
            if (!file.isFile) throw java.io.FileNotFoundException(file.name)
            return write(context, name) { file.copyTo(it) }
        }

        /** Write a file called [name] by [fill] in a new random directory and return its read-only address (exported packages also go here). */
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
