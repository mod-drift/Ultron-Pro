package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.device.DeviceAccess
import android.app.Notification
import android.app.NotificationManager
import com.wangzan101.ultronpro.R
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import com.wangzan101.ultronpro.task.TaskService.Companion.ensureChannels
import com.wangzan101.ultronpro.task.TaskService.Companion.openApp
import com.wangzan101.ultronpro.task.TaskService.Companion.nextResultId
import com.wangzan101.ultronpro.task.TaskService.Companion.CHANNEL_ATTENTION
import com.wangzan101.ultronpro.task.TaskService.Companion.ID_RELOCK
import com.wangzan101.ultronpro.task.TaskService.Companion.RELOCK_IDLE_GRACE_MS
import com.wangzan101.ultronpro.task.TaskService.Companion.RELOCK_POLL_TRIES
import com.wangzan101.ultronpro.task.TaskService.Companion.RELOCK_POLL_MS
import com.wangzan101.ultronpro.task.TaskService.Companion.cancel

//Task service: unlocking during the task and re-locking after the end
/** A task-driven unlock is completed: take the home screen interaction count at this moment as the baseline, and hang up a permanent reminder (see [startUnlockGuard]). */
internal fun TaskService.noteTaskUnlock() = taskRelock.unlocked(
    com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility.mainInteractionCount())

/**
 * Called when the task is finished ([ignore] is the one being finished). There are other tasks occupying or waiting for the mobile phone seat (those who only chat do not need to wait); only after letting them go will the decision be made:
 * Locked → Closed; cannot be locked (accessibility is no longer available, or there is still one page left) → Warning; the user moved the home screen during the waiting period → wait for a period of free time before cutting;
 * Otherwise, it will be locked back through global action and polled to wait for system confirmation. If it is not confirmed twice, it will be replaced by a permanent warning.
 */
internal suspend fun TaskService.finishTaskRelock(ignore: TaskRun? = null) = relockMutex.withLock {
    val keyguard = getSystemService(android.app.KeyguardManager::class.java)
    fun count() = com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility.mainInteractionCount()
    fun runsRemain() = center.phoneUsers(ignore).isNotEmpty()
    fun accessibility() = com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility.instance.value
    fun decision() = taskRelock.decide(
        runsRemain = runsRemain(), locked = systemLockConfirmed(keyguard), interactions = count(),
        canLock = accessibility() != null && keeper.page.value == null,
    )
    var result = decision()
    if (result == TaskRelock.Decision.WAIT_IDLE) {
        val before = count()
        delay(RELOCK_IDLE_GRACE_MS)
        if (!taskRelock.acceptIdle(before, count())) { notifyRelockFailed(); return@withLock }
        result = decision()
    }
    when (result) {
        TaskRelock.Decision.NONE -> { clearUnlockGuardIfSafe(); return@withLock }
        TaskRelock.Decision.WAIT -> return@withLock
        TaskRelock.Decision.WARN, TaskRelock.Decision.WAIT_IDLE -> { notifyRelockFailed(); return@withLock }
        TaskRelock.Decision.LOCK -> Unit
    }
    repeat(2) {
        // A new mission has been launched in the gap of the retest, or the user has moved his cell phone: this time the lock is in the back and the decision is re-opened
        when (decision()) {
            TaskRelock.Decision.NONE -> { clearUnlockGuardIfSafe(); return@withLock }
            TaskRelock.Decision.WAIT -> return@withLock
            TaskRelock.Decision.WARN, TaskRelock.Decision.WAIT_IDLE -> { notifyRelockFailed(); return@withLock }
            TaskRelock.Decision.LOCK -> Unit
        }
        val accepted = accessibility()?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true
        if (accepted) repeat(RELOCK_POLL_TRIES) {
            if (systemLockConfirmed(keyguard)) {
                taskRelock.confirmed()
                clearUnlockGuardIfSafe()
                return@withLock
            }
            delay(RELOCK_POLL_MS)
        }
    }
    notifyRelockFailed()
}

/** Locked in the system sense: the lock screen is displayed; if there is a security lock, the device layer is also required to be locked. */
internal fun TaskService.systemLockConfirmed(keyguard: android.app.KeyguardManager): Boolean =
    keyguard.isKeyguardLocked && (!keyguard.isKeyguardSecure || keyguard.isDeviceLocked)

/**
 * Permanent reminder that hangs during unlocking: if the task is interrupted or the process is gone, it will remain in the notification bar to remind the user to check the lock screen.
 * When the notification cannot be sent (permissions and channels are closed), the lockback obligation cannot be established, and the caller will not unlock it accordingly.
 */
internal fun TaskService.startUnlockGuard(): Boolean {
    ensureChannels(this)
    val manager = getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(CHANNEL_ATTENTION) ?: return false
    if (!manager.areNotificationsEnabled() || channel.importance == NotificationManager.IMPORTANCE_NONE) return false
    return runCatching {
        manager.notify(ID_RELOCK, Notification.Builder(this, CHANNEL_ATTENTION).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.relock_guard_title))
            .setContentText(tr(R.string.relock_guard_body))
            .setStyle(Notification.BigTextStyle().bigText(tr(R.string.relock_guard_body)))
            .setContentIntent(openApp()).setOngoing(true).build())
        true
    }.getOrDefault(false)
}

/** Remove the permanent reminder when there is no pending lockback task; the task cannot be removed if it is still pending (solved by other tasks). */
internal fun TaskService.clearUnlockGuardIfSafe() {
    if (!taskRelock.hasPending()) runCatching { getSystemService(NotificationManager::class.java).cancel(ID_RELOCK) }
}

/** Lockback failed to confirm: the resident warning with the same number has been replaced before the user saw it. */
internal fun TaskService.notifyRelockFailed() {
    ensureChannels(this)
    runCatching {
        getSystemService(NotificationManager::class.java).notify(ID_RELOCK,
            Notification.Builder(this, CHANNEL_ATTENTION).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr(R.string.relock_failed_title))
                .setContentText(tr(R.string.relock_failed_body))
                .setStyle(Notification.BigTextStyle().bigText(tr(R.string.relock_failed_body)))
                .setContentIntent(openApp()).setOngoing(true).build())
    }
}

/** After unlocking fails, wait for the user to manually unlock: send a reminder that you can click back to the conversation ([status] is a status code without credentials). */
internal fun TaskService.notifyUnlockRecoveryNeeded(conversationId: String, status: String) {
    ensureChannels(this)
    val safeStatus = status.takeIf { it.matches(Regex("[a-z_]{1,50}")) }.orEmpty()
    val message = if (safeStatus == DeviceAccess.KEYS_REFUSED) unlockKeysRefusedMessage()
        else tr(R.string.unlock_recovery_body) + if (safeStatus.isBlank()) "" else " ($safeStatus)"
    runCatching {
        getSystemService(NotificationManager::class.java).notify(nextResultId(),
            Notification.Builder(this, CHANNEL_ATTENTION).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr(R.string.unlock_recovery_title)).setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setContentIntent(openApp(conversationId)).setAutoCancel(true).build())
    }
}

/** The keystroke was rejected by the system when unlocking (the assistant lacks injection permission): Make it clear that the input was not entered and it does not count as a wrong input, and press the switch to be turned on in the developer options named by the manufacturer. */
internal fun unlockKeysRefusedMessage(): String =
    tr(R.string.device_unlock_keys_refused, tr(com.wangzan101.ultronpro.cap.phone.setup.ShellGrantHints.hintFor()))
