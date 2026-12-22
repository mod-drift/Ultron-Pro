package com.wangzan101.ultronpro.cap.phone.setup

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellFix
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.PairingChannelHealth
import com.wangzan101.ultronpro.core.device.shell.PairingDiscovery
import com.wangzan101.ultronpro.core.device.shell.PhoneSetupFlow
import com.wangzan101.ultronpro.cap.phone.shell.SystemIntents
import com.wangzan101.ultronpro.setup.PairingCodeReceiver

/** What should be displayed in the pairing notification at this time. */
sealed interface PairingNotice {
    /**
     * Enter the pairing code with the input box; [error] is the reason for the last failure and how to do it.
     * When [quiet] is true, it will only be placed in the notification bar and will not sound or play: prepare the pairing window before it is found (see [of]).
     */
    data class EnterCode(val port: Int?, val error: String? = null, val quiet: Boolean = false) : PairingNotice
    data object Working : PairingNotice
    data object Done : PairingNotice
    /** Failed to connect after pairing: Go back to ULTRON-PRO to see how to deal with it. */
    data class Problem(val title: String) : PairingNotice

    companion object {
        /**
         * Only used during the time the user is pairing (when [PairingCoordinator] is on). The input box pops up only when the pairing window is found;
         * While you are still searching, quietly put one in the notification bar (without the port, then search for it when pairing): the system may freeze the ULTRON-PRO in the background after switching to system settings.
         * Once the window is found, the message cannot be sent. The user needs to pull down the notification bar to find it;
         * Failures in the pairing stage (code incorrect, expired, window closed) will be left in the notification and refilled; failures in re-pairing (pairing failure) will also be given an input box after finding the pairing window.
         * It is the same as the barrier-free code reading method (PairingScreen.attempt). If you are still looking for it, prepare it quietly first. If otherwise, please return to ULTRON-PRO.
         */
        fun of(status: BuiltinShellStatus, discovery: PairingDiscovery): PairingNotice? {
            val port = (discovery as? PairingDiscovery.Found)?.port
            return when (status) {
                BuiltinShellStatus.Running -> Done
                BuiltinShellStatus.Connecting -> Working
                is BuiltinShellStatus.Failed -> when {
                    status.reason.duringPairing -> EnterCode(port, PhoneSetupCopy.notifyRetry(status.reason))
                    status.fix == BuiltinShellFix.RePair && port != null -> EnterCode(port)
                    status.fix == BuiltinShellFix.RePair && discovery == PairingDiscovery.Searching -> EnterCode(null, quiet = true)
                    else -> Problem(PhoneSetupCopy.failure(status.reason).title)
                }
                BuiltinShellStatus.NotPaired, BuiltinShellStatus.WirelessDebuggingOff -> when (discovery) {
                    is PairingDiscovery.Found -> EnterCode(discovery.port)
                    PairingDiscovery.Searching -> EnterCode(null, quiet = true)
                    PairingDiscovery.Idle -> null
                }
            }
        }

        /** Accessibility When reading the pairing code, if the code-filling notification pops up after such a long time, it has probably already been matched, so don’t bother me. */
        const val AUTO_READ_GRACE_MS = 5_000L
        /** If no one fills in the code after the notification pops up, it will pop up again after such a long time; it can be up to [MAX_REALERTS] times without refreshing the screen. */
        val REALERT_MS = listOf(8_000L, 20_000L, 40_000L)
        val MAX_REALERTS = REALERT_MS.size

        /** How long to wait before issuing a [notice]. When accessibility is not turned on, the pairing window will pop up when it is found, and it will not wait; the one that has been prepared quietly will not wait (it must be done before the process is frozen). */
        fun delayBefore(notice: PairingNotice, autoRead: Boolean): Long =
            if (notice is EnterCode && autoRead && !notice.quiet) AUTO_READ_GRACE_MS else 0L

        /** Already reminded [sent] times, how long will it be before next time; null means no more reminders. */
        fun realertAfter(notice: PairingNotice, sent: Int): Long? = if (notice is EnterCode && !notice.quiet) REALERT_MS.getOrNull(sent) else null

        /**
         * [PairingCoordinator] A calculation when following the status update notification: which one should be displayed at this time, and whether to stop following it after it is displayed.
         * (a) The "twinning" is always done when the code is filled and the matching is not started ([submitted]) and does not end at that time (the assistant was running, and the state changed when the matching started);
         * The old state that was running at the time of "rematching" was not good ([PhoneSetupFlow.effectiveStatus]), and the assistant was running and not rematching was over.
         */
        fun follow(
            status: BuiltinShellStatus,
            discovery: PairingDiscovery,
            repairing: Boolean,
            submitted: Boolean,
        ): Pair<PairingNotice?, Boolean> =
            if (submitted) Working to false
            else of(PhoneSetupFlow.effectiveStatus(status, repairing), discovery) to (status == BuiltinShellStatus.Running && !repairing)
    }
}

/** There is already a matching channel in the system; [userSet] is the importance of the user changing it. */
data class ChannelSnapshot(val id: String, val importance: Int, val userSet: Boolean)

/** How to deal with paired channels: [Create] Create a new [id] (high priority); [Use] Use the existing [id], [health] is what it looks like now. */
sealed interface ChannelPlan {
    val id: String
    val health: PairingChannelHealth

    data class Create(override val id: String) : ChannelPlan {
        override val health: PairingChannelHealth get() = PairingChannelHealth.Ready
    }

    data class Use(override val id: String, override val health: PairingChannelHealth) : ChannelPlan
}

/**
 * Selection of paired channels (pure function, easy for testing). The importance of the channel cannot be changed by the App after it is created:
 * If the old version is not built high enough and the user has not touched it, just change it to a new ID and rebuild it; if the user has lowered or turned it off by himself, he will not change it back and leave it to the boot page for prompts.
 */
object PairingChannel {
    /** The channel IDs used are newer as they go forward; for newly installed channels, use the last one. */
    val IDS = listOf("pairing_code", "pairing_alert")
    /** For earlier versions of channels, delete them as soon as you see them, so as not to add another item in the settings. */
    const val LEGACY = "pairing"

    fun plan(existing: List<ChannelSnapshot>): ChannelPlan {
        val current = existing.filter { it.id in IDS }.maxByOrNull { IDS.indexOf(it.id) }
            ?: return ChannelPlan.Create(IDS.last())
        val newer = IDS.getOrNull(IDS.indexOf(current.id) + 1)
        return when {
            current.importance == NotificationManager.IMPORTANCE_NONE -> ChannelPlan.Use(current.id, PairingChannelHealth.Off)
            current.importance >= NotificationManager.IMPORTANCE_HIGH -> ChannelPlan.Use(current.id, PairingChannelHealth.Ready)
            current.userSet -> ChannelPlan.Use(current.id, PairingChannelHealth.Lowered)
            newer != null -> ChannelPlan.Create(newer)
            else -> ChannelPlan.Use(current.id, PairingChannelHealth.Lowered)
        }
    }
}

/**
 * Pairing notification: high priority, with sound and vibration (listen to the system during Do Not Disturb), pops up above the pairing window in the system settings;
 * The input box uses RemoteInput, so the user does not need to leave the pairing window. The entered code is given to [PairingCodeInput].
 */
object PairingNotifier {
    const val KEY_CODE = "pairing_code"
    const val EXTRA_PORT = "pairing_port"
    private const val ID = 4401
    private const val DONE_TIMEOUT_MS = 8_000L
    /** The code-filling notification can be kept for this long at most (the same length as the matching window). Even if the App is killed, it will not hang all the time. */
    private const val INPUT_TIMEOUT_MS = 10 * 60_000L
    private const val TAG = "UltronProPairing"
    /**
     * Put the quietly prepared code-filling notices into a group, and only let the group summary sound: if there is no summary in the group, it will not sound or play (the mute method on minSdk 29,
     * As in the old system, setSilent does. There is no low priority channel: some systems can easily translate low priority notifications into "not important ones".
     */
    private const val QUIET_GROUP = "pairing_quiet"

    /** Make sure there is a paired channel, return the one you want to use (the boot page prompts accordingly, and open its settings page). */
    fun ensureChannel(context: Context): ChannelPlan {
        val nm = context.getSystemService(NotificationManager::class.java)
        val existing = PairingChannel.IDS.mapNotNull { id ->
            nm.getNotificationChannel(id)?.let { ChannelSnapshot(id, it.importance, it.hasUserSetImportance()) }
        }
        val plan = PairingChannel.plan(existing)
        if (plan is ChannelPlan.Create) {
            nm.createNotificationChannel(
                NotificationChannel(plan.id, PhoneSetupCopy.CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
                    enableVibration(true)
                    setShowBadge(false)
                },
            )
        }
        (PairingChannel.IDS + PairingChannel.LEGACY).filter { it != plan.id }.forEach { id ->
            if (nm.getNotificationChannel(id) != null) nm.deleteNotificationChannel(id)
        }
        return plan
    }

    fun show(context: Context, notice: PairingNotice) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = ensureChannel(context).id
        val open = PendingIntent.getActivity(
            context, 0, Intent().setClassName(context, SystemIntents.MAIN_PAGE_CLASS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(open)
        when (notice) {
            is PairingNotice.EnterCode -> {
                val input = RemoteInput.Builder(KEY_CODE).setLabel(PhoneSetupCopy.NOTIFY_INPUT_LABEL).setAllowFreeFormInput(true).build()
                // RemoteInput needs to fill in the result into the Intent and must be variable.
                val reply = PendingIntent.getBroadcast(
                    context, 1,
                    Intent(context, PairingCodeReceiver::class.java).apply { notice.port?.let { putExtra(EXTRA_PORT, it) } },
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val action = Notification.Action.Builder(null, PhoneSetupCopy.NOTIFY_ACTION, reply)
                    .addRemoteInput(input)
                    .setAllowGeneratedReplies(false)
                    .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                // You can fill the screen directly without asking to unlock it
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) action.setAuthenticationRequired(false)
                val text = notice.error ?: PhoneSetupCopy.NOTIFY_ENTER_TEXT
                b.setContentTitle(PhoneSetupCopy.NOTIFY_ENTER_TITLE)
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setOngoing(true)
                    // Every time you do it, you have to ring the bell, pop up, including a reminder when you're not filled in and a hint after you're wrong
                    .setOnlyAlertOnce(false)
                    .setTimeoutAfter(INPUT_TIMEOUT_MS)
                    .addAction(action.build())
                if (notice.port != null) b.setSubText(PhoneSetupCopy.NOTIFY_WINDOW_FOUND)
            }
            PairingNotice.Working -> b.setContentTitle(PhoneSetupCopy.NOTIFY_WORKING).setOngoing(true).setOnlyAlertOnce(true)
                .setProgress(0, 0, true)
            PairingNotice.Done -> b.setContentTitle(PhoneSetupCopy.NOTIFY_DONE_TITLE).setContentText(PhoneSetupCopy.NOTIFY_DONE_TEXT)
                .setAutoCancel(true).setOnlyAlertOnce(true).setTimeoutAfter(DONE_TIMEOUT_MS)
            is PairingNotice.Problem -> b.setContentTitle(notice.title).setContentText(PhoneSetupCopy.NOTIFY_PROBLEM_TEXT).setAutoCancel(true)
        }
        // The one that's ready: put in the notice board, and it's not ringing
        if (notice is PairingNotice.EnterCode && notice.quiet) b.setOnlyAlertOnce(true).setGroup(QUIET_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        // The system will lose it if no notification is allowed; the guide page is accompanied by user permission for this step
        runCatching { nm.notify(ID, b.build()) }.onFailure { UltronProLog.w(TAG, "pairing notification not posted", it) }
        // It's been sent or it's not played: the total switch, the level of importance of the channel, is in the notes
        if (!nm.areNotificationsEnabled()) UltronProLog.w(TAG, "notifications are off for ULTRON-PRO; the pairing notice is dropped")
        else nm.getNotificationChannel(channel)?.let { if (it.importance < NotificationManager.IMPORTANCE_HIGH) Log.i(TAG, "pairing channel importance ${it.importance}; it won't pop up") }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}
