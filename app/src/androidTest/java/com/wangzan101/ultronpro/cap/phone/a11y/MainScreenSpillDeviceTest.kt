package com.wangzan101.ultronpro.cap.phone.a11y

import android.content.Intent
import android.os.SystemClock
import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.SETTINGS
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.TEST_PACKAGE
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.pollUntil
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.sh
import com.wangzan101.ultronpro.cap.phone.shell.MainScreenWatch
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real machine test: The page on the ULTRON-PRO screen opens another App through a service in another process (the same as opening it from the background), and the system puts it on the home screen;
 * The result of the click will be reported as opened, it will be moved back to the ULTRON-PRO screen, and the top of the main screen will return to the original one.
 * Which App to open is specified by the instrument parameter spillTarget (default system setting); it will not run when it already has a task (moving it over and then destroying it with the screen will lose that task).
 * Apps installed with two copies will first ask which one to open: the question will not be moved, stay on the home screen, and report picker, onUserScreen, tasks and other user selections;
 * When the instrument parameter pickOption is given, test when the user selects on the main screen (or back off), and then see which one is moved back to the ULTRON-PRO screen and which one is reported.
 */
@RunWith(AndroidJUnit4::class)
class MainScreenSpillDeviceTest {
    // The size, density and main screen of the screen, as in the mission: the pages that are moved need not be rebuilt by size (the selection box of the system will be closed when rebuilt)
    private val agent = run {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val m = android.util.DisplayMetrics().also {
            @Suppress("DEPRECATION")
            ctx.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
        val shell = DeviceSupport.shell()
        val d = com.wangzan101.ultronpro.cap.phone.display.AgentDisplay(shell, m.widthPixels, m.heightPixels, m.densityDpi, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        DeviceSupport.Agent(d, AndroidScreen(DeviceSupport.service(), shell, DeviceSupport.ready(d)))
    }
    private val screen get() = agent.screen
    private val shell = DeviceSupport.shell()
    private val target = InstrumentationRegistry.getArguments().getString("spillTarget") ?: SETTINGS

    @After
    fun tearDown() {
        // When you do not move back, move the one left on the main screen to the screen of ULTRON-PRO and destroy it along with it
        val main = shell.topTaskId(Display.DEFAULT_DISPLAY)
        // Failed midway and the problem remains on the home screen: press return to close it
        screen.userPick.value?.let { p -> if (main >= 0 && shell.packageOfTask(main) == p.packageName) sh("input keyevent 4") }
        if (main >= 0 && shell.packageOfTask(main) == target) shell.moveTask(main, agent.display.displayId)
        agent.release()
    }

    /** Also run when the instrument parameter allowExisting=true (the task will be moved over and closed with the screen, just like crossing out the recent task). */
    private fun noTaskYet() {
        if (InstrumentationRegistry.getArguments().getString("allowExisting") == "true") return
        assumeFalse("$target already has a task",
            sh("dumpsys activity recents").lines().any { val l = it.trim(); l.startsWith("* Recent") && " A=" in l && l.substringAfter(" A=").substringAfter(':').startsWith(target) })
    }

    private suspend fun spillPage(): com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot {
        screen.ensureDisplay()
        sh("am start --display ${agent.display.displayId} -n $TEST_PACKAGE/${SpillTestActivity::class.java.name} --es ${SpillTestActivity.EXTRA_TARGET} $target")
        val s = pollUntil(5_000) { runBlocking { screen.snapshot() }.takeIf { it.elements.any { e -> e.name == "open elsewhere" } } }
        assertNotNull("spill page did not come up", s)
        return s!!
    }

    /** Comparison: Directly inject a click onto the screen of ULTRON-PRO without any action of ULTRON-PRO, and the displayed image will fall on the main screen (this is the phenomenon that needs to be repaired). */
    @Test
    fun withoutTheWatchTheLaunchLandsOnTheMainScreen() = runBlocking<Unit> {
        noTaskYet()
        val s = spillPage()
        val vd = agent.display.displayId
        val mainBefore = shell.topTaskId(Display.DEFAULT_DISPLAY)
        val b = s.elements.first { it.name == "open elsewhere" }
        val vdBefore = shell.topTaskId(vd)
        assertTrue(shell.injectTap(vd, b.centerX, b.centerY))
        val landed = pollUntil(5_000) { shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { it != mainBefore } }
        println("before: main top $mainBefore -> $landed (${landed?.let { shell.packageOfTask(it) }}), ULTRON-PRO screen top $vdBefore -> ${shell.topTaskId(vd)}")
        assertNotNull("launch did not land on the main screen", landed)
        assertEquals("ULTRON-PRO's screen changed", vdBefore, shell.topTaskId(vd))
    }

    @Test
    fun appOpenedOnTheMainScreenIsPulledBack() = runBlocking<Unit> {
        noTaskYet()
        val s = spillPage()
        val vd = agent.display.displayId
        val mainBefore = shell.topTaskId(Display.DEFAULT_DISPLAY)
        val button = s.elements.first { it.name == "open elsewhere" }
        val r = screen.tapRef(button.ref, s.snapshotId)
        assertTrue("expected Ok, got $r", r is ActionResult.Ok)
        val opened = (r as ActionResult.Ok).opened
        assertNotNull("tap did not report opened: $r", opened)
        val now = screen.snapshot()
        println("spill result: $r; on ULTRON-PRO's screen (${now.packageName}): ${now.elements.filter { it.clickable }.map { it.name }}")
        if (!opened!!.picker) {
            assertTrue("not pulled back: $opened", opened.pulledBack)
            assertEquals(target, shell.packageOfTask(shell.topTaskId(vd)))
            assertEquals("main screen top did not come back", mainBefore, pollUntil(3_000) { shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { it == mainBefore } })
            return@runBlocking
        }
        // The system asks which one is on the user screen: not move, not reopen, leave the screen and so on
        assertTrue("question was moved: $opened", !opened.pulledBack && opened.onUserScreen)
        val chooserTask = shell.topTaskId(Display.DEFAULT_DISPLAY)
        assertEquals("question is not on the main screen", opened.packageName, shell.packageOfTask(chooserTask))
        assertNotNull("run is not waiting for the user", screen.userPick.value)
        assertEquals("ULTRON-PRO's screen changed", SpillTestActivity::class.java.name, shell.topActivity(vd))
        // Instrument parameters pickOption=<Number one.,From 0 Rise> or back:And then the test is used.,Click that option on the main screen(Or turn off the problem by pressing back.)
        val pick = InstrumentationRegistry.getArguments().getString("pickOption") ?: return@runBlocking
        if (pick == "back") sh("input keyevent 4")
        else {
            val label = r.chooser?.options?.firstOrNull()?.label
            val nodes = ScreenReader.contentWindows(DeviceSupport.service().windowsOn(Display.DEFAULT_DISPLAY))
                .filter { it.root?.packageName?.toString() == opened.packageName }
                .flatMap { w -> ScreenReader.read(listOf(w), agent.display.width, agent.display.height).entries.map { it.element } }
                .filter { it.clickable && it.name == label }
            val option = nodes.getOrNull(pick.toInt())
            assertNotNull("no option $pick: ${nodes.map { it.name }}", option)
            assertTrue("option is under ULTRON-PRO's own window", DeviceSupport.tapAsUser(Display.DEFAULT_DISPLAY, option!!.centerX, option.centerY))
        }
        val settled = screen.awaitUserPick()
        // The selected users have to handle it themselves: then the tests continue when the user points
        if (settled is AndroidScreen.PickResult.NeedsUser) screen.afterUserStep(settled)
        val after = screen.snapshot()
        val top = shell.topTaskId(vd)
        println("after the user ($pick): $settled; opened=${after.opened}; ULTRON-PRO's screen top ${shell.packageOfTask(top)} user ${shell.userOfTask(top)}; " +
            "main top ${shell.topTaskId(Display.DEFAULT_DISPLAY)} (before $mainBefore)")
        if (pick == "back") assertTrue("not reported closed: ${after.opened}", after.opened?.closed == true)
        else {
            assertTrue("not pulled back: ${after.opened}", after.opened?.pulledBack == true && (after.opened?.inProfile != null || after.opened?.byUser == true))
            assertEquals(target, shell.packageOfTask(top))
        }
        assertEquals("main screen top did not come back", mainBefore, pollUntil(3_000) { shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { it == mainBefore } })
    }

    /** In the real task stack, first return to the desktop and then open the app: even if there is no semantic click, this user navigation cannot be judged as Agent overflow. */
    @Test
    fun returningHomeBeforeOpeningAnAppIsUserNavigation() = runBlocking<Unit> {
        noTaskYet()
        val pm = InstrumentationRegistry.getInstrumentation().targetContext.packageManager
        val homeApps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()
        assertTrue("no home handler", homeApps.isNotEmpty())
        val ownPackage = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        sh("am start --display 0 -n $ownPackage/com.wangzan101.ultronpro.ui.MainActivity")
        assertNotNull("ULTRON-PRO did not come to the main screen", pollUntil(3_000) {
            shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { shell.packageOfTask(it) == ownPackage }
        })
        val topBefore = shell.topTaskId(Display.DEFAULT_DISPLAY)
        val since = SystemClock.uptimeMillis()
        shell.watchMainScreen(6_000)
        sh("am start --display 0 -a ${Intent.ACTION_MAIN} -c ${Intent.CATEGORY_HOME}")
        assertNotNull("home did not come to the front", pollUntil(3_000) {
            shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { shell.packageOfTask(it) in homeApps }
        })
        val launch = pm.getLaunchIntentForPackage(target)
        assertNotNull("no launcher activity for $target", launch)
        sh("am start --display 0 -n ${launch!!.component!!.flattenToShortString()}")
        assertNotNull("target did not come to the front", pollUntil(3_000) {
            shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { shell.packageOfTask(it) == target }
        })

        val arrivals = arrivalsSince(since)
        assertTrue("home navigation was not recorded", arrivals.any { it.packageName in homeApps })
        val verdicts = MainScreenSpill.decide(arrivals, since, 6_000, topBefore,
            homeApps + InstrumentationRegistry.getInstrumentation().targetContext.packageName, emptyList(), homeApps)
        assertTrue("user-opened app was judged an agent spill: $verdicts", verdicts.none { it.arrival.packageName == target })
    }

    private fun arrivalsSince(since: Long): List<MainScreenSpill.Arrival> {
        val b = shell.mainArrivals(since)
        assertNotNull("no main-screen arrivals", b)
        val tasks = b!!.getIntArray(MainScreenWatch.KEY_TASK)!!
        val packages = b.getStringArray(MainScreenWatch.KEY_PACKAGE)!!
        val users = b.getIntArray(MainScreenWatch.KEY_USER)!!
        val at = b.getLongArray(MainScreenWatch.KEY_AT)!!
        val from = b.getIntArray(MainScreenWatch.KEY_FROM)!!
        val same = b.getBooleanArray(MainScreenWatch.KEY_SAME_TASK)!!
        val standard = b.getBooleanArray(MainScreenWatch.KEY_STANDARD)!!
        val now = b.getIntArray(MainScreenWatch.KEY_NOW)!!
        return tasks.indices.map { i ->
            MainScreenSpill.Arrival(tasks[i], packages[i], users[i], at[i], from[i], same[i], standard[i], now[i])
        }
    }
}
