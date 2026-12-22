package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.cap.phonedata.PHONE_DATA
import com.wangzan101.ultronpro.core.cap.root.ROOT_CONFIRM_APP
import com.wangzan101.ultronpro.i18n.tr
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.task.alertQuietly
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.tool.PACKAGE_NAME_RE

/**
 * Confirm text on cards and notifications. Fields are written by the model: they can only be used as plain text (no tags are parsed);
 * Newlines and line separators are pressed into spaces, and control characters, zero-width characters and text direction control characters are removed;
 * The fields are marked with "..." and "finger" and cannot be used to spell a false "-value:" field.
 */
object ConfirmationCopy {
    /** The number of words displayed in that line when collapsed. */
    const val CONTENT_MAX = 60
    /** The maximum number of words displayed in expanded cards and notifications (the same as the upper limit when reporting). */
    const val DETAIL_MAX = 200
    /** Confirm the instructions on the card: You only need to agree to the operation of spending money, and you only agree to this once each time. */
    val NOTE: String get() = tr(R.string.confirm_note)

    fun actionLabel(action: IrrevAction): String = when (action) {
        IrrevAction.send -> tr(R.string.chat_send)
        IrrevAction.pay -> tr(R.string.confirm_pay)
        IrrevAction.delete -> tr(R.string.confirm_delete)
        IrrevAction.order -> tr(R.string.confirm_order)
        IrrevAction.submit -> tr(R.string.confirm_submit)
        IrrevAction.other -> tr(R.string.confirm_other)
    }

    /** root command is not in any App: the card title says root command, "Where" says the whole cell phone, and the whole message is displayed (only if something is changed). */
    private fun root(r: ConfirmationRequest) = r.app == ROOT_CONFIRM_APP

    fun title(r: ConfirmationRequest) = tr(R.string.confirm_title, if (root(r)) tr(R.string.confirm_root) else actionLabel(r.action))

    /** ♪ The line that's closed ♪:"At the... <App Synchronising folder> · Object:<To whom?> · Contents:<Front 60 Word> · Amount:<How much?>」;Empty field does not write. */
    fun body(r: ConfirmationRequest, appName: String): String = fields(r, appName, CONTENT_MAX).joinToString(" · ")

    /** Expanded card and notification large text: one field per line, with complete content displayed (up to 200 words). */
    fun detail(r: ConfirmationRequest, appName: String): String = fields(r, appName, if (root(r)) Int.MAX_VALUE else DETAIL_MAX).joinToString("\n")

    /** Confirmation instructions from the task board to the front desk. When the tool declares itself, app is the capability number and is not used as the application name. */
    fun deskPrompt(r: ConfirmationRequest, appLabel: (String) -> String): String {
        if (r.app == "ultronpro:$PHONE_DATA") {
            // The PhoneDataWrite is for the "app Operating Package Name".
            val parts = r.target.split(' ', limit = 4)
            val pkg = parts.getOrNull(2)?.takeIf(PACKAGE_NAME_RE::matches)
            if (parts.first() == "app" && pkg != null) {
                val name = plain(appLabel(pkg))
                when (parts[1]) {
                    "clear_data" -> return tr(R.string.confirm_clear_app_data, name)
                    "uninstall" -> return tr(R.string.confirm_uninstall_app, name)
                }
            }
        }
        val name = r.app.takeIf(PACKAGE_NAME_RE::matches)?.let(appLabel)?.takeUnless { it == r.app }
        return (listOf(title(r)) + fields(r, name, DETAIL_MAX)).joinToString(" · ")
    }

    private fun fields(r: ConfirmationRequest, appName: String?, contentMax: Int): List<String> {
        val content = plain(r.content).let { if (it.length > contentMax) it.takeWhole(contentMax) + "…" else it }
        // app may be a capability number when the tool is declared by itself (`ultronpro:gallery`, for example, see [deskPrompt]), not an application name: appLabel is returned when it cannot read the display name, this one is not written
        val app = if (root(r)) tr(R.string.confirm_root_where) else appName?.takeUnless { CAPABILITY_ID.containsMatchIn(it) }?.let(::plain)
        return listOfNotNull(
            app?.let { tr(R.string.confirm_in_app, it) },
            plain(r.target).takeIf { it.isNotEmpty() }?.let { tr(R.string.confirm_target, it) },
            content.takeIf { it.isNotEmpty() }?.let { tr(R.string.confirm_content, it) },
            r.amount?.let(::plain)?.takeIf { it.isNotEmpty() }?.let { tr(R.string.payment_amount, it) },
        )
    }

    private val INVISIBLE = Regex("[\\u061C\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")
    private val SPACES = Regex("[\\s\\u2028\\u2029\\u0085\\u00A0\\u3000]+")
    /** The capability number reported by the tool (`ultronpro:gallery`, `ultronpro:phonedata` and the like): not the application name. */
    private val CAPABILITY_ID = Regex("^ultronpro:")

    private fun plain(s: String) = s.replace(INVISIBLE, "").replace(SPACES, " ")
        .filterNot { Character.isISOControl(it) }
        .replace('·', '/').replace(':', '∶').replace('：', '∶')
        .trim()
}

/** Confirms the sharp announcement of the level: and takes over the same high priority channel, the button "yes" "no" */
object ConfirmationNotifier {
    /** Notification buttons and card buttons bring it, and the service discards answers clicked on old notifications and old cards accordingly. */
    const val EXTRA_REQUEST = "confirmation_request"

    /** The display name of the App; use the package name when it cannot be read (not installed, the package is not visible). */
    fun appLabel(context: Context, packageName: String): String = if (packageName == ROOT_CONFIRM_APP) tr(R.string.confirm_root_where) else try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().ifBlank { packageName }
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }

    /** Declaring a number each time: a new waiting state is created for each declaration in the loop. The service and interface in the same process get the same object. */
    fun requestKey(state: TaskState.WaitingConfirmation): Int = System.identityHashCode(state)

    /** Button Intent data: Each notification and each button is different. The system will not replace the button on the old notification with the newly declared one. */
    fun intentData(key: Int, approve: Boolean, forTask: Boolean = false) =
        "ultronpro-confirm://request/$key/" + if (!approve) "decline" else if (forTask) "approve-task" else "approve"

    fun build(
        context: Context, channel: String, state: TaskState.WaitingConfirmation, service: Class<*>, approveAction: String, declineAction: String,
        contentIntent: PendingIntent,
        /** Several tasks are identified by a request code and then [runExtra] is shown with a button. */
        codeOffset: Int = 0,
        runExtra: Pair<String, String>? = null,
        /** Still sending but no sound or banner popping up (when the suspended capsule is being displayed), see [alertQuietly]. */
        quiet: Boolean = false,
        /** The government has given one more button to the "[TaskState.WaitingConfirmation.taskWide]" and this confirmation allows for the selection of the "[TaskState.WaitingConfirmation.taskWide]" (the same type as in this mission). */
        approveTaskAction: String? = null,
    ): Notification {
        val r = state.request
        val key = requestKey(state)
        val app = appLabel(context, r.app)
        fun button(title: Int, action: String, approve: Boolean, code: Int, forTask: Boolean = false): Notification.Action {
            val pi = PendingIntent.getService(
                context, code + codeOffset,
                Intent(context, service).setAction(action).setData(Uri.parse(intentData(key, approve, forTask))).putExtra(EXTRA_REQUEST, key)
                    .apply { runExtra?.let { (k, v) -> putExtra(k, v) } },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
            )
            return Notification.Action.Builder(null, context.getString(title), pi).apply {
                // You need to unlock the lock first
                if (approve && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true)
            }.build()
        }
        // The only type of operation that you want to agree to is shown on the screen, and the object and content are unlocked before you see it
        val public = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ConfirmationCopy.title(r))
            .setContentText(context.getString(R.string.confirmation_locked_hint))
            .build()
        return Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ConfirmationCopy.title(r))
            .setContentText(ConfirmationCopy.body(r, app))
            .setStyle(Notification.BigTextStyle().bigText(ConfirmationCopy.detail(r, app)))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .addAction(button(R.string.action_approve, approveAction, true, 20))
            .apply { if (state.taskWide && approveTaskAction != null) addAction(button(R.string.confirm_allow_task, approveTaskAction, true, 22, forTask = true)) }
            .addAction(button(R.string.action_decline, declineAction, false, 21))
            .apply { if (quiet) alertQuietly() }
            .build()
    }
}
