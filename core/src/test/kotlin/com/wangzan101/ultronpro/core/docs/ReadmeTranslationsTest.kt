package com.wangzan101.ultronpro.core.docs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * docs/readme/ The next translations follow the English on the warehouse's front page. README.md:
 *  - Each translation begins with `<!-- translated-from: README.md @ <Fingerprints> -->`,The fingerprints were translated. README.md It's... [fingerprint];
 *    README.md Changed, and the translation didn't change.,We failed and listed which expired.;
 *  - Translation and README.md It's... `## ` As many sections as possible.,It's the same local picture as you used.(The path of each of them is broken down by the directory in which they are located and then compared to the path in the repository);The logo on the Internet is written in all languages.,No, it's not like that.。
 *    Chart with language bands in file name(`download.zh-CN.light.svg`,See tools/brand/readme_buttons.py)It's the same one in each language.,We'll take the language off.。
 * Generate Paragraph Only README.md Chinese and Chinese [ReadmeSections.README_ZH] Lee.,By [ReadmeSectionsTest] Hold on.;No other translations.。
 */
class ReadmeTranslationsTest {
    private val root = File("..").canonicalFile
    private val source get() = File(root, ReadmeSections.README).readText()

    @Test fun translationsAreUpToDate() {
        val current = fingerprint(source)
        val stale = TRANSLATIONS.mapNotNull { name ->
            val marker = MARKER.find(File(root, name).readText())?.groupValues?.get(1)
            when (marker) {
                null -> "$name Missing at beginning <!-- translated-from: README.md @ $current -->"
                current -> null
                else -> "$name It's from the old version. README.md($marker)Translator.;Press README.md Update of translation of changes,And then the beginning. translated-from Replace with $current"
            }
        }
        assertTrue("README The translation is out of date.(README.md Now, the fingerprints are... $current):\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    @Test fun translationsKeepStructure() {
        val sections = sections(source)
        val images = localImages(source, ReadmeSections.README)
        val bad = TRANSLATIONS.flatMap { name ->
            val text = File(root, name).readText()
            listOfNotNull(
                sections(text).takeIf { it != sections }?.let { "$name Yes. $it individual ## Subsection,README.md Yes. $sections individual" },
                localImages(text, name).takeIf { it != images }?.let { "$name ..and README.md It's different.:Too many. ${it - images},Less. ${images - it}" },
            )
        }
        assertTrue("README Translation and README.md Inconsistent structure:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun translationsHaveNoGeneratedBlocks() {
        val bad = (TRANSLATIONS - ReadmeSections.README_ZH).filter { "<!-- generated:" in File(root, it).readText() }
        assertTrue("Generate Paragraph Only README.md、${ReadmeSections.README_ZH},The other translations are replaced by a sentence pointing at them.:$bad", bad.isEmpty())
    }

    @Test fun localizedImagesCountAsOne() {
        val en = localImages("""<img src="docs/media/readme/download.en.light.svg" />""", ReadmeSections.README)
        val ja = localImages("""<img src="../media/readme/download.ja.light.svg" />""", "docs/readme/README.ja.md")
        assertEquals(en, ja)
        assertNotEquals(en, localImages("""<img src="../media/readme/hero.webp" />""", "docs/readme/README.ja.md"))
    }

    @Test fun fingerprintIgnoresGeneratedBlocksAndLineEndings() {
        val a = "Front\n${ReadmeSections.start("x")}\nOld\n${ReadmeSections.end("x")}\nBack\n"
        val b = "Front\r\n${ReadmeSections.start("x")}\r\nNew list\r\n${ReadmeSections.end("x")}\r\nBack\r\n"
        assertEquals(fingerprint(a), fingerprint(b))
        assertNotEquals(fingerprint(a), fingerprint(a.replace("Back", "Changed.")))
        assertEquals(12, fingerprint(a).length)
    }

    companion object {
        /** The translations are all over. docs/ Down,core/build.gradle.kts It's from the test. docsDir Input is covered.;Place elsewhere to add additional input。 */
        val TRANSLATIONS = listOf(ReadmeSections.README_ZH) +
            listOf("zh-Hant", "ja", "ko", "es", "tr", "vi", "pt", "ru", "id", "ar", "fa", "ug", "ug-Latn").map { "docs/readme/README.$it.md" }
        private val MARKER = Regex("""<!-- translated-from: README\.md @ ([0-9a-f]+) -->""")
        private val GENERATED = Regex("""<!-- generated:([\w-]+):start -->.*?<!-- generated:\1:end -->""", RegexOption.DOT_MATCHES_ALL)

        /** README.md Remove Generating Paragraph(With the tags.)、After a uniform line break SHA-256,Before 12 Hexadecimal。Generate paragraphs with code changes,Not counting the changes to the translation.。 */
        fun fingerprint(readme: String): String {
            val text = GENERATED.replace(readme.replace("\r\n", "\n"), "")
            return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(12)
        }

        private fun prose(text: String): List<String> {
            var fenced = false
            return text.lines().filter { line ->
                if (line.trimStart().startsWith("```")) { fenced = !fenced; false } else !fenced
            }
        }

        private fun sections(text: String) = prose(text).count { it.startsWith("## ") }

        /** Language Sections in Photo File Name,and TRANSLATIONS It's good to have English on it.。 */
        private val LANGUAGE = Regex("""\.(en|zh-CN|zh-Hant|ja|ko|es|tr|vi|pt|ru|id|ar|fa|ug-Latn|ug)\.(?=[^/]+$)""")
        private val IMAGE = Regex("""<img\s[^>]*\bsrc="([^"]+)"|!\[[^\]]*]\(([^)\s]+)""")

        /** [text] Local Images in,Press the file where it is [path](Base directory relative to repository)The directory is to be resolved as the path in the repository,And the relative writing of languages is comparable.。 */
        private fun localImages(text: String, path: String): Set<String> {
            val dir = File(path).parentFile
            return IMAGE.findAll(prose(text).joinToString("\n")).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
                .filter { "://" !in it }.map { (if (dir == null) File(it) else File(dir, it)).normalize().invariantSeparatorsPath.replace(LANGUAGE, ".") }.toSet()
        }
    }
}
