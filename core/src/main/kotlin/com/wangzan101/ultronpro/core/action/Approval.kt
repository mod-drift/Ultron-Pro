package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance

/**
 * A risk-level action (recorded in the approval record, verifying that the task has done external work). [Read] Move between interfaces only by looking or only; [Change] Modify things on the interface (click, type);
 * [External] To hand something over to someone else (send, submit); [Irreversible] Unable to recover (payment, order, delete); [Unknown] What is unclear?
 */
enum class ActionRisk { Read, Change, External, Irreversible, Unknown;

    /** It will affect the world beyond the screen (or whether it will happen). */
    val outward: Boolean get() = this == External || this == Irreversible || this == Unknown
}

/**
 * When [payment] is true, this step really costs money (payment, order, or confirmation when the payable amount appears on the screen): ask the user first when asking.
 * [[ask] When not null, it means it is not on the screen. The tool declares the steps to be asked according to the parameters this time (dialing, resetting, clearing). When asking, it first asks the user.
 * It is what users are shown to; Agree to only allow this step, word for word.
 */
data class Risk(val level: ActionRisk, val payment: Boolean = false, val ask: ConfirmationRequest? = null) {
    /**
     * Whether this kind of confirmation can be "allowed for all similar tasks in this task": Tools can declare the required questions ([ask]) and all steps that cost no money (such as dialing);
     * Only the money was asked, as usual. Release is categorized by category (action, app, object); if you change targets, ask as usual.
     */
    val taskWide: Boolean get() = ask != null && !payment
}

/**
 * User selection on the confirmation card: Agree this time, all peers in this task agree ([Task]; if you spend money, confirmation will not be given, see [Risk.taskWide];
 * See [com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate.sameKind]), or disagree.
 */
enum class ConfirmChoice { Once, Task, Deny;

    val approved: Boolean get() = this != Deny
}

/** Inquiry / Autonomy: Is this the current autonomous mode? (If switching to autonomous mode, the task you are running will start from the next step). Provided by settings, replaced with fixed values in testing. */
fun interface ApprovalSettings {
    /** Autonomous model: No payment is asked first. */
    fun autonomous(): Boolean

    companion object {
        /** Inquiry (default): Payment and tools declare the steps to ask (dial-up, reset clear, see [Risk.ask]) first. */
        val ASK = ApprovalSettings { false }
    }
}

sealed interface Approval {
    /** No need to ask. */
    data object Allow : Approval
    /** Require the user's consent this time (if there is one-time consent, verify and use it). */
    data object Ask : Approval
    /** This operation cannot require user consent and must be stopped. */
    data object Deny : Approval
}

/**
 * Examination and judgment determine: pure function. There are only three types of questions to ask: spending money (only on the phone), and tools declaring questions (dialing, resetting and clearing, see [Risk.ask]).
 * The owner's own tasks ([RunProvenance.ownerTask]]: the irreversible steps (sending a text, deleting a message, hanging up) on the phone, private chat channels, or scheduled times;
 * If you want to ask, ask on your phone; in the channel chat, ask in the private chat; for scheduled tasks, ask the channel the owner is bound to (if you can't get it, don't do it).
 * Group chats, computer-delivered (MCP), and subtasks remain as usual: spending money, asking questions, and irreversible tasks are all avoided.
 */
object ApprovalPolicy {
    fun decide(risk: Risk, run: RunProvenance = RunProvenance()): Approval = when {
        // Payment is only made via phone, and someone asks when they're around
        risk.payment -> if (run.origin == RunOrigin.Ui && run.attendance != Attendance.Unattended) Approval.Ask else Approval.Deny
        // Group chat, computer, sub-tasks: I don't do anything I need to ask or irreversible; Read-only, interface changes, external but reversible applications are followed
        !run.ownerTask -> if (risk.ask != null || risk.level == ActionRisk.Irreversible) Approval.Deny else Approval.Allow
        risk.ask == null -> Approval.Allow
        // No one on the phone (unattended mobile tasks) cannot be asked; Scheduled tasks ask whether you can get it depends on whether there is a bound channel on the asking side
        run.origin == RunOrigin.Ui && run.attendance == Attendance.Unattended -> Approval.Deny
        else -> Approval.Ask
    }
}
