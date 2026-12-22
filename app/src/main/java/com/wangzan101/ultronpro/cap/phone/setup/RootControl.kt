package com.wangzan101.ultronpro.cap.phone.setup

import android.content.Context
import com.wangzan101.ultronpro.core.device.shell.HelperHandoff
import com.wangzan101.ultronpro.core.device.shell.RootGrant
import com.wangzan101.ultronpro.core.device.shell.RootStart
import com.wangzan101.ultronpro.core.device.shell.SuAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 *Two authorizations when the phone has root capabilities. Detecting su only looks at file capabilities, does not execute su, and does not recognize the root implementation.
 * After the user explicitly authorizes it for the first time, the mobile assistant will automatically start as a shell via su, with no visible switch;
 * The root command is another independent switch, which is turned off by default. Refusal or non-response is followed only by explicit action by the user to re-request.
 */
class RootControl(context: Context, private val scope: CoroutineScope, private val changed: () -> Unit) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** [startRequested] only records whether the user has clicked on the assistant for authorization; true automatic startup also requires [startGrant] to be [RootGrant.Granted]. */
    data class State(
        val suPresent: Boolean = false,
        val startRequested: Boolean = false,
        val startGrant: RootGrant = RootGrant.Unknown,
        val commands: Boolean = false,
        val commandsGrant: RootGrant = RootGrant.Unknown,
    )

    private val _state = MutableStateFlow(
        State(
            suPresent = false,
            startRequested = prefs.getBoolean(KEY_START, false),
            startGrant = RootGrant.of(answer(KEY_START_ANSWER)),
            commands = prefs.getBoolean(KEY_COMMANDS, false),
            commandsGrant = RootGrant.of(answer(KEY_COMMANDS_ANSWER)),
        ),
    )
    val state: StateFlow<State> = _state.asStateFlow()

    /** Su presence or absence: Take a look at it on the spot when you use it for the first time (just the presence or absence of a few files), and then update it with [refresh]. */
    @Volatile private var suFound: Boolean? = null
    /** Each new authorization action invalidates the old request; after unpairing, a late su reply cannot turn automatic startup back on. */
    private val startRequest = AtomicInteger(0)
    private val commandsRequest = AtomicInteger(0)

    private fun suPresent(): Boolean = suFound ?: (RootShell.su() != null).also { found ->
        suFound = found
        _state.update { it.copy(suPresent = found) }
    }

    /** Find su again (when the App starts and the settings page is opened). Only files are detected here and root authorization will never be requested. */
    fun refresh() {
        scope.launch(Dispatchers.IO) {
            val before = suFound
            val found = RootShell.su() != null
            suFound = found
            _state.update { it.copy(suPresent = found) }
            if (before != null && before != found && _state.value.startRequested) changed()
        }
    }

    /** What the watchdog looks at: Root startup is Ready only if the user has requested it and su has confirmed the shell identity. */
    fun rootStart(): RootStart = RootStart.of(_state.value.startRequested, suPresent(), answer(KEY_START_ANSWER))

    /** The reply of su when the watchdog starts the assistant; null means the user will forget the last reply after explicitly retrying. */
    fun setStartAnswer(a: SuAnswer?) {
        if (a == null) prefs.edit().remove(KEY_START_ANSWER).apply()
        else prefs.edit().putString(KEY_START_ANSWER, a.name).apply()
        _state.update { it.copy(startGrant = RootGrant.of(a)) }
    }

    /** It is found that su is missing when starting the assistant through su or executing the command. */
    fun suGone() {
        if (suFound == false) return
        suFound = false
        _state.update { it.copy(suPresent = false) }
    }

    /**
     * User point "Autostart Cellular Assistant" or a failed retest: this is the only entry point for first and second requests for su.
     * Repeated clicks when authorized or being asked will not do anything; rejection, no reply, and incorrect identity will be left in the settings.
     */
    fun requestStart() {
        val current = _state.value
        if (current.startGrant == RootGrant.Granted || current.startGrant == RootGrant.Pending) return
        val request = startRequest.incrementAndGet()
        prefs.edit().putBoolean(KEY_START, true).remove(KEY_START_ANSWER).apply()
        _state.update { it.copy(startRequested = true, startGrant = RootGrant.Pending) }
        scope.launch {
            val a = withContext(Dispatchers.IO) { RootShell.ask(HelperHandoff.SHELL_UID, ASK_TIMEOUT_MS) }
            if (request != startRequest.get()) return@launch
            if (a == null) {
                // su disappears during authorization: it cannot stay in Pending, otherwise su will not be able to click authorization again after it is restored.
                setStartAnswer(null)
                suGone()
            } else setStartAnswer(a)
            changed()
        }
    }

    /** Unpairing will stop the phone operation: clear the automatic start request to prevent the watchdog from bringing the assistant back again. */
    fun turnOffStart() {
        startRequest.incrementAndGet()
        prefs.edit().putBoolean(KEY_START, false).remove(KEY_START_ANSWER).apply()
        _state.update { it.copy(startRequested = false, startGrant = RootGrant.Unknown) }
    }

    /** Agent can use the root tool: the user has opened it, su has promised, and su is still there. */
    fun commandsAllowed(): Boolean = _state.value.commands && answer(KEY_COMMANDS_ANSWER) == SuAnswer.Granted && suPresent()

    /** Opens or closes "Applications to ULTRON-PRO to execute root commands". Opens once with root and only when su is asked. */
    fun setCommands(on: Boolean) {
        if (!on) {
            commandsRequest.incrementAndGet()
            prefs.edit().putBoolean(KEY_COMMANDS, false).apply()
            _state.update { it.copy(commands = false, commandsGrant = RootGrant.Unknown) }
            return
        }
        if (_state.value.commandsGrant == RootGrant.Pending) return
        val request = commandsRequest.incrementAndGet()
        _state.update { it.copy(commandsGrant = RootGrant.Pending) }
        scope.launch {
            val a = withContext(Dispatchers.IO) { RootShell.ask(0, ASK_TIMEOUT_MS) }
            if (request != commandsRequest.get()) return@launch
            if (a == null) suGone()
            val ok = a == SuAnswer.Granted
            prefs.edit().putBoolean(KEY_COMMANDS, ok).putString(KEY_COMMANDS_ANSWER, a?.name).apply()
            _state.update { it.copy(commands = ok, commandsGrant = RootGrant.of(a)) }
        }
    }

    /** su refused when executing root command: turn off this item and note it down (ask again next time you open it). */
    fun commandsDenied(a: SuAnswer) {
        commandsRequest.incrementAndGet()
        prefs.edit().putBoolean(KEY_COMMANDS, false).putString(KEY_COMMANDS_ANSWER, a.name).apply()
        _state.update { it.copy(commands = false, commandsGrant = RootGrant.of(a)) }
    }

    private fun answer(key: String): SuAnswer? = prefs.getString(key, null)?.let { n -> SuAnswer.entries.firstOrNull { it.name == n } }

    private companion object {
        const val PREFS = "root"
        const val KEY_START = "start"
        const val KEY_START_ANSWER = "startAnswer"
        const val KEY_COMMANDS = "commands"
        const val KEY_COMMANDS_ANSWER = "commandsAnswer"
        /** When the user explicitly requests authorization, wait for the system authorization box to give time to see it clearly and click on it. */
        const val ASK_TIMEOUT_MS = 60_000L
    }
}
