package com.wangzan101.ultronpro.selfcheck

import android.app.KeyguardManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.about.Diagnostics
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.core.selfcheck.Advice
import com.wangzan101.ultronpro.core.selfcheck.CheckStatus
import com.wangzan101.ultronpro.core.selfcheck.SelfCheckReport
import com.wangzan101.ultronpro.core.selfcheck.SelfCheckRunner
import com.wangzan101.ultronpro.core.selfcheck.SelfCheckState
import com.wangzan101.ultronpro.device.MainScreen
import com.wangzan101.ultronpro.settings.SystemStatusMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real machine: Run the compatibility self-checks through the whole and set the middle point of "start self-checks" to go with the same [AndroidSelfCheck].
 * The report is posted on logcat (label UltronProSelfCheck). Default only requires running through and conclusions are drawn in each case;
 * With `-e selfcheck.strict true` it is also required that nothing fails.
 */
@RunWith(AndroidJUnit4::class)
class SelfCheckDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val strict = InstrumentationRegistry.getArguments().getString("selfcheck.strict") == "true"

    @Test
    fun wholeSelfCheckCompletes() = runBlocking<Unit> {
        // Just like other real machine tests, you'll have to take over the shared assistant connection and get the system to switch off
        DeviceSupport.shell()
        DeviceSupport.service()
        val monitor = SystemStatusMonitor(context, PhoneServices.of(context).shellControl)
        val runner = SelfCheckRunner(AndroidSelfCheck(context) { monitor.refresh(); monitor.status.value })
        val s = withContext(Dispatchers.Default) { runner.run() }
        val report = SelfCheckReport.render(s, Diagnostics::sanitize)
        report.lines().forEach { Log.i(TAG, it) }

        assertEquals(SelfCheckState.Phase.Done, s.phase)
        assertTrue(report, s.results.all { it.status.final })
        assertTrue(report, s.elapsedMs < SelfCheckRunner.TOTAL_BUDGET_MS + 30_000)
        if (strict) assertTrue(report, s.results.none { it.status == CheckStatus.Fail })
    }

    /** Explicitly run with -e selfcheck.screenOff true on a test machine without a security lock. Only restore the screen to brightness when it was originally on. */
    @Test fun screenOffWithoutCredentialReachesHelper() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("selfcheck.screenOff") == "true")
        assumeTrue(!context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
        DeviceSupport.shell()
        DeviceSupport.service()
        val monitor = SystemStatusMonitor(context, PhoneServices.of(context).shellControl)
        val check = AndroidSelfCheck(context) { monitor.refresh(); monitor.status.value }
        val wasOn = MainScreen(context).on
        val stages = mutableMapOf<Int, CheckStatus>()
        var interrupted = false
        try {
            if (wasOn) DeviceSupport.sh("input keyevent KEYCODE_SLEEP")
            withContext(Dispatchers.Default) {
                check.checkScreenOff({ false }) { label, result ->
                    stages[label] = result.status
                    if (label == R.string.selfcheck_screen_off_start && result.advice == Advice.MainScreenChanged) interrupted = true
                    Log.i(TAG, "${context.getString(label)}: ${result.status} ${result.advice}")
                }
            }
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_screen_off_no_lock])
            assertTrue(R.string.selfcheck_screen_off_lock !in stages)
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_check_helper])
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_check_display])
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_check_reading])
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_screen_off_capture])
            assertTrue("Create virtual screens should not be used as main screens", !interrupted)
            assertTrue(!MainScreen(context).on)
        } finally {
            if (wasOn) DeviceSupport.sh("input keyevent KEYCODE_WAKEUP")
        }
    }

    /** Ordinary tasks and self-tests follow the same screen building path. If the screen lights up before the task is over, the focus must return to the home screen. */
    @Test fun taskDisplayRemainsReadableWithoutHoldingFocusAfterWake() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("selfcheck.screenOff") == "true")
        assumeTrue(Build.VERSION.SDK_INT >= 36)
        assumeTrue(!context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
        val shell = DeviceSupport.shell()
        DeviceSupport.service()
        val main = MainScreen(context)
        assumeTrue(main.on)
        val manager = context.getSystemService(DisplayManager::class.java)
        fun hasFocusDisplay() = manager.displays.any { it.name == "ultronpro-screen-off-focus" }
        val agent = DeviceSupport.newAgent()
        try {
            assertTrue(!hasFocusDisplay())
            DeviceSupport.sleepScreen()
            assertEquals(true, DeviceSupport.pollUntil(5000) { true.takeIf { !main.on } })
            agent.screen.openApp(DeviceSupport.SETTINGS, cold = false)
            withTimeout(5000) {
                var page = selfCheckWindowContent(agent.screen.peek(), DeviceSupport.SETTINGS)
                while (page == null || page.elements.isEmpty()) {
                    delay(100)
                    page = selfCheckWindowContent(agent.screen.peek(), DeviceSupport.SETTINGS)
                }
            }
            assertTrue(!(context.applicationContext as UltronProApp).foreground.visible.value)
            assertTrue(!main.on)
            DeviceSupport.sh("input keyevent KEYCODE_WAKEUP")
            // After DisplayManager removes the display, WindowManager still needs to complete the focus switching.
            assertEquals(true, DeviceSupport.pollUntil(5000) {
                true.takeIf { main.on && !hasFocusDisplay() &&
                    DeviceSupport.mainScreenState(shell).startsWith("mTopFocusedDisplayId=0 ") }
            })
            assertTrue(agent.screen.snapshot().elements.isNotEmpty())
        } finally {
            agent.release()
            if (!main.on) DeviceSupport.sh("input keyevent KEYCODE_WAKEUP")
        }
    }

    private companion object {
        const val TAG = "UltronProSelfCheck"
    }
}
