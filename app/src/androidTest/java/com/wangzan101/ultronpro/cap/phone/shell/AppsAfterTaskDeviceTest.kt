package com.wangzan101.ultronpro.cap.phone.shell

import android.content.Context
import android.os.Bundle
import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.cap.phone.a11y.AppCopyReader
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.TEST_PACKAGE
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.pollUntil
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.sh
import com.wangzan101.ultronpro.shell.IUltronProShell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What to do with the App on the ULTRON-PRO screen at the end of the task (IUltronProShell.finishDisplay): leave it silently and move it to the back of the home screen, out of sight of the user;
 * The next time the startup portal is opened, the same task will be moved back to the ULTRON-PRO screen; the sound that is being made and marked with close will be turned off along with the screen; the sound that is marked with keep will also be left.
 * The shell is needed. The main screen of the user should not change (the focus, the focus window, is the same and the tasks left are not visible).
 */
@RunWith(AndroidJUnit4::class)
class AppsAfterTaskDeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val shell: IUltronProShell get() = DeviceSupport.shell()
    private val screens = mutableListOf<ParityScreen>()
    private lateinit var probe: ShellProbe

    @Before fun setUp() { probe = ShellProbe(context) }

    @After fun tearDown() {
        screens.forEach { runCatching { it.close() } }
        // The probe task left behind the main screen: move back a new screen and close it
        runCatching { ParityScreen(shell, 720, 1600, 320).use { s -> shell.startApp(s.id, TEST_PACKAGE); Thread.sleep(500) } }
        runCatching { probe.close() }
    }

    private fun newScreen() = ParityScreen(shell, 720, 1600, 320).also { screens += it }

    /** The main screen's focus at the moment (top screen, focus window, focus Activity) does not include "top task": some systems are lined up according to their latest use. */
    private fun mainFocus(): String = DeviceSupport.mainScreenState(shell).substringBefore(" topTask=")

    private fun Bundle.kept() = getStringArray(AppsAfterTask.KEY_KEPT)?.toList().orEmpty()
    private fun Bundle.closed() = getStringArray(AppsAfterTask.KEY_CLOSED)?.toList().orEmpty()

    private fun probeOn(displayId: Int, component: String): Int {
        sh("am start --display $displayId -f 0x18000000 -n $component")
        return (probe.await { it.kind == ShellProbe.RESUMED && it.display == displayId }
            ?: error("probe did not come up on display $displayId: ${probe.all()}")).task
    }

    @Test fun quietAppStaysBehindOnMainAndReopenBringsTheSameTaskBack() {
        val s = newScreen()
        assertEquals(ShellService.START_OK, shell.startApp(s.id, TEST_PACKAGE))
        val task = probe.await { it.kind == ShellProbe.RESUMED && it.display == s.id }?.task ?: error("probe did not come up: ${probe.all()}")
        val before = mainFocus()

        val result = shell.finishDisplay(s.id, emptyArray(), emptyArray())
        assertNotNull(result)
        val note = result!!.getString(AppsAfterTask.KEY_NOTE)
        if (note?.contains(AppsAfterTask.NOTE_MOVE_UNSUPPORTED) == true) {
            // The system can't be moved: turn off the screen as usual
            assertEquals(listOf("$TEST_PACKAGE:${AppsAfterTask.Why.MoveUnsupported.wire}"), result.closed())
            assertNotNull(pollUntil(5_000) { true.takeIf { shell.displayOfTask(task) == -1 } })
            return
        }
        assertEquals("note=$note closed=${result.closed()}", listOf(TEST_PACKAGE), result.kept())
        assertEquals(Display.DEFAULT_DISPLAY, pollUntil(5_000) { shell.displayOfTask(task).takeIf { it == Display.DEFAULT_DISPLAY } })
        // Not in front of the user: invisible, unchanging focus
        assertFalse("kept task is visible on the main screen", shell.visibleOnMainScreen(TEST_PACKAGE, AppCopyReader.myUser))
        assertEquals("main screen focus changed", before, mainFocus())
        // In the latest mission: the system's list of tasks also included it
        // The recent mission records each mission is written in the Task{… #<Numbering> …}
        assertTrue("kept task is gone from recents", Regex("#$task\\b").containsMatchIn(sh("dumpsys activity recents")))

        // Next time you open it: move the same task back to the new screen of ULTRON-PRO
        val s2 = newScreen()
        probe.clear()
        assertEquals(ShellService.START_OK, shell.startApp(s2.id, TEST_PACKAGE))
        assertEquals(s2.id, pollUntil(5_000) { shell.displayOfTask(task).takeIf { it == s2.id } })
        assertNotNull("probe did not come back on ${s2.id}: ${probe.all()}",
            probe.await { it.kind == ShellProbe.RESUMED && it.display == s2.id && it.task == task })
        assertEquals("main screen focus changed", before, mainFocus())
    }

    @Test fun playingAppIsClosedByDefault() {
        val s = newScreen()
        val task = probeOn(s.id, AUDIO_PROBE)
        // The player will be reporting to the audio service for a while
        Thread.sleep(PLAYER_SETTLE_MS)
        val result = shell.finishDisplay(s.id, emptyArray(), emptyArray())!!
        assertEquals("kept=${result.kept()}", listOf("$TEST_PACKAGE:${AppsAfterTask.Why.Playing.wire}"), result.closed())
        assertNotNull("playing task outlived the display", pollUntil(5_000) { true.takeIf { shell.displayOfTask(task) == -1 } })
    }

    @Test fun keepMarkKeepsAPlayingApp() {
        val s = newScreen()
        val task = probeOn(s.id, AUDIO_PROBE)
        Thread.sleep(PLAYER_SETTLE_MS)
        val result = shell.finishDisplay(s.id, arrayOf(TEST_PACKAGE), emptyArray())!!
        if (result.getString(AppsAfterTask.KEY_NOTE)?.contains(AppsAfterTask.NOTE_MOVE_UNSUPPORTED) == true) return
        assertEquals(listOf(TEST_PACKAGE), result.kept())
        assertEquals(Display.DEFAULT_DISPLAY, pollUntil(5_000) { shell.displayOfTask(task).takeIf { it == Display.DEFAULT_DISPLAY } })
        assertFalse(shell.visibleOnMainScreen(TEST_PACKAGE, AppCopyReader.myUser))
    }

    @Test fun closeMarkClosesAQuietApp() {
        val s = newScreen()
        val task = probeOn(s.id, ShellProbe.COMPONENT)
        val result = shell.finishDisplay(s.id, emptyArray(), arrayOf(TEST_PACKAGE))!!
        assertEquals(listOf("$TEST_PACKAGE:${AppsAfterTask.Why.Marked.wire}"), result.closed())
        assertNotNull(pollUntil(5_000) { true.takeIf { shell.displayOfTask(task) == -1 } })
    }

    @Test fun refusesDisplaysItDidNotCreate() {
        assertEquals(null, shell.finishDisplay(Display.DEFAULT_DISPLAY, emptyArray(), emptyArray()))
    }

    private companion object {
        val AUDIO_PROBE get() = "$TEST_PACKAGE/com.wangzan101.ultronpro.shell.AudioProbeActivity"
        const val PLAYER_SETTLE_MS = 1_000L
    }
}
