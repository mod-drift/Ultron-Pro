package com.wangzan101.ultronpro.cap.phonedata

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.wangzan101.ultronpro.core.device.shell.ShellCommandRunner
import com.wangzan101.ultronpro.shell.IUltronProShell
import com.wangzan101.ultronpro.core.device.shell.PermissionCommands
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A set of data that requires runtime permissions and permission operations (appops); The built-in assistant (shell) teaches ULTRON-PRO.
 * [vendorPermissions] is a permission added by some systems (not available in the original Android version); only those defined by the system count as required by this group, see [ShellBroker.permissionsOf].
 */
internal enum class Access(val permissions: List<String>, val appOps: List<String> = emptyList(), val vendorPermissions: List<String> = emptyList()) {
    Sms(listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS), listOf("WRITE_SMS")),
    CallLog(listOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG)),
    Contacts(listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)),
    Calendar(listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)),
    Media(
        if (Build.VERSION.SDK_INT >= 33) listOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO")
        else listOf(Manifest.permission.READ_EXTERNAL_STORAGE),
        listOf("MANAGE_EXTERNAL_STORAGE"),
    ),
    Location(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)),
    Usage(emptyList(), listOf("GET_USAGE_STATS"), APP_LIST_PERMISSIONS),
    /** List of installed apps: Android original QUERY_ALL_PACKAGES from the list; Some systems require users to "read the application list." */
    Apps(emptyList(), vendorPermissions = APP_LIST_PERMISSIONS),
    Phone(listOf(Manifest.permission.READ_PHONE_STATE)),
    Settings(listOf(PermissionCommands.WRITE_SECURE_SETTINGS), listOf("WRITE_SETTINGS")),
    Health(HealthData.permissions),
    None(emptyList());
}

/** Some systems (such as Nubia and Xiaomi) have additional runtime permission to "read app list"; Before the scheduled time, the only app in the installed list is ULTRON-PRO itself. */
internal const val GET_INSTALLED_APPS = "com.android.permission.GET_INSTALLED_APPS"
private val APP_LIST_PERMISSIONS = listOf(GET_INSTALLED_APPS)

/** This set of runtime permissions required on the machine is required for the original version; any additional permissions added by the manufacturer only count those defined by the system. */
internal fun Access.applicablePermissions(defined: (String) -> Boolean): List<String> = permissions + vendorPermissions.filter(defined)

/**
 * Authorized commands to run: one runtime privilege each missing `pm grant`; Permission operations have never been set, or [recheck] (just after calling SecurityException,
 * The record for "set" may be outdated: the user or system has turned it off) and each `appops set`. None are lacking or empty.
 */
internal fun grantCommands(pkg: String, user: Int, missing: List<String>, appOps: List<String>, opsApplied: Boolean, recheck: Boolean): List<String> {
    val ops = if (appOps.isNotEmpty() && (recheck || !opsApplied)) appOps else emptyList()
    return missing.map { "pm grant --user $user $pkg $it" } + ops.map { "appops set --user $user $pkg $it allow" }
}

/**
 * If the installed apps list only shows ULTRON-PRO itself, it is not readable: any Android device still has system components (Android, system interface, etc.).
 * Throw a SecurityException, hand it over to reauthorize and retry, but if it still doesn't work, the tool reports a permission_missing and does not treat only its own list as the result.
 */
internal fun <T> requireOtherApps(installed: List<T>, ownPackage: String, name: (T) -> String): List<T> {
    if (installed.none { name(it) != ownPackage }) throw SecurityException(
        "Android lets ULTRON-PRO see only itself in the installed-apps list: reading the app list is not allowed " +
            "(some phones have a separate 'read installed apps' permission in ULTRON-PRO's app permissions).",
    )
    return installed
}

/**
 * Executed commands via the built-in assistant (shell) and authorized for ULTRON-PRO. If the assistant is not present or the command fails, nothing is changed; the caller proceeds as usual:
 * Reads and writes without permission throw a SecurityException, but the tool truthfully reports permission_missing, and the original interface still works as usual.
 */
internal class ShellBroker(
    private val context: Context,
    private val runnerOf: () -> ShellCommandRunner?,
    /** Binder for the built-in assistant (when connected); Used for recording system audio and reading clipboards. */
    val helper: () -> IUltronProShell?,
) {
    private val pkg = context.packageName
    val user = Process.myUid() / 100_000
    private val runner get() = runCatching { runnerOf() }.getOrNull()

    /** Run a shell command; Return (exit code, output). No available assistant is null. */
    suspend fun run(command: String): Pair<Int?, String>? {
        currentCoroutineContext().ensureActive()
        val r = runner ?: return null
        val out = try {
            r.exec(PermissionCommands.checked(command))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return PermissionCommands.exitCode(out) to out.lines().filterNot { it.trim().startsWith(PermissionCommands.EXIT_MARK) }.joinToString("\n").trim()
    }

    suspend fun ok(command: String): Boolean = run(command)?.first == 0

    fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Whether this permission is defined in the system (vendors only have additional permissions on their systems). */
    private fun defined(permission: String) = definedPermissions.getOrPut(permission) {
        runCatching { context.packageManager.getPermissionInfo(permission, 0) }.isSuccess
    }

    /** This set of runtime permissions is required locally. */
    fun permissionsOf(access: Access) = access.applicablePermissions(::defined)

    /**
     * Fill in the missing item; If you already have them, don't touch the assistant. Returns whether the runtime permissions are available (permission operations are not verified, just trying to set them).
     * Set permissions once and then record them; afterwards, no longer use the assistant; [recheck] is true (just encountered with SecurityException). Do not trust this record, set it again.
     */
    suspend fun ensure(access: Access, recheck: Boolean = false): Boolean {
        val permissions = permissionsOf(access)
        val missing = permissions.filterNot(::has)
        val commands = grantCommands(pkg, user, missing, access.appOps, access in opsApplied, recheck)
        if (commands.isEmpty()) return true
        commands.forEach { run(it) }
        if (access.appOps.isNotEmpty()) opsApplied += access
        return permissions.all(::has)
    }

    /** Built-in assistant is completed once when connected ([PhoneDataAutoGrant]): Each group is tested once, and the permissions not granted are returned. */
    suspend fun ensureAll(): List<String> {
        Access.entries.forEach { ensure(it, recheck = true) }
        return Access.entries.flatMap(::permissionsOf).distinct().filterNot(::has)
    }

    private companion object {
        val opsApplied = java.util.Collections.synchronizedSet(mutableSetOf<Access>())
        val definedPermissions = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    }
}

internal fun JsonObject.s(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.i(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.limit(default: Int = 50) = (i("limit") ?: default).coerceIn(1, 500)

/** ISO date, datetime (local time zone), or millisecond timestamp; Cannot recognize as null. */
internal fun parseTime(raw: String?): Long? {
    val v = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    v.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
    val zone = ZoneId.systemDefault()
    return runCatching { OffsetDateTime.parse(v).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(v.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(v.replace(' ', 'T') + ":00").atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDate.parse(v).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
}

/** End of the time range: only the last millisecond of the day is taken when the date is given (the call is compared to "no later"), the rest is the same as [parseTime]. */
internal fun parseTimeEnd(raw: String?): Long? {
    val day = raw?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return parseTime(raw)
    return day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
}

private val LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
internal fun iso(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(LOCAL)

/** Calendar time: Events throughout the day are assigned according to the date in UTC (storage convention is UTC midnight), while the rest are based on local time. */
internal fun calendarTime(ms: Long, allDay: Boolean): String =
    if (allDay) java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
    else iso(ms)

internal fun okResult(b: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject { put("ok", true); b() }
internal fun failResult(code: String, message: String) = buildJsonObject { put("ok", false); put("error", code); put("message", message) }

/**
 * After writing, read back: before, after as is; changed: See if there is a difference before or after; verified: Check if the read return equals [expected] (if not given, it is changed as well).
 * If verification fails, a separate state_change_unconfirmed is added, and the model must be read once before drawing conclusions.
 */
internal fun readback(before: JsonElement?, after: JsonElement?, expected: JsonElement? = null, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
    put("ok", true)
    before?.let { put("before", it) }
    after?.let { put("after", it) }
    expected?.let { put("expected", it) }
    val changed = before != after
    val verified = if (expected != null) after == expected else changed
    put("changed", changed)
    put("verified", verified)
    if (!verified) put("state_change_unconfirmed", true)
    extra()
}

internal fun prim(v: String?): JsonElement = JsonPrimitive(v)
