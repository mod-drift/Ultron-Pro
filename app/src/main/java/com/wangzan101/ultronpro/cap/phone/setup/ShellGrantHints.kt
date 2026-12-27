package com.wangzan101.ultronpro.cap.phone.setup

import androidx.annotation.StringRes
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.device.VendorFamily
import com.wangzan101.ultronpro.device.DeviceProfiles

/**
 * After debugging, when connection authorization restrictions or system settings fail, a line like "Where to change it" is applied. Many systems have an additional safety switch in the "Developer Options",
 * When closed (or enabled), the shell identity cannot grant permissions or write settings, or reboot the granted permissions.
 * Name the switch by manufacturer family (device file [DeviceProfiles.family]); If you can't recognize it, give a general hint.
 * Continue branding: Add a line to that group in [hintFor], and add the copy to the strings_recovery.xml of each language.
 */
object ShellGrantHints {
    @StringRes
    fun hintFor(family: VendorFamily = DeviceProfiles.family): Int =
        when (family) {
            // ColorOS / OxygenOS / realme UI: "Disable permission monitoring" in Developer Options
            VendorFamily.Oplus -> R.string.rec_hint_oplus
            // MIUI / HyperOS: "USB Debugging (Security Settings)" in Developer Options
            VendorFamily.Xiaomi -> R.string.rec_hint_xiaomi
            else -> R.string.rec_hint_generic
        }
}
