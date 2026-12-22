package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import org.junit.Assert.assertEquals
import org.junit.Test

class ApprovalPolicyTest {
    private val ask = ConfirmationRequest(IrrevAction.other, "10086", "Call 10086", null, "calls")

    @Test fun mandatoryRisksAskAndLowRiskRuns() {
        for (level in ActionRisk.entries) {
            val mandatory = level == ActionRisk.External || level == ActionRisk.Irreversible || level == ActionRisk.Unknown
            assertEquals("$level", if (mandatory) Approval.Ask else Approval.Allow, ApprovalPolicy.decide(Risk(level)))
            assertEquals("$level payment", Approval.Ask, ApprovalPolicy.decide(Risk(level, payment = true)))
            assertEquals("$level ask", Approval.Ask, ApprovalPolicy.decide(Risk(level, ask = ask)))
        }
    }

    @Test fun everyOriginAndAttendance() {
        for (origin in RunOrigin.entries) for (attendance in Attendance.entries) for (group in listOf(false, true)) for (level in ActionRisk.entries) {
            val run = RunProvenance(origin, attendance, group)
            val owner = !group && origin in setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Trigger)
            // Actions that must be identified (external, destructive, invisible): the owner of the aircraft asked for it, and did nothing; the mobile phone was not used to do it while it was still on time
            val mandatory = level == ActionRisk.External || level == ActionRisk.Irreversible || level == ActionRisk.Unknown
            val expected = if (!mandatory) Approval.Allow
            else if (owner && !(origin == RunOrigin.Ui && attendance == Attendance.Unattended)) Approval.Ask else Approval.Deny
            assertEquals("$run $level", expected, ApprovalPolicy.decide(Risk(level), run))
            // Money spent: only on the phone, when people are present; nothing else
            val pay = if (origin == RunOrigin.Ui && attendance != Attendance.Unattended) Approval.Ask else Approval.Deny
            assertEquals("$run $level payment", pay, ApprovalPolicy.decide(Risk(level, payment = true), run))
            // Dialing, re-vacating, etc. statements are asked: the same rule as the action that must be confirmed
            val asks = if (owner && !(origin == RunOrigin.Ui && attendance == Attendance.Unattended)) Approval.Ask else Approval.Deny
            assertEquals("$run $level ask", asks, ApprovalPolicy.decide(Risk(level, ask = ask), run))
        }
    }
}
