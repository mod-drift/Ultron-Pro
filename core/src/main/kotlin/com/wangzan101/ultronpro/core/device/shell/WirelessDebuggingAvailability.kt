package com.wangzan101.ultronpro.core.device.shell

/**
 * Is there a wireless debugging option in the system?
 *
 * The original version (Android 11 and later) writes `adb_wifi_enabled` as 0 or 1 at startup according to the current state, so it can be read whether it's on or off; There was never this item,
 * This indicates that the system does not include wireless debugging. Huawei EMUI/HarmonyOS retains this option but restores the entry and "Allow wireless debugging on this network" in the developer options
 * Delete the confirmation box as well: writing 1 will be dialed back to 0 by the system, and there's nowhere to open it on the interface. When closed, also count as 'not counted'; Already enabled (previously allowed this network)
 * Just treat it as usual, so you don't lose any usable connections.
 */
object WirelessDebuggingAvailability {
    fun missing(settingValue: String?, vendorRemovesIt: Boolean): Boolean =
        settingValue == null || (settingValue != "1" && vendorRemovesIt)
}
