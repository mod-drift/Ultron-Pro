package com.wangzan101.ultronpro.about

import android.content.Context

/**
 * The "Request Star" popup shows local records: whether you clicked Star, and which version was it prompted last time.
 * Only ejects during upgrades; The first time I installed a brand-new one, it didn't pop up. After clicking Star, it never plays again.
 */
class StarPromptState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun starred(): Boolean = prefs.getBoolean(STARRED, false)

    fun markStarred() { prefs.edit().putBoolean(STARRED, true).apply() }

    /** The version number from the last prompt (or recorded during the first installation); 0 means the record does not yet exist. */
    fun lastVersion(): Int = prefs.getInt(LAST_VERSION, 0)

    fun markShown(version: Int) { prefs.edit().putInt(LAST_VERSION, version).apply() }

    private companion object {
        const val PREFS = "star_prompt"
        const val STARRED = "starred"
        const val LAST_VERSION = "last_version"
    }
}

/** Should it be bounced (pure function, easier to test). [existingUser] is the "old user" criterion: the main model has already been equipped. */
object StarPromptPolicy {
    fun shouldShow(starred: Boolean, lastVersion: Int, currentVersion: Int, existingUser: Boolean): Boolean {
        if (starred) return false
        if (lastVersion == 0) return existingUser // Existing users install this feature for the first time as an upgrade, and it's a bump; Brand new installation does not bounce
        return currentVersion > lastVersion
    }
}
