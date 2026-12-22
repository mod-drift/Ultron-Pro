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

// Run assembly: connect mobile phones, prepare mobile phone ports, lock screens
internal suspend fun TaskRun.assemblePhone(a: RunAssembly): RunPhone {
    var watcher by a::watcher
    var afterTask by a::afterTask
    var accessGuard by a::accessGuard
    val appAccess = (service.application as UltronProApp).appAccess
    val metrics = phoneRuntime.mainScreenMetrics()
    // The rhythms that are operated in App (sets the › cell phone operation › operational rhythm, uncovered KK1KT follows the entire world; assesses, authentics accept the hooks over,
    // No application coverage when a hook is slotted - evaluation is required to determine)
    val hooked = env.evalHooks.operatingPace
    val pace = AppPacePlan(hooked ?: FeatureFlags.get(service).operatingPace(), if (hooked == null) FeatureFlags.get(service).appPaceOverrides() else emptyMap())
    // Whether the assistant is connected; used as a link before not getting on the phone (web, sandbox steps do not look at it)
    val shellUp = MutableStateFlow(true)
    val states = DeviceStateWatcher(service) { id -> phone?.shell?.topTaskId(id) ?: -1 }.also { watcher = it }

    val phoneScreen = LazyPhoneScreen(metrics.widthPixels, metrics.heightPixels,
        listApps = { withContext(Dispatchers.IO) { launchableApps(service.packageManager, service.packageName) } },
        // The other user, App, asked the in-house assistant: the assistant was connected, not for him
        appCopies = {
            phoneServices.hub.shell.value?.let { s ->
                withContext(Dispatchers.IO) { runCatching { AppCopyReader.read(s, launchableApps(service.packageManager, service.packageName)) }.getOrNull() }
            }.orEmpty()
        },
        // The audio, pictures and video sharing files are always handed over to AndroidScreen, which is directly shared here and is not available for the search
        canShareAudio = true,
        canShareImage = true,
        canShareVideo = true,
        calendarBulkWriter = { events ->
            withContext(Dispatchers.IO) { CalendarBulkWriter.insert(service, events) }
        },
        // Volume, media keys to system audio service: effective whole machine, without opening App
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
 * Take a mobile phone seat before picking up the phone for the first time (the seat will be reserved until the end of the task and will be released by [TaskCenter] at the end).
 * The first one, "Wait for the conversation" to be finished, and then the one before the first one, before you take it back.
 * If you wait, it may be sent out after you get it (first come, first wait, and seat reservation), so only put it back when the status is still the same as the one you sent.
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
    // Canceled, suspended and not released: end or suspend self-discharge
    if (waiting != null && runState._state.value == waiting) publish(before)
}

/** Connect the phone: Connect the built-in assistant, wait for accessibility, and prepare the virtual screen (built until the first launch_app); if anything is missing, phone_unavailable will be reported. */
internal suspend fun TaskRun.connectPhone(a: RunAssembly, appAccess: com.wangzan101.ultronpro.settings.AppAccessStore, metrics: DisplayMetrics, pace: AppPacePlan, shellUp: MutableStateFlow<Boolean>, states: DeviceStateWatcher): AndroidScreen {
    var connection by a::connection
    var mute by a::mute
    var shellDeath by a::shellDeath
    var shellBinder by a::shellBinder
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    // The version requires mobile phone operations only; the old system can still talk, use web pages and sandboxes, and should not be directed to pairing unsupported assistants.
    if (Build.VERSION.SDK_INT < Prerequisites.MIN_SDK) throw PhoneUnavailable(TaskService.TOO_OLD)
    takePhoneSeat()
    val conn = connection ?: phoneServices.sharedShell.acquire().also { connection = it }
    val shell = withTimeoutOrNull(SHELL_WAIT_MS) { conn.shell.filterNotNull().first() }
        ?: run {
            phoneServices.setupPrompt.request(conversationId, runState.runId.value)
            // The only help that was ordered by USB stopped: they were supposed to run the order again, and they didn't let anyone go to the wireless debugging
            throw PhoneUnavailable(
                when (phoneServices.shellControl.restart) {
                    HelperRestart.UsbCommand, HelperRestart.LocalPort -> NO_PHONE_HELPER_USB
                    HelperRestart.Shizuku -> NO_PHONE_HELPER_SHIZUKU
                    HelperRestart.Wireless, HelperRestart.None -> NO_PHONE_HELPER
                },
            )
        }
    // The service card was "open but not running" and was being automatically restarted for a while, fixed and then done, and dropped the usual reporting of errors
    val a11y = AccessibilityRepair.awaitService(ScreenAccessibility.instance, phoneServices.recovery.accessibilityRepair.phase, A11Y_WAIT_MS)
        ?: throw PhoneUnavailable(StatusCopy.accessibilityUnavailable(phoneServices.recovery.accessibility.value.enabled))
    recovery.beginRun(shell, key)
    // Only a mobile phone mission follows the life of shell: no, no, no, no, no, no, no, no, no, no, no, no, no, no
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
            // The shell cannot build a second screen: this task is in the back, and then the screens of the other tasks are released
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
    // The name in the register: the one in the other user, which is separate from the one that was originally; the job is still in use, asking for help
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
        // Models wait: the interface says "when another mission is run out of a App" (which is still working, not you) and then put it back
        awaitApp = { pkg, user, timeoutMs, free ->
            phoneRuntime.waitingForApp(ConfirmationNotifier.appLabel(service, pkg)) { service.awaitPackage(claimKey(pkg, user), key, timeoutMs, free) }
        },
        clipSaved = { original, ours -> recovery.saveClip(original, ours) },
        handedOver = { handoverRef?.handedOver == true },
        // Type a paragraph out; limit the slow-srowning of App (set like a human / overlay) play more slowly
        typing = { pkg -> pace.of(pkg).typing() },
        // It's quiet before startup, and it's quiet for seconds; it's rejected and it's back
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

    // Move back to the window behind the virtual screen, Agent, and read it later
    internal suspend fun TaskRun.moveTask(taskId: Int, to: Int): Boolean {
        val p = phone ?: return false
        val moved = withContext(Dispatchers.IO) { runCatching { p.shell.moveTask(taskId, to) }.getOrDefault(false) }
        if (moved && to == p.display.current?.displayId) p.screen.awaitContent()
        return moved
    }
    // The App that was moved back was originally on the virtual screen, and the screen must have been built; there's nothing to move back without it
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
 * The sentence that failed to unlock the device pointed to "cell phone operation, twilight screen, unlocking locks." The automatic unlocking of the diversion has been suspended ([paused]: no sign of input, no sign of a computer entry)
 * The recovery method is replaced by a "possible error" position (the switch and the proof look normal, only to re-store the document)
 * The placeholder that falls is the first failure (unlock_failed / input_failed, etc.), attempt_blocked is only blocked every time thereafter.
 */
internal fun unlockFailureLine(paused: Boolean): String =
    tr(R.string.device_local_unlock_failed) + if (paused) " " + tr(R.string.device_local_unlock_paused) else ""

internal suspend fun TaskRun.assembleGate(ph: RunPhone): TaskGate {
    val shellUp = ph.shellUp
    val states = ph.states
    val app = service.application as UltronProApp
    // The "lightscreen and unlock" switch is a source (referred every time) and the channel mission has to recognize the person as bound.
    val unlockAuthorized = taskUnlockAuthorization(provenance.origin, channelPeer,
        unlockEnabled = { app.deviceAccess.settings.enabled }, channelUnlock = app.channels::unlockCheck)
    // The one on the machine, the one on the machine; the remote source, the one that failed, was not connected
    fun useLocalUnlock() = (provenance.origin == RunOrigin.Ui || provenance.origin == RunOrigin.Trigger) &&
        app.deviceAccess.settings.enabled
    var unlockWasLocal = false
    val taskGate = TaskGate(states.locked, shellUp,
        refreshLocked = states::refresh,
        // Nobody's waiting for it to go "go on," and this is suspended until the maximum
        resumeTimeoutMs = TaskGate.resumeTimeoutFor(provenance.attendance),
        unattendedUnlock = unlockAuthorized?.let { authorized ->
            {
                // The whole movement of the barrier-free, the guard's notice of departure is locked back; neither of them has the obligation to "lock back" or unlock it.
                // Accessibility services may be disconnected after a night out or automatically repaired: the same side waits for cell phones to be switched off, and the locks will not be unlocked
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
                        // The system may still complete the injected input after cancellation: change the resident warning and remind users to check the lock screen
                        service.notifyRelockFailed()
                        throw e
                    } catch (e: Exception) {
                        service.notifyRelockFailed()
                        throw e
                    }
                    // It's a real unlocking obligation; it's not locked, it's a dead guard
                    if (result.performedUnlock) service.noteTaskUnlock() else service.clearUnlockGuardIfSafe()
                    states.refresh()
                    Log.i(TAG, "${provenance.origin} unlock finished: ${result.status}")
                    result.status
                }
            }
        },
        // Locally authorized missions fail to kill when they are unlocked: turn to wait for the user to unlock them manually
        recoverUnlockFailure = { unlockAuthorized != null },
        onRecoveryFailure = { status -> service.notifyUnlockRecoveryNeeded(conversationId, status) },
        unlockFailureMessage = { status ->
            // Interface tasks are only diverted from one machine; timing tasks are diverted from the actual process; channels and computer missions are diverted from another remote location
            val local = provenance.origin == RunOrigin.Ui || unlockWasLocal
            val config = app.deviceAccess.settings.config.value
            when {
                // Keys rejected by the system: not on switch or on the basis of a certificate, the switch in the developer option by name of the manufacturer (space removed, no pause)
                status == DeviceAccess.KEYS_REFUSED -> unlockKeysRefusedMessage()
                else -> unlockFailureLine(paused = if (local) config.localBlocked else config.blocked)
            }
        },
        // Opens the "Class screen on virtual screen": the screen is unstoppable, only reads and writes on the screen, and understands the lock
        allowVirtualDisplayWhileLocked = {
            app.deviceAccess.settings.config.value.virtualDisplayWhileLocked
        },
    ) {
        moveBackTarget(ph)
    }
    gate = taskGate
    return taskGate
}
