package com.wangzan101.ultronpro.cap.phone.setup

import com.wangzan101.ultronpro.core.device.DeviceProfile
import com.wangzan101.ultronpro.core.device.SystemSkin
import com.wangzan101.ultronpro.core.device.VendorFamily
import com.wangzan101.ultronpro.device.DeviceProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class DeveloperOptionsStart { AboutPhone, DeveloperOptions }

internal enum class DeveloperOptionsAction { TapVersion, EnableSwitch }

internal enum class WirelessSetupLayout { Standard, DetailsSwitch, DeveloperOptionsSwitch }

internal data class DeveloperOptionsProfile(
    val start: DeveloperOptionsStart,
    val intermediateLabels: Set<String> = emptySet(),
    val targetLabels: Set<String>,
    val action: DeveloperOptionsAction,
    val targetResourceNames: Set<String> = emptySet(),
    val maxVersionTaps: Int = 9,
    val wirelessLayout: WirelessSetupLayout = WirelessSetupLayout.DetailsSwitch,
)

/**
 * The developer option entrance provided by the system is selected by ROM and major version. Recognized ROMs only assist the verified major version, other versions return null and are manually operated by the user;
 * Unrecognized brands are tested on the original Anzor (AOSP) set page and the guidance page is returned to manual steps when it is not called.
 */
internal object DeveloperOptionsProfiles {
    private val buildNumberLabels = setOf("Build number", "Version Number", "Version Number", "Version number", "Version Number")
    private val aosp = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = buildNumberLabels,
        action = DeveloperOptionsAction.TapVersion,
        targetResourceNames = setOf("build_number"),
        maxVersionTaps = 7,
        wirelessLayout = WirelessSetupLayout.Standard,
    )
    // Samsung One UI: "Revision Number" in "Software Information" under "Aidephone"
    private val oneUi = aosp.copy(intermediateLabels = setOf("Software information", "Software Information", "Software Information", "Software Information"))
    private val hyperOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = setOf("OS version", "OS version", "OS Version"),
        action = DeveloperOptionsAction.TapVersion,
    )
    private val miui = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = setOf("MIUI version", "MIUI version", "MIUI Version"),
        action = DeveloperOptionsAction.TapVersion,
    )
    private val colorOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        intermediateLabels = setOf("Version", "Version information", "Version info", "Version Information", "Version Information", "Version Data"),
        targetLabels = buildNumberLabels,
        action = DeveloperOptionsAction.TapVersion,
        targetResourceNames = setOf("build_number"),
    )
    private val magicOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = buildNumberLabels,
        action = DeveloperOptionsAction.TapVersion,
        targetResourceNames = setOf("build_number"),
    )
    private val originOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.DeveloperOptions,
        targetLabels = setOf("Developer options", "Developer Options", "Developer Options", "Developer Options", "Developer Option"),
        action = DeveloperOptionsAction.EnableSwitch,
        targetResourceNames = setOf("development_settings_title"),
    )

    suspend fun forDevice(): DeveloperOptionsProfile? = withContext(Dispatchers.IO) { forProfile(DeviceProfiles.current) }

    internal fun resolve(
        manufacturer: String,
        product: String,
        display: String,
        incremental: String,
        property: (String) -> String?,
    ): DeveloperOptionsProfile? = forProfile(DeviceProfile.resolve(manufacturer, null, product, display, incremental, property))

    internal fun forProfile(device: DeviceProfile): DeveloperOptionsProfile? {
        val major = device.skinMajor
        return when (device.family) {
            VendorFamily.Google -> aosp
            VendorFamily.Xiaomi -> when (device.skin) {
                SystemSkin.HyperOS -> hyperOs.takeIf { major.isIn(1..4) }
                SystemSkin.MIUI -> when (major) {
                    12 -> miui.copy(wirelessLayout = WirelessSetupLayout.DeveloperOptionsSwitch)
                    13, 14 -> miui
                    else -> null
                }
                else -> null
            }
            VendorFamily.Oplus -> when (device.skin) {
                SystemSkin.RealmeUI -> when (major) {
                    in 2..6 -> colorOs
                    7 -> colorOs.copy(wirelessLayout = WirelessSetupLayout.DeveloperOptionsSwitch)
                    else -> null
                }
                SystemSkin.ColorOS -> when (major) {
                    in 11..15 -> colorOs
                    16, 17 -> colorOs.copy(wirelessLayout = WirelessSetupLayout.DeveloperOptionsSwitch)
                    else -> null
                }
                // OxygenOS has not been checked yet, and the same is true if the version cannot be recognized: manual operation by the user
                else -> null
            }
            VendorFamily.Honor -> magicOs.takeIf { device.skin == SystemSkin.MagicOS && major.isIn(7..11) }
            VendorFamily.Vivo -> originOs.takeIf { device.skin == SystemSkin.OriginOS && major.isIn(1..7) }
            VendorFamily.Samsung -> oneUi
            VendorFamily.Huawei, VendorFamily.Generic -> aosp
        }
    }

    private fun Int?.isIn(range: IntRange): Boolean = this != null && this in range
}
