package com.wangzan101.ultronpro.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactIdentityTest {
    private val pkg = "com.chat"
    private fun id(key: String, title: String, s: ContactIdStrategy) = ContactIdentity.of(pkg, key, title, s)!!.id

    // Now just read the session name: the notice key is not a session (some App notification id follows the top) or the same group changed the key or the same contact
    @Test fun defaultLooksAtTheConversationNameOnly() {
        assertEquals(ContactIdStrategy.Title, LearnTuning.CONTACT_ID)
        val ids = (512..521).map { ContactIdentity.of(pkg, "0|com.chat|$it|null|10234", "3-year 2-year-old parents group (${it - 500} new news)")!!.id }
        assertEquals(1, ids.toSet().size)
        assertTrue(ids.first().startsWith("t"))
        // Different sessions and different apps can still be separated
        assertNotEquals(ids.first(), ContactIdentity.of(pkg, "0|com.chat|512|null|10234", "3-year class of parents")!!.id)
        assertNotEquals(ids.first(), ContactIdentity.of("com.other", "0|com.chat|512|null|10234", "3-year 2-year parent group")!!.id)
    }

    // Identity and display of a name is from the same string: the only contact that exists is a display name, and the identity from it is the same as the new notice (long name, too)
    @Test fun aStoredNameGivesTheSameIdentityAsTheLiveTitle() {
        for (title in listOf("3-year 2-year parent group", "3-year 2-year parent group (12 new messages)", "3-year 2nd class of parents (99+ update)", "  Alice\u0000  Bob  ", "Long group names".repeat(30), "x".repeat(300) + "3 new messages")) {
            val live = ContactIdentity.of(pkg, "k1", title)!!
            val stored = ContactIdentity.conversationName(title)
            assertTrue(title, stored.length <= LearnTuning.CONTACT_NAME_MAX)
            assertEquals(title, live.id, ContactIdentity.ofStored(pkg, stored))
            assertEquals(title, live.id, ContactIdentity.ofStored(pkg, live.name!!))
        }
        // The previous algorithm only had the display name but could not calculate it.
        assertNull(ContactIdentity.ofStored(pkg, "Alice", ContactIdStrategy.KeyAndTitle))
    }

    // The number in brackets at the end of the session ( "1,234" later on in the group name)
    @Test fun aTrailingBracketedNumberDoesNotSplitTheConversation() {
        val s = ContactIdStrategy.Title
        val ids = listOf("Weekend mountain climbing (1,234)", "Weekend mountain climbing (1,236)", "Weekend climbing", "Weekend mountain climbing (99+)", "Weekend climbing the mountains").map { id("k", it, s) }
        assertEquals(1, ids.toSet().size)
        assertEquals("Weekend mountain climbing (1,234)", ContactIdentity.displayName("Weekend mountain climbing (1,234)"))
        // The same thing happens when the name plus that number is just above the maximum number of the displayed name
        val long = "Group".repeat(LearnTuning.CONTACT_NAME_MAX - 4)
        assertEquals(id("k", long, s), id("k", "$long（1,234）", s))
        assertEquals(id("k", long, s), id("k", "$long（1,301）", s))
        // The name itself is longer than the ceiling: just look at the beginning, the back belt is the same
        val longer = "Group".repeat(LearnTuning.CONTACT_NAME_MAX + 10)
        assertEquals(id("k", longer, s), id("k", "$longer（7）", s))
        // The same display name
        assertEquals(ids.first(), ContactIdentity.ofStored(pkg, "Weekend mountain climbing (1,236)"))
        // Parentheses that are not at the end and are not pure numbers are still part of the name
        for (title in listOf("Weekend mountain climbing (No. 3)", "(3) Climbing mountains on weekends", "Weekend Climbing Mountain Team 2")) assertNotEquals(title, ids.first(), id("k", title, s))
        // Nothing left after removal: no identity
        assertNull(ContactIdentity.of(pkg, "k", "(12)", s))
    }

    // The old algorithm (key + title) is still in the same form: the id by which it is used is still on the "no more" list
    @Test fun theOldKeyAndTitleIdsAreStillComputedTheSameWay() {
        val old = ContactIdStrategy.KeyAndTitle
        assertEquals("b" + NoticeDedup.idOf("contact\u0000com.chat\u0000k1\n" + TopicPool.normalize("3-year 2-year parent group")), id("k1", "Parent group, 3-year 2 (2 new messages)", old))
        // The old "99+" is not used: it's part of the old algorithm
        assertNotEquals(id("k1", "3-year 2-year parent group", old), id("k1", "3-year 2nd class of parents (99+ update)", old))
        assertNotEquals(id("k1", "Alice", old), id("k2", "Alice", old))
    }

    @Test fun titleStrategyIgnoresTheKey() {
        val s = ContactIdStrategy.Title
        assertEquals(id("k1", "Alice", s), id("k2", "ａｌｉｃｅ ", s))
        assertNotEquals(id("k1", "Alice", s), id("k1", "Bob", s))
        assertNull(ContactIdentity.of(pkg, "k1", " ", s))
    }

    @Test fun keyAndTitleNeedsBoth() {
        val s = ContactIdStrategy.KeyAndTitle
        assertEquals(id("k1", "Alice", s), id("k1", "Alice", s))
        assertNotEquals(id("k1", "Alice", s), id("k1", "Bob", s))
        assertNotEquals(id("k1", "Alice", s), id("k2", "Alice", s))
        assertNull(ContactIdentity.of(pkg, "k1", "", s))
    }

    @Test fun idsAreHashesPrefixedByStrategyAndScopedToTheApp() {
        val ids = ContactIdStrategy.entries.map { id("k1", "Alice", it) }
        assertEquals(2, ids.toSet().size)
        ids.forEach { assertFalse(it.contains("Alice") || it.contains("k1")) }
        assertTrue(ids[0].startsWith("t") && ids[1].startsWith("b"))
        assertNotEquals(id("k1", "Alice", ContactIdStrategy.Title), ContactIdentity.of("com.other", "k1", "Alice", ContactIdStrategy.Title)!!.id)
    }

    @Test fun displayNameIsCleanedCappedAndFiltered() {
        assertEquals("Alice Bob", ContactIdentity.displayName(" Alice\u0000‮  Bob "))
        assertEquals(LearnTuning.CONTACT_NAME_MAX, ContactIdentity.displayName("x".repeat(100))!!.length)
        assertNull(ContactIdentity.displayName(" "))
        assertNull(ContactIdentity.displayName("Authentication code 482913"))
        assertNull(ContactIdentity.displayName("Login Code 4829"))
    }

    // The title is the sender of the number: the number is the name
    @Test fun aPhoneNumberTitleIsKeptAsTheName() {
        assertEquals("13812345678", ContactIdentity.displayName("13812345678"))
        assertEquals("3-year 2-year parent group", ContactIdentity.displayName("3-year 2-year parent group"))
        assertEquals("13812345678", ContactIdentity.of(pkg, "k1", "13812345678", ContactIdStrategy.KeyAndTitle)!!.name)
    }

    // The real thing is that QQ writes the unread lines behind the title ( "Call names" (2 new messages)). If you don't drop them, every other contact for the same session becomes another contact
    // I'll never save enough days. I'll take the cut and come back
    @Test fun unreadCountSuffixIsNotPartOfTheIdentityOrTheName() {
        val s = ContactIdStrategy.KeyAndTitle
        val base = ContactIdentity.of(pkg, "k1", "3-year 2-year parent group", s)!!
        for (title in listOf("Parent group, 3-year 2 (2 new messages)", "The parents group in the 3rd 2nd grade (12 new messages)", "3rd class 2 parents (3 new messages)", "Parent group, 3-year 2 (over 99 new messages)")) {
            val v = ContactIdentity.of(pkg, "k1", title, s)!!
            assertEquals(title, base.id, v.id)
            assertEquals(title, "3-year 2-year parent group", v.name)
        }
        // Many more articles ( "99+"): now the algorithm recognizes
        for (title in listOf("3-year 2nd class of parents (99+ update)", "3-year 2-year parent group (99+ update)")) {
            assertEquals(title, id("k1", "3-year 2-year parent group", ContactIdStrategy.Title), id("k7", title, ContactIdStrategy.Title))
            assertEquals(title, "3-year 2-year parent group", ContactIdentity.displayName(title))
        }
        assertEquals(id("k9", "Alice", ContactIdStrategy.Title), id("k1", "Alice (5 new messages)", ContactIdStrategy.Title))
        // Just remove the ending: the brackets, the numbers, that's what they are
        for (title in listOf("Project group (2)", "(2 new messages)", "Bookshop (No. 3)", "Three new messages")) {
            assertNotEquals(title, base.id, ContactIdentity.of(pkg, "k1", title, s)!!.id)
            assertEquals(title, ContactIdentity.displayName(title))
        }
        // Nothing left after it was removed: no name, no title
        assertNull(ContactIdentity.displayName("(2 new messages)"))
        assertNull(ContactIdentity.of(pkg, "k1", "(2 new messages)", s))
    }
}
