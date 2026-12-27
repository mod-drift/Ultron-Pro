package com.wangzan101.ultronpro.cap.phone.setup

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import com.wangzan101.ultronpro.cap.phone.shell.HelperHub
import com.wangzan101.ultronpro.core.device.shell.HelperHandoff
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * The script for "Starting with a computer": The computer runs 'adb shell sh <External file directory>/usb-start.sh' via USB debugging, using the same assistant as wireless debugging.
 * Handover also follows the same [HelperHub.offer] (also verifying shell identity, password, signature).
 * Write a script with a one-time password when the assistant is not present; When the assistant is connected, switch to instructions without passwords, and leave no usable passwords on the disk.
 * External file directories can be read by the app without permission; the shell can read it; Other apps cannot read it.
 */
class UsbStartScript(context: Context, private val hub: HelperHub) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false

    /** The location of the script on the phone; External storage is null when temporarily unavailable. */
    private fun file(): File? = app.getExternalFilesDir(null)?.let { File(it, HelperHandoff.USB_SCRIPT) }

    /** The command you want to run on your computer (the boot page shows and copies it). */
    fun command(): String =
        HelperHandoff.usbCommand(file()?.absolutePath ?: "/storage/emulated/0/Android/data/${app.packageName}/files/${HelperHandoff.USB_SCRIPT}")

    /** App startup mode: Follow whether the assistant is present, whether the password has been invalidated (unpaired), and rewrite scripts. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch { HelperHandoff.usbScriptWrites(hub.shell, hub.nonceResets).collect { write(connected = it) } }
    }

    /** Some people want to use the assistant but don't have it; when opening the boot page, the tone is: write again (if the password is still new, keep it, see [HelperHub.usbNonce]). */
    fun refresh() {
        scope.launch { write(connected = hub.shell.value != null) }
    }

    @Synchronized
    private fun write(connected: Boolean) {
        val f = file() ?: return
        val text = runCatching {
            HelperHandoff.usbFile(
                connected, app.applicationInfo.sourceDir, app.packageName, Process.myUid(), { ownCertPin(app) }, hub::usbNonce, f.absolutePath,
            )
        }.getOrElse {
            UltronProLog.w(TAG, "cannot build ${f.name}", it)
            return
        }
        // Write a temporary file first, then rename: When the computer is reading, it won't be halfway through
        runCatching {
            check(AtomicFiles.write(f, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)) { "rename failed" }
        }.onFailure { UltronProLog.w(TAG, "cannot write ${f.name}", it) }
    }

    private companion object {
        const val TAG = "UltronProUsbStart"
    }
}

/** Fingerprint of the ULTRON-PRO signature certificate: Before each handover, the assistant uses it to verify ULTRON-PRO (shared by both boot methods), taken from the app's own installation information. */
internal fun ownCertPin(context: Context): String {
    val signers = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        .signingInfo?.apkContentsSigners?.map { it.toByteArray() }
    return HelperHandoff.certPin(signers) ?: error("cannot read own signing certificate")
}
