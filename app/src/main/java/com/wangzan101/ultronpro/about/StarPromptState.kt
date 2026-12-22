package com.wangzan101.ultronpro.about

import android.content.Context

/**
 * The "Star" bullet window is recorded on this machine: did you click on Star, or did you know which version of the last hint?
 * Only played when upgrading; not played during the first fresh installation. After clicking Star, it will not play again.
 */
class StarPromptState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun starred(): Boolean = prefs.getBoolean(STARRED, false)

    fun markStarred() { prefs.edit().putBoolean(STARRED, true).apply() }

    /** The version number of the last prompt (or recorded when first installed); 0 means the record does not exist yet. */
    fun lastVersion(): Int = prefs.getInt(LAST_VERSION, 0)

    fun markShown(version: Int) { prefs.edit().putInt(LAST_VERSION, version).apply() }

    private companion object {
        const val PREFS = "star_prompt"
        const val STARRED = "starred"
        const val LAST_VERSION = "last_version"
    }
}

/** Whether to play (pure function, easy to test). [existingUser] is the "old user" test: already with the main model. */
object StarPromptPolicy {
    fun shouldShow(starred: Boolean, lastVersion: Int, currentVersion: Int, existingUser: Boolean): Boolean {
        if (starred) return false
        if (lastVersion == 0) return existingUser // This feature is first installed as an upgrade for the old user, and it is loaded; it is fully installed
        return currentVersion > lastVersion
    }
}
