package com.wangzan101.ultronpro.shell

import com.wangzan101.ultronpro.cap.phone.shell.HelperProcess

/** Entry point to the built-in assistant process: the startup command lists this full name (see HelperHandoff.HELPER_CLASS); This is realized within the capabilities of mobile phones. */
object HelperMain {
    @JvmStatic
    fun main(args: Array<String>) = HelperProcess.main(args)
}
