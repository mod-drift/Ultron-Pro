package com.wangzan101.ultronpro.voicecall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.enterForeground
import com.wangzan101.ultronpro.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * Microphone-type front-end service for voice calls: support the process during the call, and the microphone will not be cut off when going to the background; ongoing notification (CATEGORY_CALL)
 * With hang up action. Do not open the call page when the screen is locked - clicking on the notification only brings the app to the foreground.
 *
 * Single session mutual exclusion: only one session [VoiceCallSession] is hosted at the same time. [attach] **Reject** the second call when there is already an active session (not Ended)
 * (Return false, the caller must destroy the new session by itself) - "Reject" semantics ensure that only one session holds call audio at any time
 * (The multi-session mutual exclusion of VoiceCallAudio.requestCallAudio/abandonCallAudio relies on this layer).
 *
 * Assembly (call page, Task 7): Create session → `attach(context, session)` Return true to count; false to destroy the new session immediately.
 * Android 14+ microphone-type foreground service can only be started in the App foreground, and RECORD_AUDIO has been granted when startForeground——
 * The call page only creates a session after requesting permission, and the procedure is naturally satisfied.
 */
class VoiceCallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val hangupRequests = Channel<Unit>(Channel.CONFLATED)
    private var raceJob: Job? = null
    private var session: VoiceCallSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HANGUP) {
            hangupRequests.trySend(Unit)
            if (session == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        val call = synchronized(companionLock) {
            val pending = pendingSession
            pendingSession = null
            pending
        }
        if (call == null || session != null) {
            // Repeat start / No session to be hosted: nothing to do; if there is already a session running, keep the status quo
            if (session == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        val promoted = enterForeground(
            NOTIFICATION_ID,
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            typeSince = Build.VERSION_CODES.R,
        ) { notification() }
        if (!promoted) {
            // If you don't bring it to the foreground, you won't be qualified to keep it alive: return the session to the life cycle of the caller (the call will continue as usual when in the foreground, and when you exit the background, the system silent path will take out MicSilent)
            synchronized(companionLock) { if (activeSession === call) activeSession = null }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        session = call
        // Clear the remaining hang-up clicks from the previous call and don’t let old signals hang up new conversations.
        while (hangupRequests.tryReceive().isSuccess) Unit
        raceSessionEnd(call)
        return START_NOT_STICKY
    }

    /** select racing: the call coroutine reaches the final state by itself and hangs up with the notification. Whoever arrives first will listen. */
    private fun raceSessionEnd(call: VoiceCallSession) {
        raceJob = scope.launch {
            val endedNaturally = async { call.state.first { it is VoiceCallState.Ended } }
            val notified = async { hangupRequests.receive() }
            val fromNotification = select {
                endedNaturally.onAwait { false }
                notified.onAwait { true }
            }
            endedNaturally.cancel()
            notified.cancel()
            if (fromNotification) call.end(EndReason.Notification)
            detach(call)
        }
    }

    private fun detach(call: VoiceCallSession) {
        synchronized(companionLock) { if (activeSession === call) activeSession = null }
        // The end of the old session is later than the takeover of the new session: the foreground status and notifications already belong to the new session, and the old session only returns the slot and does not provide services.
        if (session !== call) return
        session = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        raceJob?.cancel()
        val call = session
        session = null
        synchronized(companionLock) { if (activeSession === call) activeSession = null }
        // The service is closed by the system but the call is still alive: the final state releases the audio, leaving no orphan calls unattended.
        if (call != null && call.state.value !is VoiceCallState.Ended) call.end(EndReason.Hangup)
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.voicecall_notification_channel), NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        })
        // Lock the screen and do not open the call page: Click to only bring the app to the foreground, and the call page will be displayed or hidden depending on the status in the app.
        val open = PendingIntent.getActivity(
            this, NOTIFICATION_ID, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val hangup = PendingIntent.getService(
            this, NOTIFICATION_ID, Intent(this, VoiceCallService::class.java).setAction(ACTION_HANGUP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.voicecall_notification_ongoing))
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                addAction(Notification.Action.Builder(null, getString(R.string.voicecall_hangup), hangup).build())
            }
            .build()
    }

    companion object {
        const val CHANNEL = "ultronpro_voice_call"
        private const val ACTION_START = "com.wangzan101.ultronpro.voicecall.START"
        private const val ACTION_HANGUP = "com.wangzan101.ultronpro.voicecall.HANGUP"
        private const val NOTIFICATION_ID = 90_119

        private val companionLock = Any()

        /** Active sessions that have been occupied (may not have been claimed by the service). */
        @Volatile private var activeSession: VoiceCallSession? = null

        /** Wait for the session to be taken away by the service onStartCommand; the handover box between attach and service startup. */
        @Volatile private var pendingSession: VoiceCallSession? = null

        /**
         * Occupy the conversation pit and launch the front desk service. If there is an active session (not Ended), reject the second call and return false.
         * The caller must immediately destroy its newly created session (end(EndReason.Hangup) or let it end).
         * When startForegroundService throws an exception (such as background startup being rejected), the pit is rolled back and the exception is thrown as it is.
         */
        fun attach(context: Context, session: VoiceCallSession): Boolean {
            synchronized(companionLock) {
                val current = activeSession
                if (current != null && current.state.value !is VoiceCallState.Ended) return false
                activeSession = session
                pendingSession = session
            }
            try {
                context.startForegroundService(Intent(context, VoiceCallService::class.java).setAction(ACTION_START))
            } catch (error: RuntimeException) {
                synchronized(companionLock) {
                    if (activeSession === session) activeSession = null
                    if (pendingSession === session) pendingSession = null
                }
                throw error
            }
            return true
        }
    }
}
