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

/** What should the pairing notification display at this moment? */
sealed interface PairingNotice {
    /**
     * "Enter Pairing Code" with input box; [error] is the reason for the previous failure and what to do; the input box remains as usual.
     * [quiet] When true, only put it in the notification bar, silent and silent; if you haven't found the pairing window yet, prepare it (see [of]).
     */
    data class EnterCode(val port: Int?, val error: String? = null, val quiet: Boolean = false) : PairingNotice
    data object Working : PairingNotice
    data object Done : PairingNotice
    /** Failed to connect after pairing: Return to ULTRON-PRO to see how to handle it. */
    data class Problem(val title: String) : PairingNotice

    companion object {
        /**
         * Only use it during the period the user is pairing (when [PairingCoordinator] is enabled). Only when you find the pairing window does the input box pop up;
         * While still searching, quietly place one in the notification bar (without ports, look again when pairing): the system may freeze the ULTRON-PRO in the background after switching to system settings,
         * If you find a window and then send it, you can't send it. Users should be able to find it in the notification bar when pulling them down;
         * Failures in the pairing stage (code error, expired, window closed) are refilled in the notification; If re-pairing fails (pairing is invalid), find the pairing window and also provide an input box.
         * It is recognized the same as the accessibility code reading (PairingScreen.attempt), and when searching, it is also quietly prepared first; For other failures, please refer to ULTRON-PRO.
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

        /** When reading the pairing code, the notification will appear late and will probably be matched, so don't bother me. */
        const val AUTO_READ_GRACE_MS = 5_000L
        /** When the code notification pops up but no one fills it out, it pops up again after a long interval; Up to [[MAX_REALERTS] times, no spamm. */
        val REALERT_MS = listOf(8_000L, 20_000L, 40_000L)
        val MAX_REALERTS = REALERT_MS.size

        /** How long to wait before sending [notice]. If accessibility is not enabled, find the pairing window and it will pop up, etc.; The one that has been prepared quietly is not waited (before the process freezes). */
        fun delayBefore(notice: PairingNotice, autoRead: Boolean): Long =
            if (notice is EnterCode && autoRead && !notice.quiet) AUTO_READ_GRACE_MS else 0L

        /** I have reminded [sent] times; how long should the next time be waited? null means no longer reminded. */
        fun realertAfter(notice: PairingNotice, sent: Int): Long? = if (notice is EnterCode && !notice.quiet) REALERT_MS.getOrNull(sent) else null

        /**
         * [PairingCoordinator] Calculation when following status update notifications: which item should be displayed at this time, and whether to stop following after display.
         * If you enter a code or pairing hasn't started ([submitted]), it always shows 'pairing' and does not end at that moment (the assistant is already running, and the status changes after pairing starts);
         * During "rematching," the old state in operation is not considered good ([PhoneSetupFlow.effectiveStatus]); the assistant only ends when running but not repairing.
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

/** There is already a paired channel in the system; [userSet] refers to the importance of the user's own correction. */
data class ChannelSnapshot(val id: String, val importance: Int, val userSet: Boolean)

/** How to handle paired channels: [Create] Create new [id] (high priority); [[Use] uses the existing [id], [[health] is what it looks like now. */
sealed interface ChannelPlan {
    val id: String
    val health: PairingChannelHealth

    data class Create(override val id: String) : ChannelPlan {
        override val health: PairingChannelHealth get() = PairingChannelHealth.Ready
    }

    data class Use(override val id: String, override val health: PairingChannelHealth) : ChannelPlan
}

/**
 * Pairing channel selection (pure function, easy to test). Once the channel is set up, the app cannot change it:
 * The old version wasn't built high enough, and users hadn't touched it, so they rebuilt with a new ID; If the user lowers or turns it off themselves, don't change it back; leave it to the guide page for prompts.
 */
object PairingChannel {
    /** The channel IDs you use become more up-to-date as you go on; For newly installed ones, just use the last one. */
    val IDS = listOf("pairing_code", "pairing_alert")
    /** Earlier versions of the channel were deleted as soon as they appeared, so as not to add an extra item to the settings. */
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
 * Pairing notifications: High priority, with sound and vibration (listen to the system when Do Not Disturb), popping up at the top of the pairing window in system settings;
 * Use RemoteInput in the input box, so the user does not need to leave the pairing window. The entered code is given to [PairingCodeInput].
 */
object PairingNotifier {
    const val KEY_CODE = "pairing_code"
    const val EXTRA_PORT = "pairing_port"
    private const val ID = 4401
    private const val DONE_TIMEOUT_MS = 8_000L
    /** The notification for entering the code stays for at most this long (the same duration as the matching window), and even if the app is killed, it won't stay hanging forever. */
    private const val INPUT_TIMEOUT_MS = 10 * 60_000L
    private const val TAG = "UltronProPairing"
    /**
     * Quietly place the prepared code filling notification sheet in one group, only allowing the group summary to be sounded: if there is no summary in the group, it will neither sound nor play (the mute method on minSdk 29,
     * Just like AndroidX's setSilent on older systems). No separate low-priority channels: Some systems fold low-priority notifications into "Unimportant Notifications," making them hard to find.
     */
    private const val QUIET_GROUP = "pairing_quiet"

    /** Make sure there is a paired channel and return to the one you want to use (the boot page prompts accordingly, then open its settings page). */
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
                // RemoteInput must be variable to fill the result into the Intent
                val reply = PendingIntent.getBroadcast(
                    context, 1,
                    Intent(context, PairingCodeReceiver::class.java).apply { notice.port?.let { putExtra(EXTRA_PORT, it) } },
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val action = Notification.Action.Builder(null, PhoneSetupCopy.NOTIFY_ACTION, reply)
                    .addRemoteInput(input)
                    .setAllowGeneratedReplies(false)
                    .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                // You can fill in the screen directly without requiring unlocking first
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) action.setAuthenticationRequired(false)
                val text = notice.error ?: PhoneSetupCopy.NOTIFY_ENTER_TEXT
                b.setContentTitle(PhoneSetupCopy.NOTIFY_ENTER_TITLE)
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setOngoing(true)
                    // Every time you send, a bell rings and pops up, including reminders when no one fills in and prompts when you make mistakes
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
        // The one quietly prepared: put it in the notification bar, silent and silent (same on high-priority channels, minSdk 29 does not have setSilent).
        if (notice is PairingNotice.EnterCode && notice.quiet) b.setOnlyAlertOnce(true).setGroup(QUIET_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        // If notifications are not allowed, the system will discard them; The boot page first asks the user for permission during the pairing step
        runCatching { nm.notify(ID, b.build()) }.onFailure { UltronProLog.w(TAG, "pairing notification not posted", it) }
        // Even if you send it, it might not pop up: note the importance of the main switch and channel (the manufacturer's other "floating notification" switch won't read).
        if (!nm.areNotificationsEnabled()) UltronProLog.w(TAG, "notifications are off for ULTRON-PRO; the pairing notice is dropped")
        else nm.getNotificationChannel(channel)?.let { if (it.importance < NotificationManager.IMPORTANCE_HIGH) Log.i(TAG, "pairing channel importance ${it.importance}; it won't pop up") }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}
