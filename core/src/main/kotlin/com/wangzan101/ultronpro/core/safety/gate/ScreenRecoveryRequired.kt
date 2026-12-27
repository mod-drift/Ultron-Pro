package com.wangzan101.ultronpro.core.safety.gate

/** During the waiting period, a lock screen cycle occurred: the prepared screen writing actions were scheduled according to the old screen, so the current screen was reread first before deciding what to do. */
class ScreenRecoveryRequired : Exception()
