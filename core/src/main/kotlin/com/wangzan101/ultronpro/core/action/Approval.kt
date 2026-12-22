package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance

/**
 * The risk level of an action (recorded in the approval record, and verified based on this to know that the task has done external things). [Read] Just look or move between interfaces; [Change] Change things on the interface (click, type);
 * [External] delivers things to others (send, submit); [Irreversible] does not get them back (payment, bill, delete); [Unknown] can't see what it is.
 */
enum class ActionRisk { Read, Change, External, Irreversible, Unknown;

    /** Will affect the world outside the screen (or not sure if it will). */
    val outward: Boolean get() = this == External || this == Irreversible || this == Unknown
}

/**
 * When [payment] is true, this step really costs money (payment, ordering, or confirmation when there is an amount due on the screen): ask the user first when asking.
 * [ask] When it is not empty, it is not on the screen. The tool declares the step to ask (dial, reset and clear) according to the parameters this time. When asking, it also asks the user first.
 * This is what is shown to the user; agree to only release the verbatim step.
 */
data class Risk(val level: ActionRisk, val payment: Boolean = false, val ask: ConfirmationRequest? = null) {
    /**
     * This type of confirmation is "permissible to all the same people in this mission": a tool statement ([ask]) can be asked, a non-cost step (e.g. dial-up) can be made
     * Only those who spend money still ask every time. Releases are divided into categories (actions, apps, objects), and you still have to change objects.
     */
    val taskWide: Boolean get() = ask != null && !payment

    /**
     * A type of action that must be explicitly agreed by the user: payment/order, phone call, external sending/submission, destructive deletion, risk of tool declaration
     * (Uninstall, clear data, root command, etc.) and actions that cannot be seen clearly. Autonomous mode cannot skip these confirmations; read-only and normal interface changes can still be done autonomously.
     */
    val mandatory: Boolean get() = payment || ask != null || level == ActionRisk.External || level == ActionRisk.Irreversible || level == ActionRisk.Unknown
}

/**
 * Users ' choice to confirm cards: yes this time, all the same in this mission ([Task], no confirmation of money, see [Risk.taskWide]);
 * For similar information, see [com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate.sameKind]), or disagree.
 */
enum class ConfirmChoice { Once, Task, Deny;

    val approved: Boolean get() = this != Deny
}

/** Query / Autonomous: Is it in autonomous mode at this moment (when it is switched to autonomous mode midway, the running task will follow it from the next step). Provided by the settings, it is changed to a fixed value in the test. */
fun interface ApprovalSettings {
    /** Autonomous mode: Don’t even ask for payment first. */
    fun autonomous(): Boolean

    companion object {
        /** Ask (default): Ask about the steps required for payment and tool declaration (dial, reset and clear, see [Risk.ask]) first. */
        val ASK = ApprovalSettings { false }
    }
}

sealed interface Approval {
    /** No need to ask. */
    data object Allow : Approval
    /** User consent is required this time (check and use it if there is a one-time agreement). */
    data object Ask : Approval
    /** This operation cannot ask the user for consent, and the action must be stopped. */
    data object Deny : Approval
}

/**
 * Review decision: pure function. There are only three types of questions to ask: spending money (ask only on mobile phones), and tools stating that you want to ask (dial, reset and clear, see [Risk.ask]).
 * The owner of the aircraft does this in his own mission ([RunProvenance.ownerTask]: on the phone, the owner's private chat, fixed time) as an irreversible step (sMS, delete, hang up);
 * If you want to ask, ask on the mobile phone, ask on the channel in the private chat, and ask the channel bound to the owner for scheduled tasks (if you can’t ask, don’t do it).
 * Group chat, computer-delivered (MCP), and subtasks are still the same: spend money, ask questions, and do nothing that is irreversible.
 */
object ApprovalPolicy {
    /**
     * When [requireMandatory] is true (autonomous mode), in addition to the original rules, the action of [Risk.mandatory] must also be confirmed:
     * Risks related to payment, phone calls, external sending/submission, destructive deletion, tool declaration (uninstallation, data clearing, root command, etc.) and actions where it is unclear what to do.
     * These confirmations cannot be skipped in autonomous mode; read-only and normal interface changes can still be made autonomously.
     */
    fun decide(risk: Risk, run: RunProvenance = RunProvenance(), requireMandatory: Boolean = true): Approval = when {
        // Payment is only made on mobile phone and when someone is around
        risk.payment -> if (run.origin == RunOrigin.Ui && run.attendance != Attendance.Unattended) Approval.Ask else Approval.Deny
        requireMandatory && risk.mandatory -> when {
            !run.ownerTask -> Approval.Deny
            run.origin == RunOrigin.Ui && run.attendance == Attendance.Unattended -> Approval.Deny
            else -> Approval.Ask
        }
        // Group chats, computers, subtasks: ask, do nothing irreversible; read only, change interfaces, external but revokable
        !run.ownerTask -> if (risk.ask != null || risk.level == ActionRisk.Irreversible) Approval.Deny else Approval.Allow
        risk.ask == null -> Approval.Allow
        // No one on the phone (unmanned cell phone mission) can ask; the timed task is to ask the side that was asked whether there was a binding channel
        run.origin == RunOrigin.Ui && run.attendance == Attendance.Unattended -> Approval.Deny
        else -> Approval.Ask
    }
}
