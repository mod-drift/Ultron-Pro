package com.wangzan101.ultronpro.core.device.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityListTest {
    private val ultronpro = PermissionCommands.accessibilityService("com.wangzan101.ultronpro")
    private val ultronproLong = "com.wangzan101.ultronpro/com.wangzan101.ultronpro.a11y.UltronProAccessibilityService"
    private val other = "com.example.reader/.ReaderService"
    private val other2 = "org.sample.keys/org.sample.keys.KeyService"

    @Test
    fun emptyOrUnsetValues() {
        listOf(null, "", "   ", "null", "null\n", ":", " : ").forEach { raw ->
            assertEquals("raw=$raw", emptyList<String>(), AccessibilityList.entries(raw))
            assertFalse(AccessibilityList.contains(raw, ultronpro))
            assertEquals(ultronpro, AccessibilityList.with(raw, ultronpro))
            assertEquals("", AccessibilityList.without(raw, ultronpro))
        }
    }

    @Test
    fun appendKeepsOtherServicesInOrder() {
        assertEquals("$other:$ultronpro", AccessibilityList.with(other, ultronpro))
        assertEquals("$other:$other2:$ultronpro", AccessibilityList.with("$other:$other2\n", ultronpro))
    }

    @Test
    fun alreadyPresentIsNotDuplicated() {
        assertEquals("$other:$ultronpro", AccessibilityList.with("$other:$ultronpro", ultronpro))
        // The system contains a complete type of description
        assertEquals("$ultronproLong:$other", AccessibilityList.with("$ultronproLong:$other", ultronpro))
        assertTrue(AccessibilityList.contains(ultronproLong, ultronpro))
    }

    @Test
    fun removeKeepsOthersAndHandlesBothSpellings() {
        assertEquals("$other:$other2", AccessibilityList.without("$other:$ultronpro:$other2", ultronpro))
        assertEquals(other, AccessibilityList.without("$ultronproLong:$other", ultronpro))
        assertEquals(other, AccessibilityList.without(other, ultronpro))
        assertEquals("", AccessibilityList.without(ultronpro, ultronpro))
    }

    @Test
    fun strayColonsAndSpacesAreCleanedUp() {
        assertEquals("$other:$other2:$ultronpro", AccessibilityList.with(":$other:: $other2 :", ultronpro))
        assertEquals("$other:$other2", AccessibilityList.without("$other::$ultronpro:$other2:", ultronpro))
    }

    @Test
    fun differentServiceOfSamePackageIsNotConfused() {
        val sibling = "com.wangzan101.ultronpro/.a11y.OtherService"
        assertFalse(AccessibilityList.contains(sibling, ultronpro))
        assertEquals(sibling, AccessibilityList.without("$sibling:$ultronpro", ultronpro))
    }
}
