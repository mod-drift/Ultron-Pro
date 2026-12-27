package com.wangzan101.ultronpro.ui.terminal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Modifier key (Ctrl / Alt) hold states: off, single activation, long press lock. */
internal enum class ModifierState {
    Off,
    OneShot,
    Locked;

    val active: Boolean get() = this != Off

    fun onTap(): ModifierState = when (this) {
        Off -> OneShot
        OneShot, Locked -> Off
    }

    fun onLongPress(): ModifierState = when (this) {
        Locked -> Off
        Off, OneShot -> Locked
    }

    fun consumeOneShot(): ModifierState = if (this == OneShot) Off else this
}

internal data class TerminalModifiers(
    val ctrl: ModifierState = ModifierState.Off,
    val alt: ModifierState = ModifierState.Off,
) {
    val ctrlActive: Boolean get() = ctrl.active
    val altActive: Boolean get() = alt.active
    val anyActive: Boolean get() = ctrlActive || altActive

    fun tapCtrl(): TerminalModifiers = copy(ctrl = ctrl.onTap())
    fun longPressCtrl(): TerminalModifiers = copy(ctrl = ctrl.onLongPress())
    fun tapAlt(): TerminalModifiers = copy(alt = alt.onTap())
    fun longPressAlt(): TerminalModifiers = copy(alt = alt.onLongPress())
    fun consumeOneShot(): TerminalModifiers = copy(ctrl = ctrl.consumeOneShot(), alt = alt.consumeOneShot())
}

/** Function keys and navigation keys in the shortcut bar and extension panel. */
internal enum class TerminalKey {
    Esc, Tab, Home, End, Up, Down, Left, Right, PgUp, PgDn, Ins, Del, Backspace, Enter
}

/** One-key combination in the "More" panel. */
internal enum class TerminalCombo(val badge: String, val byte: Byte, val tag: String) {
    CtrlC("^C", 0x03, "ctrl-c"),
    CtrlD("^D", 0x04, "ctrl-d"),
    CtrlZ("^Z", 0x1A, "ctrl-z"),
    CtrlL("^L", 0x0C, "ctrl-l"),
    CtrlR("^R", 0x12, "ctrl-r"),
    CtrlU("^U", 0x15, "ctrl-u"),
    CtrlW("^W", 0x17, "ctrl-w"),
    CtrlA("^A", 0x01, "ctrl-a"),
    CtrlE("^E", 0x05, "ctrl-e"),
}

internal data class TerminalSymbol(val text: String, val tag: String)

/** Common Shell symbols (arranged 3×8, covering pipelines, redirects, quotes, parentheses, and other common characters). */
internal val TerminalShellSymbols: List<TerminalSymbol> = listOf(
    TerminalSymbol("~", "tilde"),
    TerminalSymbol("`", "backtick"),
    TerminalSymbol("|", "pipe"),
    TerminalSymbol("$", "dollar"),
    TerminalSymbol("&", "amp"),
    TerminalSymbol(";", "semicolon"),
    TerminalSymbol(">", "gt"),
    TerminalSymbol("<", "lt"),
    TerminalSymbol("_", "underscore"),
    TerminalSymbol("\\", "backslash"),
    TerminalSymbol("'", "squote"),
    TerminalSymbol("\"", "dquote"),
    TerminalSymbol("=", "eq"),
    TerminalSymbol(":", "colon"),
    TerminalSymbol("*", "star"),
    TerminalSymbol("?", "question"),
    TerminalSymbol("(", "lparen"),
    TerminalSymbol(")", "rparen"),
    TerminalSymbol("[", "lbracket"),
    TerminalSymbol("]", "rbracket"),
    TerminalSymbol("{", "lbrace"),
    TerminalSymbol("}", "rbrace"),
    TerminalSymbol("#", "hash"),
    TerminalSymbol("!", "bang"),
)

internal data class TerminalKeyResult(
    val bytes: ByteArray,
    val modifiers: TerminalModifiers,
) {
    override fun equals(other: Any?): Boolean =
        other is TerminalKeyResult && bytes.contentEquals(other.bytes) && modifiers == other.modifiers

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + modifiers.hashCode()
}

internal object TerminalKeyMapper {
    private const val ESC: Byte = 0x1B
    private const val TAB: Byte = 0x09
    private const val CR: Byte = 0x0D
    private const val BS: Byte = 0x08
    private const val DEL: Byte = 0x7F

    private val ESC_UP = byteArrayOf(ESC, '['.code.toByte(), 'A'.code.toByte())
    private val ESC_DOWN = byteArrayOf(ESC, '['.code.toByte(), 'B'.code.toByte())
    private val ESC_RIGHT = byteArrayOf(ESC, '['.code.toByte(), 'C'.code.toByte())
    private val ESC_LEFT = byteArrayOf(ESC, '['.code.toByte(), 'D'.code.toByte())
    private val ESC_HOME = byteArrayOf(ESC, '['.code.toByte(), 'H'.code.toByte())
    private val ESC_END = byteArrayOf(ESC, '['.code.toByte(), 'F'.code.toByte())

    /** If the input happens to be a single printable ASCII character, it returns that character; otherwise, it returns null (multi-character phrases, Chinese characters, control characters, etc. all return null). */
    fun singlePrintableAsciiOrNull(text: CharSequence?): Char? {
        if (text == null || text.length != 1) return null
        val ch = text[0]
        return if (ch.code in 0x20..0x7E) ch else null
    }

    /** Control bytes for characters under Ctrl; Returns null when no standard mapping is present. */
    fun ctrlByteFor(ch: Char): Byte? = when (ch) {
        in 'a'..'z' -> (ch.code - 'a'.code + 1).toByte()
        in 'A'..'Z' -> (ch.code - 'A'.code + 1).toByte()
        '@', ' ', '2' -> 0x00
        '[', '3' -> 0x1B
        '\\', '4' -> 0x1C
        ']', '5' -> 0x1D
        '^', '6' -> 0x1E
        '_', '/', '7' -> 0x1F
        '?', '8' -> 0x7F
        else -> null
    }

    /** CSI modifier parameter (xterm specification: Alt=3, Ctrl=5, Ctrl+Alt=7, 0 without modification). */
    private fun csiModifierParam(ctrl: Boolean, alt: Boolean): Int {
        val bits = (if (alt) 2 else 0) or (if (ctrl) 4 else 0)
        return if (bits == 0) 0 else bits + 1
    }

    private fun csiCursor(finalChar: Char, ctrl: Boolean, alt: Boolean): ByteArray {
        val mod = csiModifierParam(ctrl, alt)
        val seq = if (mod == 0) "\u001b[$finalChar" else "\u001b[1;${mod}$finalChar"
        return seq.toByteArray(Charsets.US_ASCII)
    }

    private fun csiTilde(code: Int, ctrl: Boolean, alt: Boolean): ByteArray {
        val mod = csiModifierParam(ctrl, alt)
        val seq = if (mod == 0) "\u001b[${code}~" else "\u001b[${code};${mod}~"
        return seq.toByteArray(Charsets.US_ASCII)
    }

    /** Encode the function/navigation key by pressing the current modifier key and consume a single modifier state after issuance. */
    fun encodeKey(key: TerminalKey, modifiers: TerminalModifiers = TerminalModifiers()): TerminalKeyResult {
        val ctrl = modifiers.ctrlActive
        val alt = modifiers.altActive
        val bytes = when (key) {
            TerminalKey.Esc -> if (alt) byteArrayOf(ESC, ESC) else byteArrayOf(ESC)
            TerminalKey.Tab -> if (alt) byteArrayOf(ESC, TAB) else byteArrayOf(TAB)
            TerminalKey.Enter -> if (alt) byteArrayOf(ESC, CR) else byteArrayOf(CR)
            TerminalKey.Backspace -> {
                val base = if (ctrl) BS else DEL
                if (alt) byteArrayOf(ESC, base) else byteArrayOf(base)
            }
            TerminalKey.Up -> csiCursor('A', ctrl, alt)
            TerminalKey.Down -> csiCursor('B', ctrl, alt)
            TerminalKey.Right -> csiCursor('C', ctrl, alt)
            TerminalKey.Left -> csiCursor('D', ctrl, alt)
            TerminalKey.Home -> csiCursor('H', ctrl, alt)
            TerminalKey.End -> csiCursor('F', ctrl, alt)
            TerminalKey.Ins -> csiTilde(2, ctrl, alt)
            TerminalKey.Del -> csiTilde(3, ctrl, alt)
            TerminalKey.PgUp -> csiTilde(5, ctrl, alt)
            TerminalKey.PgDn -> csiTilde(6, ctrl, alt)
        }
        return TerminalKeyResult(bytes, modifiers.consumeOneShot())
    }

    /** Single characters issued by encoding shortcut/symbol keys (such as /、-、~, etc.); ASCII characters combine with the current Ctrl/Alt and consume a single state. */
    fun encodeChar(ch: Char, modifiers: TerminalModifiers = TerminalModifiers()): TerminalKeyResult {
        if (!modifiers.anyActive || ch.code !in 0x20..0x7E) {
            return TerminalKeyResult(ch.toString().toByteArray(Charsets.UTF_8), modifiers)
        }
        val base: Byte = if (modifiers.ctrlActive) {
            ctrlByteFor(ch) ?: ch.code.toByte()
        } else {
            ch.code.toByte()
        }
        val bytes = if (modifiers.altActive) byteArrayOf(ESC, base) else byteArrayOf(base)
        return TerminalKeyResult(bytes, modifiers.consumeOneShot())
    }

    /** A one-key combination directly sends a fixed control byte while clearing any remaining single-instance modification status. */
    fun encodeCombo(combo: TerminalCombo, modifiers: TerminalModifiers = TerminalModifiers()): TerminalKeyResult =
        TerminalKeyResult(byteArrayOf(combo.byte), modifiers.consumeOneShot())

    /**
     * Processes input bytes from WebView / system input method.
     * Only single ASCII keys or standard control sequences that are not pasted, non-combined, or non-substitution-worded will be combined with Ctrl/Alt;
     * Chinese, pinyin characters, associative words, and pasted text are transmitted as they are, without being mistakenly converted into control characters.
     */
    fun applyWebInput(
        bytes: ByteArray,
        allowModifiers: Boolean,
        modifiers: TerminalModifiers,
    ): TerminalKeyResult {
        if (!allowModifiers || !modifiers.anyActive || bytes.isEmpty()) {
            return TerminalKeyResult(bytes, modifiers)
        }
        if (bytes.size == 1) {
            val code = bytes[0].toInt() and 0xFF
            return when (code) {
                0x7F -> encodeKey(TerminalKey.Backspace, modifiers)
                0x0D -> encodeKey(TerminalKey.Enter, modifiers)
                0x09 -> encodeKey(TerminalKey.Tab, modifiers)
                0x1B -> encodeKey(TerminalKey.Esc, modifiers)
                in 0x20..0x7E -> encodeChar(code.toChar(), modifiers)
                else -> TerminalKeyResult(bytes, modifiers)
            }
        }
        val special = when {
            bytes.contentEquals(ESC_UP) -> TerminalKey.Up
            bytes.contentEquals(ESC_DOWN) -> TerminalKey.Down
            bytes.contentEquals(ESC_RIGHT) -> TerminalKey.Right
            bytes.contentEquals(ESC_LEFT) -> TerminalKey.Left
            bytes.contentEquals(ESC_HOME) -> TerminalKey.Home
            bytes.contentEquals(ESC_END) -> TerminalKey.End
            else -> null
        }
        if (special != null) return encodeKey(special, modifiers)
        return TerminalKeyResult(bytes, modifiers)
    }
}

/**
 * Manage the Ctrl/Alt state of a single terminal session, shared by the Compose shortcut bar and WebView input bridge.
 * The @JavascriptInterface callback of WebView is executed on the backend bridge thread, and all state reads and writes are synchronized with the lock in a consistent order.
 */
internal class TerminalModifierController {
    private val lock = Any()
    private val _state = MutableStateFlow(TerminalModifiers())
    val state: StateFlow<TerminalModifiers> = _state.asStateFlow()

    fun tapCtrl() = synchronized(lock) { _state.value = _state.value.tapCtrl() }
    fun longPressCtrl() = synchronized(lock) { _state.value = _state.value.longPressCtrl() }
    fun tapAlt() = synchronized(lock) { _state.value = _state.value.tapAlt() }
    fun longPressAlt() = synchronized(lock) { _state.value = _state.value.longPressAlt() }
    fun reset() = synchronized(lock) { _state.value = TerminalModifiers() }

    fun encodeKey(key: TerminalKey): ByteArray = synchronized(lock) {
        val result = TerminalKeyMapper.encodeKey(key, _state.value)
        _state.value = result.modifiers
        result.bytes
    }

    fun encodeChar(ch: Char): ByteArray = synchronized(lock) {
        val result = TerminalKeyMapper.encodeChar(ch, _state.value)
        _state.value = result.modifiers
        result.bytes
    }

    fun encodeCombo(combo: TerminalCombo): ByteArray = synchronized(lock) {
        val result = TerminalKeyMapper.encodeCombo(combo, _state.value)
        _state.value = result.modifiers
        result.bytes
    }

    fun applyWebInput(bytes: ByteArray, allowModifiers: Boolean): ByteArray = synchronized(lock) {
        val result = TerminalKeyMapper.applyWebInput(bytes, allowModifiers, _state.value)
        _state.value = result.modifiers
        result.bytes
    }

    /** If an active Ctrl/Alt is present, atomically encode a single printable ASCII character and consume a single state; Otherwise, return null. */
    fun applyDirectAsciiIfActive(ch: Char): TerminalKeyResult? = synchronized(lock) {
        val current = _state.value
        if (!current.anyActive || ch.code !in 0x20..0x7E) return null
        val result = TerminalKeyMapper.encodeChar(ch, current)
        _state.value = result.modifiers
        result
    }
}

/** Interception decision on Android InputConnection text callback during modifier key activation. */
internal sealed interface TerminalImeInterceptDecision {
    /** Assign the underlying WebView InputConnection to handle as usual (Chinese, phrases, paste, modifier keys not activated, etc.). */
    data object PassThrough : TerminalImeInterceptDecision

    /**
     * Encode directly by modifier keys and write to the terminal.
     * [resetImeComposition] is set to true to mean the input method ignored TYPE_NULL and still sent single characters via setComposingText,
     * The modifier key remains active (locked), so you need to restart the input connection to clear the internal character composition buffer in the input method to avoid concatenating multiple characters with the next key.
     */
    data class SendDirect(
        val bytes: ByteArray,
        val resetImeComposition: Boolean,
    ) : TerminalImeInterceptDecision {
        override fun equals(other: Any?): Boolean =
            other is SendDirect &&
                bytes.contentEquals(other.bytes) &&
                resetImeComposition == other.resetImeComposition

        override fun hashCode(): Int = 31 * bytes.contentHashCode() + resetImeComposition.hashCode()
    }
}

/**
 * IME intercepts the state machine during modifier key activation (pure logic, for ModifierInputConnection calls).
 * When the input method ignores TYPE_NULL and still uses setComposingText / commitText, the ASCII character pressed once directly combines with Ctrl/Alt;
 * At the same time, non-ASCII, multi-character phrases, and subsequent updates and submissions for multi-character transformative phrases are allowed, ensuring that Chinese and associative words are not harmed.
 */
internal class TerminalImeModifierInterceptor(
    private val modifiers: TerminalModifierController,
) {
    private var inPassThroughComposition = false

    val shouldHideSurroundingContext: Boolean
        get() = synchronized(this) { modifiers.state.value.anyActive && !inPassThroughComposition }

    fun onSetComposingText(text: CharSequence?): TerminalImeInterceptDecision = synchronized(this) {
        if (text.isNullOrEmpty()) {
            inPassThroughComposition = false
            return TerminalImeInterceptDecision.PassThrough
        }
        if (inPassThroughComposition) {
            return TerminalImeInterceptDecision.PassThrough
        }
        val ch = TerminalKeyMapper.singlePrintableAsciiOrNull(text)
        if (ch != null) {
            val applied = modifiers.applyDirectAsciiIfActive(ch)
            if (applied != null) {
                return TerminalImeInterceptDecision.SendDirect(
                    bytes = applied.bytes,
                    resetImeComposition = applied.modifiers.anyActive,
                )
            }
            return TerminalImeInterceptDecision.PassThrough
        }
        inPassThroughComposition = true
        return TerminalImeInterceptDecision.PassThrough
    }

    fun onCommitText(text: CharSequence?): TerminalImeInterceptDecision = synchronized(this) {
        if (inPassThroughComposition) {
            inPassThroughComposition = false
            return TerminalImeInterceptDecision.PassThrough
        }
        val ch = TerminalKeyMapper.singlePrintableAsciiOrNull(text)
        if (ch != null) {
            val applied = modifiers.applyDirectAsciiIfActive(ch)
            if (applied != null) {
                return TerminalImeInterceptDecision.SendDirect(
                    bytes = applied.bytes,
                    resetImeComposition = false,
                )
            }
        }
        return TerminalImeInterceptDecision.PassThrough
    }

    fun onFinishComposingText() = synchronized(this) {
        inPassThroughComposition = false
    }
}
