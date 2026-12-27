package com.wangzan101.ultronpro.assistant

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.assistant.ui.AssistantPanel
import com.wangzan101.ultronpro.cap.phone.a11y.OverlayOwners
import com.wangzan101.ultronpro.cap.phone.a11y.applyShareChoice
import com.wangzan101.ultronpro.capsule.CapsuleTalk
import com.wangzan101.ultronpro.capsule.CapsuleVoice
import com.wangzan101.ultronpro.capsule.handIn
import com.wangzan101.ultronpro.chat.ui.screenThumbnail
import com.wangzan101.ultronpro.core.screen.user.CapturedScreen
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.voice.HoldToTalk
import com.wangzan101.ultronpro.voice.SpeechFailure
import com.wangzan101.ultronpro.voice.ui.VoiceCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The current appearance in the panel (Compose state, only changed in the main thread). */
internal class AssistantUi {
    /** This screen is captured and organized; No screenshot (front end is ULTRON-PRO, app not recognized) is null. */
    class Screen(val shot: CapturedScreen, val thumb: ImageBitmap?)

    var draft by mutableStateOf("")
    /** Still waiting for the system to submit the interface structure and screenshots, or organizing them. */
    var collecting by mutableStateOf(false)
    var screen by mutableStateOf<Screen?>(null)
    /** The user clicked "Do not attach this screen." */
    var attach by mutableStateOf(true)
    /** On this screen, apps are on the banlist list: package name and name, waiting for users to clear the screen for approval. */
    var shareBlocked by mutableStateOf<Pair<String, String>?>(null)
    /** A prompt on the panel (not clearly heard, voice ......); [noteOpensULTRON-PRO] When clicked, it opened ULTRON-PRO. */
    var note by mutableStateOf<String?>(null)
    var noteOpensUltronPro by mutableStateOf(false)

    fun reset(collecting: Boolean) {
        draft = ""
        this.collecting = collecting
        screen = null
        attach = true
        shareBlocked = null
        note = null
        noteOpensUltronPro = false
    }
}

/**
 * ULTRON-PRO is the default digital assistant when the user long-presses the power button / home screen button and slids up from the bottom corner of the screen to bring it up: the system draws a small panel in the assistant's window
 * (Do not "display it on top of other apps," nor rely on floating capsules), accept the frontend interface structure and screenshots handed over by the system and organize them into "this screen" ([AssistScreen]),
 * The user says a sentence (hold speech, tap dictation, and use the same set of [[CapsuleTalk]) or type to send to ULTRON-PRO: the same path as double-tapping the capsule to send the screen ([handIn]).
 * After sending out, the panel is closed, and answers are read in the capsule card and dialogue.
 */
class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    private val app get() = context.applicationContext as UltronProApp
    private val owners = OverlayOwners()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val ui = AssistantUi()
    internal val talk by lazy { CapsuleTalk(context, { app.voice }, scope, ::spoken) }
    /** This time, I clicked to start dictation (after speaking, the words entered the input box); Press and hold the speak, release directly. */
    private var tapMode = false

    /** This time, when he called out, the system handed over something; [round] Each time you call out, add one; the result of the previous late call does not count. */
    private var round = 0
    private val states = ArrayList<AssistState>()
    private var expected = -1
    private var screenshot: Bitmap? = null
    private var screenshotArrived = false
    private var wantsAssist = false
    private var wantsScreenshot = false
    private var waiting: Job? = null
    private var building: Deferred<Unit>? = null

    override fun onCreate() {
        super.onCreate()
        owners.start()
        // Content is assigned according to the system bar and input method (see imePadding in the panel)
        window?.window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    override fun onCreateContentView(): View = ComposeView(AppLanguage.wrap(context)).apply {
        setViewTreeLifecycleOwner(owners)
        setViewTreeSavedStateRegistryOwner(owners)
        setViewTreeViewModelStoreOwner(owners)
        setContent {
            UltronProTheme {
                AssistantPanel(
                    ui, talk,
                    onSend = { send(null) },
                    onDismiss = ::hide,
                    onMicTap = ::micTap,
                    onHoldStart = { begin(byTouch = true) },
                    onHoldEnd = { talk.finish(CapsuleVoice.Drop.Send) },
                    onShareChoice = ::allowShare,
                    onOpenUltronPro = ::openUltronPro,
                )
            }
        }
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        round++
        states.clear()
        expected = -1
        screenshot = null
        screenshotArrived = false
        building = null
        wantsAssist = showFlags and SHOW_WITH_ASSIST != 0
        wantsScreenshot = showFlags and SHOW_WITH_SCREENSHOT != 0
        ui.reset(collecting = wantsAssist || wantsScreenshot)
        waiting?.cancel()
        // The system didn't hand over everything (users disabled "Use text on screen" in the system, etc.), nor did they keep waiting
        if (ui.collecting) waiting = scope.launch {
            delay(WAIT_MS)
            build()
        }
    }

    override fun onHandleAssist(state: AssistState) {
        states += state
        expected = state.count
        collected()
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        this.screenshot = screenshot
        screenshotArrived = true
        collected()
    }

    private fun collected() {
        val assistDone = !wantsAssist || (expected >= 0 && states.size >= expected)
        val shotDone = !wantsScreenshot || screenshotArrived
        if (assistDone && shotDone) build()
    }

    /** Organize the submitted items into this screen (in the background), then put them into the panel. Organize it once. */
    private fun build() {
        if (building != null || !ui.collecting) return
        waiting?.cancel()
        val r = round
        val st = states.toList()
        val bmp = screenshot
        building = scope.async {
            val shot = runCatching { AssistScreen.build(context, st, bmp) }
                .onFailure { UltronProLog.w(TAG, "could not read the screen", it) }.getOrNull()
            if (r != round) return@async
            ui.collecting = false
            shot ?: return@async
            val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
            ui.screen = AssistantUi.Screen(shot, thumb)
            val access = app.appAccess.current()
            shot.sourcePackages.firstOrNull { !access.canShare(it) }?.let { pkg ->
                ui.shareBlocked = pkg to (shot.screen.appLabel ?: pkg)
            }
        }
    }

    /** On the panel, "Screen sharing only" and "Remove from banlist" are the same choices as the one popping up during capsule screenshots. */
    private fun allowShare(choice: Int) {
        val (pkg, _) = ui.shareBlocked ?: return
        if (runCatching { applyShareChoice(choice, pkg, app.appAccess) }.getOrDefault(false)) ui.shareBlocked = null
    }

    /**
     * Release: Wait until this screen is tidied up (while still waiting for the system, use the already arrived one), then attach it after it is released; No text, no screen, no posting.
     * Keep the panel during teaching (hint provided by [handIn].
     */
    private fun send(spoken: String?) {
        val words = (spoken ?: ui.draft).trim()
        scope.launch {
            if (ui.collecting) build()
            building?.await()
            val shot = ui.screen?.shot?.takeIf { ui.attach && ui.shareBlocked == null }
            if (words.isEmpty() && shot == null) return@launch
            val label = words.ifEmpty { tr(R.string.assistant_this_screen) }
            val ok = app.capsule.handIn(shot, words) { kind ->
                Toast.makeText(context, CapsuleVoice.sent(kind, label), Toast.LENGTH_SHORT).show()
            }
            if (ok) {
                ui.draft = ""
                hide()
            }
        }
    }

    private fun micTap() {
        if (talk.active && !talk.released) {
            talk.finish(CapsuleVoice.Drop.Edit)
            return
        }
        begin(byTouch = false)
        tapMode = true
    }

    private fun begin(byTouch: Boolean) {
        tapMode = false
        ui.note = null
        when (talk.begin("", byTouch)) {
            CapsuleTalk.Begin.Started -> Unit
            CapsuleTalk.Begin.NoPermission -> note(tr(R.string.capsule_voice_need_mic), opensUltronPro = true)
            is CapsuleTalk.Begin.Unavailable -> note(tr(R.string.capsule_voice_not_ready), opensUltronPro = true)
        }
    }

    /** After speaking: tap the dictation text into the input box, hold and send it directly; If you don't hear clearly or make an error, say a message on the panel (the same way as the capsule). */
    private fun spoken(drop: CapsuleVoice.Drop, state: HoldToTalk.State) {
        val tapped = tapMode
        tapMode = false
        when (state) {
            is HoldToTalk.State.Done -> {
                val text = HoldToTalk.join(ui.draft.trim(), state.text)
                if (tapped || drop == CapsuleVoice.Drop.Edit) ui.draft = text else send(text)
            }
            is HoldToTalk.State.Problem -> when (val why = state.why) {
                null -> note(VoiceCopy.NO_MATCH, opensUltronPro = false)
                SpeechFailure.NoPermission -> note(tr(R.string.capsule_voice_need_mic), opensUltronPro = true)
                is SpeechFailure.ServiceNoPermission -> note(tr(R.string.capsule_voice_service_need_mic), opensUltronPro = true)
                is SpeechFailure.Unavailable -> note(tr(R.string.capsule_voice_not_ready), opensUltronPro = true)
                else -> note(VoiceCopy.failure(why), opensUltronPro = false)
            }
            else -> Unit
        }
    }

    private fun note(text: String, opensUltronPro: Boolean) {
        ui.note = text
        ui.noteOpensUltronPro = opensUltronPro
    }

    /** Open ULTRON-PRO (recording permissions and voice settings are handled there), and the panel is closed. */
    private fun openUltronPro() {
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        hide()
    }

    override fun onHide() {
        talk.abort()
        waiting?.cancel()
        super.onHide()
    }

    override fun onDestroy() {
        talk.abort()
        scope.cancel()
        owners.destroy()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "UltronProAssistant"
        /** Waiting for the system to submit the interface structure and screenshots would take at most this time. */
        const val WAIT_MS = 2_500L
    }
}
