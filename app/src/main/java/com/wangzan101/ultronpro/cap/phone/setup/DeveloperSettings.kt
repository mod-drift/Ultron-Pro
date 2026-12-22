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
 * Guide the system switches to be viewed, and the Intent to jump to the corresponding settings page.
 * The "USB debug" "wire debug" does not have open jump-in: developer options, and highlight the line as set in the original version; mobile phones that do not recognize this parameter stop at the top of the developer 's option.
 */
object DeveloperSettings {
    /** The original global setting item; undisclosed constant, read by name. */
    const val ADB_WIFI_ENABLED = "adb_wifi_enabled"
    /** Original Developer option for the "wire debugging" line of key to highlight. */
    private const val WIRELESS_DEBUGGING_KEY = "toggle_adb_wireless"
    /** key in the original developer option. */
    private const val USB_DEBUGGING_KEY = "enable_adb"
    private const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
    private const val EXTRA_SHOW_FRAGMENT_ARGS = ":settings:show_fragment_args"

    val developerOptionsUri: Uri = Settings.Global.getUriFor(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
    val wirelessDebuggingUri: Uri = Settings.Global.getUriFor(ADB_WIFI_ENABLED)
    val usbDebuggingUri: Uri = Settings.Global.getUriFor(Settings.Global.ADB_ENABLED)

    fun developerOptions(cr: ContentResolver): Boolean =
        Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    /** No one wrote about it (never opened) and it was closed; the unreadable cell phone was in the "I have opened" corner of the guide page. */
    fun wirelessDebugging(cr: ContentResolver): Boolean = Settings.Global.getInt(cr, ADB_WIFI_ENABLED, 0) == 1

    /**
     * There is no wireless debugging item in the system. The original version (Android 11 onwards) will always write this setting as 0 or 1 according to the current state when it is turned on, so it can be read whether it is on or off;
     * There is no such item, indicating that the system does not have wireless debugging. Huawei EMUI/HarmonyOS retains this item, but deletes the entry and confirmation box in the developer options.
     * (Writing 1 will be dialed back to 0 by the system. In the logcat, AdbDebuggingManager cannot find WifiDebuggingActivity). When it is turned off, it will also be ignored;
     * Act as usual when it is already open. If an error occurs while reading (the system does not allow reading), if you do not draw a conclusion, just assume it is correct.
     */
    fun wirelessDebuggingMissing(cr: ContentResolver): Boolean = runCatching {
        WirelessDebuggingAvailability.missing(
            Settings.Global.getString(cr, ADB_WIFI_ENABLED),
            vendorRemovesIt = DeviceProfiles.family == VendorFamily.Huawei,
        )
    }.getOrDefault(false)

    /**
     * The system does not have a Developer Options page: Skipping past Intent does not have a page connection (some run environments do not have an Android system settings).
     * If you can’t ask (the system won’t let you ask), if you don’t draw a conclusion, just take it as it comes.
     */
    fun developerOptionsPageMissing(pm: PackageManager): Boolean =
        runCatching { pm.resolveActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), 0) == null }.getOrDefault(false)

    /**
     * Write the wireless debugging switch to open (authorization to modify system settings is required). Write is rejected (throws an exception or returns false) and returns false;
     * After writing, the system may dial it back immediately (see [com.wangzan101.ultronpro.core.device.shell.WirelessDebuggingAutoOn]), and the caller will read it again.
     */
    fun turnOnWirelessDebugging(cr: ContentResolver): Boolean = runCatching { writeWirelessDebuggingOn(cr) }.getOrDefault(false)

    /** Same as [turnOnWirelessDebugging], except that the exception is thrown when the write is rejected, so that the reason given by the system can be brought to the interface. */
    fun writeWirelessDebuggingOn(cr: ContentResolver): Boolean = Settings.Global.putInt(cr, ADB_WIFI_ENABLED, 1)

    fun usbDebugging(cr: ContentResolver): Boolean = Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1

    /** "On the cell phone," the version number is here. */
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
