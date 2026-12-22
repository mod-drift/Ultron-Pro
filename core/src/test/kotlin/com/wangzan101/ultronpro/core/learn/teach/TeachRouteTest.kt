package com.wangzan101.ultronpro.core.learn.teach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeachRouteTest {
    private val launcher = "com.android.launcher3"

    private fun step(
        id: Int,
        pkg: String?,
        kind: TeachKind,
        node: String? = null,
        title: String? = null,
    ) = TeachStep(
        id = id,
        atMs = id * 1_000L,
        packageName = pkg,
        window = title,
        kind = kind,
        nodeName = node,
        viewId = null,
        insufficient = false,
        sensitiveOmitted = false,
        needsClarification = false,
    )

    private fun fold(
        steps: List<TeachStep>,
        launchers: Set<String> = setOf(launcher),
        browsers: Set<String> = emptySet(),
    ) = TeachRoute.fold(steps, launchers, browsers) { it }

    @Test fun foldsLauncherStepsIntoOneDirectLaunch() {
        val steps = listOf(
            step(0, launcher, TeachKind.Window, title = "Desktop"),
            step(1, launcher, TeachKind.Click, node = "Little Red Book"),
            step(2, "com.xingin.xhs", TeachKind.Window, title = "Home Page"),
            step(3, "com.xingin.xhs", TeachKind.Click, node = "Search"),
        )
        val route = fold(steps)
        assertEquals(2, route.steps.size)
        assertTrue(route.steps[0].text.startsWith("Start"))
        assertTrue(route.steps[1].text.contains("I ordered \"search.\""))
        assertEquals(2, route.folded.size)
        assertTrue(route.folded.any { it.contains("Little Red Book") })
        assertEquals(listOf("com.xingin.xhs"), route.apps.map { it.packageName })
        assertFalse(route.apps.single().browser)
    }

    @Test fun appSwitchMidDemoBecomesOneSwitchStep() {
        val steps = listOf(
            step(0, "com.a", TeachKind.Click, node = "Home Page"),
            step(1, launcher, TeachKind.Window, title = "Desktop"),
            step(2, launcher, TeachKind.Click, node = "Apply B"),
            step(3, "com.b", TeachKind.Window, title = "Home Page"),
            step(4, "com.b", TeachKind.Click, node = "Start"),
            step(5, launcher, TeachKind.Window, title = "Desktop"),
            step(6, launcher, TeachKind.Click, node = "Apply A"),
            step(7, "com.a", TeachKind.Click, node = "Back"),
        )
        val route = TeachRoute.fold(steps, setOf(launcher), emptySet()) { if (it == "com.a") "A" else "B" }
        assertEquals(listOf("com.a", "com.b"), route.apps.map { it.packageName })
        assertEquals(5, route.steps.size)
        assertTrue(route.steps[0].text.contains("I ordered the home page"))
        assertEquals("Change to B", route.steps[1].text)
        assertTrue(route.steps[2].text.contains("I'm going to order \"go.\""))
        assertEquals("Back to A", route.steps[3].text)
        assertTrue(route.steps[4].text.contains("I ordered \"return.\""))
        assertEquals(4, route.folded.size)
    }

    @Test fun unknownLauncherLeavesEveryStepUntouched() {
        val steps = listOf(
            step(0, launcher, TeachKind.Window, title = "Desktop"),
            step(1, launcher, TeachKind.Click, node = "Little Red Book"),
            step(2, "com.xingin.xhs", TeachKind.Window, title = "Home Page"),
        )
        val route = fold(steps, launchers = emptySet())
        assertEquals(3, route.steps.size)
        assertEquals(steps.map { teachLine(it) }, route.steps.map { it.text })
        assertTrue(route.folded.isEmpty())
    }

    @Test fun demoStartedInsideAnAppDoesNotInventALaunchStep() {
        val steps = listOf(
            step(0, "com.xingin.xhs", TeachKind.Window, title = "Home Page"),
            step(1, "com.xingin.xhs", TeachKind.Click, node = "Search"),
        )
        val route = fold(steps)
        assertEquals(1, route.steps.size)
        assertTrue(route.steps.none { it.kind == null })
        assertTrue(route.steps.single().text.contains("I ordered \"search.\""))
        assertTrue(route.folded.isEmpty())
    }

    @Test fun windowOnlyPackagesDoNotBecomeTheEntryApp() {
        val steps = listOf(
            step(0, launcher, TeachKind.Window, title = "Desktop"),
            step(1, launcher, TeachKind.Click, node = "Little Red Book"),
            step(2, "com.hihonor.hiboard", TeachKind.Window, title = "Negative screen"),
            step(3, "com.xingin.xhs", TeachKind.Window, title = "Home Page"),
            step(4, "com.xingin.xhs", TeachKind.Click, node = "Search"),
        )
        val route = fold(steps)
        assertEquals(listOf("com.xingin.xhs"), route.apps.map { it.packageName })
        assertEquals(2, route.steps.size)
        assertTrue(route.steps[0].text.startsWith("Start"))
        assertTrue(route.steps[1].text.contains("I ordered \"search.\""))
    }

    @Test fun marksTheDefaultBrowserForThePrompt() {
        val steps = listOf(step(0, "com.browser", TeachKind.Click, node = "Search"))
        val route = fold(steps, browsers = setOf("com.browser"))
        assertTrue(route.apps.single().browser)
    }

    /** There is only a window and no click demonstration (the browser cannot receive clicks in the entire section). There is no real operation after folding, and the App entrance cannot be created out of thin air. */
    @Test fun aWindowOnlyDemoFoldsToNoRealAction() {
        val steps = listOf(
            step(0, launcher, TeachKind.Window, title = "Desktop"),
            step(1, "com.android.edge", TeachKind.Window, title = "New Tab"),
            step(2, "com.android.edge", TeachKind.Window, title = "Search Results"),
        )
        val route = fold(steps)
        assertTrue(route.steps.none { it.kind != null })
        assertTrue(route.apps.isEmpty())
        assertTrue(route.folded.isNotEmpty())
    }
}
