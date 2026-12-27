package com.wangzan101.ultronpro.shell

import androidx.annotation.Keep
import com.wangzan101.ultronpro.cap.phone.shell.ScreenInspect

/**
 * Read-only screen entry point: The full name is written in the computer CLI command (`ultronpro screen`) and does not change the name due to internal refactoring; This is realized within the capabilities of mobile phones.
 * `CLASSPATH=<base.apk> app_process /system/bin com.wangzan101.ultronpro.shell.ScreenInspectMain`
 */
@Keep
object ScreenInspectMain {
    @JvmStatic
    fun main(args: Array<String>) = ScreenInspect.main(args)
}
