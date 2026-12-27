package com.wangzan101.ultronpro.voice

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.provider.Settings

/** Whether the application where the identification service is located has recording permissions. It and ULTRON-PRO are two applications, each with its own permissions. */
enum class ServiceMic {
    /** I applied and got it. */
    Granted,
    /** I applied but was not given: it could not record audio. */
    Missing,
    /** Didn't apply for recording permission (maybe rely on other methods to get the audio): No conclusion. */
    NotRequested,
    /** Cannot be found (this application cannot be seen, query error). */
    Unknown,
}

/** The identification service that lacks recording permission: [packageName] is used for "Go to Settings", and [label] is its name in the system for others to see. */
data class SpeechServiceTarget(val packageName: String, val label: String)

/**
 * When the identification service says "no permission", identify who lacks permission. The recording permission of ULTRON-PRO is given, but the recognition service (another application) is not given its own permission, and it still cannot record the sound——
 * At this time, asking the user to go to the ULTRON-PRO permissions page is pointing to the wrong place.
 *
 * Only when all three are confirmed, it is said that the recognition service lacks permission: ULTRON-PRO itself has the recording permission; which service is used this time to recognize it; the application applied for the recording permission but did not get it.
 * If there is any uncertainty, don't draw this conclusion, just stick to the original statement. Only query, do not apply for or grant permissions for other applications.
 */
object SpeechServiceMic {
    /** The key of "Default Identification Service" in the system settings: There is no public constant, and the system allows applications to read it. */
    private const val DEFAULT_SERVICE = "voice_recognition_service"
    private const val LABEL_MAX = 40

    /** Read the recording permission status from the permissions applied for by an application and their respective tags. */
    fun of(requested: Array<String>?, flags: IntArray?): ServiceMic {
        val i = requested?.indexOf(Manifest.permission.RECORD_AUDIO) ?: -1
        if (i < 0) return ServiceMic.NotRequested
        val flag = flags?.getOrNull(i) ?: return ServiceMic.Unknown
        return if (flag and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0) ServiceMic.Granted else ServiceMic.Missing
    }

    /**
     * This time, identify which application service is used. The one named is it ([namedPackage]); the one not named is the default recognition service set by the system ([defaultPackage],
     * If it is not set and cannot be read, it is null); local recognition ([onDevice]) uses the service specified within the system, and it cannot be seen from the outside. If it is not recognized, it will be considered as null, and the first one registered will not be used to guess.
     */
    fun used(namedPackage: String?, onDevice: Boolean, defaultPackage: () -> String?): String? =
        if (onDevice) null else namedPackage ?: defaultPackage()

    /** It is given when the identification service lacks recording permission; if not, it is null (see class annotation). */
    fun missing(selfGranted: Boolean, servicePackage: String?, state: (String) -> ServiceMic, label: (String) -> String): SpeechServiceTarget? {
        if (!selfGranted || servicePackage.isNullOrBlank()) return null
        if (state(servicePackage) != ServiceMic.Missing) return null
        return SpeechServiceTarget(servicePackage, label(servicePackage))
    }

    /** [missing] Connect to the system: [namedPackage], [onDevice] are the actual entrances for identification this time. */
    fun missing(context: Context, namedPackage: String?, onDevice: Boolean): SpeechServiceTarget? = missing(
        selfGranted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        servicePackage = used(namedPackage, onDevice) { defaultService(context)?.packageName },
        state = { state(context, it) },
        label = { label(context, it) },
    )

    /** The default recognition service set by the system; if it is not set or cannot be read, it will be null. */
    fun defaultService(context: Context): ComponentName? = try {
        Settings.Secure.getString(context.contentResolver, DEFAULT_SERVICE)?.takeIf { it.isNotBlank() }?.let(ComponentName::unflattenFromString)
            // When ULTRON-PRO is the default digital assistant, it defaults to its own placeholder service: this time I actually used another brand named by name. If you don’t recognize it, you won’t draw a conclusion.
            ?.takeIf { it.packageName != context.packageName }
    } catch (_: Exception) {
        null
    }

    fun state(context: Context, packageName: String): ServiceMic = try {
        val info = context.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        of(info.requestedPermissions, info.requestedPermissionsFlags)
    } catch (_: Exception) {
        ServiceMic.Unknown
    }

    /** The name of this application in the system (given by other applications, only displayed as ordinary text and truncated); the package name cannot be obtained. */
    fun label(context: Context, packageName: String): String = try {
        val pm = context.packageManager
        clean(pm.getApplicationInfo(packageName, 0).loadLabel(pm).toString()).ifEmpty { packageName }
    } catch (_: Exception) {
        packageName
    }

    internal fun clean(label: String): String = label.replace(Regex("\\s+"), " ").trim().take(LABEL_MAX)
}
