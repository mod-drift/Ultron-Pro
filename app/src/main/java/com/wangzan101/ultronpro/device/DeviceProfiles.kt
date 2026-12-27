package com.wangzan101.ultronpro.device

import android.os.Build
import com.wangzan101.ultronpro.core.device.DeviceIdentity
import com.wangzan101.ultronpro.core.device.DeviceProfile
import com.wangzan101.ultronpro.core.device.VendorFamily
import java.util.concurrent.TimeUnit

/** Native [DeviceProfile]: Reading the Build field and system properties are left to the core for judgment, and are only read once in the process. */
object DeviceProfiles {
    private const val PROPERTY_TIMEOUT_MS = 500L

    /** It only looks at the manufacturer and brand, and does not read the system properties. It can also be used on the main thread. */
    val family: VendorFamily by lazy { DeviceProfile.family(Build.MANUFACTURER, Build.BRAND, Build.PRODUCT) }

    /** A complete file with system skin and version; the getprop process needs to be started for the first time and fetched in the background thread. */
    val current: DeviceProfile by lazy {
        DeviceProfile.resolve(Build.MANUFACTURER, Build.BRAND, Build.PRODUCT, Build.DISPLAY, Build.VERSION.INCREMENTAL, ::readProperty)
    }

    /** Manufacturer, model, system version, ABI: feedback template, diagnostic information, and compatibility self-test share this copy. */
    val identity: DeviceIdentity by lazy {
        DeviceIdentity(Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.toList())
    }

    private fun readProperty(name: String): String? = runCatching {
        val process = ProcessBuilder("/system/bin/getprop", name).start()
        try {
            if (!process.waitFor(PROPERTY_TIMEOUT_MS, TimeUnit.MILLISECONDS) || process.exitValue() != 0) return@runCatching null
            process.inputStream.bufferedReader().use { it.readLine() }
        } finally {
            process.destroy()
        }
    }.getOrNull()
}
