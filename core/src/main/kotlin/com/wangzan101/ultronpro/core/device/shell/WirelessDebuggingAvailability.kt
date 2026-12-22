package com.wangzan101.ultronpro.core.device.shell

/**
 * Is there wireless debugging in the system?
 *
 * The original version (from Android 11) will write `adb_wifi_enabled` as 0 or 1 according to the current state when booting, so it can be read whether it is on or off; this item has never been available.
 * This means that the system is not debugged with wireless. China has reserved this for EMUI/HarmonyOS, but has developed the portal and "enabled wireless debugging on this network"
 * . Turn it on and press it again, it is already open (this network was previously allowed)
 * Just treat it as normal, so as not to lose the still usable connection.
 */
object WirelessDebuggingAvailability {
    fun missing(settingValue: String?, vendorRemovesIt: Boolean): Boolean =
        settingValue == null || (settingValue != "1" && vendorRemovesIt)
}
