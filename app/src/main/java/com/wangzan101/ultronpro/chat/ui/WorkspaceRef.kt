package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import com.wangzan101.ultronpro.ui.MarkdownModel

/** Convert the extracted `/workspace/...` reference from the reply into an attachment rendering model (separate photos/files, leave the size blank); References that cross boundaries (`..`) are discarded. */
fun outputRefsParsed(answer: String): AttachmentMessage.Parsed {
    val items = MarkdownModel.workspaceRefs(answer)
        .filter { SandboxPaths.normalize(it) != null }
        .map { AttachmentMessage.Item(it, size = "") }
    return AttachmentMessage.Parsed(photos = items.filter { it.photo }, files = items.filterNot { it.photo }, words = "")
}
