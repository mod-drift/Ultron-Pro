package com.wangzan101.ultronpro.core.learn.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrontMatterTest {
    @Test fun parsesListsAndQuotes() {
        val (m, body) = FrontMatter.parse("---\nname: wechat\nupdated: \"2026-10-08\"\naliases: [WeChat, 'we, chat', \"x\"]\n---\nText\nSecond line\n")
        assertEquals("wechat", m["name"])
        assertEquals("2026-10-08", m["updated"])
        assertEquals(listOf("WeChat", "we, chat", "x"), m["aliases"])
        assertEquals("Text \n, second line", body)
    }

    @Test fun noFrontMatterIsAllBody() {
        val (m, body) = FrontMatter.parse("Only text")
        assertEquals(emptyMap<String, Any>(), m); assertEquals("Only text", body)
    }

    @Test fun handlesBomCrLfCommentsAndQuotedCommas() {
        val (m, body) = FrontMatter.parse("\ufeff---\r\nname: demo\r\n# Comment: No head.\r\naliases: [\"a, b\", 'c']\r\n---\r\nText\r\n")
        assertEquals("demo", m["name"])
        assertEquals(listOf("a, b", "c"), m["aliases"])
        assertEquals("Text", body)
    }

    @Test fun quotesAreOnlyStrippedWhenTheyWrapTheWholeValue() {
        val (m, _) = FrontMatter.parse("---\nname: 'demo'\nnote: Front\"Quote marks\"Back\n---\nText")
        assertEquals("demo", m["name"])
        assertEquals("Ex-\" quote \" after", m["note"])
    }

    @Test fun apostropheInsideAListItemDoesNotSwallowTheNextComma() {
        val (m, _) = FrontMatter.parse("---\naliases: [McDonald's, McDonald's., \"Joe's, Inc\", 'a, b']\n---\nText")
        assertEquals(listOf("McDonald's", "McDonald's", "Joe's, Inc", "a, b"), m["aliases"])
    }

    @Test fun unterminatedHeaderIsAllBodyAndBlankKeysAreSkipped() {
        val (m, body) = FrontMatter.parse("---\nname: demo\nText does not end tag")
        assertEquals(emptyMap<String, Any>(), m)
        assertTrue(body.startsWith("---"))
        val (m2, _) = FrontMatter.parse("---\n: Empty\nname: demo\n---\nText")
        assertEquals("demo", m2["name"])
        assertEquals(1, m2.size)
    }
}
