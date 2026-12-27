package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.core.tool.LinkPolicy

/** The two checks before opening the link by the shell service do not depend on Android classes; unit tests are directly adjusted. */
internal object ShellLinks {
    /** Returns [ShellService.START_INVALID_LINK] when the link is not allowed to open, allowing null. The distributor has already checked, so check again here. */
    fun refuse(action: String?, uri: String?, pkg: String?): Int? =
        if (LinkPolicy.check(action, uri, pkg) != null) ShellService.START_INVALID_LINK else null

    /** In apps that can open links, there is one that counts as having tasks on the home screen counts as active; If none can be parsed and you can't see clearly, you can still use it as well. */
    fun inUse(candidates: List<String>, onMainScreen: Set<String>): Boolean =
        candidates.isEmpty() || candidates.any { it in onMainScreen }
}
