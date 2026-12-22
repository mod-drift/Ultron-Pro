package com.wangzan101.ultronpro.cap.phone.a11y

import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.cap.phone.display.AgentDisplay
import com.wangzan101.ultronpro.core.cap.phone.SplashAd
import com.wangzan101.ultronpro.core.cap.phone.SplashAdSkipper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real machine: Cold-start several apps that often have on-screen advertisements on the ULTRON-PRO screen. After opening them, run [SplashAdSkipper]. The interesting points are not clicked, and the ad page is still there after clicking.
 * Ads are not posted every time, so I only ask those who have ads clicked on them. If the app to be tested is not installed, skip it.
 */
@RunWith(AndroidJUnit4::class)
class SplashAdDeviceTest {
    private val apps = (InstrumentationRegistry.getArguments().getString("apps") ?: "com.moji.mjweather,com.baidu.searchbox,com.cubic.autohome")
        .split(',').filter(String::isNotBlank)

    private val agent = run {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val m = android.util.DisplayMetrics().also {
            @Suppress("DEPRECATION")
            ctx.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
        val shell = DeviceSupport.shell()
        val d = AgentDisplay(shell, m.widthPixels, m.heightPixels, m.densityDpi, ctx.getSystemService(android.hardware.display.DisplayManager::class.java))
        DeviceSupport.Agent(d, AndroidScreen(DeviceSupport.service(), shell, DeviceSupport.ready(d)))
    }

    @After fun tearDown() = agent.release()

    @Test fun splashAdsAreSkippedRightAfterLaunch() = runBlocking {
        val installed = apps.filter { DeviceSupport.sh("pm path $it").isNotBlank() }
        assumeTrue("none of $apps installed", installed.isNotEmpty())
        val stuck = mutableListOf<String>()
        for (pkg in installed) {
            DeviceSupport.sh("am force-stop $pkg")
            val t0 = System.currentTimeMillis()
            val opened = agent.screen.openApp(pkg, cold = true)
            val t1 = System.currentTimeMillis()
            val taps = SplashAdSkipper.run(agent.screen, pkg) { println("SplashPoll $pkg $it") }.tapped
            val t2 = System.currentTimeMillis()
            // Turn in the backstage surveillance after the screen, like in the open tool; one second after the eye-watch, and stop on the page with the Skip
            val late = mutableListOf<String>()
            SplashAdSkipper.watch(this, agent.screen, pkg) { late += "$it at ${System.currentTimeMillis() - t1}" }.join()
            println("SplashWatch $pkg late=$late")
            var left: com.wangzan101.ultronpro.core.screen.uistate.SkipNode? = null
            repeat(2) { kotlinx.coroutines.delay(500); left = left ?: agent.screen.skipScan()?.let { SplashAd.pick(it, pkg) } }
            val after = agent.screen.peek()
            println("SplashAd $pkg opened=$opened openMs=${t1 - t0} skipMs=${t2 - t1} taps=$taps " +
                "after: pkg=${after.packageName} elements=${after.elements.count { it.meaningful }} stillSkip=$left")
            if (left != null) stuck += "$pkg $left"
            DeviceSupport.sh("am force-stop $pkg")
        }
        assertTrue("still on a splash ad: $stuck", stuck.isEmpty())
    }

    /** Comparison: How long does the entire opening step (opening, skipping ads, waiting for stability, and then reading a screen to the model) take with and without skipping, and whether the final screen is still on the ads. Run manually without making assertions. */
    @Test fun launchTimeWithAndWithoutSkip() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("abRounds") != null)
        val rounds = InstrumentationRegistry.getArguments().getString("abRounds")!!.toInt()
        for (pkg in apps.filter { DeviceSupport.sh("pm path $it").isNotBlank() }) repeat(rounds) { round ->
            for (skip in listOf(false, true)) {
                DeviceSupport.sh("am force-stop $pkg")
                kotlinx.coroutines.delay(500)
                val t0 = System.currentTimeMillis()
                agent.screen.openApp(pkg, cold = true)
                val r = if (skip) SplashAdSkipper.run(agent.screen, pkg) { println("SplashPoll $pkg $it") } else null
                val taps = r?.tapped?.size ?: 0
                agent.screen.waitStable(1_500)
                val s = agent.screen.snapshot()
                val ms = System.currentTimeMillis() - t0
                println("SplashAB $pkg round=$round skip=$skip ms=$ms taps=$taps adLeft=${agent.screen.skipScan()?.let { SplashAd.pick(it, pkg) } != null} elements=${s.elements.count { it.meaningful }}")
            }
            DeviceSupport.sh("am force-stop $pkg")
        }
    }
}
