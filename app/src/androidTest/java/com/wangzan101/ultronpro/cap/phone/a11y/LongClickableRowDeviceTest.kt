package com.wangzan101.ultronpro.cap.phone.a11y

import android.accessibilityservice.AccessibilityServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.core.screen.uistate.ScreenJson
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiTreeJson
import com.wangzan101.ultronpro.core.screen.uistate.UiTreeNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real machine test: The row that can only be long-pressed (it has no words, the text is on the child node) can get the number when reading the screen, and this row also exists in the element table.
 * Use the window tree provided by the system to run through the screen reading, without relying on the accessibility services of mobile assistants and apps.
 */
@RunWith(AndroidJUnit4::class)
class LongClickableRowDeviceTest {
    @Test fun longClickableRowsStayInTheElementTable() = runBlocking<Unit> {
        val instr = InstrumentationRegistry.getInstrumentation()
        val automation = instr.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val pkg = instr.context.packageName
        val out = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("am start -W -n $pkg/${LongClickableRowActivity::class.java.name}"),
        ).use { it.readBytes().toString(Charsets.UTF_8) }
        check("Status: ok" in out) { out }
        val metrics = instr.targetContext.resources.displayMetrics
        val read = withTimeout(15_000) {
            var result: ScreenRead? = null
            while (result == null) {
                val windows = automation.windows.filter { it.root?.packageName?.toString() == pkg }
                val candidate = ScreenReader.read(windows, metrics.widthPixels, metrics.heightPixels)
                // Both paragraphs of text have been read, indicating that the page has been laid out.
                if (candidate.entries.count { it.element.name == "First row" || it.element.name == "Second line" } == 2) result = candidate else delay(200)
            }
            result
        }
        val snap = ScreenSnapshot("t", pkg, read.entries.map { it.element }, metrics.widthPixels, metrics.heightPixels, windows = read.windows)

        val tableRefs = ScreenJson.elements(snap, 1000).first.map { it.jsonObject["ref"]!!.jsonPrimitive.content }.toSet()
        val treeRefs = mutableListOf<String>()
        fun walk(n: UiTreeNode) {
            n.ref?.let(treeRefs::add)
            n.children.forEach(::walk)
        }
        read.windows.forEach { w -> w.nodes.forEach(::walk) }
        // Presupposition: two lines (only long) and two paragraphs are numbered
        assertTrue("tree refs: $treeRefs", treeRefs.size >= 4)
        assertEquals("The tree with the ref, the list of elements has a line", emptySet<String>(), treeRefs.toSet() - tableRefs)
        assertTrue(UiTreeJson.windows(snap).toString().contains("\"longClickable\":true"))
    }
}
