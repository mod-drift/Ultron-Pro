package com.wangzan101.ultronpro.files.ui

import com.wangzan101.ultronpro.chat.FileSource
import com.wangzan101.ultronpro.cap.sandbox.SharedFile

/** File library multi-selection: the key is only determined by the source identity, and can still be matched after refreshing the index. */
internal object LibrarySelection {
    fun inputKey(conversationId: String, path: String): String = "in:$conversationId:$path"

    /** Products with URI are merged according to URI; products without URI can only be distinguished by source location. */
    fun outputKey(file: SharedFile, source: FileSource): String =
        if (file.uri.isNotBlank()) "out:uri:${file.uri}"
        else "out:src:${source.conversationId}:${source.turnIndex}:${source.runId}:${source.steerIndex}:${file.savedAs}:${file.size}"

    fun toggle(selected: Set<String>, key: String): Set<String> =
        if (key in selected) selected - key else selected + key

    /** Select all only works on the currently filtered rows; cancel these rows when they are all selected. */
    fun toggleAll(selected: Set<String>, visible: List<String>): Set<String> {
        val keys = visible.toSet()
        return if (keys.isNotEmpty() && keys.all { it in selected }) selected - keys else selected + keys
    }

    /** Remove rows that no longer exist after refreshing. */
    fun prune(selected: Collection<String>, valid: Collection<String>): Set<String> {
        val keys = valid.toSet()
        return selected.filterTo(mutableSetOf()) { it in keys }
    }
}
