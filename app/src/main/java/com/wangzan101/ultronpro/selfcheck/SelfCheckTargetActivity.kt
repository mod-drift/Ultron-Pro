package com.wangzan101.ultronpro.selfcheck

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Display
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.view.View
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.cap.phone.shell.SystemIntents
import java.lang.ref.WeakReference

/**
 * The compatibility self-check page operated on the ULTRON-PRO virtual screen: a count button, an input box, a scrollable row, a line of numbers that keeps jumping, and a color-changing bar
 * (The screen keeps changing, so you can see if the virtual screen stops moving after a few seconds.) The page states that this is ULTRON-PRO's own test page.
 *
 * Exported from the list, but requires the caller to have the INTERACT_ACROSS_USERS_FULL (both shell and system have it, but ordinary apps cannot), and no intent-filter:
 * Only the built-in assistant opens the ULTRON-PRO screen by component name as a shell (see [intent]).
 * If it opens to the main screen (screen number 0), close it immediately and do not disturb the user. Controls use standard View and resource IDs;
 * Text is taken in the App language ([tr]), and on the self-check side, use the same text to recognize controls (controls with text during screen reading do not include resource IDs).
 */
class SelfCheckTargetActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var taps = 0
    private var ticks = 0
    private lateinit var count: TextView
    private lateinit var tick: TextView
    private lateinit var strip: View

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    private val ticker = object : Runnable {
        override fun run() {
            ticks++
            tick.text = tr(R.string.selfcheck_target_tick, ticks)
            strip.setBackgroundColor(if (ticks % 2 == 0) STRIP_DARK else STRIP_LIGHT)
            main.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shown = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else @Suppress("DEPRECATION") windowManager.defaultDisplay
        if ((shown?.displayId ?: Display.DEFAULT_DISPLAY) == Display.DEFAULT_DISPLAY) {
            finish()
            return
        }
        current = WeakReference(this)
        setContentView(content())
    }

    // When opening again, start from the beginning: count reset to zero, input box empty, roll back to top
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setContentView(content())
    }

    // If you see it, it keeps jumping (the page on the virtual screen may not get focus, so it doesn't count as onResume).
    override fun onStart() {
        super.onStart()
        main.removeCallbacks(ticker)
        if (::tick.isInitialized) main.post(ticker)
    }

    override fun onStop() {
        super.onStop()
        main.removeCallbacks(ticker)
    }

    override fun onDestroy() {
        main.removeCallbacks(ticker)
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    private fun content(): View {
        taps = 0
        val pad = (16 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Color.WHITE)
        }
        fun text(id: Int, s: String, size: Float) = TextView(this).apply {
            this.id = id
            text = s
            textSize = size
            setTextColor(Color.BLACK)
            setPadding(0, pad / 4, 0, pad / 4)
        }
        column.addView(text(R.id.selfcheck_title, tr(R.string.selfcheck_target_title), 20f))
        column.addView(text(R.id.selfcheck_note, tr(R.string.selfcheck_target_note), 14f))
        count = text(R.id.selfcheck_count, tr(R.string.selfcheck_target_taps, 0), 16f)
        column.addView(count)
        column.addView(Button(this).apply {
            id = R.id.selfcheck_button
            text = tr(R.string.selfcheck_target_button)
            // By default, buttons are displayed in all caps by theme, so what the screen reader reads changes as written
            isAllCaps = false
            setOnClickListener {
                taps++
                count.text = tr(R.string.selfcheck_target_taps, taps)
            }
        })
        column.addView(EditText(this).apply {
            id = R.id.selfcheck_input
            hint = tr(R.string.selfcheck_target_input)
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        tick = text(R.id.selfcheck_tick, tr(R.string.selfcheck_target_tick, ticks), 14f)
        column.addView(tick)
        strip = View(this).apply { setBackgroundColor(STRIP_DARK) }
        column.addView(strip, LinearLayout.LayoutParams(MATCH_PARENT, pad * 4))
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in 1..ROWS) rows.addView(text(View.NO_ID, tr(R.string.selfcheck_target_row, i), 16f).apply { setPadding(0, pad, 0, pad) })
        column.addView(ScrollView(this).apply {
            id = R.id.selfcheck_list
            addView(rows)
        }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return column
    }

    companion object {
        private const val TICK_MS = 250L
        private const val ROWS = 60
        private val STRIP_DARK = Color.rgb(0x33, 0x33, 0x33)
        private val STRIP_LIGHT = Color.rgb(0xEE, 0xEE, 0xEE)

        @Volatile private var current: WeakReference<SelfCheckTargetActivity>? = null

        /** The intent used to open this page indicates a component, a single task, and does not enter recent tasks. */
        fun intent(context: Context): Intent = Intent()
            .setClassName(context.packageName, SystemIntents.OWN_PAGE_CLASS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Self-test ends or cancels: Turn off if it is still on. Main thread adjustment. */
        fun finishOpen() {
            current?.get()?.finish()
            current = null
        }
    }
}
