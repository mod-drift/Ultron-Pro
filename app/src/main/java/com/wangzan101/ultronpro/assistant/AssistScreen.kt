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
 * By default, when the digital assistant is called out, the front-end interface structure ([AssistState], one for each Activity) and screenshots handed over by the system are organized into the same type as capsule screenshots [CapturedScreen]:
 * The screen is compiled into JPEG, and the words on the screen are read from the interface structure (the password box is not closed, and the position is changed to the center point of 0-999); when there are no words in the structure, it returns to the barrier-free reading tree and character recognition.
 * The screenshot is null (page screens, user has turned "use screen" off" in the system). Only App is recorded. No sign of App, which is ULTRON-PRO when it is already in the system.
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
        // Andre 12, the window of the old blocker was black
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

    /** Which App does this share belong to: Activity in the interface structure. If there is no structure, look at the package name attached by the system. */
    private fun packageOf(s: AssistState): String? =
        s.assistStructure?.activityComponent?.packageName ?: s.assistData?.getString(Intent.EXTRA_ASSIST_PACKAGE)

    /** For visible words in the interface structure, the position is changed to screen pixels: the position of the window on the screen, plus the position of the parent view layer by layer, minus the distance they scrolled. */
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
