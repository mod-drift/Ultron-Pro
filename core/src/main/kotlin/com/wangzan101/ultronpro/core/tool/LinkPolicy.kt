package com.wangzan101.ultronpro.core.tool


/**
 * open_link What can be opened? Check once before the distributor executes, and again before starting the shell service.
 * The settings page recognizes any `android.settings.*` action (all Android public settings page actions are under this prefix; This phone does not have a page that opens the Times link_unresolved),
 * You can include 'package:<Package name>' to specify which app's page (the app details page must include it). Open the ULTRON-PRO app details page and click "Apply to ULTRON-PRO itself" at the confirmation stage.
 * Links reject file and script agreements; web links must specify an app (otherwise they will fall into the browser).
 */
object LinkPolicy {
    const val APP_DETAILS = "android.settings.APPLICATION_DETAILS_SETTINGS"

    /** Set the shape of page actions. */
    private val SETTINGS_ACTION = Regex("^android\\.settings\\.[A-Z0-9_]+$")

    /** Common settings page actions (write into tool descriptions as examples; There are more than just these that can be opened, see [SETTINGS_ACTION]). */
    val SETTINGS_ACTIONS: Set<String> = setOf(
        "android.settings.SETTINGS", "android.settings.WIFI_SETTINGS", "android.settings.BLUETOOTH_SETTINGS",
        "android.settings.DISPLAY_SETTINGS", "android.settings.SOUND_SETTINGS", "android.settings.BATTERY_SAVER_SETTINGS",
        APP_DETAILS, "android.settings.APPLICATION_SETTINGS", "android.settings.DATE_SETTINGS",
        "android.settings.LOCALE_SETTINGS", "android.settings.DEVICE_INFO_SETTINGS", "android.settings.LOCATION_SOURCE_SETTINGS",
        "android.settings.INTERNAL_STORAGE_SETTINGS", "android.settings.ACCESSIBILITY_SETTINGS",
        "android.settings.NFC_SETTINGS", "android.settings.AIRPLANE_MODE_SETTINGS", "android.settings.DATA_USAGE_SETTINGS",
        "android.settings.NOTIFICATION_SETTINGS", "android.settings.ZEN_MODE_SETTINGS", "android.settings.CAST_SETTINGS",
        "android.settings.HOTSPOT_SETTINGS", "android.settings.VPN_SETTINGS", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS",
    )

    /** Refused agreements; For real device testing, follow this table to check the casing side one by one, and the side can be blocked. */
    val BLOCKED_SCHEMES: Set<String> = setOf("intent", "file", "content", "javascript", "data", "about", "blob")
    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    /** The shape of the Android bag name; The distributor also uses it to check package/app parameters. */
    val PACKAGE = Regex("^[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+$")
    private const val MAX_URI = 2000

    /**
     * [uri] is a web link on a certain (package name, domain name) in [sites], and specify which package opens it: http(s), the host is that domain name or its subdomain,
     * No username or port. Just check whether it's the website that serves your own company; Whether the app connects to this website is determined by the system based on the declared link range when opened
     * (The shell checks with the package name; if no one answers, it returns to the link_unresolved and won't be in the browser).
     */
    fun onSite(uri: String?, pkg: String?, sites: Set<Pair<String, String>>): Boolean {
        if (uri == null || pkg == null || sites.isEmpty()) return false
        val u = runCatching { java.net.URI(uri) }.getOrNull() ?: return false
        if (u.scheme?.lowercase() !in setOf("http", "https") || u.rawUserInfo != null || u.port != -1) return false
        val host = u.host?.lowercase()?.removeSuffix(".")?.takeIf { it.isNotEmpty() } ?: return false
        return sites.any { (p, d) ->
            val domain = d.trim().lowercase().removeSuffix(".")
            p == pkg && domain.isNotEmpty() && (host == domain || host.endsWith(".$domain"))
        }
    }

    /** null = allowed; Otherwise, it is an incorrect explanation for the model. */
    fun check(action: String?, uri: String?, pkg: String?): String? {
        if (action == null && uri == null) return "Give uri, or action for an Android settings page."
        if (pkg != null && !PACKAGE.matches(pkg)) return "package must be an Android package name."
        if (uri != null && (uri.length > MAX_URI || uri.any { it.isWhitespace() || it.isISOControl() })) {
            return "uri must be at most $MAX_URI characters without spaces."
        }
        if (action != null) {
            if (!SETTINGS_ACTION.matches(action)) return "action must be an Android settings action (android.settings.*), e.g. ${SETTINGS_ACTIONS.take(3).joinToString()}."
            if (pkg != null) return "package is not used with action."
            val target = uri?.takeIf { it.startsWith("package:") }?.removePrefix("package:")
            if (uri != null && (target == null || !PACKAGE.matches(target))) return "With action, uri can only be package:<package name>, e.g. package:com.example.app."
            if (action == APP_DETAILS && target == null) return "$APP_DETAILS needs uri package:<package name>, e.g. package:com.example.app."
            return null
        }
        val scheme = SCHEME.find(uri!!)?.groupValues?.get(1)?.lowercase() ?: return "uri must start with a scheme, e.g. https:// or app://."
        if (scheme in BLOCKED_SCHEMES) return "$scheme: links are not supported by phone_open_link."
        if (scheme == "package") return "package: uris are only for action $APP_DETAILS."
        if ((scheme == "http" || scheme == "https") && pkg == null) {
            return "A web link needs package (the app that should open it); otherwise it would open in a browser."
        }
        return null
    }
}
