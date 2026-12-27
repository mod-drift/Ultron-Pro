package com.wangzan101.ultronpro.cap.phone.setup

import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import com.wangzan101.ultronpro.core.device.VendorFamily
import com.wangzan101.ultronpro.core.device.shell.WirelessDebuggingAvailability
import com.wangzan101.ultronpro.device.DeviceProfiles

/**
 * Directs the system switch to be viewed and the Intent that jumps to the corresponding settings page.
 * "USB Debugging" and "Wireless Debugging" do not have public redirects: go to Developer Options and highlight that line as set in the original version; Phones that don't recognize this feature are stuck at the top of the developer options.
 */
object DeveloperSettings {
    /** Original global settings; Unpublished constants, read by name. */
    const val ADB_WIFI_ENABLED = "adb_wifi_enabled"
    /** The key in the "Wireless Debugging" line in the original developer options is used for highlighting. */
    private const val WIRELESS_DEBUGGING_KEY = "toggle_adb_wireless"
    /** The key in the "USB Debugging" line in the original developer options. */
    private const val USB_DEBUGGING_KEY = "enable_adb"
    private const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
    private const val EXTRA_SHOW_FRAGMENT_ARGS = ":settings:show_fragment_args"

    val developerOptionsUri: Uri = Settings.Global.getUriFor(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
    val wirelessDebuggingUri: Uri = Settings.Global.getUriFor(ADB_WIFI_ENABLED)
    val usbDebuggingUri: Uri = Settings.Global.getUriFor(Settings.Global.ADB_ENABLED)

    fun developerOptions(cr: ContentResolver): Boolean =
        Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    /** If you never wrote this item (never opened it), count it as closed; Phones that don't read correctly are covered by the "I have turned on" button on the boot screen. */
    fun wirelessDebugging(cr: ContentResolver): Boolean = Settings.Global.getInt(cr, ADB_WIFI_ENABLED, 0) == 1

    /**
     * There is no wireless debugging item in the system. In the original version (Android 11 and later), this setting is always written as 0 or 1 at startup, so it can be read whether it's on or off;
     * If this option has never appeared, it means the system does not include wireless debugging. Huawei EMUI/HarmonyOS retains this option but removes both the entry and confirmation boxes from the developer options
     * (Writing 1 will be dialed back to 0 by the system; Logcat has AdbDebuggingManager and cannot find WifiDebuggingActivity). When closed, press 'No Count';
     * It was already open and available as usual. If you make an error while reading (the system won't allow you to read) and can't draw conclusions, just count as 'yes'.
     */
    fun wirelessDebuggingMissing(cr: ContentResolver): Boolean = runCatching {
        WirelessDebuggingAvailability.missing(
            Settings.Global.getString(cr, ADB_WIFI_ENABLED),
            vendorRemovesIt = DeviceProfiles.family == VendorFamily.Huawei,
        )
    }.getOrDefault(false)

    /**
     * The system cannot open the "Developer Options" page: the Intent you skipped to has no page to connect to (some runtime environments do not include Android system settings).
     * If you can't ask (the system won't allow you to ask), don't draw a conclusion, just count as having a chance.
     */
    fun developerOptionsPageMissing(pm: PackageManager): Boolean =
        runCatching { pm.resolveActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), 0) == null }.getOrDefault(false)

    /**
     * Set the wireless debug switch to 'On' (you must have permission to modify system settings). Write rejected (throwing exceptions or returning false) returns false;
     * After writing, the system may immediately dial back (see [com.wangzan101.ultronpro.core.device.shell.WirelessDebuggingAutoOn]), and the caller reads it again.
     */
    fun turnOnWirelessDebugging(cr: ContentResolver): Boolean = runCatching { writeWirelessDebuggingOn(cr) }.getOrDefault(false)

    /** Same as [turnOnWirelessDebugging], but throws exceptions when writes are rejected, so the system-provided reasons can be brought to the interface. */
    fun writeWirelessDebuggingOn(cr: ContentResolver): Boolean = Settings.Global.putInt(cr, ADB_WIFI_ENABLED, 1)

    fun usbDebugging(cr: ContentResolver): Boolean = Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1

    /** "About Phones"—the version number is here (some phones are listed under "Software Information" below). */
    fun aboutPhone(): List<Intent> = listOf(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS), Intent(Settings.ACTION_SETTINGS))

    fun developerOptionsPage(): List<Intent> = listOf(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), Intent(Settings.ACTION_SETTINGS))

    fun usbDebuggingPage(): List<Intent> = highlighted(USB_DEBUGGING_KEY)

    fun wirelessDebuggingPage(): List<Intent> = highlighted(WIRELESS_DEBUGGING_KEY)

    private fun highlighted(key: String): List<Intent> {
        val highlight = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(EXTRA_FRAGMENT_ARG_KEY, key)
            .putExtra(EXTRA_SHOW_FRAGMENT_ARGS, Bundle().apply { putString(EXTRA_FRAGMENT_ARG_KEY, key) })
        return listOf(highlight) + developerOptionsPage()
    }

    fun wifiPage(): List<Intent> = listOf(Intent(Settings.ACTION_WIFI_SETTINGS), Intent(Settings.ACTION_SETTINGS))
}
