package com.wangzan101.ultronpro.shell

import com.wangzan101.ultronpro.cap.phone.shell.HelperProcess

/** Entrance to the built-in helper process: the full name is written in the startup command (see HelperHandoff.HELPER_CLASS); implemented in the mobile phone capabilities. */
object HelperMain {
    @JvmStatic
    fun main(args: Array<String>) = HelperProcess.main(args)
}
