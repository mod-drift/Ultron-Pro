package com.wangzan101.ultronpro.core.search

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Read a page of HTML into text for the model: title, body (# before the title line, -) before the list item), and links within the page.
 * Remove scripts, styles, navigation, footer, sidebars, and forms; If there is only one article on the page, only read it; otherwise, if there is a main, read main, but the entire body is not read.
 */
internal object HtmlReader {
    data class Read(val title: String, val text: String, val links: List<String>)

    private const val MAX_LINKS = 50
    private val DROP = "script, style, noscript, template, svg, canvas, iframe, nav, footer, aside, form, button, select, " +
        "[hidden], [aria-hidden=true], [role=navigation], [role=banner], [role=contentinfo]"
    private val BLOCKS = setOf(
        "p", "div", "section", "article", "main", "header", "blockquote", "figure", "figcaption", "table", "thead", "tbody",
        "tr", "ul", "ol", "dl", "dt", "dd", "hr", "address", "details", "summary",
    )

    fun read(doc: Document): Read {
        val title = doc.title().trim()
        doc.select(DROP).remove()
        val articles = doc.select("article")
        val root = articles.singleOrNull() ?: doc.selectFirst("main, [role=main]") ?: doc.body() ?: return Read(title, "", emptyList())
        val prose = StringBuilder()
        val blocks = mutableListOf<String>()
        render(root, prose, blocks)
        flushProse(prose, blocks)
        val links = root.select("a[href]").map { it.absUrl("href") }
            .filter { it.startsWith("http://") || it.startsWith("https://") }.distinct().take(MAX_LINKS)
        return Read(title, blocks.joinToString("\n\n"), links)
    }

    /** [cell] is true means the cell is currently in the table (see the pre branch). */
    private fun render(node: Node, out: StringBuilder, blocks: MutableList<String>, cell: Boolean = false) {
        when (node) {
            is TextNode -> out.append(node.text())
            is Element -> {
                val tag = node.normalName()
                when {
                    tag == "br" -> out.append('\n')
                    tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6' -> {
                        out.append("\n\n").append("#".repeat(tag[1] - '0')).append(' ')
                        node.childNodes().forEach { render(it, out, blocks, cell) }
                        out.append("\n\n")
                    }
                    // No blank lines between list items: each item only wraps before the line; the list itself is a block, and wraps at the end
                    tag == "li" -> {
                        out.append("\n- ")
                        node.childNodes().forEach { render(it, out, blocks, cell) }
                    }
                    tag == "pre" -> {
                        val pre = node.wholeText()
                        if (pre.isNotBlank()) {
                            // The pre in the cell is the text in this cell: Continue into the main text flow, followed by the " | " Only then can it be connected; Individual blocks will break this line apart
                            if (cell) out.append(pre)
                            else {
                                flushProse(out, blocks)
                                blocks += pre
                            }
                        }
                    }
                    tag == "td" || tag == "th" -> {
                        node.childNodes().forEach { render(it, out, blocks, cell = true) }
                        out.append(" | ")
                    }
                    tag in BLOCKS -> {
                        out.append('\n')
                        node.childNodes().forEach { render(it, out, blocks, cell) }
                        out.append('\n')
                    }
                    else -> node.childNodes().forEach { render(it, out, blocks, cell) }
                }
            }
        }
    }

    /** The main text should continue to organize blank lines and spaces as usual, and preformatted blocks should be kept separately. */
    private fun flushProse(prose: StringBuilder, blocks: MutableList<String>) {
        val text = tidy(prose)
        if (text.isNotEmpty()) blocks += text
        prose.clear()
    }

    /** Each line removes the blank spaces at the beginning and end, merging connected blank lines into one. */
    private fun tidy(raw: CharSequence): String {
        val lines = raw.lines().map { it.replace(SPACES, " ").trim().removeSuffix(" |").trim() }
        val out = StringBuilder()
        var blank = false
        for (line in lines) {
            if (line.isEmpty()) {
                blank = out.isNotEmpty()
                continue
            }
            if (blank) out.append('\n')
            if (out.isNotEmpty()) out.append('\n')
            out.append(line)
            blank = false
        }
        return out.toString()
    }

    private val SPACES = Regex("[ \\t\\u00A0]+")
}
