package com.wangzan101.ultronpro.proactive

import android.content.SharedPreferences

/**
 * Several small states of active capability: time when the feature was activated, last time the screen was locked, deduplication table (only hash and time of notification keys, no notification content or original keys),
 * The service provider ID and model name agreed upon by the user; Are the sub-switches and app lists automatically selected? In summary, delete entries that haven't been closed ([LearnPurges]):
 * Package name, the "sensitive" mark, and those deleted items — random numbers of topics and sentences, days of a certain week, and a contact's ID ID.
 * The contact's identity ID is a hash calculated from the app and session name, and the hash of the notification key in the deduplicated table is the same category: no name itself, but not random);
 * Which conversation is today's reminder (conversation ID and day). Inbox and judgment results are not placed;
 * The notification text is only written in that conversation when the user clicks the reminder (see [NoticeTalks]), not here.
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

    /** Previously, when opening, you had to confirm which model to send to, and record it in these two items; Now open with the selected model; delete old records when switching or switching. */
    fun clearOldConsent() { prefs.edit().remove(CONSENT_PROVIDER).remove(CONSENT_MODEL).apply() }

    /** Users have changed the "Read these apps" themselves, but no; Once changed, it will no longer be selected automatically. */
    var appsEdited: Boolean
        get() = prefs.getBoolean(APPS_EDITED, false)
        set(v) { prefs.edit().putBoolean(APPS_EDITED, v).apply() }

    /** The list is automatically selected when opened and the user hasn't changed it yet: at this point, apps receiving message notifications are automatically added to the list. */
    var appsAuto: Boolean
        get() = prefs.getBoolean(APPS_AUTO, false)
        set(v) { prefs.edit().putBoolean(APPS_AUTO, v).apply() }

    /** Today's reminder conversation (see [NoticeTalks]): the conversation ID and the day it was opened (the local date's epoch). Never opened is null. */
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

    /** For items not yet completed in the topic pool, delete or merge them (see [LearnPurges]), follow the order of your notes. */
    override var topicPurges: Set<String>
        get() = ordered(LEARN_PURGE_TOPICS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_TOPICS, v).commit() }

    /** For contacts that haven't been completed yet, follow the order in which they are recorded. */
    override var contactPurges: Set<String>
        get() = ordered(LEARN_PURGE_CONTACTS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_CONTACTS, v).commit() }

    /** Two shares placed at once: even if intermediate processes disappear, only half is recorded. */
    override fun addToTopicsAndContacts(mark: String) {
        prefs.edit()
            .putOrdered(LEARN_PURGE_TOPICS, topicPurges - mark + mark)
            .putOrdered(LEARN_PURGE_CONTACTS, contactPurges - mark + mark)
            .commit()
    }

    /**
     * Read them out in the order you recorded. The string collection in the preference does not follow the order, so it is stored as a separate string ([key] plus [[ORDER]]), written together with the collection.
     * If the two do not match (the old version that only recognized sets was later changed), only sets are recognized, and then the sequence is lost.
     */
    private fun ordered(key: String): Set<String> {
        val set = prefs.getStringSet(key, null)?.toSet().orEmpty()
        val order = prefs.getString(key + ORDER, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
        return if (order.size == set.size && order.toSet() == set) LinkedHashSet(order) else set
    }

    private fun SharedPreferences.Editor.putOrdered(key: String, v: Set<String>): SharedPreferences.Editor =
        putStringSet(key, HashSet(v)).putString(key + ORDER, v.joinToString("\n"))

    /** Sentences and generalizations at various levels are not yet deleted (package names, and single deletion marks: sentence number, day of a certain week, or month). */
    override var digestPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_DIGEST, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_DIGEST, HashSet(v)).commit() }

    /** If the notification hasn't been processed yet, click the App to delete it (package name). */
    override var journalPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_JOURNAL, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_JOURNAL, HashSet(v)).commit() }

    /** Users select "Do Not Read" apps whose list files are not written properly (only the package name); Perform a refill at startup ([AllowEdits.replay]). */
    override var allowRevoked: Set<String>
        get() = prefs.getStringSet(ALLOW_REVOKED, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(ALLOW_REVOKED, HashSet(v)).commit() }

    companion object {
        const val FILE = "proactive"
        private const val ENABLED_AT = "enabled_at_ms"
        private const val LAST_LOCKED_AT = "last_locked_at_ms"
        private const val DEDUP = "dedup_v2"
        // The key name only says judgment; the consent shared by the judgment and induction is stored
        private const val CONSENT_PROVIDER = "triage_consent_provider"
        private const val CONSENT_MODEL = "triage_consent_model"
        private const val APPS_EDITED = "apps_edited"
        private const val APPS_AUTO = "apps_auto"
        private const val LEARN_PURGE_TOPICS = "learn_purge_topics"
        /** The order of those remembered (see [ordered]): The key name is the key of the set plus it. */
        private const val ORDER = "_order"
        private const val HINT_TALK_ID = "hint_talk_id"
        private const val HINT_TALK_DAY = "hint_talk_day"
        private const val LEARN_PURGE_CONTACTS = "learn_purge_contacts"
        private const val LEARN_PURGE_DIGEST = "learn_purge_digest"
        private const val LEARN_PURGE_JOURNAL = "learn_purge_journal"
        private const val ALLOW_REVOKED = "allow_revoked"
    }
}
