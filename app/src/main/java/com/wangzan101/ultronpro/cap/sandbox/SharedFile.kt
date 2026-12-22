package com.wangzan101.ultronpro.cap.sandbox

import kotlinx.serialization.Serializable

/** Export to a file "Down with /ULTRON-PRO" and display it as a file card in a conversation. [uri] is the MediaStore content of URI, which is used to open it. */
@Serializable
data class SharedFile(val name: String, val size: Long = 0, val savedAs: String = "", val uri: String = "", val sha256: String? = null)
