package com.wangzan101.ultronpro.core.run

import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/**
 * The pairing code and pairing command used when binding the host to the message channel are shared by each channel:
 * - Code: Uniformly take [[[1] characters from [ALPHABET] (removing easily confused I, O, 0, 1); Discord, Slack 6 bits, Telegram 9 bits (enter /start deep link).
 * - Discord, Slack: Settings page teaches users to send private messages [command]('!pair code'); When receiving [`!pair`, `/pair`, `pair` with or only code issued, it is recognized ([matches]).
 *   Receiving such commands after pairing ([isPairingCommand]) is not considered a task.
 * - Telegram: Using 't.me/<bot>?start=code' deep link, the bot receives '/start code'([[startPayload]); Receiving `/start` after pairing is not considered a task ([isStartCommand]).
 */
object ChannelPairing {
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    /** Settings page teaches the prefix of the instructions sent by the user. */
    const val COMMAND = "!pair"
    /** Pairing code length: Discord and Slack allow users to type manually, 6 digits; Telegram is placed in a deep chain, 9 bits. */
    const val CODE_LENGTH = 6
    const val TELEGRAM_CODE_LENGTH = 9
    const val START = "/start"

    /** After pairing, still handle the prefix (improper task) according to the pairing instructions: the one taught on the settings page, and the slash usage. */
    private val COMMAND_PREFIXES = listOf("$COMMAND ", "/pair ")
    /** When receiving pairing codes, they also recognize the unsigned writing style. */
    private const val BARE_PREFIX = "pair "

    fun generate(length: Int = CODE_LENGTH, random: Random = SecureRandom().asKotlinRandom()): String =
        buildString(length) { repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    /** The settings page displays and copies the command to the user. */
    fun command(code: String): String = "$COMMAND $code"

    fun isPairingCommand(text: String): Boolean {
        val t = text.trim()
        return COMMAND_PREFIXES.any { t.startsWith(it, ignoreCase = true) }
    }

    /** Pairing code in a message: remove the command prefix (`!pair`, [`/pair`, [`pair`), if there is no prefix, the entire code is used; Null message. */
    fun parse(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val prefix = (COMMAND_PREFIXES + BARE_PREFIX).firstOrNull { t.startsWith(it, ignoreCase = true) }
        return if (prefix == null) t else t.substring(prefix.length).trim()
    }

    /** Is this message carrying the code [expected] (case-insensitive)? */
    fun matches(text: String, expected: String): Boolean {
        if (expected.isBlank()) return false
        return parse(text)?.equals(expected.trim(), ignoreCase = true) == true
    }

    /** The code in Telegram '/start code' (or '/start@ bot code'); Not /start or null without code. */
    fun startPayload(text: String): String? {
        val trimmed = text.trim()
        if (!trimmed.startsWith(START)) return null
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val cmd = parts[0]
        if (cmd != START && !cmd.startsWith("$START@")) return null
        return parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** The Telegram message received after pairing `/start` (with or without code) is an echo of the pairing and is not a proper task. */
    fun isStartCommand(text: String): Boolean = startPayload(text) != null || text == START
}
