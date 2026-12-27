package com.wangzan101.ultronpro.cap.sandbox

import kotlinx.serialization.Serializable

/** A file exported to "Download/ULTRON-PRO" will appear as a file card in the conversation. [uri] is the content URI of the MediaStore to open. */
@Serializable
data class SharedFile(val name: String, val size: Long = 0, val savedAs: String = "", val uri: String = "", val sha256: String? = null)
