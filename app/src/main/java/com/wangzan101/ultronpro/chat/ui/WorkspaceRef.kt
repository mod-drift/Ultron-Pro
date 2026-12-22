package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import com.wangzan101.ultronpro.ui.MarkdownModel

/** Convert the `/workspace/...` references extracted from the reply into attachment rendering models (separate photos/files, leave the size blank); out-of-bounds (`..`) references are discarded. */
fun outputRefsParsed(answer: String): AttachmentMessage.Parsed {
    val items = MarkdownModel.workspaceRefs(answer)
        .filter { SandboxPaths.normalize(it) != null }
        .map { AttachmentMessage.Item(it, size = "") }
    return AttachmentMessage.Parsed(photos = items.filter { it.photo }, files = items.filterNot { it.photo }, words = "")
}
