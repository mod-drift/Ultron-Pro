package com.wangzan101.ultronpro.core.mcp

import com.wangzan101.ultronpro.core.remote.RemoteAccess
import kotlinx.serialization.json.Json
import com.wangzan101.ultronpro.core.remote.RemoteTaskApi
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Computer connection via USB: The computer is opened with adb and only monitors on the local loopback. The computer is connected via `adb forward`.
 * Here is the agreement with the computer: the content of the connection information file and the script running on the computer. Only the commands available in the original Android sh and toybox are used.
 */
object McpUsb {
    /** The name of the connection information file, placed in the external file directory of the App: other apps cannot read it from Android 11 onwards, and the computer can read it as a shell through USB debugging. */
    const val INFO_FILE = "mcp-usb.json"

    /** The name of the script that runs on the computer is added to the script "to start with the computer." */
    const val SCRIPT = "connect-computer.sh"

    private val pretty = Json { prettyPrint = true }

    /**
     * Connection information: The address and request header to be filled in by the MCP client on the computer, plus the port forwarding to be run first.
     * [boot] is the number of this boot (the same as what is read by `settings get global boot_count` in the shell). Based on this, the script recognizes that it is not an old file left behind by the last boot.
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

    /** The command on the computer to transfer the local port to the loopback port of the mobile phone; it must be run again after unplugging and plugging in the data cable. */
    fun forward(port: Int) = "adb forward tcp:$port tcp:$port"

    /**
     * Script run by computer via USB debugging (`adb shell sh <scriptPath>`, add `off` at the end when turning it off). Without any password or token, you can leave it there forever.
     * Open:Run the computer-starter script first. [helperScript](The phone assistant is not here.,Just say one thing.),
     * Then start the ULTRON-PRO front desk service, the action [onAction], as shell, until this connection file for the switch-on is completed, and you type it out.
     * Turn off: start the same service, action [offAction], wait for the connection information file to be deleted (the token will be invalidated accordingly).
     * Do not run when not in shell identity: the service only accepts callers with shell-level permissions, and ordinary apps cannot start it.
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
