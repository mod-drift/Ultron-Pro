package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.AppOpsManager
import android.content.ClipData
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.os.Process
import android.util.Log
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.CLIP_FAILED
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.CLIP_LABEL
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.CLIP_SET
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.CLIP_UNREADABLE
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.TAG
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.OPSTR_READ_CLIPBOARD
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.READ_CLIPBOARD_IN_BACKGROUND
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.EXTRA_IS_SENSITIVE
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.EXTRA_SUPPRESS_CLIPBOARD_OVERLAY

// Assistant services: clipboard reading and writing protection and device file policy
/** Implementation of [ShellService.setClipText]. */
internal fun ShellService.putClipText(text: String): Int = synchronized(clipLock) {
    try {
        // When it was not completed last time because it could not be read, restore it again first; if it is still unreadable, it cannot overwrite the new content that may belong to the user at this moment.
        if (clipSaved && !restoreSavedClip()) return CLIP_UNREADABLE
        if (!clipSaved) {
            if (!canReadClipboard()) return CLIP_UNREADABLE
            val prior = clipboard.primaryClip
            // Reading empty is not necessarily empty: the system may be silently stopped for reading, and then there is a time when there is a description and there is a description
            when (ShellClip.read(prior != null, clipboard.hasPrimaryClip(), clipboard.primaryClipDescription != null)) {
                ShellClip.Read.Unreadable -> {
                    Log.i(TAG, "setClipText: clip present but unreadable, not replacing")
                    return CLIP_UNREADABLE
                }
                ShellClip.Read.Empty -> Log.i(TAG, "setClipText: user clipboard was empty")
                ShellClip.Read.Has -> Log.i(TAG, "setClipText: user clipboard saved")
            }
            savedClip = prior
            clipSaved = true
        }
        val clip = ClipData.newPlainText(CLIP_LABEL, text)
        suppressOverlay(clip)
        markSensitive(clip)
        clipboard.setPrimaryClip(clip)
        ourText = text
        // Android can silently decline the write. Never paste a clipboard we didn't set.
        if (nowState(text) == ShellClip.Now.Ours) CLIP_SET else CLIP_FAILED
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "setClipText failed", t)
        CLIP_FAILED
    }
}

/** Implementation of [ShellService.restoreClip]: Clear the remaining bottom only after restoration ([applyRestore] is true), otherwise try again next time. */
internal fun ShellService.restoreSavedClip(): Boolean = synchronized(clipLock) {
    if (!clipSaved) return true
    val prior = savedClip
    val finished = applyRestore("restoreClip", ourText, prior?.let { { it } })
    if (finished) {
        savedClip = null
        clipSaved = false
        ourText = null
    }
    finished
}

/** Implementation of [ShellService.savedClipText]: leave the text at the bottom; if there is no text to be restored, it is null, if it is originally empty or the text cannot be read, it is an empty string. */
internal fun ShellService.savedClipTextNow(): String? = synchronized(clipLock) {
    if (!clipSaved) return null
    runCatching { savedClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString() }.getOrNull().orEmpty()
}

/** Implementation of [ShellService.restoreClipText]: restore to [original] written down by the caller (an empty string means it was originally empty). */
internal fun ShellService.restoreClipTextTo(original: String, ours: String): Boolean = synchronized(clipLock) {
    applyRestore("restoreClipText", ours, original.takeIf { it.isNotEmpty() }?.let { { ClipData.newPlainText("", it) } })
}

/**
 * Restore the clipboard: Click whether the current [ours] of ULTRON-PRO and whether there is original content ([putBack] is null means it was originally empty) and set it to put back / clear / do not move ([ShellClip.restore]).
 * Writing may also be quietly rejected by the system: read it again after finishing it, and it is still ULTRON-PRO or it cannot be read at this time. It is not completed, and the caller will continue to try next time;
 * The user has already copied another content to keep the user's new content, which is finished. [what] is used only for logs. The caller holds clipLock.
 */
internal fun ShellService.applyRestore(what: String, ours: String?, putBack: (() -> ClipData)?): Boolean = runCatching {
    val now = nowState(ours)
    val action = ShellClip.restore(putBack == null, now)
    Log.i(TAG, "$what: now=$now action=$action")
    when (action) {
        ShellClip.Restore.PutBack -> clipboard.setPrimaryClip(suppressOverlay(putBack!!()))
        ShellClip.Restore.Clear -> clipboard.clearPrimaryClip()
        ShellClip.Restore.Leave -> Unit
    }
    val after = nowState(ours)
    after != ShellClip.Now.Ours && after != ShellClip.Now.Unreadable
}.onFailure { UltronProLog.w(TAG, "$what failed", it) }.getOrDefault(false)

/** Whether the clipboard is put in by ULTRON-PRO at the moment [ours]; it should not be empty when it cannot be read (it has content but cannot be retrieved). */
internal fun ShellService.nowState(ours: String?): ShellClip.Now {
    val now = clipboard.primaryClip
    return when (ShellClip.read(now != null, clipboard.hasPrimaryClip(), clipboard.primaryClipDescription != null)) {
        ShellClip.Read.Empty -> ShellClip.Now.Empty
        ShellClip.Read.Unreadable -> ShellClip.Now.Unreadable
        ShellClip.Read.Has -> {
            val ourClip = now!!.description.label == CLIP_LABEL && now.itemCount == 1 && ours != null &&
                now.getItemAt(0).text?.toString() == ours
            if (ourClip) ShellClip.Now.Ours else ShellClip.Now.Other
        }
    }
}

/** The shell must have the permission to read the clipboard in the background and the permission operation to read the clipboard has not been turned off before it can be read. */
internal fun ShellService.canReadClipboard(): Boolean = runCatching {
    val granted = context.checkPermission(READ_CLIPBOARD_IN_BACKGROUND, Process.myPid(), Process.myUid()) ==
        PackageManager.PERMISSION_GRANTED
    val ops = context.getSystemService(AppOpsManager::class.java)
    granted && ops.unsafeCheckOpNoThrow(OPSTR_READ_CLIPBOARD, Process.myUid(), ShellContext.SHELL_PACKAGE) ==
        AppOpsManager.MODE_ALLOWED
}.getOrDefault(false)

internal fun ShellService.suppressOverlay(clip: ClipData): ClipData {
    val extras = clip.description.extras?.let { PersistableBundle(it) } ?: PersistableBundle()
    extras.putBoolean(EXTRA_SUPPRESS_CLIPBOARD_OVERLAY, true)
    clip.description.extras = extras
    return clip
}

/**
 * The pasted content of ULTRON-PRO (may be address, mobile phone number, etc.) is marked as sensitive: the clipboard preview and history of the system and input method do not display the original text.
 * Mark ULTRON-PRO only when you put it in yourself, and restore the user's clipboard as it is.
 */
internal fun ShellService.markSensitive(clip: ClipData): ClipData {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return clip
    val extras = clip.description.extras?.let { PersistableBundle(it) } ?: PersistableBundle()
    extras.putBoolean(EXTRA_IS_SENSITIVE, true)
    clip.description.extras = extras
    return clip
}

internal inline fun ShellService.deviceFileCall(block: (DeviceFilePolicy) -> Bundle): Bundle = asCallAudioShell {
    val snapshot = filePolicy ?: return@asCallAudioShell Bundle().apply { putString("status", "policy_unsynced") }
    val response = block(snapshot.policy)
    synchronized(filePolicyLock) {
        if (filePolicy !== snapshot) {
            response.getParcelable<ParcelFileDescriptor>("fd")?.close()
            Bundle().apply { putString("status", "policy_changed") }
        } else {
            response.getParcelable<ParcelFileDescriptor>("fd")?.let { returnedCallPipes.set(listOf(it)) }
            response
        }
    }
}
