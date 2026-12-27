package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.cap.phone.shell.ShellService
import com.wangzan101.ultronpro.core.screen.uistate.AppCopies
import com.wangzan101.ultronpro.core.screen.uistate.AppCopy
import com.wangzan101.ultronpro.core.screen.uistate.AppProfiles
import com.wangzan101.ultronpro.core.screen.uistate.UserProfile
import com.wangzan101.ultronpro.shell.IUltronProShell

/** Ask the built-in assistant: Another app that can be opened (installed in another user account like a sockpuppet or work profile). */
internal object AppCopyReader {
    /** Users of ULTRON-PRO: The original app was here; Other users have a different version. */
    val myUser: Int get() = android.os.Process.myUid() / 100_000 // UserHandle.PER_USER_RANGE

    /**
     * The built-in assistant determines which versions users can use (see rules [AppCopies]), then checks what is installed in those versions to match the [apps] that the current user can access;
     * The name is given by the system in `pm list users` (according to the system language). If you can't ask, it's null; if there's no other part, it's empty.
     */
    fun read(shell: IUltronProShell, apps: List<Pair<String, String>>): List<AppCopy>? {
        val ids = shell.appCopyUsers()?.getIntArray(ShellService.KEY_COPY_USERS) ?: return null
        if (ids.isEmpty()) return emptyList()
        val names = AppProfiles.parseUsers(shell.listUsers().orEmpty()).associate { it.id to it.name }
        val packages = ids.associateWith { AppProfiles.parsePackages(shell.listPackages(it) ?: return null) }
        return AppCopies.copies(apps, ids.map { UserProfile(it, names[it].orEmpty(), running = true) }, packages)
    }
}
