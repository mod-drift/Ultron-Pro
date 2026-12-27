package com.wangzan101.ultronpro.core.device

import java.util.Locale

/**
 * Manufacturer group: Several brands from the same company and the same system skin count as one family. Press Build.MANUFACTURER to recognize; if not, check Build.BRAND;
 * I couldn't recognize it as [Generic], so I followed the general purpose (AOSP) approach. Continue branding: Return to the corresponding group of [names] Riga Greg.
 */
enum class VendorFamily(vararg val names: String) {
    Google("google"),
    Xiaomi("xiaomi", "redmi", "poco"),
    Oplus("oppo", "oneplus", "realme"),
    Vivo("vivo", "iqoo"),
    Honor("honor"),
    Huawei("huawei"),
    Samsung("samsung"),
    Generic;

    /**
     * During a call, the silent phone microphone (Telecom setMuted) silences the entire upstream line, preventing even the AI-injected uplink from being transmitted, leaving the other party completely silent.
     * These models do not mute the phone microphone during AI calls; The usual practice is to keep the phone silent to prevent sounds from entering the phone.
     * Huawei (EMUI / HarmonyOS) has real device evidence. Honor will use MagicOS after 2020, not the same as Huawei's. Confirm with Honor's test device before deciding whether to include it.
     */
    val callMuteSilencesInjectedUplink: Boolean get() = this == Huawei
}

/** System skin (the layer the manufacturer modified on Android), [label] is the name written in the report. */
enum class SystemSkin(val label: String) {
    HyperOS("HyperOS"),
    MIUI("MIUI"),
    ColorOS("ColorOS"),
    OxygenOS("OxygenOS"),
    RealmeUI("realme UI"),
    MagicOS("MagicOS"),
    OriginOS("OriginOS"),
    OneUI("One UI"),
    HarmonyOS("HarmonyOS"),
    EMUI("EMUI"),
}

/**
 * Device files: Manufacturer family, system skin name, skin version (original), and major version. Enter public information only: Build field and system properties,
 * Loaded and transmitted by the app (Android interface not touched here). If you can't recognize the skin, [skin] is null, press [family] to go; The tribe also cannot recognize it as [VendorFamily.Generic].
 * Adaptation by brand (developer option guidance, debug safety switch prompt, call audio prompt, ......) Check all here; no longer maintain separate brand lists.
 */
data class DeviceProfile(
    val family: VendorFamily,
    val skin: SystemSkin? = null,
    val skinVersion: String? = null,
    val skinMajor: Int? = null,
) {
    /** A line of ROM in the report: `Xiaomi, HyperOS OS2.0.5 (major 2)`; Unable to recognize skin, write `skin unknown`. */
    val rom: String
        get() {
            val s = skin ?: return "${family.name}, skin unknown"
            val version = skinVersion?.let { " $it" }.orEmpty()
            val major = skinMajor?.let { " (major $it)" }.orEmpty()
            return "${family.name}, ${s.label}$version$major"
        }

    companion object {
        val Generic = DeviceProfile(VendorFamily.Generic)

        private const val HYPER_OS = "ro.mi.os.version.name"
        private const val MIUI = "ro.miui.ui.version.name"
        private const val REALME_UI = "ro.build.version.realmeui"
        private const val OXYGEN_OS = "ro.oxygen.version"
        private const val ORIGIN_OS = "ro.vivo.os.build.display.id"
        private const val ONE_UI = "ro.build.version.oneui"
        private const val HARMONY_OS = "hw_sc.build.platform.version"
        private const val EMUI = "ro.build.version.emui"

        private val colorOsProperties = listOf(
            "ro.build.version.oplusrom.display",
            "ro.product.version",
            "ro.build.version.oplusrom",
            "ro.build.version.opporom",
        )
        private val magicOsProperties = listOf(
            "ro.honor.version.magic",
            "ro.build.version.magic",
            "ro.build.magic.version",
            "ro.build.version.magicos",
        )
        private val versionPrefix = Regex("""^(?:V|OS)?\s*([0-9]{1,2})(?:$|[.\s_-])""", RegexOption.IGNORE_CASE)
        private val originOcean = Regex("""^OriginOS[\s_-]+Ocean(?:$|[.\s_-])""", RegexOption.IGNORE_CASE)

        /** Only recognizes vendors, does not read system attributes, and can be adjusted anywhere. Official emulator (product is sdk_gphone.../sdk_phone...) Count Google. */
        fun family(manufacturer: String?, brand: String?, product: String? = null): VendorFamily {
            val p = product?.trim().orEmpty()
            if (p.startsWith("sdk_gphone") || p.startsWith("sdk_phone")) return VendorFamily.Google
            for (name in listOf(manufacturer, brand)) {
                val n = name?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty) ?: continue
                VendorFamily.entries.firstOrNull { n in it.names }?.let { return it }
            }
            return VendorFamily.Generic
        }

        /**
         * Identify the manufacturer's generic, then identify the skin and version by the system attributes of that clan and Build.DISPLAY. [property] Only reads for the recognized group; if not read, returns null.
         * To read system properties, start the process and dial it in the background thread.
         */
        fun resolve(
            manufacturer: String?,
            brand: String?,
            product: String?,
            display: String,
            incremental: String,
            property: (String) -> String?,
        ): DeviceProfile {
            val family = family(manufacturer, brand, product)
            fun value(name: String): String? = property(name)?.trim()?.takeIf(String::isNotEmpty)
            fun skin(skin: SystemSkin, version: String, major: Int?) = DeviceProfile(family, skin, version, major)
            val none = DeviceProfile(family)

            return when (family) {
                VendorFamily.Xiaomi -> {
                    val hyper = value(HYPER_OS) ?: display.namedVersion("HyperOS")
                    if (hyper != null) return skin(SystemSkin.HyperOS, hyper, major(hyper, "HyperOS"))
                    val miui = value(MIUI) ?: display.namedVersion("MIUI") ?: return none
                    skin(SystemSkin.MIUI, miui, major(miui, "MIUI") ?: major(incremental, "MIUI"))
                }
                VendorFamily.Oplus -> {
                    val realme = value(REALME_UI) ?: display.namedVersion("RealmeUI")
                    if (realme != null) return skin(SystemSkin.RealmeUI, realme, major(realme, "RealmeUI"))
                    val oxygen = value(OXYGEN_OS) ?: display.namedVersion("OxygenOS")
                    if (oxygen != null) return skin(SystemSkin.OxygenOS, oxygen, major(oxygen, "OxygenOS"))
                    val color = colorOsProperties.firstNotNullOfOrNull(::value) ?: display.namedVersion("ColorOS") ?: return none
                    skin(SystemSkin.ColorOS, color, major(color, "ColorOS"))
                }
                VendorFamily.Honor -> {
                    val magic = magicOsProperties.firstNotNullOfOrNull(::value) ?: display.namedVersion("MagicOS") ?: return none
                    skin(SystemSkin.MagicOS, magic, major(magic, "MagicOS"))
                }
                VendorFamily.Vivo -> {
                    val origin = value(ORIGIN_OS)?.namedVersion("OriginOS") ?: display.namedVersion("OriginOS") ?: return none
                    skin(SystemSkin.OriginOS, origin, if (originOcean.containsMatchIn(origin)) 2 else major(origin, "OriginOS"))
                }
                VendorFamily.Samsung -> {
                    // ro.build.version.oneui is like 60101: major version × 10,000 + minor version × 100 + patch
                    val code = value(ONE_UI)?.toIntOrNull() ?: return none
                    skin(SystemSkin.OneUI, "${code / 10000}.${code / 100 % 100}", code / 10000)
                }
                VendorFamily.Huawei -> {
                    value(HARMONY_OS)?.let { return skin(SystemSkin.HarmonyOS, it, major(it, "HarmonyOS")) }
                    val emui = value(EMUI) ?: return none
                    skin(SystemSkin.EMUI, emui, major(emui, "EmotionUI"))
                }
                VendorFamily.Google, VendorFamily.Generic -> none
            }
        }

        private fun String.namedVersion(prefix: String): String? = trim().takeIf { it.startsWith(prefix, ignoreCase = true) }

        private fun major(raw: String?, romName: String): Int? {
            val version = raw?.trim() ?: return null
            val number = if (version.startsWith(romName, ignoreCase = true)) {
                version.drop(romName.length).trimStart(' ', '_', '-')
            } else {
                version
            }
            return versionPrefix.find(number)?.groupValues?.get(1)?.toIntOrNull()
        }
    }
}
