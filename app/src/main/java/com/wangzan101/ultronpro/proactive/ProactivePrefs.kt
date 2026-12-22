package com.wangzan101.ultronpro.proactive

import android.content.SharedPreferences

/**
 * Several small states of active capabilities: the time when the function was opened, the last time the screen was locked, the deduplication table (only the hash and time of the notification key, not the notification content, and no original key),
 * The service provider ID and model name that the user has agreed to; whether several sub-switches and App lists are automatically selected; delete those that have not been placed in the summary ([LearnPurges]:
 * The name of the package, the symbol "sensitive" and the single deleted -- the subject, the random number of the sentence, the identity of the contact, a certain month of the week, id.
 * The contact's identity id is a kind of Hashi from App and the session name, and Hashi from the notification key to the heavy watch: no name per se, but not random;
 * Which conversation is today’s reminder (conversation id and day). Neither the inbox nor the judgment results are saved;
 * The notification text is only written into that conversation when the user clicks on the reminder (see [NoticeTalks]), not here.
 */
class ProactivePrefs(private val prefs: SharedPreferences) : LearnPurges, AllowRevokes {
    var enabledAtMs: Long
        get() = prefs.getLong(ENABLED_AT, 0L)
        set(v) { prefs.edit().putLong(ENABLED_AT, v).apply() }

    var lastLockedAtMs: Long
        get() = prefs.getLong(LAST_LOCKED_AT, 0L)
        set(v) { prefs.edit().putLong(LAST_LOCKED_AT, v).apply() }

    var dedup: String?
        get() = prefs.getString(DEDUP, null)
        set(v) { prefs.edit().putString(DEDUP, v).apply() }

    fun clearDedup() { prefs.edit().remove(DEDUP).apply() }

    /** In the past, when opening, you had to confirm which model to send to, and record it in these two items; now, the selected model is used, and the old record is deleted when the switch is turned on. */
    fun clearOldConsent() { prefs.edit().remove(CONSENT_PROVIDER).remove(CONSENT_MODEL).apply() }

    /** The user has changed "reading these App" without it; the change will not be automatic. */
    var appsEdited: Boolean
        get() = prefs.getBoolean(APPS_EDITED, false)
        set(v) { prefs.edit().putBoolean(APPS_EDITED, v).apply() }

    /** The list is automatically selected when it is opened and has not been changed by the user: Apps that receive message notifications are automatically added to the list. */
    var appsAuto: Boolean
        get() = prefs.getBoolean(APPS_AUTO, false)
        set(v) { prefs.edit().putBoolean(APPS_AUTO, v).apply() }

    /** Today's reminder conversation (see [NoticeTalks]): id, and when it starts (the epoch of local dates). It never happens to be null. */
    var hintTalk: Pair<String, Long>?
        get() {
            val id = prefs.getString(HINT_TALK_ID, null) ?: return null
            return id to prefs.getLong(HINT_TALK_DAY, Long.MIN_VALUE)
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) e.remove(HINT_TALK_ID).remove(HINT_TALK_DAY) else e.putString(HINT_TALK_ID, v.first).putLong(HINT_TALK_DAY, v.second)
            e.apply()
        }

    /** Delete and merge unfinished topics in the topic pool (see [LearnPurges]) in the order noted. */
    override var topicPurges: Set<String>
        get() = ordered(LEARN_PURGE_TOPICS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_TOPICS, v).commit() }

    /** If the contacts have not been completed yet, please write them down in order. */
    override var contactPurges: Set<String>
        get() = ordered(LEARN_PURGE_CONTACTS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_CONTACTS, v).commit() }

    /** Two copies are placed at once: even if the intermediate process is gone, only half will be recorded. */
    override fun addToTopicsAndContacts(mark: String) {
        prefs.edit()
            .putOrdered(LEARN_PURGE_TOPICS, topicPurges - mark + mark)
            .putOrdered(LEARN_PURGE_CONTACTS, contactPurges - mark + mark)
            .commit()
    }

    /**
     *Read them in the order they are written down. The string collections in the preferences are not in order, so they are saved as strings per line ([key] plus [ORDER]), and written together with the collection.
     * And when the two were not equal, they were only gathered together, and then they were not.
     */
    private fun ordered(key: String): Set<String> {
        val set = prefs.getStringSet(key, null)?.toSet().orEmpty()
        val order = prefs.getString(key + ORDER, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
        return if (order.size == set.size && order.toSet() == set) LinkedHashSet(order) else set
    }

    private fun SharedPreferences.Editor.putOrdered(key: String, v: Set<String>): SharedPreferences.Editor =
        putStringSet(key, HashSet(v)).putString(key + ORDER, v.joinToString("\n"))

    /** Deletion of sentences and summaries at all levels that have not been finalized (package name, and single deletion mark: sentence number, day, week, and month). */
    override var digestPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_DIGEST, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_DIGEST, HashSet(v)).commit() }

    /** If the original notification text has not yet been downloaded, press App to delete (package name). */
    override var journalPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_JOURNAL, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_JOURNAL, HashSet(v)).commit() }

    /** The user selected App (only the name of the package) which is not read; it was added on start-up ([AllowEdits.replay]). */
    override var allowRevoked: Set<String>
        get() = prefs.getStringSet(ALLOW_REVOKED, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(ALLOW_REVOKED, HashSet(v)).commit() }

    companion object {
        const val FILE = "proactive"
        private const val ENABLED_AT = "enabled_at_ms"
        private const val LAST_LOCKED_AT = "last_locked_at_ms"
        private const val DEDUP = "dedup_v2"
        // The key name only says the verdict, the consent that is shared
        private const val CONSENT_PROVIDER = "triage_consent_provider"
        private const val CONSENT_MODEL = "triage_consent_model"
        private const val APPS_EDITED = "apps_edited"
        private const val APPS_AUTO = "apps_auto"
        private const val LEARN_PURGE_TOPICS = "learn_purge_topics"
        /** The order of those remembered (see [ordered]): the key name is the key of the collection plus it. */
        private const val ORDER = "_order"
        private const val HINT_TALK_ID = "hint_talk_id"
        private const val HINT_TALK_DAY = "hint_talk_day"
        private const val LEARN_PURGE_CONTACTS = "learn_purge_contacts"
        private const val LEARN_PURGE_DIGEST = "learn_purge_digest"
        private const val LEARN_PURGE_JOURNAL = "learn_purge_journal"
        private const val ALLOW_REVOKED = "allow_revoked"
    }
}
