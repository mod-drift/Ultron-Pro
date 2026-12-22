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
 * Capture the screen that the user is looking at at the moment on the home screen, together with the front-end App and the words on the screen (see [UserScreenText]: read the accessibility tree first, and recognize the words on the screen if it is not enough).
 * When there is an anti-screenshot window on the screen (the screenshot will report an error, or the screenshot will be almost completely black but there is an App window on the screen), the screen will not be left, just note which app it is from, and the screenshot cannot be taken.
 * ULTRON-PRO should hide its own float first by the caller (see [OverlayHost.conceal]); the float, input method does not count when reading trees.
 */
internal object MainScreenCapture {
    private const val TAG = "UltronProScreenCapture"
    private const val JPEG_QUALITY = 88
    /** The maximum waiting time for character recognition is this long: if it times out, only the characters in the tree will be used. */
    private const val OCR_WAIT_MS = 4_000L

    sealed interface Result {
        class Captured(val shot: CapturedScreen) : Result
        /** The front desk is ULTRON-PRO itself: no interception. */
        data object Self : Result
        data object Unavailable : Result
    }

    /**
     * View only the root of the window,Do not run through text.[strict](It's off the app access. App)Sometimes a window that doesn't recognize belonging refuses to share.;
     * Unrecognized windows (games, cutscenes, pop-up windows) when no apps are disabled are not in the way, only the recognized ones are included.
     */
    fun sourcePackages(service: ScreenAccessibility, strict: Boolean): Set<String>? {
        val windows = service.windowsOn(Display.DEFAULT_DISPLAY).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        if (windows.isEmpty()) return null
        val packages = windows.map { it.root?.packageName?.toString() }
        if (strict && packages.any { it.isNullOrBlank() }) return null
        return packages.filterNot { it.isNullOrBlank() }.filterNotNull().toSet()
    }

    /** Screenshot (the caller has hidden the floating layer). The tree should be read at the same moment as the screenshot: read it immediately after taking the screenshot. */
    suspend fun shoot(service: ScreenAccessibility): Pair<ScreenAccessibility.MainShot, ScreenRead?> {
        val shot = service.takeMainScreenshot()
        val read = runCatching { readTree(service) }.getOrNull()
        return shot to read
    }

    /** Only read the tree, do not take screenshots: the screen is given elsewhere (default is the screenshot taken by the digital assistant), and then handed over to [build]. */
    fun read(service: ScreenAccessibility): ScreenRead? = runCatching { readTree(service) }.getOrNull()

    /** The screenshots and trees are organized into one screen (in the background: encoding, character recognition); [topInset]/[bottomInset] are the pixels occupied by the status bar and navigation bar. */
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
                    // Andre 12 used to block windows black: there was a App window on the screen and the picture was almost blacked out as a black screen, not black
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

    /** The windows belonging to the App on the home screen (status bar, navigation bar, input method, and floating layer are not counted) are read as elements. */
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
