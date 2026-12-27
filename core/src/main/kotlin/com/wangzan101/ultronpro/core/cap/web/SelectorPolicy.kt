package com.wangzan101.ultronpro.core.cap.web

/**
 * CSS selectors assigned to the page cannot select elements by the value attribute: `input[value^="h"]` Try each person one by one, guessing the values of the password box or hidden fields.
 * Just looking at the literal word can make it slip through, so first follow the CSS selector rules to restore it to what the browser sees, then search: remove comments, unwrap escape (`v\61 lue` is value),
 * Remove entire paragraphs in quotation marks (attribute names are not written in quotation marks, and note marks and `[value` inside quotes do not count); Attribute names can include namespaces ([`*|value`, `|value`).
 * When reconstructing, it's better to recognize more: the extracted square brackets (class name `.\5b value`) are also counted as selected by value.
 * Entries with `url(` are always counted as values selected: url (when not followed by quotes, the end of the note is a symbol up to `)`, where the comment marks and quotes neither start the comment nor start the string,
 * The above reconstruction does not match; `:is()` only discards the miswritten item; the following `[value` still takes effect. It wasn't originally used in the selector.
 * web_script's ultronpro.query in Kotlin ([selectsByValue]); The lookup method for the read-only script is called on the page, using the same set of JS versions ([JS]).
 */
object SelectorPolicy {
    fun selectsByValue(selector: String): Boolean = plain(selector).let { URL_FUNCTION.containsMatchIn(it) || BY_VALUE.containsMatchIn(it) }

    /** `[`, optional namespaces, value, and no longer follow the characters in the name. Only CSS whitespace (spaces, tabs, line breaks) is recognized, consistent with the JS version. */
    private val BY_VALUE = Regex("""\[[ \t\n]*(?:[^ \t\n\[\]|]*[ \t\n]*\|[ \t\n]*)?value(?![\w\x{80}-\x{10FFFF}-])""", RegexOption.IGNORE_CASE)

    /** After restore, `url(` appears (the name can be spelled from escape): CSS starts with a URL marker here. */
    private val URL_FUNCTION = Regex("""url\(""", RegexOption.IGNORE_CASE)

    /** Restore according to CSS reading: first unify line breaks as \n; Replace the comment with a space; Replace entire paragraphs in quotation marks with `""`; Escape is replaced with the word it represents. */
    internal fun plain(selector: String): String {
        val s = selector.replace("\r\n", "\n").replace('\r', '\n').replace('\u000C', '\n')
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '/' && i + 1 < s.length && s[i + 1] == '*' -> {
                    val end = s.indexOf("*/", i + 2)
                    i = if (end < 0) s.length else end + 2
                    out.append(' ')
                }
                c == '"' || c == '\'' -> {
                    i++
                    // In quotation marks: backslash plus a newline is continuation, other escapes are still consumed as usual; If there's no escape, let the paragraph end here (the browser does the same).
                    while (i < s.length && s[i] != c && s[i] != '\n') {
                        i = when {
                            s[i] != '\\' -> i + 1
                            i + 1 < s.length && s[i + 1] == '\n' -> i + 2
                            else -> escape(s, i).second
                        }
                    }
                    if (i < s.length && s[i] == c) i++
                    out.append("\"\"")
                }
                c == '\\' && (i + 1 >= s.length || s[i + 1] != '\n') -> {
                    val (ch, next) = escape(s, i)
                    out.append(ch)
                    i = next
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }

    /** [i] is the backslash: returns the escaped word and the next position. 1–6 bits hexadecimal (the following space counts as the escape), otherwise it is the next character itself. */
    private fun escape(s: String, i: Int): Pair<String, Int> {
        if (i + 1 >= s.length) return "\uFFFD" to s.length
        var j = i + 1
        while (j < s.length && j - i <= 6 && s[j].isHex()) j++
        if (j == i + 1) {
            val cp = s.codePointAt(j)
            return String(Character.toChars(cp)) to j + Character.charCount(cp)
        }
        val n = s.substring(i + 1, j).toInt(16)
        val ch = if (n == 0 || n in 0xD800..0xDFFF || n > 0x10FFFF) "\uFFFD" else String(Character.toChars(n))
        return ch to if (j < s.length && s[j] in " \t\n") j + 1 else j
    }

    private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    /** JS version: Define 'selectsByValue(selector string)' on the page, corresponding to each line above. */
    val JS: String = """
  const selectsByValue = (() => {
    const HEX = /^[0-9a-fA-F]${'$'}/;
    const escape = (s, i) => {
      if (i + 1 >= s.length) return ['\ufffd', s.length];
      let j = i + 1;
      while (j < s.length && j - i <= 6 && HEX.test(s[j])) j++;
      if (j === i + 1) { const cp = s.codePointAt(j); return [String.fromCodePoint(cp), j + (cp > 0xffff ? 2 : 1)]; }
      const n = parseInt(s.slice(i + 1, j), 16);
      const ch = n === 0 || (n >= 0xd800 && n <= 0xdfff) || n > 0x10ffff ? '\ufffd' : String.fromCodePoint(n);
      return [ch, j < s.length && ' \t\n'.includes(s[j]) ? j + 1 : j];
    };
    const plain = (raw) => {
      const s = raw.replace(/\r\n?|\f/g, '\n');
      let out = '', i = 0;
      while (i < s.length) {
        const c = s[i];
        if (c === '/' && s[i + 1] === '*') { const end = s.indexOf('*/', i + 2); i = end < 0 ? s.length : end + 2; out += ' '; }
        else if (c === '"' || c === "'") {
          i++;
          while (i < s.length && s[i] !== c && s[i] !== '\n') i = s[i] !== '\\' ? i + 1 : s[i + 1] === '\n' ? i + 2 : escape(s, i)[1];
          if (s[i] === c) i++;
          out += '""';
        } else if (c === '\\' && s[i + 1] !== '\n') { const [ch, next] = escape(s, i); out += ch; i = next; }
        else { out += c; i++; }
      }
      return out;
    };
    const BY_VALUE = /\[[ \t\n]*(?:[^ \t\n\[\]|]*[ \t\n]*\|[ \t\n]*)?value(?![\w\u0080-\uffff-])/i;
    const URL_FUNCTION = /url\(/i;
    return (s) => { const p = plain(s); return URL_FUNCTION.test(p) || BY_VALUE.test(p); };
  })();
"""
}
