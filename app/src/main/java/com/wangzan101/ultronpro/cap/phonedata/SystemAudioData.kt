package com.wangzan101.ultronpro.cap.phonedata

import android.content.ContentValues
import android.content.Context
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The voice of the recording phone is playing: the embedded assistant is recorded as shell (see ShellSystemAudio), where the WAV is stored in "music 3KTULTRON-PRO"
 * Use copy_media_to_workspace to copy the model into the workspace for transcoding. When the assistant is not available, truthfully report that the assistant is unavailable and it will not affect anything else.
 */
internal class SystemAudioData(private val context: Context, private val broker: ShellBroker) {
    suspend fun record(args: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val seconds = (args.i("seconds") ?: 15).coerceIn(1, 600)
        val shell = broker.helper()
            ?: return@withContext failResult("shell_unavailable", "Recording phone sound needs the built-in helper (wireless debugging or Shizuku), which is not running.")
        val info = Bundle()
        val fd = runCatching { shell.recordSystemAudio(seconds, info) }.getOrNull()
            ?: return@withContext failResult("system_audio_unavailable",
                "Android did not allow recording the phone's sound: ${info.getString("error") ?: "unknown reason"}.")
        val name = "system-audio-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".wav"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/ULTRON-PRO")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext failResult("save_failed", "Could not create the audio file in Music/ULTRON-PRO.").also { fd.close() }
        val bytes = ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
            resolver.openOutputStream(uri)!!.use { out -> input.copyTo(out) }
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
        okResult {
            put("name", name)
            put("uri", uri.toString()); put("bytes", bytes); put("seconds", seconds)
            put("source", info.getString("source"))
            if (info.getString("source") == "submix") put("note", "Recorded through the audio mix; the speaker may have been silent while recording.")
            if (bytes <= 44 + seconds * 4L * 441) put("note", "The recording is nearly silent: nothing was playing, or the app playing does not allow capture.")
            put("next", "To transcribe, use copy_media_to_workspace with the returned uri, then call audio_transcribe.")
        }
    }
}
