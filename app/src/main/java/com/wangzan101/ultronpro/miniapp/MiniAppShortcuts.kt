package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Icon
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.miniapp.MiniAppEntry
import com.wangzan101.ultronpro.core.miniapp.MiniAppStore

/**
 * Put the small application on the desktop (Design Draft §8.4): A small application has a fixed shortcut, and when you click it, it will have its own interface ([MiniAppActivity], start a new task).
 * The number is determined by the mini-application id ([shortcutId]). If you put it again, it will update that one; if the mini-application is deleted, it will be deactivated according to the number ([remove]).
 * minSdk 29, directly using the system ShortcutManager.
 */
object MiniAppShortcuts {
    private const val TAG = "MiniAppShortcuts"
    internal const val ICON_PX = 192
    private const val ACCENT = 0xFF0A7CFF.toInt()

    /** Shortcut number: `miniapp:<id>`, the same mini application is the same every time. */
    fun shortcutId(appId: String): String = "miniapp:$appId"

    /** The word in the circle without icon.png: the first word after the name has been removed (faces, etc. not removed) and the empty name is "small". */
    fun letter(name: String): String {
        val t = name.trim()
        if (t.isEmpty()) return "Small"
        val end = t.offsetByCodePoints(0, 1)
        return t.substring(0, end).uppercase()
    }

    /**
     * The image solved by the current version of icon.png; it is null when it does not exist, cannot be solved, or the size is outrageous. Read the disk and put it in the background thread.
     * icon.png comes from the small application package (the imported one is not trustworthy): a few KB PNG can also declare tens of thousands of pixels on the side, and decoding the whole picture will either burst the memory.
     * Either you throw "too large2KT" when you draw it (failed on the drawing path and the sidebar broke). So you read only the size, press [sampleSize]
     * Reject the outrageous ones and shrink them to near [ICON_PX] before solving.
     */
    fun icon(store: MiniAppStore, appId: String): Bitmap? = runCatching {
        store.read(appId, "icon.png")?.let { bytes ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sample = sampleSize(bounds.outWidth, bounds.outHeight) ?: return@let null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }.onFailure { UltronProLog.w(TAG, "icon of $appId", it) }.getOrNull()

    /** The upper limit of the icon side length: it is incomprehensible if it exceeds it (a few hundred pixels for normal icons). */
    internal const val MAX_ICON_SIDE = 4096

    /** The solved image can have up to this many pixels (within 4 MB), and the same applies to long and thin images. */
    internal const val MAX_DECODED_PIXELS = 1024L * 1024L

    /**
     * Use inSampleSize (power of 2) to solve the [width]×[height] icon: shrink to the smallest size that is not less than [ICON_PX] on both sides.
     * And the solved pixels do not exceed [MAX_DECODED_PIXELS]. If the size cannot be read (≤0) or if one side exceeds [MAX_ICON_SIDE], it will be null and is incomprehensible.
     */
    internal fun sampleSize(width: Int, height: Int): Int? {
        if (width <= 0 || height <= 0 || width > MAX_ICON_SIDE || height > MAX_ICON_SIDE) return null
        var sample = 1
        while (width / (sample * 2) >= ICON_PX && height / (sample * 2) >= ICON_PX) sample *= 2
        while ((width / sample).toLong() * (height / sample) > MAX_DECODED_PIXELS) sample *= 2
        return sample
    }

    /**
     * Please add a shortcut to open [entry] on your desktop (draw the first character of the name when [icon] is null). The desktop does not support fixed shortcuts and returns false when the request is not sent.
     * Returning true only means that the desktop has accepted the request (it will ask the user if he wants to add it), but it does not guarantee that the user clicks to add it.
     */
    fun pin(context: Context, entry: MiniAppEntry, icon: Bitmap?): Boolean {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
        if (!manager.isRequestPinShortcutSupported) return false
        // intent for shortcuts must be accompanied by action; a recent task grid for each small application is created (intent by id)
        val open = MiniAppActivity.intent(context, entry.id).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val info = ShortcutInfo.Builder(context, shortcutId(entry.id))
            .setShortLabel(entry.name.ifBlank { context.getString(R.string.miniapp_flag_title) })
            .setLongLabel(entry.name.ifBlank { context.getString(R.string.miniapp_flag_title) })
            .setIcon(Icon.createWithAdaptiveBitmap(adaptive(icon ?: letterIcon(entry.name))))
            .setIntent(open)
            .build()
        return runCatching {
            // The one that has been released (also enabled): update name, icon, change on desktop
            if (manager.pinnedShortcuts.any { it.id == info.id && it.isEnabled }) manager.updateShortcuts(listOf(info))
            manager.requestPinShortcut(info, null)
        }.onFailure { UltronProLog.w(TAG, "pin ${entry.id}", it) }.getOrDefault(false)
    }

    /** The small application was deleted: the shortcut on the desktop was disabled (with a hint that the application was no longer in place), and nothing was done. */
    fun remove(context: Context, appId: String) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        runCatching { manager.disableShortcuts(listOf(shortcutId(appId)), context.getString(R.string.miniapp_unavailable)) }
            .onFailure { UltronProLog.w(TAG, "disable $appId", it) }
    }

    /** The first character of the name is painted on the accent color (accent of the light theme); the desktop is cut according to its own shape. */
    private fun letterIcon(name: String): Bitmap {
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(ACCENT)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = ICON_PX * 0.36f
        }
        val y = ICON_PX / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letter(name), ICON_PX / 2f, y, paint)
        return bmp
    }

    /** The safe area of the adaptive icon only occupies the middle. 72/108: The icon is indented and surrounded by white space. The desktop will not cut off the image when it is rounded or squared. */
    private fun adaptive(src: Bitmap): Bitmap {
        val size = ICON_PX * 108 / 72
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(src.getPixel(0, 0).takeIf { Color.alpha(it) == 0xff } ?: Color.WHITE)
        val inset = (size - ICON_PX) / 2f
        canvas.drawBitmap(Bitmap.createScaledBitmap(src, ICON_PX, ICON_PX, true), inset, inset, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
}
