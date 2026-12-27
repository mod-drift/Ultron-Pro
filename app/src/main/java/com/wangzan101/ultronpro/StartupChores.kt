package com.wangzan101.ultronpro

import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.ShareExporter
import com.wangzan101.ultronpro.cap.web.WebFiles
import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.media.ChatMedia
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** A background chore at startup: clean up the things left behind by the last process and do a one-time tidying up. Run on [dispatcher]. */
internal class StartupChore(val dispatcher: CoroutineDispatcher, val run: suspend () -> Unit)

/** In [scope], each starts a coroutine and runs [chores]: Each one is on its own scheduler and does not wait for each other. The failure of one does not affect the others. */
internal fun runStartupChores(scope: CoroutineScope, chores: List<StartupChore>) {
    for (chore in chores) scope.launch(chore.dispatcher) { runCatching { chore.run() } }
}

/** Chores to be run at startup; each has its own coroutine. */
internal fun UltronProApp.startupChores(): List<StartupChore> {
    val io = Dispatchers.IO
    val default = Dispatchers.Default
    return listOf(
        // These things were originally done one after another in the same coroutine and kept together.
        StartupChore(io) {
            // Temporary files left behind when the last process exited while copying or binding a shared draft; the directory retains at most one valid draft. Attachments being imported will be retained.
            runCatching { sharedDrafts.cleanup() }
            // The personal assistant has been retired: its long-term main dialogue has been moved to a normal dialogue in the sidebar
            runCatching { com.wangzan101.ultronpro.chat.PersonalHistoryImport.run(filesDir, conversations, getString(R.string.personal_history_title)) }
                .onFailure { UltronProLog.w("UltronProImport", "Could not import personal assistant history", it) }
            runCatching { updateMirrors.ensureLoaded() }
            runCatching { com.wangzan101.ultronpro.task.AndroidDeviceFiles.cleanupStaging(SandboxDirs(this)) }
                .onFailure { UltronProLog.w("UltronProImport", "Could not clean device import staging", it) }
            // Offline voice packages: staging that was not downloaded last time, old versions, and packages that are no longer in the list
            runCatching {
                // Use the same storage and list as the voice directory (see VoiceModelEnvironment)
                val voice = com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(this)
                val packs = voice.voicePacks
                if (packs != null) {
                    val catalog = voice.voicePackCatalog!!()
                    packs.cleanup(catalog)
                    // Last time, it was killed between submission and writing into the voice directory: the file was loaded and there was no model in the directory. Please add it.
                    com.wangzan101.ultronpro.voice.ondevice.VoicePackInstaller.restoreInstalled(catalog, packs, voice.catalog)
                }
            }.onFailure { UltronProLog.w("UltronProVoice", "Could not clean voice packs", it) }
        },
        // Empty shell entries left behind by being killed halfway through the last export.
        StartupChore(default) { ShareExporter(this).cleanPending() },
        // The empty shell entry left behind when I was killed halfway through the last time I saved it to the music library.
        StartupChore(default) { com.wangzan101.ultronpro.cap.audio.AudioExporter(this).cleanPending() },
        StartupChore(default) { com.wangzan101.ultronpro.media.AudioShareExporter(this).cleanPending() },
        // The last photo album I saved was an empty shell entry left after I was killed halfway through writing it.
        StartupChore(default) { com.wangzan101.ultronpro.cap.image.ImageExporter(this).cleanPending() },
        // The last time I shared pictures and videos, I copied them half way through and was killed, leaving an empty shell entry.
        StartupChore(default) { com.wangzan101.ultronpro.media.ShareFileExporter(this).cleanPending() },
        // The last empty entry in the video library that was half-written and killed.
        StartupChore(default) { com.wangzan101.ultronpro.media.VideoExporter(this).cleanPending() },
        // Upload a copy of the web page left by the last process
        StartupChore(default) { WebFiles.clearStale(this, SandboxDirs(this).gate) },
        // Copy of video playback left by the last process
        StartupChore(io) { File(cacheDir, ChatMedia.VIDEO_PLAY_DIR).deleteRecursively() },
        // The generated video that was halfway downloaded during the last process
        StartupChore(io) { File(cacheDir, com.wangzan101.ultronpro.media.AndroidVideoGenerationPort.CACHE_DIR).deleteRecursively() },
        // Temporary recording files left by the process being killed during the last call (the two original audio channels are not encrypted)
        StartupChore(io) { com.wangzan101.ultronpro.calls.CallRecordings.cleanupTemp(File(filesDir, "call-recordings")) },
        // After the update has been installed, click the installation package under the About page.
        StartupChore(io) { apkUpdater.dropInstalled() },
    )
}
