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

/** A background chore at startup: clean up the things left by the last process and do one-time tidying up. Run on [dispatcher]. */
internal class StartupChore(val dispatcher: CoroutineDispatcher, val run: suspend () -> Unit)

/** In [scope], each starts a coroutine and runs [chores]: each one is on its own scheduler and does not wait for each other. The failure of one does not affect the others. */
internal fun runStartupChores(scope: CoroutineScope, chores: List<StartupChore>) {
    for (chore in chores) scope.launch(chore.dispatcher) { runCatching { chore.run() } }
}

/** Chores to be run at startup; each has its own coroutine. */
internal fun UltronProApp.startupChores(): List<StartupChore> {
    val io = Dispatchers.IO
    val default = Dispatchers.Default
    return listOf(
        // These were made in the same program. Keep them together
        StartupChore(io) {
            // The temporary file left when the last process exited while copying or binding the shared draft; the directory retains at most one valid draft. Attachments being imported will be retained.
            runCatching { sharedDrafts.cleanup() }
            // The personal assistant has been retired: its long-term main dialogue has been moved to a normal dialogue in the sidebar
            runCatching { com.wangzan101.ultronpro.chat.PersonalHistoryImport.run(filesDir, conversations, getString(R.string.personal_history_title)) }
                .onFailure { UltronProLog.w("UltronProImport", "Could not import personal assistant history", it) }
            runCatching { updateMirrors.ensureLoaded() }
            runCatching { com.wangzan101.ultronpro.task.AndroidDeviceFiles.cleanupStaging(SandboxDirs(this)) }
                .onFailure { UltronProLog.w("UltronProImport", "Could not clean device import staging", it) }
            // Offline voice pack: last uncompleted staging, old version, non-existent on the list
            runCatching {
                // Same as the voice catalogue (see VoiceModelEnvironment)
                val voice = com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment.get(this)
                val packs = voice.voicePacks
                if (packs != null) {
                    val catalog = voice.voicePackCatalog!!()
                    packs.cleanup(catalog)
                    // Last time it was killed between submission and writing into the voice directory: the file is installed and there is no model in the directory. Please add it.
                    com.wangzan101.ultronpro.voice.ondevice.VoicePackInstaller.restoreInstalled(catalog, packs, voice.catalog)
                }
            }.onFailure { UltronProLog.w("UltronProVoice", "Could not clean voice packs", it) }
        },
        // The empty shell entry left by the last export was killed halfway.
        StartupChore(default) { ShareExporter(this).cleanPending() },
        // The empty shell entry left by the last time I saved the music library and was killed halfway through writing.
        StartupChore(default) { com.wangzan101.ultronpro.cap.audio.AudioExporter(this).cleanPending() },
        StartupChore(default) { com.wangzan101.ultronpro.media.AudioShareExporter(this).cleanPending() },
        // The empty shell entry left behind when the photo album was last saved and was killed halfway through writing.
        StartupChore(default) { com.wangzan101.ultronpro.cap.image.ImageExporter(this).cleanPending() },
        // The last time I shared pictures and videos, I copied them to the empty shell entries left behind when I was killed.
        StartupChore(default) { com.wangzan101.ultronpro.media.ShareFileExporter(this).cleanPending() },
        // The empty shell entry left by the last half-written video library was killed.
        StartupChore(default) { com.wangzan101.ultronpro.media.VideoExporter(this).cleanPending() },
        // Upload a copy of the web page left by the last process
        StartupChore(default) { WebFiles.clearStale(this, SandboxDirs(this).gate) },
        //Copy of video playback left by the last process
        StartupChore(io) { File(cacheDir, ChatMedia.VIDEO_PLAY_DIR).deleteRecursively() },
        //The generated video that was halfway downloaded by the last process
        StartupChore(io) { File(cacheDir, com.wangzan101.ultronpro.media.AndroidVideoGenerationPort.CACHE_DIR).deleteRecursively() },
        // The temporary recording file left by the process being killed in the last call (the two original audio channels are not encrypted)
        StartupChore(io) { com.wangzan101.ultronpro.calls.CallRecordings.cleanupTemp(File(filesDir, "call-recordings")) },
        // Update loaded, about installed packages under the page
        StartupChore(io) { apkUpdater.dropInstalled() },
    )
}
