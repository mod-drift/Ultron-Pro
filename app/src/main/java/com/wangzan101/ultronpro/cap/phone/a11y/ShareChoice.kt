package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.settings.AppAccessStore

/**
 * When a user actively shares the screen of a disabled application, what do the three options on the floating layer correspond to:
 * 1 = Allow only screen sharing (you can actively share in the future, automatic reading and operation are still prohibited), 2 = Allow this application (restore normal calls), 0/Others = Cancel sharing.
 * The selection "permissive sharing" does not release the ban, and the selection "permissive this application" will clear the independent sharing license.
 */
internal fun applyShareChoice(choice: Int, pkg: String, store: AppAccessStore): Boolean = when (choice) {
    1 -> { store.setShareAllowed(pkg, true); true }
    2 -> { store.setBlocked(pkg, false); true }
    else -> false
}
