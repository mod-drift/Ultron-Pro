package com.wangzan101.ultronpro.task

import java.io.File

/** When the ledger cannot be read, the on-site files left by `AtomicFiles.quarantine(CopyCorrupt)` will be followed by the new ones. */
internal fun File.corruptCopies(): List<File> =
    parentFile?.listFiles { f -> f.name.startsWith("$name.corrupt-") }.orEmpty().sortedBy { it.name }
