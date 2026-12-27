package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.settings.AppAccessStore

/**
 * When a user actively shares a disabled app's screen, what do the three choices on the floating layer correspond to:
 * 1 = Allow screen sharing only (later you can actively share, but auto-read and actions remain disabled), 2 = Allow this app (resume normal calls), 0/Other = Cancel sharing.
 * Return whether to continue this sharing; Permission to remain unchanged when canceled. Selecting "Allow sharing only" will not remove the disable, but selecting "Allow this app" will remove the exclusive sharing permission.
 */
internal fun applyShareChoice(choice: Int, pkg: String, store: AppAccessStore): Boolean = when (choice) {
    1 -> { store.setShareAllowed(pkg, true); true }
    2 -> { store.setBlocked(pkg, false); true }
    else -> false
}
