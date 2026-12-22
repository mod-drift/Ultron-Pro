package com.wangzan101.ultronpro.device

import com.wangzan101.ultronpro.core.device.CredentialKind

/**
 * General rules: Only the input box with password mark in SystemUI is recognized; the edit box distinguishes PIN (numeric) and password (non-numeric) according to the input type.
 * The PIN box of the original Android lock screen is drawn by yourself (`pinEntry` / `PasswordTextView`). Regardless of whether it is declared editable, only the original set of names is recognized as the PIN.
 * When the edit box does not declare the input type (TYPE_NULL, the keyboard is drawn by the page itself), check whether there are 0-9 complete numeric keys in the same window: if there is, it is the PIN page, and the password page is not counted.
 * All other non-editable controls and SIM PIN will not be recognized. If you are not sure, do not enter them.
 */
internal object KeyguardFields {
    fun matches(kind: CredentialKind, id: String, className: String, password: Boolean, editable: Boolean, numeric: Boolean,
        untyped: Boolean = false, digitPad: Boolean = false): Boolean {
        if (!password || !id.startsWith("${SystemPackages.SYSTEM_UI}:id/") || "sim" in id.lowercase()) return false
        val pinView = id == "${SystemPackages.SYSTEM_UI}:id/pinEntry" &&
            (className == "com.android.keyguard.PasswordTextView" || digitPad && (editable || untyped))
        val pinField = numeric || untyped && digitPad
        return when (kind) {
            CredentialKind.Pin -> pinView || editable && pinField
            // The original PIN frame is reported on some systems but does not report the number type, it is still only a PIN frame and cannot be recognized in both.
            CredentialKind.Password -> editable && !pinField && !pinView
        }
    }

    /** The text or description of the control is a number (which can be abbreviated, e.g. "2K1KT") and returns the number to identify the key of the digital keyboard. */
    fun digitKey(text: String?, description: String?): Char? =
        listOfNotNull(text, description).firstNotNullOfOrNull { s ->
            s.trim().takeIf { it.isNotEmpty() && it[0] in '0'..'9' && (it.length == 1 || !it[1].isLetterOrDigit()) }?.get(0)
        }

    /** A numeric keyboard must have keys 0–9. */
    fun isDigitPad(keys: Set<Char>): Boolean = ('0'..'9').all { it in keys }
}
