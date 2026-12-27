package com.wangzan101.ultronpro.core.mcp

import com.wangzan101.ultronpro.core.remote.RemoteAccess
import kotlinx.serialization.json.Json
import com.wangzan101.ultronpro.core.remote.RemoteTaskApi
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Computer connection via USB: The computer is opened with adb, listening only on the local loopback, and the computer is connected via `adb forward`.
 * Here is the agreement with the computer: the contents of the information file and the script running on the computer. I only use the commands found in the original Android sh and toybox versions.
 */
object McpUsb {
    /** The connection information file name is placed in the app's external file directory: Starting from Android 11, other apps cannot read it; the computer uses USB debugging to read it as a shell. */
    const val INFO_FILE = "mcp-usb.json"

    /** The script file name running on the computer is placed together with the script "Start with Computer." */
    const val SCRIPT = "connect-computer.sh"

    private val pretty = Json { prettyPrint = true }

    /**
     * Connection information: The address and request header to be entered by the MCP client on the computer, plus the port forwarding to be run first.
     * [boot] is the number of this boot (the same as what the shell reads `settings get global boot_count`), and the script recognizes it as not an old file left from the last boot.
     */
    fun info(port: Int, token: String, boot: String): String = pretty.encodeToString(
        kotlinx.serialization.json.JsonObject.serializer(),
        buildJsonObject {
            put("api_version", 1)
            put("api_url", "http://127.0.0.1:$port${RemoteTaskApi.ROOT}")
            put("transport", "streamable-http")
            put("url", "http://127.0.0.1:$port${McpRpc.PATH}")
            putJsonObject("headers") { put("Authorization", "Bearer $token") }
            put("token", token)
            put("port", port)
            put("forward", forward(port))
            put("boot", boot)
        },
    ) + "\n"

    /** Command on the computer to transfer the local port to the phone's loopback port; After unplugging and plugging in the data cable, you need to run again. */
    fun forward(port: Int) = "adb forward tcp:$port tcp:$port"

    /**
     * Scripts run via USB debugging on the computer (`adb shell sh <scriptPath>`, add `off`] at the end when turned off). No password or token is required; it can be left unattended indefinitely.
     * Open: first run the script to "Start on computer" [helperScript] (if the phone assistant is not here, just get up; if you are, say something),
     * Then, as a shell, start ULTRON-PRO's front-end service [component] and action [[onAction]. Once the connection information file [[infoPath] for this startup is completed, type it out.
     * Close: Initiates the same service or action [[offAction], and the connection information file is deleted (the token becomes invalid).
     * If not a shell identity, it won't run: the service only accepts callers with shell-level permissions; ordinary apps cannot launch it.
     */
    fun script(scriptPath: String, helperScript: String, infoPath: String, component: String, onAction: String, offAction: String, port: Int): String {
        val again = "adb shell sh $scriptPath"
        return """
            |#!/system/bin/sh
            |# Written by ULTRON-PRO. Lets AI tools on a computer use ULTRON-PRO over USB: $again   (turn off: $again off)
            |if [ "${'$'}(id -u)" != "2000" ]; then
            |  echo "Run this from a computer over USB: $again"
            |  exit 1
            |fi
            |info=${quote(infoPath)}
            |if [ "${'$'}1" = "off" ]; then
            |  out=${'$'}(am start-foreground-service -n ${quote(component)} -a ${quote(offAction)} 2>&1)
            |  case "${'$'}out" in *rror*|*xception*) echo "${'$'}out"; exit 1 ;; esac
            |  i=0
            |  while [ -f "${'$'}info" ]; do
            |    i=${'$'}((i + 1))
            |    if [ ${'$'}i -gt 10 ]; then echo "ULTRON-PRO did not confirm. Open ULTRON-PRO > Settings > Computer access (MCP) and turn off USB there."; exit 1; fi
            |    sleep 1
            |  done
            |  echo "Computer access over USB is off. The old token no longer works."
            |  exit 0
            |fi
            |if [ -f ${quote(helperScript)} ]; then
            |  sh ${quote(helperScript)} || echo "Phone control is not ready yet; tasks that operate apps wait until it is."
            |fi
            |boot=${'$'}(settings get global boot_count 2>/dev/null)
            |out=${'$'}(am start-foreground-service -n ${quote(component)} -a ${quote(onAction)} 2>&1)
            |case "${'$'}out" in *rror*|*xception*) echo "${'$'}out"; echo "Is ULTRON-PRO installed and up to date?"; exit 1 ;; esac
            |i=0
            |until grep -q "\"boot\": *\"${'$'}boot\"" "${'$'}info" 2>/dev/null; do
            |  i=${'$'}((i + 1))
            |  if [ ${'$'}i -gt 15 ]; then echo "ULTRON-PRO did not open the connection. Open ULTRON-PRO > Settings > Computer access (MCP) to see why, then run this again."; exit 1; fi
            |  sleep 1
            |done
            |echo "Computer access over USB is on. On the computer, run: ${forward(port)}"
            |echo "Then add this MCP server (Streamable HTTP) to your AI tool:"
            |cat "${'$'}info"
            |""".trimMargin()
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
}
