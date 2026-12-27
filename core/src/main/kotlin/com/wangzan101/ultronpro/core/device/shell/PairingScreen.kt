package com.wangzan101.ultronpro.core.device.shell

/** Pairing codes and ports read from the system pairing window; If not read or ambiguous, it is null. */
data class PairingScreenReading(val code: String?, val port: Int?)

/** Pairing is done using the code received; Use the found paired port when [port] is empty. */
data class PairingAttempt(val code: String, val port: Int?)

/**
 * Recognize the pairing code and "IP: port" from all the text in a window. Look only at the appearance of the text, without relying on control IDs, interface language, or any layout:
 * The matching code is exactly 6 digits of the entire text (with spaces in between); Ports are taken from the colon in "IPv4: Port" or "[IPv6]: Port".
 * If two different codes or ports appear in the same window, it is pretended not to be read; it is better to send them back and have the user fill them in manually.
 */
object PairingScreen {
    private val CODE = Regex("""\d{6}""")
    private val IPV4_PORT = Regex("""(?<![\w.:])(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})(?![\w.:])""")
    private val IPV6_PORT = Regex("""\[[0-9A-Fa-f]*:[0-9A-Fa-f:.]*(?:%[\w.]+)?]:(\d{1,5})(?![\w.:])""")

    fun read(texts: List<String>): PairingScreenReading {
        val codes = texts.mapNotNull { t -> t.filterNot { it.isWhitespace() }.takeIf { CODE.matches(it) } }.toSet()
        val ports = texts.flatMap(::ports).toSet()
        return PairingScreenReading(codes.singleOrNull(), ports.singleOrNull())
    }

    private fun ports(text: String): List<Int> {
        val v4 = IPV4_PORT.findAll(text)
            .filter { m -> (1..4).all { m.groupValues[it].toInt() <= 255 } }
            .map { it.groupValues[5] }
        val v6 = IPV6_PORT.findAll(text).map { it.groupValues[1] }
        return (v4 + v6).mapNotNull { p -> p.toIntOrNull()?.takeIf { it in 1..65535 } }.toList()
    }

    /**
     * Should you use the code you read to pair: code, port (read on screen, or find pairing window), haven't tried this code,
     * And the assistant is waiting to be paired (not in pairing, not already done). If the code is incorrect, the same code will not be tried again; wait for the pairing window to switch to a new code.
     */
    fun attempt(
        reading: PairingScreenReading,
        portFound: Boolean,
        status: BuiltinShellStatus,
        tried: Set<String>,
    ): PairingAttempt? {
        val code = reading.code ?: return null
        if (code in tried) return null
        if (reading.port == null && !portFound) return null
        val waiting = when (status) {
            BuiltinShellStatus.NotPaired, BuiltinShellStatus.WirelessDebuggingOff -> true
            is BuiltinShellStatus.Failed -> status.reason.duringPairing || status.fix == BuiltinShellFix.RePair
            BuiltinShellStatus.Connecting, BuiltinShellStatus.Running -> false
        }
        return if (waiting) PairingAttempt(code, reading.port) else null
    }
}
