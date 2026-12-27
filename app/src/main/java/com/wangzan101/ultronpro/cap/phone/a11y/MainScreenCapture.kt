package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.diag.UltronProLog
import android.graphics.Bitmap
import android.view.Display
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.normalize
import com.wangzan101.ultronpro.core.screen.user.CapturedScreen
import com.wangzan101.ultronpro.core.screen.user.UserScreen
import com.wangzan101.ultronpro.core.screen.user.UserScreenText
import com.wangzan101.ultronpro.media.BitmapImageOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

/**
 * Capture the screen the user is currently viewing on the home screen, along with the frontend app and the text on the screen (see [UserScreenText]: first read the accessibility tree, recognize the text on the screen when insufficient).
 * If there is an anti-screenshot window on the screen (screenshot error, or screenshot almost completely black with an app window on the screen), don't leave the screen; just note which app it is and cannot capture it.
 * Whether ULTRON-PRO's own float layer should be hidden is decided by the caller (see [OverlayHost.conceal]); When reading trees, floating layers and input methods don't count.
 */
internal object MainScreenCapture {
    private const val TAG = "UltronProScreenCapture"
    private const val JPEG_QUALITY = 88
    /** Character recognition takes this long: if you run out of time, just use the words from the tree. */
    private const val OCR_WAIT_MS = 4_000L

    sealed interface Result {
        class Captured(val shot: CapturedScreen) : Result
        /** The front desk is ULTRON-PRO itself: no screenshot. */
        data object Self : Result
        data object Unavailable : Result
    }

    /**
     * Only view the ownership of the window root; do not iterate over text. [strict] (Apps are disabled in "App Access") When there is a window where the owner cannot be recognized, it refuses to share;
     * When no app is disabled, unrecognized windows (games, cutscenes, pop-ups) are not a problem; only recognized ones are included.
     */
    fun sourcePackages(service: ScreenAccessibility, strict: Boolean): Set<String>? {
        val windows = service.windowsOn(Display.DEFAULT_DISPLAY).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        if (windows.isEmpty()) return null
        val packages = windows.map { it.root?.packageName?.toString() }
        if (strict && packages.any { it.isNullOrBlank() }) return null
        return packages.filterNot { it.isNullOrBlank() }.filterNotNull().toSet()
    }

    /** Screenshot (the caller has already hidden the floating layer). Read the tree at the same moment as the screenshot: read it immediately after taking the screenshot. */
    suspend fun shoot(service: ScreenAccessibility): Pair<ScreenAccessibility.MainShot, ScreenRead?> {
        val shot = service.takeMainScreenshot()
        val read = runCatching { readTree(service) }.getOrNull()
        return shot to read
    }

    /** Read-only tree, no screenshot: The screenshot is provided elsewhere (default to the digital assistant), then sent to [build]. */
    fun read(service: ScreenAccessibility): ScreenRead? = runCatching { readTree(service) }.getOrNull()

    /** Screenshots and trees are organized into one screen (in the background: encoding, character recognition); [topInset]/[[bottomInset] are the pixels occupied by the status bar and navigation bar. */
    suspend fun build(
        service: ScreenAccessibility, shot: ScreenAccessibility.MainShot, read: ScreenRead?,
        topInset: Int, bottomInset: Int, appLabel: (String) -> String,
    ): Result = withContext(Dispatchers.Default) {
        val pkg = read?.topPackage
        if (pkg == service.packageName) {
            (shot as? ScreenAccessibility.MainShot.Ok)?.bitmap?.recycle()
            return@withContext Result.Self
        }
        val now = System.currentTimeMillis()
        val label = pkg?.let(appLabel)
        when (shot) {
            is ScreenAccessibility.MainShot.Failed -> {
                UltronProLog.w(TAG, "screenshot failed: ${shot.code}")
                Result.Unavailable
            }
            ScreenAccessibility.MainShot.Secure -> Result.Captured(CapturedScreen(null, UserScreen("", now, pkg, label, blocked = true)))
            is ScreenAccessibility.MainShot.Ok -> {
                val bmp = shot.bitmap
                try {
                    val jpeg = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
                    // Before Android 12, screenshot-blocking windows were screenshotted as black: if there was an app window on the screen but the screen was almost completely black, it was considered impossible to capture and no black images were sent
                    if (read?.anyAppWindow != false && BitmapImageOps.isMostlyBlack(jpeg)) {
                        return@withContext Result.Captured(CapturedScreen(null, UserScreen("", now, pkg, label, blocked = true)))
                    }
                    val snap = read?.let { snapshotOf(it, bmp.width, bmp.height) }
                    val ocr = if (snap != null && UserScreenText.needsOcr(snap)) recognize(bmp) else null
                    val (lines, fromOcr) = snap?.let {
                        UserScreenText.lines(it, ocr, top = normalize(topInset, bmp.height), bottom = normalize(bmp.height - bottomInset, bmp.height))
                    } ?: (emptyList<com.wangzan101.ultronpro.core.screen.user.ScreenLine>() to false)
                    Result.Captured(CapturedScreen(jpeg, UserScreen("", now, pkg, label, lines = lines, fromOcr = fromOcr)))
                } finally {
                    bmp.recycle()
                }
            }
        }
    }

    /** Windows on the home screen belonging to the app (excluding status bar, navigation bar, input method, and floating layer) are read as elements. */
    private fun readTree(service: ScreenAccessibility): ScreenRead {
        val windows = service.windowsOn(Display.DEFAULT_DISPLAY).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val m = service.resources.displayMetrics
        val size = runCatching { service.overlays().area() }.getOrNull()
        return ScreenReader.read(windows, size?.width ?: m.widthPixels, size?.height ?: m.heightPixels)
    }

    private fun snapshotOf(r: ScreenRead, width: Int, height: Int) = ScreenSnapshot(
        snapshotId = "user-screen", packageName = r.topPackage, elements = r.entries.map { it.element },
        width = width, height = height, hasWindow = r.anyAppWindow, windows = r.windows,
    )

    internal fun snapshot(read: ScreenRead, width: Int, height: Int) = snapshotOf(read, width, height)

    private suspend fun recognize(bmp: Bitmap) = try {
        withTimeoutOrNull(OCR_WAIT_MS) { PhoneOcr.read(bmp.copy(Bitmap.Config.ARGB_8888, false)) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        UltronProLog.w(TAG, "text recognition failed", e)
        null
    }
}
