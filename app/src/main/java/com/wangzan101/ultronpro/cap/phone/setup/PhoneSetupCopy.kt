package com.wangzan101.ultronpro.cap.phone.setup

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellFailure
import com.wangzan101.ultronpro.core.device.shell.RootGrant
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellFix
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.HelperRestart
import com.wangzan101.ultronpro.core.device.shell.SetupStep
import com.wangzan101.ultronpro.core.device.shell.SetupSuspect

/**
 * "Phone Operations" guide, settings page, and text on notifications (pure functions, easy to test).
 * In plain terms: only terms already present in the phone's settings (developer options, USB debugging, wireless debugging, pairing code) appear, without terms like adb, port, shell;
 * The exception is when the connection cannot be reached, the user should fill in the port according to the "Wireless Debugging" page.
 */
object PhoneSetupCopy {
    val TITLE: String get() = tr(R.string.phone_title)
    val INTRO: String get() = tr(R.string.phone_intro)
    val DIAGNOSTICS: String get() = tr(R.string.diagnostics_copy)
    val LATER: String get() = tr(R.string.phone_later)
    /** Short header on the top bar of the guide page. */
    val BAR_TITLE: String get() = tr(R.string.phone_bar_title)
    val SKIP_NOTE: String get() = tr(R.string.phone_skip_note)
    /** This environment cannot be set to mobile operation (see [com.wangzan101.ultronpro.core.device.shell.PhoneSetupFlow.unavailable]): one conclusion, one reason. */
    val UNAVAILABLE: String get() = tr(R.string.phone_unavailable)
    val UNAVAILABLE_REASON: String get() = tr(R.string.phone_unavailable_reason)

    /** [brief] is the short note on the line in the list when it has not been turned or has been completed; Display the full [body] when it's turn. */
    data class StepCopy(val title: String, val body: String, val action: String?, val done: String, val brief: String)

    fun step(s: SetupStep): StepCopy = when (s) {
        SetupStep.DeveloperOptions -> StepCopy(
            tr(R.string.phone_step_dev),
            tr(R.string.phone_step_dev_body),
            tr(R.string.phone_step_dev_action), tr(R.string.phone_done_on), tr(R.string.phone_step_dev_brief),
        )
        SetupStep.UsbDebugging -> StepCopy(
            tr(R.string.phone_step_usb),
            tr(R.string.phone_step_usb_body),
            tr(R.string.phone_open_dev_options), tr(R.string.phone_done_on), tr(R.string.phone_step_usb_brief),
        )
        SetupStep.Accessibility -> StepCopy(
            tr(R.string.phone_step_a11y),
            tr(R.string.phone_step_a11y_body),
            tr(R.string.phone_step_a11y_action), tr(R.string.phone_done_on), tr(R.string.phone_step_a11y_brief),
        )
        SetupStep.WirelessDebugging -> StepCopy(
            tr(R.string.phone_step_wireless),
            tr(R.string.phone_step_wireless_body),
            tr(R.string.phone_open_dev_options), tr(R.string.phone_done_on), tr(R.string.phone_step_wireless_brief),
        )
        SetupStep.PairingCode -> StepCopy(
            tr(R.string.phone_step_pair),
            tr(R.string.phone_step_pair_body),
            tr(R.string.phone_step_pair_action), tr(R.string.phone_paired), tr(R.string.phone_step_pair_brief),
        )
        SetupStep.Connect -> StepCopy(
            tr(R.string.phone_step_connect),
            tr(R.string.phone_step_connect_body),
            null, tr(R.string.phone_connected), tr(R.string.phone_step_connect_brief),
        )
    }

    val ACCESSIBILITY_SKIP: String get() = tr(R.string.phone_a11y_skip)
    val ACCESSIBILITY_SKIPPED: String get() = tr(R.string.phone_a11y_skipped)
    /** A "skip" link for automatic assistance without barriers: Skip means setting it up step by step yourself. */
    val ACCESSIBILITY_SKIP_MANUAL: String get() = tr(R.string.phone_a11y_skip_manual)
    /** When developer options can be opened automatically, go to the "About Phone" link yourself. */
    val DEV_MANUAL: String get() = tr(R.string.phone_dev_manual)
    val TROUBLE: String get() = tr(R.string.phone_trouble)

    /** Current step: "Encountered a problem?" A few lines stored inside: What to do about rare situations. */
    fun trouble(s: SetupStep, assistedDeveloper: Boolean, autoRead: Boolean): List<String> = when (s) {
        SetupStep.DeveloperOptions ->
            if (assistedDeveloper) listOf(tr(R.string.phone_trouble_lock))
            else listOf(tr(R.string.phone_trouble_dev), tr(R.string.phone_trouble_lock))
        SetupStep.UsbDebugging -> listOf(tr(R.string.phone_trouble_usb_ok), tr(R.string.phone_trouble_usb_cable))
        SetupStep.Accessibility -> listOf(tr(R.string.phone_trouble_a11y_overlay))
        SetupStep.WirelessDebugging -> listOf(tr(R.string.phone_trouble_wireless_allow), tr(R.string.phone_trouble_wireless_wifi))
        SetupStep.PairingCode -> if (autoRead) listOf(AUTO_READ_FALLBACK) else emptyList()
        SetupStep.Connect -> emptyList()
    }
    /** The system blocks access when you can't open it (which is common for apps not installed from the app store). */
    val APP_INFO: String get() = tr(R.string.phone_app_info)

    /** Pairing step: ULTRON-PRO reads the code automatically while running without obstacles. */
    val AUTO_READ_HINT: String get() = tr(R.string.phone_auto_read)
    /** Fallback when you can't read it: the code notification is quietly placed in the notification bar from the start. */
    val AUTO_READ_FALLBACK: String get() = tr(R.string.phone_auto_read_fallback, NOTIFY_ENTER_TITLE)
    /** Three-step diagram when accessibility is off: tap the system's pairing button, check the notification that pops up at the top, and enter the code in the notification. */
    val NOTIFY_GUIDE: List<String> get() = listOf(
        tr(R.string.phone_guide_1), tr(R.string.phone_guide_2), tr(R.string.phone_guide_3, NOTIFY_ACTION),
    )

    /** Backup for the few steps of the reading switch: some phones cannot read or are inaccurate; if the user confirms it is turned on, it proceeds immediately. */
    val TURNED_ON_NEXT: String get() = tr(R.string.phone_turned_on_next)
    /** When redoing a previous step, if you don't change it, go back. */
    val REVISIT_BACK: String get() = tr(R.string.phone_revisit_back)
    val REVISIT_NOTE: String get() = tr(R.string.phone_revisit_note)

    /** When pairing or connection fails, what to say about the most likely step to redo it? */
    fun suspect(s: SetupSuspect): String = when {
        s.step == SetupStep.DeveloperOptions -> tr(R.string.phone_suspect_dev)
        s.unreadable -> tr(R.string.phone_suspect_wireless_unreadable)
        else -> tr(R.string.phone_suspect_wireless_off)
    }

    fun goBackTo(s: SetupStep): String = tr(R.string.phone_suspect_go_back, step(s).title)
    val PORT_FOUND: String get() = tr(R.string.phone_port_found)
    val NEED_NOTIFICATIONS: String get() = tr(R.string.phone_need_notif)
    val ALLOW_NOTIFICATIONS: String get() = tr(R.string.explain_notif)
    /** "Matching" notifications are turned off: Unable to fill in the matching code, open it first. */
    val PAIRING_CHANNEL_OFF: String get() = tr(R.string.phone_pairing_channel_off, CHANNEL_NAME)
    val OPEN_PAIRING_CHANNEL: String get() = tr(R.string.phone_open_pairing_channel, CHANNEL_NAME)
    /** The "Pairing" notification is set by the user to not pop up: you can also scroll down to fill it out, only remind you of a sentence and provide an entry. */
    val PAIRING_LOWERED: String get() = tr(R.string.phone_pairing_lowered, CHANNEL_NAME)
    /** Notifications are allowed, but "Need you to handle this" and "Task results" are set to not pop up: don't block the next steps, but make it clear. */
    val HEADS_UP_LOWERED: String get() = tr(R.string.phone_heads_up_lowered)
    val OPEN_HEADS_UP: String get() = tr(R.string.heads_up_action)
    val MANUAL_TOGGLE: String get() = tr(R.string.phone_manual_toggle)
    val MANUAL_HINT: String get() = tr(R.string.phone_manual_hint)
    val CODE_LABEL: String get() = tr(R.string.phone_code_label)
    val PORT_LABEL: String get() = tr(R.string.phone_port_label)
    val PORT_HINT: String get() = tr(R.string.phone_port_hint)
    val SUBMIT: String get() = tr(R.string.phone_submit)
    val CODE_INVALID: String get() = tr(R.string.phone_code_invalid)
    val PORT_INVALID: String get() = tr(R.string.phone_port_invalid)

    val WORKING: String get() = tr(R.string.phone_working)
    /** None of the previous methods found the port, now scanning the local machine. */
    val SCANNING_PORTS: String get() = tr(R.string.phone_scanning_ports)
    /** If the connection fails, let the user fill in the port on the "Wireless Debugging" page. */
    val CONNECT_PORT_LABEL: String get() = tr(R.string.phone_connect_port_label)
    val CONNECT_PORT_HINT: String get() = tr(R.string.phone_connect_port_hint)
    val CONNECT_PORT_SUBMIT: String get() = tr(R.string.phone_connect_port_submit)
    val SUCCESS_LINE: String get() = tr(R.string.phone_success)
    val SUCCESS_SUB: String get() = tr(R.string.phone_success_sub)
    /** Reminder at the bottom of the success page: How to get the assistant back after restarting your phone, see how it was last started. */
    fun successNote(restart: HelperRestart): String = when (restart) {
        HelperRestart.UsbCommand -> tr(R.string.phone_success_note_usb)
        HelperRestart.LocalPort -> tr(R.string.phone_success_note_local)
        HelperRestart.Shizuku -> tr(R.string.phone_success_note_shizuku)
        HelperRestart.Wireless, HelperRestart.None -> tr(R.string.phone_success_note)
    }
    /** The bottom button after the first successful final step; Entering from the settings is [SUCCESS_DONE]. */
    val START_USING: String get() = tr(R.string.phone_start_using)
    val SUCCESS_DONE: String get() = tr(R.string.done)

    /** Another approach: use a computer to start an assistant via a USB data cable (the command itself is not translated). Appear only when needed; [USB_ASK] is the line in the wireless debugging step that the user calls out themselves. */
    val USB_ASK: String get() = tr(R.string.phone_usb_ask)
    val USB_TITLE: String get() = tr(R.string.phone_usb_title)
    val USB_BODY: String get() = tr(R.string.phone_usb_body)
    val USB_COPY: String get() = tr(R.string.phone_usb_copy)
    val USB_COPIED: String get() = tr(R.string.phone_usb_copied)

    /** The title and description of the "Switch to Computer Startup" card state: The assistant was originally started with this command, so it said to run again, not "Unable to open wireless debugging." */
    fun usbCard(restart: HelperRestart): Pair<String, String> =
        if (restart == HelperRestart.UsbCommand || restart == HelperRestart.LocalPort) tr(R.string.phone_usb_again_title) to tr(R.string.phone_usb_again_body)
        else USB_TITLE to USB_BODY

    data class FailureCopy(val title: String, val body: String)

    fun failure(f: BuiltinShellFailure): FailureCopy = when (f) {
        BuiltinShellFailure.WrongCode -> FailureCopy(
            tr(R.string.fail_wrong_code),
            tr(R.string.fail_wrong_code_body),
        )
        BuiltinShellFailure.PairingWindowClosed -> FailureCopy(
            tr(R.string.fail_window_closed),
            tr(R.string.fail_window_closed_body),
        )
        BuiltinShellFailure.NoWifi -> FailureCopy(
            tr(R.string.fail_no_wifi),
            tr(R.string.fail_no_wifi_body),
        )
        BuiltinShellFailure.WifiNotAllowed -> FailureCopy(
            tr(R.string.fail_wifi_not_allowed),
            tr(R.string.fail_wifi_not_allowed_body),
        )
        BuiltinShellFailure.ConnectFailed -> FailureCopy(
            tr(R.string.fail_connect),
            tr(R.string.fail_connect_body),
        )
        BuiltinShellFailure.NotLocal -> FailureCopy(
            tr(R.string.fail_not_local),
            tr(R.string.fail_not_local_body),
        )
        BuiltinShellFailure.AuthorizationRevoked -> FailureCopy(
            tr(R.string.fail_revoked),
            tr(R.string.fail_revoked_body),
        )
        BuiltinShellFailure.KeyUnreadable -> FailureCopy(
            tr(R.string.fail_key_unreadable),
            tr(R.string.fail_key_unreadable_body),
        )
        BuiltinShellFailure.HelperStartFailed -> FailureCopy(
            tr(R.string.fail_helper),
            tr(R.string.fail_helper_body),
        )
        BuiltinShellFailure.UsbHelperStopped -> FailureCopy(
            tr(R.string.fail_usb_stopped),
            tr(R.string.fail_usb_stopped_body),
        )
        BuiltinShellFailure.RootDenied -> FailureCopy(
            tr(R.string.fail_root_denied),
            tr(R.string.fail_root_denied_body),
        )
        BuiltinShellFailure.RootNoAnswer -> FailureCopy(
            tr(R.string.fail_root_no_answer),
            tr(R.string.fail_root_no_answer_body),
        )
        BuiltinShellFailure.RootUnavailable -> FailureCopy(
            tr(R.string.fail_root_gone),
            tr(R.string.fail_root_gone_body),
        )
        BuiltinShellFailure.RootNoShellUid -> FailureCopy(
            tr(R.string.fail_root_no_shell),
            tr(R.string.fail_root_no_shell_body),
        )
        BuiltinShellFailure.ShizukuNotInstalled -> FailureCopy(
            tr(R.string.fail_shizuku_not_installed),
            tr(R.string.fail_shizuku_not_installed_body),
        )
        BuiltinShellFailure.ShizukuNotRunning -> FailureCopy(
            tr(R.string.fail_shizuku_not_running),
            tr(R.string.fail_shizuku_not_running_body),
        )
        BuiltinShellFailure.ShizukuPermissionNeeded -> FailureCopy(
            tr(R.string.fail_shizuku_permission),
            tr(R.string.fail_shizuku_permission_body),
        )
        BuiltinShellFailure.ShizukuBindFailed -> FailureCopy(
            tr(R.string.fail_shizuku_bind_failed),
            tr(R.string.fail_shizuku_bind_failed_body),
        )
        BuiltinShellFailure.Unknown -> FailureCopy(
            tr(R.string.fail_unknown),
            tr(R.string.fail_unknown_body),
        )
    }

    fun fixLabel(fix: BuiltinShellFix): String = when (fix) {
        BuiltinShellFix.Retry -> tr(R.string.retry)
        BuiltinShellFix.RePair -> tr(R.string.phone_repair)
        BuiltinShellFix.OpenWifi -> tr(R.string.phone_open_wifi)
        BuiltinShellFix.OpenWirelessDebugging -> tr(R.string.phone_open_wireless)
        BuiltinShellFix.RunUsbCommand -> USB_COPY
    }

    // ---------- Settings Page ----------

    val RECONNECT: String get() = tr(R.string.phone_reconnect)

    /** Paired, but just not connected or the assistant is lost: just tap the paired key and reconnect, no need to return to the guide page. */
    fun canReconnect(s: BuiltinShellStatus): Boolean =
        s is BuiltinShellStatus.Failed &&
            s.fix == BuiltinShellFix.Retry &&
            s.reason != BuiltinShellFailure.ShizukuNotInstalled &&
            s.reason != BuiltinShellFailure.ShizukuPermissionNeeded

    val ROW_TITLE: String get() = tr(R.string.settings_phone_ops)
    val ROW_SUBTITLE: String get() = tr(R.string.phone_row_sub)

    /**
     * The description of the status line in "Advanced." [usbDebugging] When turned off, it will also remind you during runtime: Wi-Fi will stop if disconnected (if rooted or started by Shizuku, it does not rely on Wi-Fi and will not be reminded).
     * [rootStart]: Watch dog is activated via the assistant (the user has enabled "Root Boot" and it works), and when connecting, it says it is starting with root.
     * [shizukuStart]: At this moment, priority is given to Shizuku as the assistant.
     */
    fun statusLine(
        s: BuiltinShellStatus,
        usbDebugging: Boolean = true,
        rootStart: Boolean = false,
        shizukuStart: Boolean = false,
    ): String = when (s) {
        BuiltinShellStatus.Running -> when {
            shizukuStart -> SHIZUKU_RUNNING_LINE
            usbDebugging || rootStart -> tr(R.string.phone_line_running)
            else -> tr(R.string.phone_line_running_no_usb)
        }
        BuiltinShellStatus.NotPaired -> tr(R.string.phone_line_not_paired)
        BuiltinShellStatus.WirelessDebuggingOff -> tr(R.string.phone_line_wireless_off)
        BuiltinShellStatus.Connecting -> when {
            shizukuStart -> SHIZUKU_STARTING_LINE
            rootStart -> ROOT_STARTING_LINE
            else -> tr(R.string.phone_connecting)
        }
        is BuiltinShellStatus.Failed -> when (s.reason) {
            BuiltinShellFailure.NoWifi -> NO_WIFI_LINE
            BuiltinShellFailure.WifiNotAllowed -> tr(R.string.phone_line_joined, failure(s.reason).title, WIFI_NOT_ALLOWED_LINE)
            // If you stop and ask users to take action: just tell them how to make a comeback
            BuiltinShellFailure.UsbHelperStopped, in ROOT_FAILURES, in SHIZUKU_FAILURES -> failure(s.reason).body
            else -> failure(s.reason).title
        }
    }

    val NO_WIFI_LINE: String get() = tr(R.string.phone_no_wifi_line)
    val ROOT_STARTING_LINE: String get() = tr(R.string.phone_root_line_starting)
    val SHIZUKU_STARTING_LINE: String get() = tr(R.string.phone_shizuku_line_starting)
    val SHIZUKU_RUNNING_LINE: String get() = tr(R.string.phone_shizuku_line_running)

    /** Several reasons why "starting with root" might not work: the status line and banner directly state why and what to do. */
    val ROOT_FAILURES = setOf(
        BuiltinShellFailure.RootDenied, BuiltinShellFailure.RootNoAnswer, BuiltinShellFailure.RootUnavailable, BuiltinShellFailure.RootNoShellUid,
    )

    val SHIZUKU_FAILURES = setOf(
        BuiltinShellFailure.ShizukuNotInstalled,
        BuiltinShellFailure.ShizukuNotRunning,
        BuiltinShellFailure.ShizukuPermissionNeeded,
        BuiltinShellFailure.ShizukuBindFailed,
    )

    // ---------- root ----------

    val ROOT_GROUP: String get() = tr(R.string.phone_root_group)
    val ROOT_STATUS_TITLE: String get() = tr(R.string.phone_root_status)
    val ROOT_AVAILABLE: String get() = tr(R.string.phone_root_available)
    val ROOT_AUTO: String get() = tr(R.string.phone_root_auto)
    val ROOT_START: String get() = tr(R.string.phone_root_start)
    val ROOT_COMMANDS_GROUP: String get() = tr(R.string.phone_root_commands_group)
    val ROOT_COMMANDS: String get() = tr(R.string.phone_root_commands)
    val ROOT_COMMANDS_TITLE: String get() = tr(R.string.phone_root_commands_title)
    val ROOT_COMMANDS_WARNING: String get() = tr(R.string.phone_root_commands_warning)
    val ROOT_COMMANDS_CONFIRM: String get() = tr(R.string.phone_root_commands_confirm)
    val ROOT_NOTE: String get() = tr(R.string.phone_root_note)
    val ROOT_COMMANDS_NOTE: String get() = tr(R.string.phone_root_commands_note)
    val ROOT_PENDING: String get() = tr(R.string.phone_root_pending)

    /** Advanced and other Root entry points: Assistant auto-start is a capability, with the command toggle status explained separately. */
    fun rootEntryLine(commands: Boolean): String =
        tr(if (commands) R.string.phone_root_entry_on else R.string.phone_root_entry_off)

    /** The root status card only states abilities and assistant authorization; Retry actions after failure are placed in the clickable assistant row below, not "click here" here. */
    fun rootStatusLine(grant: RootGrant): String =
        tr(if (grant == RootGrant.Granted) R.string.phone_root_authorized else R.string.phone_root_unauthorized)

    /** Automatic start line: If not authorized, click here to authorize; after authorization, automatic recovery will be provided; if failure, instructions on how to retry. */
    fun rootStartLine(grant: RootGrant): String = when (grant) {
        RootGrant.Pending -> ROOT_PENDING
        RootGrant.Denied -> tr(R.string.phone_root_denied_sub)
        RootGrant.NoAnswer -> tr(R.string.phone_root_no_answer_sub)
        RootGrant.NoShellUid -> tr(R.string.phone_root_no_shell_sub)
        RootGrant.Unknown -> tr(R.string.phone_root_authorize)
        RootGrant.Granted -> tr(R.string.phone_root_start_sub)
    }

    /** The instructions below the line "Allow ULTRON-PRO to execute root commands." */
    fun rootCommandsLine(on: Boolean, grant: RootGrant): String = when {
        grant == RootGrant.Pending -> ROOT_PENDING
        !on && (grant == RootGrant.Denied || grant == RootGrant.NoAnswer) -> tr(R.string.phone_root_commands_denied)
        on -> tr(R.string.phone_root_commands_on)
        else -> tr(R.string.phone_root_commands_sub)
    }
    val WIFI_NOT_ALLOWED_LINE: String get() = tr(R.string.phone_wifi_not_allowed_line)

    val REPAIR: String get() = tr(R.string.phone_repair)
    val REPAIR_SUBTITLE: String get() = tr(R.string.phone_repair_sub)

    // ---------- Conversation page (when mobile operation is unavailable) ----------

    val DEGRADED_LINE: String get() = tr(R.string.phone_degraded)
    val DEGRADED_ACTION: String get() = tr(R.string.chat_go_settings)

    // ---------- Notification ----------

    val CHANNEL_NAME: String get() = tr(R.string.phone_channel)
    val NOTIFY_ENTER_TITLE: String get() = tr(R.string.phone_notify_enter_title)
    val NOTIFY_ENTER_TEXT: String get() = tr(R.string.phone_notify_enter_text)
    val NOTIFY_WINDOW_FOUND: String get() = tr(R.string.phone_notify_window_found)
    /** If you don't fill in a 6-digit number, say in the notification on the spot, 'Don't try.' */
    val NOTIFY_CODE_INVALID: String get() = tr(R.string.phone_notify_code_invalid)

    /** If the pairing phase fails, the notification says: if the code is incorrect, expired, or if the window closes, you have to get a new code and fill it out again. */
    fun notifyRetry(f: BuiltinShellFailure): String = when (f) {
        BuiltinShellFailure.WrongCode -> tr(R.string.phone_notify_retry_code)
        BuiltinShellFailure.PairingWindowClosed -> tr(R.string.phone_notify_retry_window)
        else -> failure(f).title
    }
    val NOTIFY_ACTION: String get() = tr(R.string.phone_notify_action)
    val NOTIFY_INPUT_LABEL: String get() = tr(R.string.phone_notify_input)
    val NOTIFY_WORKING: String get() = tr(R.string.phone_notify_working)
    val NOTIFY_DONE_TITLE: String get() = tr(R.string.phone_notify_done_title)
    val NOTIFY_DONE_TEXT: String get() = tr(R.string.phone_notify_done_text)
    val NOTIFY_PROBLEM_TEXT: String get() = tr(R.string.phone_notify_problem)
}
