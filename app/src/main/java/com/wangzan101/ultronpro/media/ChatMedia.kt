package com.wangzan101.ultronpro.media

import android.content.Intent
import android.graphics.Bitmap
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.web.UploadStaging
import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.ttsModel
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Items stored locally on the chat page: audio and video generated in the workspace, read-aloud answers, and video card covers. The entire process is held by [UltronProApp.chatMedia].
 */
class ChatMedia(private val app: UltronProApp) {

    /** Play an audio clip in the workspace (generate results); Do nothing when you can't read. */
    suspend fun playWorkspaceAudio(conversationId: String, path: String) {
        val prefix = SandboxPaths.WORKSPACE + "/"
        if (!path.startsWith(prefix)) return
        val rel = path.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return
        val bytes = withContext(Dispatchers.IO) {
            try {
                val dirs = SandboxDirs(app)
                val key = app.workspaceResolver.resolve(conversationId)
                dirs.tree.shared {
                    dirs.gate.openRead(dirs.workspace(key), rel).use { g ->
                        if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } ?: return
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith("audio/") } ?: "audio/wav"
        app.voicePlayer.play(bytes, mime)
    }

    /** Synthesize a sentence and play it locally; Skip when closed or unconfigured; failure is displayed on the chat page. */
    suspend fun speak(
        text: String,
        synthesize: suspend (String) -> Unit = { words ->
            val voiceModels = VoiceModelEnvironment.get(app)
            if (voiceModels.tts.migrated) {
                readAloudMigrated(
                    words,
                    app.voiceSettings,
                    app,
                    voiceModels.tts,
                    play = { model, requests, streaming -> app.voicePlayer.playRequests(model, requests, streaming) },
                )
            } else {
                readAloud(
                    words,
                    app.voiceSettings,
                    model = { choice, caps -> ProviderStore.get(app).ttsModel(choice, caps) },
                    play = { model, requests, streaming -> app.voicePlayer.playRequests(model, requests, streaming) },
                )
            }
        },
    ) = synthesize(text)

    /**
     * A video of opening the workspace in the system player: copy it to the cache transfer area via the gateway and then hand it over; the workspace itself is not open.
     * Only the most recent copy is left in the transfer area (delete the previous one when playing a new segment); the rest are cleared upon startup.
     */
    suspend fun playWorkspaceVideo(conversationId: String, path: String) {
        val dirs = SandboxDirs(app)
        val root = File(app.cacheDir, VIDEO_PLAY_DIR)
        val staging = UploadStaging(
            root,
            dirs.gate,
            maxFileBytes = AndroidVideoPort.MAX_BYTES,
            maxTotalBytes = AndroidVideoPort.MAX_BYTES,
        )
        val staged = dirs.tree.shared {
            withContext(Dispatchers.IO) {
                root.listFiles()?.forEach { it.deleteRecursively() }
                staging.stage(dirs.workspace(app.workspaceResolver.resolve(conversationId)), listOf(path))
            }
        }
        val file = (staged as? UploadStaging.Result.Ok)?.staged?.files?.firstOrNull() ?: return
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.videoplay", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }

    /** Take the first frame of a video from the workspace as the chat card cover (decode directly on the gate handle, without copying the video); Cannot read back, returns null. */
    suspend fun videoPoster(conversationId: String, path: String): Bitmap? =
        AndroidVideoPort(app, conversationId).poster(path, maxSide = 320)

    companion object {
        /** The playback copy directory when the chat video card is opened (under cacheDir); Corresponds to res/xml/video_playback_files.xml. */
        const val VIDEO_PLAY_DIR = "videoplay"
    }
}
