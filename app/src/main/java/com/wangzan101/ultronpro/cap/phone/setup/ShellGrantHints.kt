package com.wangzan101.ultronpro.cap.phone.setup

import androidx.annotation.StringRes
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.device.VendorFamily
import com.wangzan101.ultronpro.device.DeviceProfiles

/**
 * The sentence "Where to change" is attached to the failure to debug the access permissions, change the system settings
 * When it is closed (or opened), the shell identity cannot grant permissions or write settings, or the granted permissions will be revoked after restarting.
 * Name the switch according to the manufacturer family (device profile [DeviceProfiles.family]); if it is not recognized, a general prompt will be given.
 * Add brand: Add a line for that family in [hintFor], and add copy to strings_recovery.xml in each language.
 */
object ShellGrantHints {
    @StringRes
    fun hintFor(family: VendorFamily = DeviceProfiles.family): Int =
        when (family) {
            // ColorOS / OxygenOS / realme UI:"Prohibit Permission Control" in Developer Options
            VendorFamily.Oplus -> R.string.rec_hint_oplus
            // "USB Debug" (security settings) in the MIUI 1KT HyperOS: developer option
            VendorFamily.Xiaomi -> R.string.rec_hint_xiaomi
            else -> R.string.rec_hint_generic
        }
}
