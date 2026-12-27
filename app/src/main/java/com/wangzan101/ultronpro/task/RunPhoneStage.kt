package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.device.DeviceAccess
import com.wangzan101.ultronpro.core.cap.phone.AppPacePlan
import com.wangzan101.ultronpro.core.device.shell.AccessibilityRepair
import com.wangzan101.ultronpro.core.device.shell.HelperRestart
import com.wangzan101.ultronpro.settings.ui.StatusCopy
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import android.util.DisplayMetrics
import android.os.RemoteException
import android.util.Log
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen
import com.wangzan101.ultronpro.cap.phone.a11y.AppCopyReader
import com.wangzan101.ultronpro.cap.phone.a11y.CalendarBulkWriter
import com.wangzan101.ultronpro.cap.phone.a11y.LazyPhoneScreen
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.cap.phone.a11y.PhoneUnavailable
import com.wangzan101.ultronpro.cap.phone.a11y.launchableApps
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.device.access.AppAccessDenied
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.safety.gate.TargetAppRestoreFailed
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.cap.phone.display.AgentDisplay
import com.wangzan101.ultronpro.cap.phone.display.LazyAgentDisplay
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.Prerequisites
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.ultronpro.core.cap.web.WEB
import com.wangzan101.ultronpro.task.TaskRun.Companion.SHELL_WAIT_MS
import com.wangzan101.ultronpro.task.TaskRun.Companion.DISPLAY_RETRY_MS
import com.wangzan101.ultronpro.task.TaskRun.Companion.WAITING_DISPLAY
import com.wangzan101.ultronpro.task.TaskRun.Companion.A11Y_WAIT_MS
import com.wangzan101.ultronpro.task.TaskRun.Companion.NO_PHONE_HELPER
import com.wangzan101.ultronpro.task.TaskRun.Companion.NO_PHONE_HELPER_USB
import com.wangzan101.ultronpro.task.TaskRun.Companion.NO_PHONE_HELPER_SHIZUKU
import com.wangzan101.ultronpro.task.TaskRun.Companion.TAG

// Run the assembly: connect the mobile phone, prepare the mobile phone port, and lock the screen level
internal suspend fun TaskRun.assemblePhone(a: RunAssembly): RunPhone {
    var watcher by a::watcher
    var afterTask by a::afterTask
    var accessGuard by a::accessGuard
    val appAccess = (service.application as UltronProApp).appAccess
    val metrics = phoneRuntime.mainScreenMetrics()
    // The rhythm of operation in the App (Settings › Mobile Operation › Operation Rhythm), apps that are not covered follow the overall situation; evaluation and real machine acceptance are covered by hooks.
    // When the hook is set to a gear, pressing the application coverage does not participate - the evaluation requires confirmation)
    val hooked = env.evalHooks.operatingPace
    val pace = AppPacePlan(hooked ?: FeatureFlags.get(service).operatingPace(), if (hooked == null) FeatureFlags.get(service).appPaceOverrides() else emptyMap())
    // Whether the assistant is connected; it is considered connected until it is connected to the phone (do not look at it in the web page and sandbox steps)
    val shellUp = MutableStateFlow(true)
    val states = DeviceStateWatcher(service) { id -> phone?.shell?.topTaskId(id) ?: -1 }.also { watcher = it }

    val phoneScreen = LazyPhoneScreen(metrics.widthPixels, metrics.heightPixels,
        listApps = { withContext(Dispatchers.IO) { launchableApps(service.packageManager, service.packageName) } },
        // Another user's App needs to ask the built-in assistant: the assistant will only ask if it is already connected, and will not be connected for it.
        appCopies = {
            phoneServices.hub.shell.value?.let { s ->
                withContext(Dispatchers.IO) { runCatching { AppCopyReader.read(s, launchableApps(service.packageManager, service.packageName)) }.getOrNull() }
            }.orEmpty()
        },
        // Shared files of audio, pictures, and videos will always be handed over to AndroidScreen (see connectPhone). You can directly report the sharing here without checking the ability to connect the phone.
        canShareAudio = true,
        canShareImage = true,
        canShareVideo = true,
        calendarBulkWriter = { events ->
            withContext(Dispatchers.IO) { CalendarBulkWriter.insert(service, events) }
        },
        // The volume and media keys are handed over to the system audio service: it takes effect on the whole machine without opening the app first.
        deviceKey = com.wangzan101.ultronpro.cap.phone.DeviceKeys(service)::press,
    ) { connectPhone(a, appAccess, metrics, pace, shellUp, states) }
    val accessedPhone = com.wangzan101.ultronpro.core.screen.uistate.AppAccessScreenPort(
        phoneScreen, appAccess,
        packages = { phone?.screen?.accessPackages().orEmpty() },
        protectedUi = { appAccess.sensitiveUi }, ownPackage = service.packageName,
        windowToken = { ScreenAccessibility.windowGeneration() },
    ).also { accessGuard = it }
    afterTask = phoneScreen.afterTask
    return RunPhone(appAccess, metrics, pace, shellUp, states, phoneScreen, accessedPhone)
}

/**
 * Take a mobile phone seat before picking up the phone for the first time (the seat will be kept until the end of the task, and will be released at the end of [TaskCenter]).
 * When there is no seat, stop at "Waiting for "conversation" to use up the phone", click to jump to the conversation occupying the first seat; after taking it, put back the sentence before "waiting".
 * If you wait, you may not send it out until after you get it (first come, first wait, and grab a seat), so you only put it back when the status is still the sentence you sent.
 */
private suspend fun TaskRun.takePhoneSeat() {
    val before = runState._state.value
    var waiting: TaskState? = null
    service.center.seats.take(key) { holders ->
        val holderConv = holders.firstOrNull()?.let { service.center.byKey(it) }?.conversationId
        val title = holderConv?.let { ConversationStore.shared(service).title(it) }
        val held = TaskState.Held(GateReason.waitingSeat(seatWaitCopy(title), holderConv))
        waiting = held
        publish(held)
    }
    // Will not be put back when interrupted by cancellation or pause: ending or pausing will send status
    if (waiting != null && runState._state.value == waiting) publish(before)
}

/** Connect the phone: Connect the built-in assistant, wait for accessibility, and prepare the virtual screen (built until the first launch_app); if anything is missing, it will report phone_unavailable. */
internal suspend fun TaskRun.connectPhone(a: RunAssembly, appAccess: com.wangzan101.ultronpro.settings.AppAccessStore, metrics: DisplayMetrics, pace: AppPacePlan, shellUp: MutableStateFlow<Boolean>, states: DeviceStateWatcher): AndroidScreen {
    var connection by a::connection
    var mute by a::mute
    var shellDeath by a::shellDeath
    var shellBinder by a::shellBinder
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    // The version requirement is for mobile operation only; old systems can still chat, use web pages and sandboxes, and should not be directed to pair with unsupported assistants.
    if (Build.VERSION.SDK_INT < Prerequisites.MIN_SDK) throw PhoneUnavailable(TaskService.TOO_OLD)
    takePhoneSeat()
    val conn = connection ?: phoneServices.sharedShell.acquire().also { connection = it }
    val shell = withTimeoutOrNull(SHELL_WAIT_MS) { conn.shell.filterNotNull().first() }
        ?: run {
            phoneServices.setupPrompt.request(conversationId, runState.runId.value)
            // The assistant that was started using only USB commands stopped: tell the truth and run the command again, and prevent people from looking for wireless debugging
            throw PhoneUnavailable(
                when (phoneServices.shellControl.restart) {
                    HelperRestart.UsbCommand, HelperRestart.LocalPort -> NO_PHONE_HELPER_USB
                    HelperRestart.Shizuku -> NO_PHONE_HELPER_SHIZUKU
                    HelperRestart.Wireless, HelperRestart.None -> NO_PHONE_HELPER
                },
            )
        }
    // The service is stuck at "open but not running" and is automatically restarting. Wait for a while, fix it and continue working on it. Give up and report the error as usual.
    val a11y = AccessibilityRepair.awaitService(ScreenAccessibility.instance, phoneServices.recovery.accessibilityRepair.phase, A11Y_WAIT_MS)
        ?: throw PhoneUnavailable(StatusCopy.accessibilityUnavailable(phoneServices.recovery.accessibility.value.enabled))
    recovery.beginRun(shell, key)
    // Only the tasks of using the mobile phone will depend on the life and death of the shell: the shell is gone, and the virtual screen is gone together with the App on it.
    shellDeath = IBinder.DeathRecipient {
        shellDied = true
        val running = loop
        if (running != null) running.cancel() else job?.cancel()
    }.also { shell.asBinder().linkToDeath(it, 0) }
    shellBinder = shell.asBinder()
    side.launch { conn.shell.map { it != null }.collect { shellUp.value = it } }
    val agentDisplay = LazyAgentDisplay(metrics.widthPixels, metrics.heightPixels, sizeOf = { it.width to it.height }) {
        suspend fun create() = resources.acquire(Dispatchers.IO, AgentDisplay::release) { AgentDisplay(shell, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, service.getSystemService(DisplayManager::class.java)) }
        try {
            create()
        } catch (e: Exception) {
            if (e is CancellationException || e !is IllegalStateException && e !is RemoteException) throw e
            if (!service.otherRunHasDisplay(this@connectPhone)) throw e
            // The shell cannot build a second screen: this task is queued at the back, wait until all the screens for other tasks are released before building it again
            publish(TaskState.Held(GateReason.queued(WAITING_DISPLAY)))
            while (service.otherRunHasDisplay(this@connectPhone)) delay(DISPLAY_RETRY_MS)
            create()
        }.also { d ->
            activePhoneDisplay = d
            runState._displayId.value = d.displayId
            runState._pipInput.value = PipInputImpl(
                shell,
                d,
                manualControl,
                ::beginScreenControl,
                ::continueAfterPipControl,
                ::releaseScreenControl,
                { pipTargetReady(d.displayId) },
            )
            side.launch {
                combine(d.frames, runState._appShown.flow) { frame, shown -> frame to shown }.collect { (frame, shown) ->
                    if (dispatcher?.surface != WEB) {
                        val allowed = frame.takeIf { a.previewAllowed() }
                        if (dispatcher?.surface != WEB) {
                            runState._frames.value = allowed
                            runState._phoneFrames.value = allowed.takeIf { shown }
                        }
                    }
                }
            }
            side.launch {
                appAccess.state.collect {
                    if (dispatcher?.surface != WEB && !a.previewAllowed()) {
                        runState._frames.value = null
                        runState._phoneFrames.value = null
                    }
                }
            }
        }
    }
    val audio = recovery.audioMute(shell, key).also { mute = it }
    val muter = phoneRuntime.appMuter(shell, audio)
    // Occupy the name in the registration: the share in another user is occupied separately, and the original share is not blocking each other; if the occupied task still uses it, ask the built-in assistant
    fun claimKey(pkg: String, user: Int?) = if (user == null) pkg else "$pkg@$user"
    fun stillUsed(pkg: String, user: Int?): () -> Boolean = {
        runCatching { if (user == null) shell.displayOfPackage(pkg) else shell.displayOfPackageInUser(pkg, user) }.getOrDefault(-1) >= 0
    }
    val screen = AndroidScreen(
        a11y, shell, agentDisplay, { recovery.markClipHeld(it) },
        clipLock = service.clipLock, checkOtherTasks = true,
        reserve = { pkg -> service.reservePackage(pkg, key, stillUsed(pkg, null)) },
        reserveCopy = { pkg, user -> service.reservePackage(claimKey(pkg, user), key, stillUsed(pkg, user)) },
        appFree = { pkg, user -> service.packageFree(claimKey(pkg, user), key, stillUsed(pkg, user)) },
        // The model needs to wait: When waiting, the interface says "Waiting for another task to finish using an app" (it is still working, it does not need you to deal with it), and after waiting, put back the original sentence
        awaitApp = { pkg, user, timeoutMs, free ->
            phoneRuntime.waitingForApp(ConfirmationNotifier.appLabel(service, pkg)) { service.awaitPackage(claimKey(pkg, user), key, timeoutMs, free) }
        },
        clipSaved = { original, ours -> recovery.saveClip(original, ours) },
        handedOver = { handoverRef?.handedOver == true },
        // Type one paragraph at a time; Apps that limit browsing speed (like People/Overlay in settings) will type more slowly.
        typing = { pkg -> pace.of(pkg).typing() },
        // Quiet before starting, and there will be no sound for the first few seconds; restore if startup is refused.
        onBeforeOpen = muter::beforeOpen,
        notOpened = muter::notOpened,
        appAccess = appAccess,
        shareAudioFile = { path -> phoneRuntime.shareWorkspaceAudio(path) },
        shareImageFile = { path -> shareWorkspaceImage(path) },
        shareVideoFile = { path -> shareWorkspaceVideo(path) },
    )
    val side0 = PhoneSide(shell, a11y, screen, agentDisplay, muter)
    phone = side0
    phoneRuntime.watchTarget(side0, states)
    return screen
}

    // After moving back to the virtual screen, wait for the window to appear, and the Agent will read the screen next.
    internal suspend fun TaskRun.moveTask(taskId: Int, to: Int): Boolean {
        val p = phone ?: return false
        val moved = withContext(Dispatchers.IO) { runCatching { p.shell.moveTask(taskId, to) }.getOrDefault(false) }
        if (moved && to == p.display.current?.displayId) p.screen.awaitContent()
        return moved
    }
    // The app to be moved back was originally on the virtual screen, and the screen must have been built; without a screen, there is nothing to move back.
    internal suspend fun TaskRun.moveBackToAgent(taskId: Int): Boolean {
        val id = phone?.display?.current?.displayId ?: return false
        return moveTask(taskId, id)
    }

internal suspend fun TaskRun.moveBackTarget(ph: RunPhone, fromMainOnly: Boolean = false): Boolean {
    val p = phone ?: return false
    val displayId = p.display.current?.displayId ?: return false
    val target = p.screen.target.value ?: return true
    return try {
        withContext(Dispatchers.IO) {
            restoreTargetApp(p.screen._target, p.shell, displayId, fromMainOnly, ::moveBackToAgent) { app ->
                try {
                    if (app.userId >= 0) ph.accessedPhone.openAppCopy(app.packageName, app.userId, cold = false)
                    else ph.accessedPhone.openApp(app.packageName, cold = false)
                } catch (e: AppAccessDenied) {
                    ActionResult.Failed(e.code)
                }
            }
        }
    } catch (_: DeadObjectException) {
        false
    } catch (_: RemoteException) {
        throw TargetAppRestoreFailed(target.packageName, "Couldn't check the current task for ${target.packageName}.")
    }
}

/**
 * The sentence shown to the user when unlocking fails points to "Phone Operations › Turn on the screen and unlock". The automatic unlocking of this branch has been suspended ([paused]: it was not unlocked after entering the credentials.
 * Add a recovery method when there is a "possible input error" placeholder) - the switch and credentials look normal, and they can only be restored by re-saving the credentials. Determine based on the stored placeholder, without looking at the status code:
 * The one that drops the placeholder is the first failure (unlock_failed / input_failed, etc.), and the attempt_blocked is only blocked every time after that.
 */
internal fun unlockFailureLine(paused: Boolean): String =
    tr(R.string.device_local_unlock_failed) + if (paused) " " + tr(R.string.device_local_unlock_paused) else ""

internal suspend fun TaskRun.assembleGate(ph: RunPhone): TaskGate {
    val shellUp = ph.shellUp
    val states = ph.states
    val app = service.application as UltronProApp
    // "Screen on and unlock" is a switch that controls all sources (the judgment is rechecked every time); the platform task also requires the platform to recognize the bound person.
    val unlockAuthorized = taskUnlockAuthorization(provenance.origin, channelPeer,
        unlockEnabled = { app.deviceAccess.settings.enabled }, channelUnlock = app.channels::unlockCheck)
    // The local task (interface/timing) uses the local placeholder; the remote source uses the remote placeholder, and one failure will not lead to each other.
    fun useLocalUnlock() = (provenance.origin == RunOrigin.Ui || provenance.origin == RunOrigin.Trigger) &&
        app.deviceAccess.settings.enabled
    var unlockWasLocal = false
    val taskGate = TaskGate(states.locked, shellUp,
        refreshLocked = states::refresh,
        // No one is waiting for it to click "Continue" to run. This pause can wait until the upper limit (see TaskGate.resumeTimeoutFor)
        resumeTimeoutMs = TaskGate.resumeTimeoutFor(provenance.attendance),
        unattendedUnlock = unlockAuthorized?.let { authorized ->
            {
                // The global action of locking back is unobstructed, and the notification of guarding is gone; if neither is present, the obligation to "lock back" will not be fulfilled and the unlock will not be performed.
                // After turning off the screen overnight, the accessibility service may be disconnecting and reconnecting or automatically repairing: the same bounded wait as when picking up the phone, and it will not unlock until it waits.
                if (AccessibilityRepair.awaitService(ScreenAccessibility.instance,
                        phoneServices.recovery.accessibilityRepair.phase, A11Y_WAIT_MS) == null) {
                    states.refresh()
                    "accessibility_unavailable"
                } else if (!service.startUnlockGuard()) {
                    states.refresh()
                    "notification_unavailable"
                } else {
                    unlockWasLocal = useLocalUnlock()
                    val result = try {
                        if (unlockWasLocal) app.deviceAccess.access.unlockLocal(authorized)
                        else app.deviceAccess.access.unlock(authorized)
                    } catch (e: CancellationException) {
                        // After cancellation, the system may still complete the injected input: change the permanent warning to remind the user to check the lock screen
                        service.notifyRelockFailed()
                        throw e
                    } catch (e: Exception) {
                        service.notifyRelockFailed()
                        throw e
                    }
                    // Only when it is really unlocked will the lockback obligation be mounted; if it is not locked (the user is using it), remove the newly mounted guard.
                    if (result.performedUnlock) service.noteTaskUnlock() else service.clearUnlockGuardIfSafe()
                    states.refresh()
                    Log.i(TAG, "${provenance.origin} unlock finished: ${result.status}")
                    result.status
                }
            }
        },
        // If the task of local authorization (authorization stored on the local machine) fails to be unlocked, it will not be killed: it will wait for the user to manually unlock it.
        recoverUnlockFailure = { unlockAuthorized != null },
        onRecoveryFailure = { status -> service.notifyUnlockRecoveryNeeded(conversationId, status) },
        unlockFailureMessage = { status ->
            // Interface tasks are only distributed locally; scheduled tasks are distributed according to the actual situation this time; channel and computer tasks are distributed remotely.
            val local = provenance.origin == RunOrigin.Ui || unlockWasLocal
            val config = app.deviceAccess.settings.config.value
            when {
                // The key is rejected by the system: it is not a matter of switches or credentials. Press the switch named by the manufacturer in the developer options (the placeholder has been removed and there is no pause)
                status == DeviceAccess.KEYS_REFUSED -> unlockKeysRefusedMessage()
                else -> unlockFailureLine(paused = if (local) config.localBlocked else config.blocked)
            }
        },
        // "Do it on the virtual screen when the screen is locked" is turned on: the lock screen does not block any sources, only reads and writes on the hidden virtual screen, and does not physically unlock it.
        allowVirtualDisplayWhileLocked = {
            app.deviceAccess.settings.config.value.virtualDisplayWhileLocked
        },
    ) {
        moveBackTarget(ph)
    }
    gate = taskGate
    return taskGate
}
