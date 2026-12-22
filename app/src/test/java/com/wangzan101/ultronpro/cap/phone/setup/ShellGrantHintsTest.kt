package com.wangzan101.ultronpro.cap.phone.setup

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.device.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class ShellGrantHintsTest {
    /** Get the prompt for the roll call switch according to the manufacturer or brand (regardless of case); if you cannot recognize or read, go to the general prompt. */
    @Test
    fun picksTheVendorHintByManufacturerOrBrandAndFallsBackToGeneric() {
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OnePlus", "OnePlus")))
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OPPO", "OPPO")))
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("realme", "realme")))
        assertEquals(R.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Redmi")))
        assertEquals(R.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("unknown", "POCO")))
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Google", "google")))
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family(null, null)))
        // Official emulator based on file Google
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
    }
}
