package com.wangzan101.ultronpro.core.learn.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class KnowledgeIndexTest {
    private fun errors(vararg files: Pair<String, String>): List<String> {
        val root = Files.createTempDirectory("kn").toFile().apply { deleteOnExit() }
        files.forEach { (p, t) -> File(root, p).apply { parentFile.mkdirs() }.writeText(t) }
        return KnowledgeIndex.build(root).errors
    }

    private fun assertError(part: String, vararg files: Pair<String, String>) {
        val e = errors(*files)
        assertTrue("expected an error with '$part', got $e", e.any { part in it })
    }

    @Test fun validTreeIndexesAllKinds() {
        val loader = fixtureLoader(mapOf(
            appMd("shop", listOf("com.shop"), sites = listOf("shop.com"), extra = "package_aliases: [\" shop] com.shop\"] \n"),
            siteMd("shop.com", apps = listOf("shop"), body = "Look, `references/a.md`", domains = listOf("shop.com", "www.shop.cn")),
            "knowledge/sites/shop.com/references/a.md" to "Addendum",
            skillMd("buy", apps = listOf("shop"), sites = listOf("shop.com"), extra = "terms: [Shopping] \n"),
        ))
        val rows = GuideCatalog.loadBundled(loader).rows
        assertEquals(listOf("app:shop", "site:shop.com", "skill:buy"), rows.map { "${it.kind}:${it.name}" })
        assertEquals(mapOf("The small store" to "com.shop"), rows[0].packageAliases)
        assertEquals(listOf("Shopping"), rows[2].terms)
        assertEquals(listOf("shop.com", "shop.cn"), rows[1].domains)
        assertEquals(listOf("references/a.md"), rows[1].files)
    }

    @Test fun requiredFieldsAndLimits() {
        assertError("Missing head", "knowledge/apps/a/APP.md" to "No head")
        assertError("With directory name", appMd("a", listOf("p.a")).let { (p, t) -> p.replace("/a/", "/b/") to t })
        assertError("Missing packages", appMd("a", emptyList()))
        assertError("Unrecognized Keys assistent", appMd("a", listOf("p.a"), extra = "assistent: Assistant \n"))
        // The migration metadata key has been removed
        listOf("risk: read", "status: draft", "updated: 2026-10-24", "verified_on: x")
            .forEach { assertError("Unrecognized key ${it.substringBefore(':')}", appMd("a", listOf("p.a"), extra = "$it\n")) }
        assertError("terms, only skills", appMd("a", listOf("p.a"), extra = "terms: [Shopping] \n"))
        assertError("terms, only skills", siteMd("a.com").let { (p, t) -> p to t.replace("mode: desktop\n", "mode: 1KT\nterms: [Shopping] \n") })
        assertError("description Over", appMd("a", listOf("p.a")).let { (p, t) -> p to t.replace("description: a description", "description: " + "Long".repeat(61)) })
        assertError("Over 2500", appMd("a", listOf("p.a"), body = "Word".repeat(2501)))
        assertError("mode", siteMd("a.com").let { (p, t) -> p to t.replace("mode: desktop\n", "") })
        // pace: App and website can be written, only care is recognized; skills cannot be written
        assertError("pace", siteMd("a.com").let { (p, t) -> p to t.replace("mode: desktop\n", "mode: desktop\npace: slow\n") })
        assertError("pace", appMd("a", listOf("p.a"), extra = "pace: slow\n"))
        assertError("pace only works with App and website", skillMd("s", extra = "pace: careful\n"))
        assertTrue(errors(appMd("a", listOf("p.a"), extra = "pace: careful\n")).isEmpty())
        val careful = siteMd("a.com").let { (p, t) -> p to t.replace("mode: desktop\n", "mode: desktop\npace: careful\n") }
        assertTrue(errors(careful).isEmpty())
        assertError("In domains", siteMd("a.com", domains = listOf("b.com")))
        assertError("Missing SKILL.md", "skills/x/notes.md" to "x")
        assertError("From links", appMd("a", listOf("p.a"), extra = "links: [\" files]"))
        // There's no limit to the skill body
        assertTrue(errors(skillMd("long", body = "Word".repeat(5000))).isEmpty())
    }

    @Test fun uniqueNamesPackagesAndDomains() {
        assertError("Package name p.a declared by several Apps", appMd("a", listOf("p.a")), appMd("b", listOf("p.a")))
        assertError("Domain name a.com declared by multiple sites", siteMd("a.com"), siteMd("b.com", domains = listOf("b.com", "a.com")))
        assertError("dup Repeat", appMd("dup", listOf("p.a")), skillMd("dup"))
    }

    @Test fun linksMustExistBothWays() {
        assertError("a.com from sites does not exist", appMd("a", listOf("p.a"), sites = listOf("a.com")))
        assertError("apps missing a", appMd("a", listOf("p.a"), sites = listOf("a.com")), siteMd("a.com"))
        assertError("nope from apps does not exist", skillMd("s", apps = listOf("nope")))
    }

    @Test fun referencedAttachmentsMustExist() {
        assertError("Attachment references/x.md does not exist", appMd("a", listOf("p.a"), body = "Read `references/x.md`"))
        // Go to another entry and find it in that one
        assertTrue(errors(appMd("a", listOf("p.a"), body = "`references/x.md` for `skill:s`"), skillMd("s"), "skills/s/references/x.md" to "x").isEmpty())
        assertError("The skill:t mentioned does not exist", appMd("a", listOf("p.a"), body = "See skill:t"))
        assertError("Runable scripts/run.py does not exist", skillMd("s"), "skills/s/scripts/manifest.json" to """[{"file":"scripts/run.py","runnable":true}]""")
    }

    @Test fun localPathsRejectedExceptLicenseFiles() {
        assertTrue(errors(appMd("a", listOf("p.a"), body = "See /Users/me/x")).any { "Current Path" in it })
        assertTrue(errors(appMd("a", listOf("p.a")), "knowledge/apps/a/assets/LICENSE.md" to "/Users/me/x").isEmpty())
    }
}
