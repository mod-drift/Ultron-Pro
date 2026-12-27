package com.wangzan101.ultronpro.assistant

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.service.voice.VoiceInteractionSession.AssistState
import android.text.InputType
import android.view.View
import com.wangzan101.ultronpro.cap.phone.a11y.MainScreenCapture
import com.wangzan101.ultronpro.cap.phone.a11y.PhoneOcr
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.core.screen.user.AssistScreenText
import com.wangzan101.ultronpro.core.screen.user.AssistText
import com.wangzan101.ultronpro.core.screen.user.CapturedScreen
import com.wangzan101.ultronpro.core.screen.user.UserScreen
import com.wangzan101.ultronpro.media.BitmapImageOps
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

/**
 * By default, when the digital assistant is called, the system provides the front-end interface structure ([AssistState], one Activity copy) and screenshots, organized into the same format as the capsule screenshot [CapturedScreen]:
 * The image is compiled into JPEG, and the text on the screen is read from the interface structure (password boxes are not accepted, and the position is changed to the center point of 0–999); If there are no characters in the structure, it returns to unobstructed reading trees and recognizing characters.
 * Screenshots are null (page screenshot protection, user has disabled "Use Screenshot" in the system), only the app is recorded, no screenshots allowed. If the frontend app is not recognized or the foreend is ULTRON-PRO itself, it is null.
 */
internal object AssistScreen {
    private const val TAG = "UltronProAssistScreen"
    private const val JPEG_QUALITY = 88
    private const val OCR_WAIT_MS = 4_000L

    suspend fun build(context: Context, states: List<AssistState>, bitmap: Bitmap?): CapturedScreen? = withContext(Dispatchers.Default) {
        val packages = states.mapNotNull(::packageOf).toSet()
        val pkg = states.firstOrNull { it.isFocused }?.let(::packageOf) ?: packages.firstOrNull()
            ?: ScreenAccessibility.instance.value?.let { MainScreenCapture.sourcePackages(it, strict = false) }?.firstOrNull()
            ?: return@withContext null
        if (pkg == context.packageName) return@withContext null
        val sources = packages.ifEmpty { setOf(pkg) }
        val label = ConfirmationNotifier.appLabel(context, pkg)
        val now = System.currentTimeMillis()
        fun blocked() = CapturedScreen(null, UserScreen("", now, pkg, label, blocked = true), sources)
        bitmap ?: return@withContext blocked()
        val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
        // Before Android 12, screenshot protection windows showed black when screenshotted
        if (BitmapImageOps.isMostlyBlack(jpeg)) return@withContext blocked()
        val texts = states.flatMap { s -> s.assistStructure?.let(::texts).orEmpty() }
        var (lines, fromOcr) = AssistScreenText.lines(texts, bitmap.width, bitmap.height)
        if (lines.isEmpty()) {
            val service = ScreenAccessibility.instance.value
            if (service != null) {
                val area = service.overlays().area()
                val shot = ScreenAccessibility.MainShot.Ok(bitmap.copy(Bitmap.Config.ARGB_8888, false))
                val r = MainScreenCapture.build(service, shot, MainScreenCapture.read(service), area.insetTop, area.insetBottom) { label }
                (r as? MainScreenCapture.Result.Captured)?.shot?.screen?.let { lines = it.lines; fromOcr = it.fromOcr }
            } else {
                val ocr = recognize(bitmap)
                AssistScreenText.lines(emptyList(), bitmap.width, bitmap.height, ocr).let { lines = it.first; fromOcr = it.second }
            }
        }
        CapturedScreen(jpeg, UserScreen("", now, pkg, label, lines = lines, fromOcr = fromOcr), sources)
    }

    /** Which app does this belong to: Activity in the interface structure; if there is no structure, check the package name attached by the system. */
    private fun packageOf(s: AssistState): String? =
        s.assistStructure?.activityComponent?.packageName ?: s.assistData?.getString(Intent.EXTRA_ASSIST_PACKAGE)

    /** Visible text in the interface structure is replaced by screen pixels: the window position on the screen, plus the positions of the parent views, minus the distance they have rolled through. */
    fun texts(structure: AssistStructure): List<AssistText> {
        val out = ArrayList<AssistText>()
        for (i in 0 until structure.windowNodeCount) {
            val w = structure.getWindowNodeAt(i)
            w.rootViewNode?.let { walk(it, w.left, w.top, out) }
        }
        return out
    }

    private fun walk(n: AssistStructure.ViewNode, x: Int, y: Int, out: MutableList<AssistText>) {
        if (n.visibility != View.VISIBLE) return
        val left = x + n.left
        val top = y + n.top
        val text = n.text?.toString()?.takeIf { it.isNotBlank() } ?: n.contentDescription?.toString()
        if (!text.isNullOrBlank()) out += AssistText(text, left, top, left + n.width, top + n.height, secret(n))
        for (i in 0 until n.childCount) n.getChildAt(i)?.let { walk(it, left - n.scrollX, top - n.scrollY, out) }
    }

    private fun secret(n: AssistStructure.ViewNode): Boolean {
        val type = n.inputType
        val variation = type and InputType.TYPE_MASK_VARIATION
        val password = when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
        return password || n.autofillHints?.any { it.contains("password", ignoreCase = true) } == true
    }

    private suspend fun recognize(bitmap: Bitmap) = try {
        withTimeoutOrNull(OCR_WAIT_MS) { PhoneOcr.read(bitmap.copy(Bitmap.Config.ARGB_8888, false)) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        UltronProLog.w(TAG, "text recognition failed", e)
        null
    }
}
