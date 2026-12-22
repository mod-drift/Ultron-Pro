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
 * Web page takeover: Move the **same** WebView from the background host to [WebTakeoverPage] on the home screen for user operation, and put it back after use.
 * Page state (one-time tokens in forms, scrolling, login processes) is retained as is. There can be at least one takeover in the process at the same time.
 *
 * Two usages:
 * - Task takeover ([show]): The buttons on the interface are handed over to the task service via [Session.onAction] (processed / I finished it myself / cancel the task / leave the return button first);
 * When handing back, [end] is called by the takeover state machine, the number of operations and page title during the takeover are obtained, and the view is returned to [Session.home].
 * - Set page login ([showLogin]): A new visible label is only "completed" ; a look at the page when it is completed and write it as already logged in without it.
 * When taking over and handing over the task, it must be clearly visible on the page that you have logged in ([LoginProbe]), otherwise it will not be remembered (the user may only process the verification code).
 */
object WebHandover {
    enum class Action { HandBack, FinishedMyself, Cancel, PutAside, Done }

    /**
     * A takeover. When [home] is null, there is no background host (settings page login), and the tag is destroyed when it ends. [reason] is null to set the page login mode.
     * [message] is a description for the user (bring it along with payment information).
     */
    class Session internal constructor(
        val tab: WebTab,
        val home: WebHost?,
        val reason: String?,
        val message: String?,
        val waitKey: Int,
        val onAction: (Action) -> Unit,
    ) {
        /** The number of times the user touches the page and presses keys in the takeover interface. */
        @Volatile var inputs: Int = 0
            internal set

        /** Take over the page address and title recorded at any time on the main thread of the interface: it may be on another thread at the end and the WebView cannot be read. */
        @Volatile var url: String? = null
            internal set
        @Volatile var title: String? = null
            internal set
        val loginMode: Boolean get() = reason == null
    }

    private val main = Handler(Looper.getMainLooper())
    /** Sets the limit for page returns after page entry point "completed". */
    private const val CONFIRM_WAIT_MS = 1_500L

    /** The web site login is on: the mission's web page is waiting for it to be closed. */
    val loginOpen: Boolean get() = _session.value?.loginMode == true
    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session.asStateFlow()

    /**
     * Task takeover: Open the takeover interface and move the label over. Returns false if there is already a takeover in progress, the label does not belong to [taskId], or it is no longer available.
     * [currentKey] gives the waiting number of the task at the moment: when the button is pressed, it has changed (this wait has passed) and it will not take action.
     */
    fun show(
        context: Context, tab: WebTab, home: WebHost, reason: String, message: String?, waitKey: Int, taskId: String,
        onAction: (Action) -> Unit,
        currentKey: (() -> Int?)? = null,
    ): Boolean {
        if (_session.value != null || tab.crashed || tab.destroyed || home.closed || tab.ownerTaskId != taskId) return false
        val guarded: (Action) -> Unit = { a ->
            val now = currentKey?.invoke()
            // Cancel the mission, and count it out every time you wait
            if (a != Action.Cancel && currentKey != null && now != waitKey) android.util.Log.i("UltronProWebHandover", "ignored $a for a past wait ($waitKey, now $now)")
            else onAction(a)
        }
        _session.value = Session(tab, home, reason, message, waitKey, guarded)
        context.startActivity(WebTakeoverPage.intent(context))
        return true
    }

    /** Sets the page " Opens the login " : Opens a visible tab on the main screen, login by the user, and ends with a " finish " call. */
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
            // Press the button on the main thread: the user says it's done and the page is not visible and not yet posted; read and turn off the tag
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
     * End this takeover: the interface is turned off and the view is returned to the background host (the label will be destroyed when logging in to the settings page). Returns the number of operations and page title during the takeover;
     * null if no takeover is in progress. When [loggedIn] (the user submitted it), put the view back and take a look at the page. You can see that you have logged in and then record it in [registry]. Any thread is adjustable.
     */
    fun end(loggedIn: Boolean = false, registry: SiteRegistry? = null, tab: WebTab? = null): HandoverActivity? {
        val s = _session.value ?: return null
        // If [tab] is given, only the takeover of this tag will be ended (other tasks will not move during parallel operation); only one time will be ended at the same time.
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

    /** The view is returned to the background host; if there is no host (settings page login), it will be destroyed. */
    internal fun restore(s: Session) {
        if (s.tab.destroyed) return
        val home = s.home
        if (home == null) {
            s.tab.destroy()
            return
        }
        // Label crashes or host closed (mission closed): not hang back, leave the label pool to clean
        if (s.tab.crashed || home.closed) {
            (s.tab.view.parent as? android.view.ViewGroup)?.removeView(s.tab.view)
            return
        }
        home.attach(s.tab)
    }
}
