package com.wangzan101.ultronpro.core.docs

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * User-able Pages,docs/dev There's always one place to write about it.:The page in the interface is `Route` Number of entries(`app/ui/Navigation.kt`),
 * The page that forms a window is registered in the list. activity(`AndroidManifest.xml`,activity-alias It's just an alias on the same page.,Not really.)。
 *
 * [DocsConsistencyTest] Check it out.「Is the document referring to something?」,This one's the other way around.:Pages in the code,Document not written。
 * It failed when one page was added and it was not in the document.,I wrote a message docs/dev/ui.md(Or the document to which this page belongs.)Yeah.。
 * It's in the file, it's in another way.(`Route.Plans` Written「Time job」)Logging in [NAMED];The entrance that no one can see.(Just turn around and it's over.、Do Not Draw Interface)Registration [NOT_A_PAGE]。
 * The pages in the two tables are not in code and they fail.,I'm not gonna get old.。
 */
class UiPagesDocumentedTest {
    private val root = File("..").canonicalFile

    /** docs/dev The text of all documents attached;Which one of the pages is determined by the respective affiliations(Interface in ui.md,The web pages take over the rest of the world. capabilities.md)。 */
    private val docs by lazy {
        File(root, "docs/dev").listFiles()?.filter { it.extension == "md" }.orEmpty().joinToString("\n") { it.readText() }
    }

    /** Pages in Interface:`enum class Route { Chat, Settings, … }`。 */
    private val routes by lazy {
        val text = File(root, "app/src/main/java/com/wangzan101/ultronpro/ui/Navigation.kt").readText()
        ENUM.find(text)?.groupValues?.get(1).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Pages for Self-Single Window:It's on the list. `<activity android:name=".ui.terminal.TerminalActivity">`,Last Paragraph Class Name。 */
    private val activities by lazy {
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        ACTIVITY.findAll(manifest).map { it.groupValues[1].substringAfterLast('.') }.toList()
    }

    private val pages by lazy { routes + activities }

    @Test fun pagesAreFound() {
        assertTrue("I didn't read it. Route Enumeration(`app/ui/Navigation.kt` It's a different way of writing.?)", routes.size >= 20)
        assertTrue("I didn't read the list. activity", activities.size >= 5)
        assertTrue("I didn't read it. docs/dev Documents Below", docs.length > 10_000)
    }

    @Test fun everyPageIsWrittenDownInTheDevDocs() {
        val missing = pages.filter { it !in NOT_A_PAGE }.filterNot { page ->
            page in docs || NAMED[page]?.let { it in docs } == true
        }
        assertTrue(
            "These pages docs/dev There's nothing in it.(I wrote a message ui.md Or the document it belongs to.;It's registered in the file with other words. NAMED):\n" +
                missing.joinToString("\n") { "  $it" },
            missing.isEmpty(),
        )
    }

    @Test fun theTablesDoNotOutliveTheirPages() {
        val gone = (NAMED.keys + NOT_A_PAGE) - pages.toSet()
        assertTrue("NAMED / NOT_A_PAGE The pages are gone.,Delete the lines.:\n" + gone.joinToString("\n") { "  $it" }, gone.isEmpty())
    }

    @Test fun everyRegisteredWordingIsActuallyInTheDocs() {
        // I've signed up for it, and nobody's writing it.,It's the same page as the document.
        val unwritten = NAMED.filterValues { it !in docs }
        assertTrue("NAMED - That's what I'm saying. docs/dev It's not in there.:\n" + unwritten.entries.joinToString("\n") { "  ${it.key} → ${it.value}" }, unwritten.isEmpty())
    }

    private companion object {
        private val ENUM = Regex("""enum class Route \{([^}]*)}""")

        /** activity-alias It's written on another name on the same page.(`<activity-alias` It doesn't match here. `<activity` & Add Blank)。 */
        private val ACTIVITY = Regex("""<activity\s[^>]*?android:name="\.([\w.]+)"""", RegexOption.DOT_MATCHES_ALL)

        /** No class names in documents、That's what it says on the page.。 */
        private val NAMED = mapOf(
            "RealtimeVoice" to "Voice in Real Time",
            "MiniAppImportActivity" to "Small applications",
            "UltronProAssistActivity" to "Default Digital Assistant",
        )

        /** Do not draw interface entry:Turn your hands and it's over.,No written pages。 */
        private val NOT_A_PAGE = setOf(
            // Notified PendingIntent Drop Point,Take it and it's over.
            "SelfNotificationActivity",
        )
    }
}
