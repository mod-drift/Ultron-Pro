package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.cap.phone.shell.AudioMuteLedger
import com.wangzan101.ultronpro.DeviceTaskState
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.AlarmClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.SETTINGS
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.pollUntil
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.sh
import com.wangzan101.ultronpro.core.agent.SpeedFlags
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.shell.IUltronProShell
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Real machine test: Two dialogue tasks are run at the same time, each occupying a virtual screen (the number of seats is 2 by default).
 * Requires Android 14+, built-in Assistant running, ULTRON-PRO Accessibility Services turned on. The script model is divided into two tasks in starting order.
 */
@RunWith(AndroidJUnit4::class)
class ParallelDeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var shell: IUltronProShell
    private val models = listOf(ScriptedModel(), ScriptedModel())
    /** Divide the script model according to the conversation: the model will be requested from the factory when setting the title, etc., and the model will be misplaced according to the number of calls; the same conversation (same session number) will always get the same one. */
    private val bySession = java.util.concurrent.ConcurrentHashMap<String, ScriptedModel>()
    private lateinit var priorFlags: SpeedFlags

    @Before
    fun setUp() {
        assumeTrue("parallel displays need Android 14+", Build.VERSION.SDK_INT >= ParallelCapability.MIN_SDK)
        shell = DeviceSupport.shell()
        DeviceSupport.service()
        sh("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        val flags = FeatureFlags.get(context)
        // Second run of the kill process test: it was not finished when the first was killed, the switch was still on; it was written before the first start, not at this time
        priorFlags = killRecord.takeIf { it.exists() }?.let { runCatching { SpeedFlags.parse(JSONObject(it.readText()).getString(FLAGS_KEY)) }.getOrNull() }
            ?: flags.speedFlags()
        testTasks.modelFactory = { _, session ->
            synchronized(bySession) { bySession.getOrPut(session.id) { models[bySession.size.coerceAtMost(1)] } }
        }
        testTasks.lightModelFactory = { _, _ -> null }
        testTasks.visionModelFactory = { _, _ -> null }
    }

    @After
    fun tearDown() {
        if (!::priorFlags.isInitialized) return
        DeviceTaskState.runs.value.forEach { it.cancel() }
        pollUntil(15_000) { DeviceTaskState.busy.value.takeIf { !it } }
        FeatureFlags.get(context).setSpeed(priorFlags)
        testTasks.modelFactory = TaskEnvironment.defaultModelFactory
        testTasks.lightModelFactory = TaskEnvironment.defaultLightModelFactory
        testTasks.visionModelFactory = TaskEnvironment.defaultVisionModelFactory
    }

    private fun clockPackage(): String =
        context.packageManager.resolveActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS), 0)?.activityInfo?.packageName
            ?: error("no clock app handles ACTION_SHOW_ALARMS")

    /** Open a new dialogue task and wait until its model is called for the first time; return the dialogue number. */
    private fun startTask(goal: String, model: ScriptedModel): String {
        val before = DeviceTaskState.conversationId.value
        TaskService.start(context, goal)
        assertEquals(1, model.awaitCall().number)
        return pollUntil(5_000) { DeviceTaskState.conversationId.value?.takeIf { it != before } } ?: error("task did not start")
    }

    private fun displayOf(conversationId: String): Int =
        pollUntil(10_000) { DeviceTaskState.run(conversationId)?.displayId?.value?.takeIf { it >= 0 } } ?: -1

    private fun finish(model: ScriptedModel) = model.answer("done")

    private fun ended(conversationId: String): TaskState? {
        val run = DeviceTaskState.run(conversationId) ?: return TaskState.Cancelled
        return run.state.value.takeIf { it is TaskState.Succeeded || it is TaskState.Failed || it is TaskState.Cancelled }
    }

    /** Both tasks run on both screens at once, and all can be completed; the user main screen is not affected during this period. */
    @Test
    fun twoTasksRunOnTwoDisplays() {
        val mainBefore = DeviceSupport.mainScreenState(shell)
        val (a, b) = models
        val first = startTask("Set Version Number", a)
        val second = startTask("Create a new marked alarm clock in the clock", b)
        assertEquals(2, DeviceTaskState.runs.value.size)

        a.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        b.feed("phone_launch_app", """{"package":"${clockPackage()}"}""")
        assertEquals(2, a.awaitCall().number)
        assertEquals(2, b.awaitCall().number)
        val displayA = displayOf(first)
        val displayB = displayOf(second)
        assertTrue("displays $displayA / $displayB", displayA > 0 && displayB > 0)
        assertNotEquals(displayA, displayB)
        assertTrue(shell.topTaskId(displayA) >= 0)
        assertTrue(shell.topTaskId(displayB) >= 0)
        // The two screens operate independently, and the focus of the main screen and the top task remain unchanged.
        a.feed("phone_back")
        b.feed("phone_back")
        assertEquals(3, a.awaitCall().number)
        assertEquals(3, b.awaitCall().number)
        assertEquals(mainBefore, DeviceSupport.mainScreenState(shell))

        finish(a)
        finish(b)
        assertNotNull(pollUntil(20_000) { ended(first) })
        assertNotNull(pollUntil(20_000) { ended(second) })
        assertNotNull(pollUntil(15_000) { DeviceTaskState.busy.value.takeIf { !it } })
        assertFalse("ULTRON-PRO display left behind", "ultronpro-agent" in sh("dumpsys display"))
    }

    /** Both tasks need to open settings: the one opened later gets app_in_use_by_other_task, and does not take the settings away from the first task. */
    @Test
    fun sameAppSecondTaskGetsConflictError() {
        val (a, b) = models
        val first = startTask("Set Version Number", a)
        a.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        assertEquals(2, a.awaitCall().number)
        val displayA = displayOf(first)
        val settingsTask = shell.topTaskId(displayA)

        startTask("View storage in settings", b)
        b.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        val result = b.awaitCall().messages.last().toString()
        assertTrue(result, "app_in_use_by_other_task" in result)
        assertEquals(settingsTask, shell.topTaskId(displayA))

        finish(a)
        finish(b)
        assertNotNull(pollUntil(15_000) { DeviceTaskState.busy.value.takeIf { !it } })
    }

    /**
     * Review Focus 5: The ULTRON-PRO process was killed during two tasks. The PLAY_AUDIO of both packages will be restored next time the two tasks are started. The virtual screens of ULTRON-PRO are no longer there.
     * The test runs in the ULTRON-PRO process. Killing the process will end the test together, so it is run in two times, with the process killed from outside:
     * Set it up for the first time, leave a record in files/parallel-kill-test.json (two packages of the original PLAY_AUDIO and the switch before starting), and then wait;
     * Run on the developer when you see the record. `adb shell am force-stop <UltronPro Package Name>`(This time, the paper crashed.)。
     * For the second time (the process is restarted and restored at startup), press the record check and restore the switch to the one in the record (the ending was not run when it was killed for the first time).
     * Note: force-stop will remove ULTRON-PRO from the enabled accessibility service (system behavior), and it must be re-enabled before running it for the second time.
     */
    private val killRecord get() = File(context.filesDir, "parallel-kill-test.json")

    @Ignore("two-run manual procedure: needs an external `adb shell am force-stop` while this test waits; a normal run would sit for 120 s and then fail")
    @Test
    fun killDuringTwoTasksRecovers() {
        val record = killRecord
        if (record.exists()) {
            val saved = JSONObject(record.readText())
            record.delete()
            try {
                for (pkg in saved.keys()) {
                    if (pkg == FLAGS_KEY) continue
                    assertEquals(pkg, saved.getString(pkg), pollUntil(60_000) { shell.getAudioMode(pkg)?.takeIf { it == saved.getString(pkg) } })
                }
                assertFalse("ULTRON-PRO display left behind", "ultronpro-agent" in sh("dumpsys display"))
            } finally {
                // It's gonna be back in the end; it's gonna be back here, and when you claim it's a failure, you don't keep the switch on
                FeatureFlags.get(context).setSpeed(priorFlags)
            }
            return
        }
        val clock = clockPackage()
        val prior = JSONObject().put(SETTINGS, shell.getAudioMode(SETTINGS)).put(clock, shell.getAudioMode(clock))
            .put(FLAGS_KEY, priorFlags.describe())
        val (a, b) = models
        startTask("Set Version Number", a)
        startTask("Create a new marked alarm clock in the clock", b)
        a.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        b.feed("phone_launch_app", """{"package":"$clock"}""")
        assertEquals(2, a.awaitCall().number)
        assertEquals(2, b.awaitCall().number)
        assertEquals(AudioMuteLedger.MUTED_MODE, pollUntil(5_000) { shell.getAudioMode(SETTINGS)?.takeIf { it == AudioMuteLedger.MUTED_MODE } })
        assertEquals(AudioMuteLedger.MUTED_MODE, pollUntil(5_000) { shell.getAudioMode(clock)?.takeIf { it == AudioMuteLedger.MUTED_MODE } })
        record.writeText(prior.toString())
        // The suicide orders placed in the backstage of the process will not be executed (end with the shell session) and will only end outside:
        // Run on the developer when you see the log file. adb shell am force-stop <Package Name>If you can't, clear the record and close the record.
        Thread.sleep(KILL_WAIT_MS)
        record.delete()
        error("ULTRON-PRO was not killed: run `adb shell am force-stop ${context.packageName}` after ${record.name} appears, then rerun this test")
    }

    private companion object {
        const val FLAGS_KEY = "speed_flags"
        const val KILL_WAIT_MS = 120_000L
    }
}
