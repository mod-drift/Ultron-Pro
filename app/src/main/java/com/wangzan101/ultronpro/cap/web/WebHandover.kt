package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.core.tool.HandoverActivity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Web takeover: Move the **same** WebView from the backend host to the main screen's [WebTakeoverPage] for user operation, then put it back after use.
 * Page states (forms, scrolling, one-time tokens in login processes) remain unchanged. At most one takeover in a process at the same time.
 *
 * Two uses:
 * - Task Takeover ([[show]): Buttons on the interface are [Session.onAction] handed over to the task service (handled / I finished it myself / cancel task / leave the back key for now);
 *   During return, the takeover state machine calls [end], retrieves the number of operations during takeover and the page title, and returns the view [[Session.home].
 * - Settings page login ([[showLogin]): Create a new visible tab, only "Done"; When finished, glance at the page; if you don't see you still logged in, mark the site as logged in.
 * When task handover is returned, it must be visible on the page as logged in ([LoginProbe]) to be remembered; if not, it is omitted (the user may only handle the verification code).
 */
object WebHandover {
    enum class Action { HandBack, FinishedMyself, Cancel, PutAside, Done }

    /**
     * Take over once. [home] When null, there is no background host (login on the settings page); the tag is destroyed upon exit. [reason] is null for the setup page login mode.
     * [message] is a description for the user (including payment information).
     */
    class Session internal constructor(
        val tab: WebTab,
        val home: WebHost?,
        val reason: String?,
        val message: String?,
        val waitKey: Int,
        val onAction: (Action) -> Unit,
    ) {
        /** The number of touches and keystrokes users have on the page in the takeover interface. */
        @Volatile var inputs: Int = 0
            internal set

        /** Take over the interface and record page addresses and titles on the main thread at any time: at the end, the WebView may be on another thread and cannot be read. */
        @Volatile var url: String? = null
            internal set
        @Volatile var title: String? = null
            internal set
        val loginMode: Boolean get() = reason == null
    }

    private val main = Handler(Looper.getMainLooper())
    /** Set the maximum number of replies to the page after the login point is "Finished." */
    private const val CONFIRM_WAIT_MS = 1_500L

    /** The website login on the settings page is open: the task webpage takeover must wait for it to close. */
    val loginOpen: Boolean get() = _session.value?.loginMode == true
    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session.asStateFlow()

    /**
     * Task takeover: Open the takeover interface and move the tag over. Returns false when a takeover is in progress, the tag is not [taskId], or is no longer available.
     * [currentKey] Assign the task's current waiting number: when the button is pressed, it has already changed (this wait has passed), and it will not act.
     */
    fun show(
        context: Context, tab: WebTab, home: WebHost, reason: String, message: String?, waitKey: Int, taskId: String,
        onAction: (Action) -> Unit,
        currentKey: (() -> Int?)? = null,
    ): Boolean {
        if (_session.value != null || tab.crashed || tab.destroyed || home.closed || tab.ownerTaskId != taskId) return false
        val guarded: (Action) -> Unit = { a ->
            val now = currentKey?.invoke()
            // "Cancel Task" counts no matter which wait you wait
            if (a != Action.Cancel && currentKey != null && now != waitKey) android.util.Log.i("UltronProWebHandover", "ignored $a for a past wait ($waitKey, now $now)")
            else onAction(a)
        }
        _session.value = Session(tab, home, reason, message, waitKey, guarded)
        context.startActivity(WebTakeoverPage.intent(context))
        return true
    }

    /** Settings page "Open Login": Open a visible tab on the main screen, log in by the user, and click "Finish" to finish. Main thread call. */
    fun showLogin(context: Context, host: String, onDone: (String) -> Unit = { WebSites.registry(context).markLoggedIn(it) }): Boolean {
        if (_session.value != null) return false
        val url = "https://${host.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')}/"
        if (WebUrlPolicy.checkNavigable(url) != null) return false
        val tab = WebTab(context.applicationContext, "login", "settings")
        tab.view.loadUrl(url)
        _session.value = Session(tab, null, null, null, -1) { action ->
            if (action != Action.Done) {
                end()
                return@Session
            }
            // Button pressed on the main thread: the user says it's done, but if the page doesn't show it's still logged in, it's recorded; Read it before closing the tag
            val fallback = (tab.view.url ?: _session.value?.url)?.let(WebUrlPolicy::host)
            val decided = java.util.concurrent.atomic.AtomicBoolean(false)
            fun finish(host: String?, state: LoginState) {
                if (!decided.compareAndSet(false, true)) return
                if (host != null && state != LoginState.SignedOut) onDone(host)
                end()
            }
            LoginProbe.probe(tab) { host, state -> finish(host, state) }
            main.postDelayed({ finish(fallback, LoginState.Unknown) }, CONFIRM_WAIT_MS)
        }
        context.startActivity(WebTakeoverPage.intent(context))
        return true
    }

    /**
     * End this takeover: Close the interface, return the view to the backend host (delete tags when logging in on the settings page). Returns the number of operations and page titles during takeover;
     * No takeover is null in progress. [loggedIn] (User has returned it) After putting the view back and glancing at the page, you can see that you are logged in, so you can record it in [[registry]. Any thread is adjustable.
     */
    fun end(loggedIn: Boolean = false, registry: SiteRegistry? = null, tab: WebTab? = null): HandoverActivity? {
        val s = _session.value ?: return null
        // [tab] If given, only the takeover of this tag ends (other tasks remain unchanged during parallel); Each session only ends once
        if (tab != null && s.tab !== tab) return null
        if (!_session.compareAndSet(s, null)) return null
        main.post {
            restore(s)
            if (loggedIn && registry != null) LoginProbe.probe(s.tab) { host, state ->
                if (state == LoginState.SignedIn) registry.markLoggedIn(host)
                else android.util.Log.i("UltronProWebHandover", "takeover on $host handed back; sign-in not confirmed ($state), not recorded")
            }
        }
        return HandoverActivity(s.inputs, s.title?.takeIf { it.isNotBlank() }, s.url?.takeIf { it.isNotBlank() })
    }

    /** Return the view to the backend host; Destroy without a host (login from the settings page). */
    internal fun restore(s: Session) {
        if (s.tab.destroyed) return
        val home = s.home
        if (home == null) {
            s.tab.destroy()
            return
        }
        // If the tag crashes or the host is closed (task completed): do not re-hang, leave it to the tag pool to clean up
        if (s.tab.crashed || home.closed) {
            (s.tab.view.parent as? android.view.ViewGroup)?.removeView(s.tab.view)
            return
        }
        home.attach(s.tab)
    }
}
