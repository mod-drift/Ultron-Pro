package com.wangzan101.ultronpro.core.run.record

/** Recipient of the running record. The implementer swallows the disk error itself: recording failures cannot affect the task. */
interface RunSink {
    fun event(e: RunEvent)

    /** [png] is the image saved on [mediaId]. */
    fun media(mediaId: Int, png: ByteArray) {}

    companion object {
        val NONE: RunSink = object : RunSink {
            override fun event(e: RunEvent) {}
        }
    }
}
