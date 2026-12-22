package com.wangzan101.ultronpro.core.run

import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/**
 * The pairing code and pairing instructions used when binding the message channel to the device owner are shared by each channel:
 * - Code: Take evenly [length] characters from [ALPHABET] (removing the confusing I, O, 0, 1); 6 characters for Discord and Slack, 9 characters for Telegram (into /start deep link).
 * - Discord, Slack: sets pages to teach users to write to KK0KL; when collected, `!pair`, `/pair`, `pair` carry or only hair code ([matches]).
 * Receiving this type of command ([isPairingCommand]) after pairing is not considered a task.
 * - Telegram:Use `t.me/<bot>?start=Code` Deep chain.,The robots received this. `/start Code`([startPayload]);We'll get it when we match. `/start` It's not a mission.([isStartCommand])。
 */
object ChannelPairing {
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    /** Set the command prefix sent by the user on the setting page. */
    const val COMMAND = "!pair"
    /** Pairing code length: Discord and Slack allow users to type by hand, 6 digits; Telegram puts it in the deep link, 9 digits. */
    const val CODE_LENGTH = 6
    const val TELEGRAM_CODE_LENGTH = 9
    const val START = "/start"

    /** The prefix that is still processed according to the pairing command after pairing (inappropriate task): the one taught on the setting page, and the slash writing method. */
    private val COMMAND_PREFIXES = listOf("$COMMAND ", "/pair ")
    /** The unsigned writing method is still recognized when collecting and pairing codes. */
    private const val BARE_PREFIX = "pair "

    fun generate(length: Int = CODE_LENGTH, random: Random = SecureRandom().asKotlinRandom()): String =
        buildString(length) { repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    /** The instruction displayed and copied to the user on the settings page. */
    fun command(code: String): String = "$COMMAND $code"

    fun isPairingCommand(text: String): Boolean {
        val t = text.trim()
        return COMMAND_PREFIXES.any { t.startsWith(it, ignoreCase = true) }
    }

    /** Pairing code in a message: remove the command prefix (`!pair`, `/pair`, `pair`), if there is no prefix, it will be the whole message; an empty message will be null. */
    fun parse(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val prefix = (COMMAND_PREFIXES + BARE_PREFIX).firstOrNull { t.startsWith(it, ignoreCase = true) }
        return if (prefix == null) t else t.substring(prefix.length).trim()
    }

    /** Does this message carry the code [expected] (not case sensitive). */
    fun matches(text: String, expected: String): Boolean {
        if (expected.isBlank()) return false
        return parse(text)?.equals(expected.trim(), ignoreCase = true) == true
    }

    /** Telegram `/start Code`(or `/start@Robots. Code`)The code in it.;No, it's not. /start Or not wearing a code as null。 */
    fun startPayload(text: String): String? {
        val trimmed = text.trim()
        if (!trimmed.startsWith(START)) return null
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val cmd = parts[0]
        if (cmd != START && !cmd.startsWith("$START@")) return null
        return parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** The Telegram `/start` (with or without code) received after pairing is the echo of pairing and is not an appropriate task. */
    fun isStartCommand(text: String): Boolean = startPayload(text) != null || text == START
}
