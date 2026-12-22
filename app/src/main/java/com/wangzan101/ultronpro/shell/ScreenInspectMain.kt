package com.wangzan101.ultronpro.shell

import androidx.annotation.Keep
import com.wangzan101.ultronpro.cap.phone.shell.ScreenInspect

/**
 * Read-only screen entry: The full name is written in the computer-side CLI (`ultronpro screen`) command and will not be renamed with internal reconstruction; it is implemented in the mobile phone capabilities.
 * `CLASSPATH=<base.apk> app_process /system/bin com.wangzan101.ultronpro.shell.ScreenInspectMain`
 */
@Keep
object ScreenInspectMain {
    @JvmStatic
    fun main(args: Array<String>) = ScreenInspect.main(args)
}
