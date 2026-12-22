package com.wangzan101.ultronpro.cap.phone.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArrayList
import com.wangzan101.ultronpro.shell.ShellProbeActivity
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.core.tool.LinkPolicy

/** A record sent from the probe page. */
data class ProbeEvent(
    val kind: String,
    val display: Int,
    val task: Int,
    val pid: Int,
    val action: Int,
    val x: Int,
    val y: Int,
    val keyCode: Int,
)

/** Receive the broadcast of [ShellProbeActivity] in the ULTRON-PRO process. Finished close. */
class ShellProbe(private val context: Context) : AutoCloseable {
    private val events = CopyOnWriteArrayList<ProbeEvent>()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            events += ProbeEvent(
                kind = i.getStringExtra(KIND).orEmpty(),
                display = i.getIntExtra(DISPLAY, -1),
                task = i.getIntExtra(TASK, -1),
                pid = i.getIntExtra(PID, -1),
                action = i.getIntExtra(ACTION, -1),
                x = i.getIntExtra(X, -1),
                y = i.getIntExtra(Y, -1),
                keyCode = i.getIntExtra(KEY_CODE, -1),
            )
        }
    }

    init {
        val filter = IntentFilter(BROADCAST)
        // The broadcast sent by the shell process must be receivable to the outside world.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    fun all(): List<ProbeEvent> = events.toList()

    /** Wait until the latest record that satisfies the condition; returns null after timeout. */
    fun await(timeoutMs: Long = 10_000, match: (ProbeEvent) -> Boolean): ProbeEvent? {
        val end = System.currentTimeMillis() + timeoutMs
        while (true) {
            events.lastOrNull(match)?.let { return it }
            if (System.currentTimeMillis() >= end) return null
            Thread.sleep(50)
        }
    }

    fun clear() = events.clear()

    override fun close() {
        runCatching { context.unregisterReceiver(receiver) }
    }

    companion object {
        const val BROADCAST = ShellProbeActivity.BROADCAST
        val COMPONENT get() = "${DeviceSupport.TEST_PACKAGE}/com.wangzan101.ultronpro.shell.ShellProbeActivity"
        /**
         * Link to the probe page (only protocols are recognized in the list). Another test package (.dev.test of `-PdevInstall`) installed side by side is also connected,
         * When App is not specified, the shell gets two candidates, the system pops up "Who uses " , and the needle page does not come up: to open it, take [DeviceSupport.TEST_PACKAGE].
         */
        const val LINK = "ultronpro-parity://probe"

        /**
         * Links that the shell should reject: [LinkPolicy] One link for each protocol blocked, plus web links that do not specify the App.
         * Generated based on [LinkPolicy], do not write another copy in the test; communication links such as phone calls and text messages are allowed and are not included.
         */
        val REFUSED_LINKS: List<String> get() =
            LinkPolicy.BLOCKED_SCHEMES.sorted().map { "$it:ultronpro-refused" } + "https://example.com/"

        const val RESUMED = ShellProbeActivity.RESUMED
        const val FOCUSED = ShellProbeActivity.FOCUSED
        const val TOUCH = ShellProbeActivity.TOUCH
        const val KEY = ShellProbeActivity.KEY

        private const val KIND = ShellProbeActivity.KIND
        private const val DISPLAY = ShellProbeActivity.DISPLAY
        private const val TASK = ShellProbeActivity.TASK
        private const val PID = ShellProbeActivity.PID
        private const val ACTION = ShellProbeActivity.ACTION
        private const val X = ShellProbeActivity.X
        private const val Y = ShellProbeActivity.Y
        private const val KEY_CODE = ShellProbeActivity.KEY_CODE
    }
}
