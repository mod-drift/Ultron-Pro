package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.learn.memory.SensitiveFilter

/**
 * How to calculate the contact person's identity. Use [Title]; [KeyAndTitle] Keep it so you can recognize the IDs previously calculated by it (saved contacts, lists of "no longer recorded").
 *
 * Why not use the notification button: The key is set by the notification app itself, so you can't guarantee one session per session. On real devices, I see both: some apps have one session and one fixed key;
 * Some apps have notification IDs that move upward, and after a while, another button appears for the same group. I can't know which app I haven't tested before, so I don't use it to make a difference.
 */
enum class ContactIdStrategy(val prefix: String) {
    /**
     * Only look at the session name (currently used): If the name is the same in the same app, it means the same contact. The name is the session name given by the notification, with the number of unread messages removed
     * (Group chats with session styles use a system-provided session name, see [NoticeShapes]).
     * Trade-off: Two sessions with exactly the same name in the same app merge into one; Strangers who change their nickname to match a contact will also be merged in.
     * Contacts only bring their names and relationships into tasks, without message content, so this price is acceptable. If a user changes the other person's note, they treat it as a new contact and start over.
     */
    Title("t"),
    /** Check both the key and the conversation name (used before): the key changes to another contact, see above. */
    KeyAndTitle("b"),
}

/**
 * We calculate the contact's identity ourselves, not by the model: only the package name, notification key, and title—a pure function.
 * id is SHA-256, taking the first few hexadecimal bits (same method as [NoticeDedup.idOf]), prefixed with the letter of the strategy: id has no name and cannot be reversed,
 * When changing strategies, old IDs (including those in "No longer recorded") will not clash with the new ones.
 *
 * Known limitations: members in group chats are not individually recorded; each group is a "group" type of contact. No system conversation style is used, and the title includes something that can change
 * (The notation beyond the unread count recognized here) will still split a session: when it sees one type, add another ([withoutUnreadCount]).
 */
object ContactIdentity {
    /** The identity calculated from the calculations; [name] is the display name that this notification can give (cleaned or passed sensitive information checkpoints); if not provided, it is null. */
    data class Identity(val id: String, val name: String?)

    // On the real device: some apps have titles like "Group Name (2 new messages)", and the title changes as soon as the number of messages changes. If there are too many entries, it will be written as "99+" or "99 or more."
    private val UNREAD_COUNT = Regex("\\s*[(\uff08]\\s*[0-9]+\\+?\\s*\u6761(?:\u4ee5\u4e0a)?\u65b0\u6d88\u606f\\s*[)\uff09]$")
    // Previous recognition (without '99+'): only used to recalculate previous IDs, cannot be changed
    private val LEGACY_UNREAD_COUNT = Regex("\\s*[(\uff08]\\s*[0-9]+\\s*\u6761(?:\u4ee5\u4e0a)?\u65b0\u6d88\u606f\\s*[)\uff09]$")

    /**
     * Remove the number of unread messages at the end of the title (like "(2 new messages)"): it is not part of the name. If you don't remove it, every unread entry in the same conversation becomes another contact,
     * If you never save enough days, the deleted ones will be refreshed and restored. Only recognize the ending with "A New Message," leaving the parentheses and numbers elsewhere in the name untouched.
     */
    internal fun withoutUnreadCount(cleanTitle: String): String = UNREAD_COUNT.replace(cleanTitle, "")

    /**
     * Session name: clean, remove unread lines at the end, intercept [LearnTuning.CONTACT_NAME_MAX]. Both the display name and identity come from this one string—
     * The stored contact only has a display name, which must be able to calculate the same identity as the new notification (this is what you rely on when merging previous entries, see [ContactPool.adoptIdentities]).
     */
    internal fun conversationName(title: String): String =
        NoticeFilter.cap(withoutUnreadCount(NoticeFilter.clean(title, 1_000)), LearnTuning.CONTACT_NAME_MAX).trim()

    // On real devices: some apps end session names with numbers in parentheses ("Group Name (1,234)"), and the same group count changes after a while
    private val TRAILING_COUNT = Regex("\\s*[(\uff08]\\s*[0-9][0-9,\uff0c.]*\\+?\\s*[)\uff09]$")

    /**
     * Name for recognizing conversations: just like [conversationName], clean and remove the number of unread lines, then remove the numbers in the closing parentheses, and finally truncate; Comparison is case-indiscriminate, full-width half-width, and blank.
     * That number stays in the display name (it might be part of the name, "Project Group (2)"), but you don't use it to split the conversation: if you recognize it with it, the count becomes another contact within the same group.
     * Price: "Programme (2)" and "Programme (3)" will be merged into one.
     * Count first, then truncate: Conversely, if the name plus the number just exceeds the limit, half of the parentheses are cut off and you won't recognize it. When the count changes, it's still another contact.
     * The stored display name is truncated with that number in mind: if neither the name nor that number exceeds the limit, the value calculated from it is the same as the one calculated from the notification; The same applies if the name itself exceeds the limit
     * (The excerpt is the beginning of the same paragraph.) Only the ones sandwiched in the middle (names not exceeding, only exceeding by adding numbers) differ: the parentheses in the display name are cut off in half. This kind of entry I saved before
     * When changing identities, it doesn't go to the new notification; it stays on until it fades.
     */
    internal fun identityName(title: String): String {
        val full = withoutUnreadCount(NoticeFilter.clean(title, 1_000))
        return TopicPool.normalize(NoticeFilter.cap(TRAILING_COUNT.replace(full, ""), LearnTuning.CONTACT_NAME_MAX).trim())
    }

    /** Cannot calculate the identity (depending on the session name policy, the session name is empty) is null. */
    fun of(packageName: String, key: String, title: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Identity? {
        val name = displayName(title)
        val material = when (strategy) {
            ContactIdStrategy.Title -> identityName(title).ifEmpty { return null }
            // The previous algorithm remained: the IDs calculated by it were still listed as "no longer recorded."
            ContactIdStrategy.KeyAndTitle -> key + "\n" +
                TopicPool.normalize(LEGACY_UNREAD_COUNT.replace(NoticeFilter.clean(title, LearnTuning.TITLE_MAX), "")).ifEmpty { return null }
        }
        return Identity(strategy.prefix + NoticeDedup.idOf("contact\u0000$packageName\u0000$material"), name)
    }

    /** A stored contact should be [strategy] with which ID:only display name is available, so it can only be calculated for the session name-only strategy. */
    internal fun ofStored(packageName: String, name: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): String? =
        if (strategy == ContactIdStrategy.Title) of(packageName, "", name, strategy)?.id else null

    /**
     * Display name: Clean according to the notification text, cropping to [LearnTuning.CONTACT_NAME_MAX]. Empty is null; Cannot pass [SensitiveFilter].
     * (Login credentials category) is also null (for searching entire segments that have not been truncated). If only the sender is shown as a phone number, remember the same number, and the number is their name.
     */
    fun displayName(title: String): String? {
        val full = withoutUnreadCount(NoticeFilter.clean(title, 1_000))
        if (full.isEmpty()) return null
        if (LearnText.sensitive(full)) return null
        return conversationName(title).ifEmpty { null }
    }
}
