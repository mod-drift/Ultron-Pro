package com.wangzan101.ultronpro.core.export

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

enum class ExportPhase { Preparing, Rendering, Packaging, Delivering }

data class ExportProgress(
    val phase: ExportPhase,
    val done: Int,
    val total: Int,
    val bytesWritten: Long = 0,
)

/** The backend writes entries to the temporary directory; the path is verified by [ExportNames.entryPath]. */
interface ExportSink {
    fun open(path: String): OutputStream
}

class DirectoryExportSink(private val root: File) : ExportSink {
    override fun open(path: String): OutputStream {
        val safe = ExportNames.entryPath(path)
        val file = File(root, safe)
        file.parentFile?.mkdirs()
        return FileOutputStream(file)
    }
}

/** A formatting renderingr; searching for a format number to determine which backend is determined by the map of the caller. */
interface ExportBackend {
    /** The main file written out is `document.<extension>`. */
    val extension: String

    suspend fun render(
        document: ExportDocument,
        assets: ExportAssetReader,
        sink: ExportSink,
        progress: (ExportProgress) -> Unit,
    )
}
