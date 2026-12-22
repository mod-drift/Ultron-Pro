package com.wangzan101.ultronpro.core.learn.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun entry(
    name: String, display: String = name, pkgs: List<String> = emptyList(), domains: List<String> = emptyList(),
    aliases: List<String> = emptyList(), body: String? = "Text $name", surface: Surface = Surface.Android,
) = KnowledgeEntry(name, display, surface, pkgs, domains, aliases, null, "", body)

class KnowledgeStoreTest {
    private val bundled by lazy { KnowledgeStore.loadBundled() }

    @Test fun byPackageFindsWechat() {
        val e = KnowledgeStore(bundled).byPackage("com.tencent.mm")
        assertNotNull(e); assertEquals("Wessy", e!!.display)
        assertTrue(e.body!!.contains("Other Organiser"))
    }

    @Test fun trialComesOnlyFromLearnedDraft() {
        val bundledA = listOf(entry("a", pkgs = listOf("p.a")))
        assertTrue(!KnowledgeStore(bundledA).byPackage("p.a")!!.trial)
        val trial = KnowledgeStore(bundledA, learnedNotes = mapOf("a" to LearnedNote("- Drafts", trial = true))).byPackage("p.a")!!
        assertTrue(trial.trial)
        assertTrue(trial.body!!.contains("- Drafts") && trial.body!!.contains("on trial"))
        val verified = KnowledgeStore(bundledA, learnedNotes = mapOf("a" to LearnedNote("- Verified supplements", trial = false))).byPackage("p.a")!!
        assertTrue(!verified.trial && verified.body!!.contains("- Verified supplements"))
        // The self-study supplement is drafted by the internal text itself, without addition
        assertEquals(KnowledgeStore(bundledA).byPackage("p.a")!!.body, KnowledgeStore(bundledA, learnedNotes = mapOf("a" to LearnedNote("- x", true))).builtIn("a"))
    }

    @Test fun matchTaskByAlias() {
        val hit = KnowledgeStore(bundled).matchTask("Get Wang on weixin for me")
        assertEquals("wechat", hit.first().name)
    }

    @Test fun matchTaskUsesWordBoundariesForAscii() {
        assertTrue(KnowledgeStore(listOf(entry("mm", aliases = listOf("mm")))).matchTask("run command now").isEmpty())
    }

    @Test fun matchTaskByDomainAndBodyFirst() {
        val store = KnowledgeStore(listOf(
            entry("stub", "Some station", domains = listOf("example.com"), body = null, surface = Surface.Web),
            entry("full", "Some station", domains = listOf("example.com"), surface = Surface.Web),
        ))
        assertEquals(listOf("full", "stub"), store.matchTask("Open https://www.example.com/a", 5).map { it.name })
    }

    @Test fun appWithoutHandwrittenProfileUsesSkillBody() {
        val e = KnowledgeStore(bundled).byPackage("com.taobao.idlefish")
        assertNotNull(e); assertTrue(e!!.body!!.contains("Second hand"))
    }

    @Test fun handwrittenProfileBodyComesFirst() {
        val body = KnowledgeStore(bundled).byPackage("com.tencent.mm")!!.body!!
        assertTrue(body.startsWith("What is it?"))
        assertTrue(body.contains("# Interface"))
    }

    @Test fun appAndSiteAreCrossLinked() {
        val store = KnowledgeStore(bundled)
        val app = store.byPackage("com.zhihu.android")!!
        val site = store.byDomain("www.zhihu.com")!!
        assertEquals(Surface.Android, app.surface); assertEquals(listOf("zhihu.com"), app.related)
        assertEquals(Surface.Web, site.surface); assertEquals(listOf("zhihu"), site.related)
        assertEquals("zhihu", site.service)
        // Only one copy of the same service will be given at the beginning of the task
        assertEquals(1, store.matchTask("I'm gonna look at the hot list of today", 5).count { it.service == "zhihu" })
    }

    @Test fun profileMergesStubAliases() {
        val e = KnowledgeStore(bundled).byPackage("com.xingin.xhs")!!
        assertNotNull(e.body); assertTrue("xhs" in e.aliases); assertEquals("android", e.surface.name.lowercase())
    }

    @Test fun genericAndNumericAliasesDoNotOverMatch() {
        val store = KnowledgeStore(bundled)
        assertTrue(store.matchTask("Set up an alarm clock for me", 5).none { it.name == "android-settings" })
        assertTrue(store.matchTask("58 bucks", 5).none { it.name == "58.com" })
        assertEquals("xiaohongshu", store.matchTask("Open Little Red Book").first().name)
        assertTrue(store.matchTask("Open settings, report Andrey version number", 5).any { it.name == "android-settings" })
    }

    @Test fun brandWordFollowedByAnotherAppNameDoesNotPickTheBrandsShopDoc() {
        val store = KnowledgeStore(bundled + listOf(
            entry("mi.com", "Mi-City", domains = listOf("mi.com"), aliases = listOf("Mi-City", "Mi Network", "Mi"), surface = Surface.Web),
            entry("market", "Applied stores", pkgs = listOf("com.example.market"), aliases = listOf("Applied stores")),
        ))
        val goal = "Open the millet app store, search for \"Beepy Beep\" and tell me to score"
        // The next name of the brand name is the other App, not the branded mall
        assertTrue(store.matchTask(goal, 5).none { it.name == "mi.com" })
        assertTrue(store.matchTask(goal, 5, installed = listOf("com.example.market" to "Applied stores")).none { it.name == "mi.com" })
        // Call me Maung-Cheng and get hit as usual
        assertTrue(store.matchTask("How much for the bracelet in Mi-City?", 5).any { it.name == "mi.com" })
        assertTrue(store.matchTask("How much is Mi's phone?", 5).any { it.name == "mi.com" })
    }

    @Test fun installedLabelsAlsoCountAsAnotherAppName() {
        val store = KnowledgeStore(listOf(entry("brand", "A card in the mall", aliases = listOf("A card"), surface = Surface.Web)))
        assertTrue(store.matchTask("Open some kind of park", 5).isNotEmpty())
        assertTrue(store.matchTask("Open some kind of park", 5, installed = listOf("com.brand.fun" to "Paradise")).isEmpty())
    }

    @Test fun installedAppsDocsComeFirst() {
        val store = KnowledgeStore(listOf(
            entry("a", "Ace", pkgs = listOf("p.a"), aliases = listOf("Shopping assistant A")),
            entry("b", "B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B", pkgs = listOf("p.b"), aliases = listOf("B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B")),
        ))
        val text = "I'll take the price of the shopping assistant's armor"
        assertEquals("a", store.matchTask(text, 1).single().name) // Longer hit
        assertEquals("b", store.matchTask(text, 1, installed = listOf("p.b" to "B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B")).single().name)
    }

    @Test fun linksComeFromTheIndex() {
        val loader = fixtureLoader(mapOf(appMd("demo", listOf("com.example.app"),
            extra = "links: [\" Sweeping] | someapp://scan\", \" campaign page | https://m.example.com/a | com.example.app\"] \n")))
        val e = KnowledgeStore(KnowledgeStore.loadBundled(loader)).byPackage("com.example.app")!!
        assertEquals(listOf(Link("Clean it up", "someapp://scan"), Link("Activity Page", "https://m.example.com/a", "com.example.app")), e.links)
        assertEquals("Text demo", e.body)
    }

    @Test fun bundledProfilesKeepTheirLinks() {
        // The link in the statement is not lost after the internal statement and skills index is merged (no link is empty list)
        bundled.forEach { e -> e.links.forEach { assertNull(com.wangzan101.ultronpro.core.tool.LinkPolicy.check(null, it.uri, it.packageName)) } }
    }

    @Test fun domainMatchesRespectWordBoundaries() {
        val x = KnowledgeStore(listOf(entry("x", domains = listOf("x.com"))))
        assertTrue(x.matchTask("Open https://x.com/home").any { it.name == "x" })
        assertTrue(x.matchTask("Compare xx.com with xxx.com").none { it.name == "x" })
        val zhihu = KnowledgeStore(listOf(entry("zhihu", domains = listOf("zhihu.com"))))
        assertTrue(zhihu.matchTask("Look at that. nzhihu.com").none { it.name == "zhihu" })
        assertTrue(zhihu.matchTask("Open https://www.zhihu.com/question/1").any { it.name == "zhihu" })
    }
}
