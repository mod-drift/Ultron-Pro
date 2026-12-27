package com.wangzan101.ultronpro.media

import androidx.core.content.FileProvider

/** Copies a video copied from the cache for playback and passes it to the system player as a read-only content:// address; The workspace itself is not open. */
class VideoPlaybackFilesProvider : FileProvider()