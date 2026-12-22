package com.wangzan101.ultronpro.core.tool


/**
 * What open_link can open. Check once before the dispatcher is executed and again before the shell service starts.
 * The settings page recognizes any `android.settings.*` action (Android’s public settings page actions are under this prefix; when opening a page that does not exist on this phone, link_unresolved will appear),
 * - Yeah, I can. `package:<Package Name>` Which one? App Pages(Application details page must be accompanied)Open UltronPro Pages such as your application details are by confirming level "Active on" UltronPro "I'm not a good person.
 * Links reject file and script protocols, and web links must specify App (otherwise they will fall into the browser).
 */
object LinkPolicy {
    const val APP_DETAILS = "android.settings.APPLICATION_DETAILS_SETTINGS"

    /** Set the shape of the page action. */
    private val SETTINGS_ACTION = Regex("^android\\.settings\\.[A-Z0-9_]+$")

    /** Commonly used settings page actions (write the tool description as an example; more than these can be opened, see [SETTINGS_ACTION]). */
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

    /** Rejected protocol; real machine test according to this table one by one to check whether the shell side can be blocked. */
    val BLOCKED_SCHEMES: Set<String> = setOf("intent", "file", "content", "javascript", "data", "about", "blob")
    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    /** The shape of the Android package name; it is also used by the dispatcher checking the package / app parameters. */
    val PACKAGE = Regex("^[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+$")
    private const val MAX_URI = 2000

    /**
     * Is [uri] a web link on a certain (package name, domain name) in [sites], and specify which package to open: http(s), the host is that domain name or its subdomain name,
     * Do not use usernames, ports. See only "Is this a service home address"? The App does not connect to this address, and the system will use the range of links it states when opening
     * (The shell is checked with the package name. If no one picks up, link_unresolved will be returned and will not be dropped in the browser).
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

    /** null = allowed; otherwise it is an error message for the model. */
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
