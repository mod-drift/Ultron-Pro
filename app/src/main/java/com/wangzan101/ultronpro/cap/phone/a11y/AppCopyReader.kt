package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.cap.phone.shell.ShellService
import com.wangzan101.ultronpro.core.screen.uistate.AppCopies
import com.wangzan101.ultronpro.core.screen.uistate.AppCopy
import com.wangzan101.ultronpro.core.screen.uistate.AppProfiles
import com.wangzan101.ultronpro.core.screen.uistate.UserProfile
import com.wangzan101.ultronpro.shell.IUltronProShell

/** Ask the built-in assistant: another App that can be opened (installed in another user such as a clone or work profile). */
internal object AppCopyReader {
    /** The user where ULTRON-PRO is located: the original App is here; the other users have another copy. */
    val myUser: Int get() = android.os.Process.myUid() / 100_000 // UserHandle.PER_USER_RANGE

    /**
     * The built-in assistant determines which copies can be used by users (see [AppCopies] for rules), then checks what is installed in those copies, and matches them with the [apps] that the current user can open;
     * The name is given by the system in `pm list users` (depending on the system language). If not asked, it is null, and if there is no other copy, it is empty.
     */
    fun read(shell: IUltronProShell, apps: List<Pair<String, String>>): List<AppCopy>? {
        val ids = shell.appCopyUsers()?.getIntArray(ShellService.KEY_COPY_USERS) ?: return null
        if (ids.isEmpty()) return emptyList()
        val names = AppProfiles.parseUsers(shell.listUsers().orEmpty()).associate { it.id to it.name }
        val packages = ids.associateWith { AppProfiles.parsePackages(shell.listPackages(it) ?: return null) }
        return AppCopies.copies(apps, ids.map { UserProfile(it, names[it].orEmpty(), running = true) }, packages)
    }
}
