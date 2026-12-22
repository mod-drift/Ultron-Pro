package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.learn.memory.SensitiveFilter

/**
 * What is the contact status? [Title]; [KeyAndTitle] is kept to identify the previous id (the list of contacts that are stored, "not recorded") calculated on it.
 *
 * Why not use the notification key: The key is determined by the app that sends the notification, and is not guaranteed to be one per session. I have seen both on the real machine: some apps have a fixed key per session;
 * The notification IDs of some apps are added upwards, and the same group will be another button after a while. I don’t know what kind of app I haven’t tested, so I don’t use it to identify the session.
 */
enum class ContactIdStrategy(val prefix: String) {
    /**
     * Only view session names (currently used): Those with the same name in the same App are the same contact. The name is the session name given by the notification, with the number of unread items removed.
     * (Group chats with conversation style use the conversation name given by the system, see [NoticeShapes]).
     * Price: Two conversations with the same name in the same App will be merged into one; strangers who change their nickname to be the same as a contact will also be merged.
     * The price of a contact is acceptable. The user changes the other's note name and starts as a new contact.
     */
    Title("t"),
    /** See both key and session name (used before): as soon as the key is changed, it becomes another contact, see above. */
    KeyAndTitle("b"),
}

/**
 * The identity of the contact is calculated by ourselves, not named by the model: only three things (package name, notification key, title) are used, a pure function.
 * The id is the first few hexadecimal digits of SHA-256 (the same method as [NoticeDedup.idOf]), with the letter of the policy in front: there is no name in the id, and the key cannot be deduced.
 * The old id (including "no more records") that was used to change strategy would not be hit by a new one.
 *
 * Known limits: each member of the group does not remember alone, and one group is a "group" type of contact
 * (a way of writing other than the number of unread items recognized here) App will still split a session: one type will be added to the other ([withoutUnreadCount]).
 */
object ContactIdentity {
    /** The calculated identity; [name] is the display name that can be given by this notification (cleaned, passed the sensitive information level), and is null if it cannot be given. */
    data class Identity(val id: String, val name: String?)

    // True: some App is entitled "Call names (2 new messages)" and the number of numbers changes. More bars are written as "99+" and "99 more."
    private val UNREAD_COUNT = Regex("\\s*[(（]\\s*[0-9]+\\+?\\s*Article(?:Above)?New Message\\s*[)）]$")
    // Previously recognized (no "99+"): used to recalculate former id, cannot be changed
    private val LEGACY_UNREAD_COUNT = Regex("\\s*[(（]\\s*[0-9]+\\s*Article(?:Above)?New Message\\s*[)）]$")

    /**
     * Remove the unreaded entries at the end of the title (the phrase "(2 new messages)"): it is not part of the name. If you do not, every more session becomes another contact without reading it
     * The number of days that will never be saved, the number of bars that the user will delete will be changed. Only the end of the message will be left, the brackets and the numbers will remain in the name.
     */
    internal fun withoutUnreadCount(cleanTitle: String): String = UNREAD_COUNT.replace(cleanTitle, "")

    /**
     * Session name: Clean, remove the number of unread items at the end, and cut off to [LearnTuning.CONTACT_NAME_MAX]. Both display name and identity come from this string——
     * The saved contact only has the display name, and the same identity as the new notification must be calculated from it (this is used when merging previous entries, see [ContactPool.adoptIdentities]).
     */
    internal fun conversationName(title: String): String =
        NoticeFilter.cap(withoutUnreadCount(NoticeFilter.clean(title, 1_000)), LearnTuning.CONTACT_NAME_MAX).trim()

    // Real-time: some App sessions end with a number in brackets. The same group changes in a few minutes
    private val TRAILING_COUNT = Regex("\\s*[(（]\\s*[0-9][0-9,，.]*\\+?\\s*[)）]$")

    /**
     * Recognize the name used for the conversation: clean it like [conversationName], remove the number of unread entries, remove the number in the closing brackets, and then truncate it; the comparison is case-insensitive, full and half-width, and blank.
     * The number remains in the display (which may be part of the name, "2"), but without a session: if you take it, the same group becomes another contact.
     * The cost of the project is that it will be a combination of "Project Groups (2)" and "Project Groups (3)".
     * Count first, then truncate: On the other hand, when the name plus the number just exceeds the upper limit, the brackets will be cut off in half and it will be unrecognizable. Once the number changes, it will still be another contact.
     * The stored display name is truncated with the number first: when the name and the number do not exceed the upper limit, the calculation from it is the same as the calculation from the notification; the same is true for the name itself that exceeds the upper limit.
     * (The cutout is the beginning of the same paragraph). Only the one in the middle (the name is not exceeded, only the number is added) is different: the brackets in the display name are cut off in half. This kind of entry was saved in the past
     * When changing identities, do not go to the new notification, keep it until it is forgotten.
     */
    internal fun identityName(title: String): String {
        val full = withoutUnreadCount(NoticeFilter.clean(title, 1_000))
        return TopicPool.normalize(NoticeFilter.cap(TRAILING_COUNT.replace(full, ""), LearnTuning.CONTACT_NAME_MAX).trim())
    }

    /** If the identity cannot be calculated (the session name is empty under the session name policy), it is null. */
    fun of(packageName: String, key: String, title: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Identity? {
        val name = displayName(title)
        val material = when (strategy) {
            ContactIdStrategy.Title -> identityName(title).ifEmpty { return null }
            // The old algorithm was in its original form: the id calculated by it still exists on the "no more records" list
            ContactIdStrategy.KeyAndTitle -> key + "\n" +
                TopicPool.normalize(LEGACY_UNREAD_COUNT.replace(NoticeFilter.clean(title, LearnTuning.TITLE_MAX), "")).ifEmpty { return null }
        }
        return Identity(strategy.prefix + NoticeDedup.idOf("contact\u0000$packageName\u0000$material"), name)
    }

    /** Which ID of a saved contact should be pressed by [strategy]: only the display name is available, so it can only be calculated for strategies that only look at the session name. */
    internal fun ofStored(packageName: String, name: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): String? =
        if (strategy == ContactIdStrategy.Title) of(packageName, "", name, strategy)?.id else null

    /**
     * Display name: Clean according to the notification text, cut to [LearnTuning.CONTACT_NAME_MAX]. Empty is null; cannot pass [SensitiveFilter]
     * (login credentials) is also null (check the entire paragraph without truncation). The sender who only displays a phone number is still recorded, and the number is its name.
     */
    fun displayName(title: String): String? {
        val full = withoutUnreadCount(NoticeFilter.clean(title, 1_000))
        if (full.isEmpty()) return null
        if (LearnText.sensitive(full)) return null
        return conversationName(title).ifEmpty { null }
    }
}
