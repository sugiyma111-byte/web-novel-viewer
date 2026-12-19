package com.example.data.network

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Converts HTML novel bodies into clean paragraph-separated plain text while preserving
 * Japanese ruby annotations using standard Aozora/Narou notation: ｜漢字《かんじ》.
 * The reader UI can then toggle ruby visibility cleanly at render time.
 */
object HtmlTextFormatter {
    private val rubyPattern = Regex("""｜([^《\n]+)《([^》\n]+)》""")
    private val multiBlankLines = Regex("""\n{3,}""")

    fun extractFormattedText(container: Element?): String {
        if (container == null) return ""
        val paragraphs = container.select("p").filter { p ->
            // Skip nested <p> elements so their text is not emitted twice
            p.parents().none { parent -> parent != container && parent.tagName().equals("p", ignoreCase = true) }
        }
        if (paragraphs.isNotEmpty() && !hasMeaningfulTextOutsideParagraphs(container)) {
            val lines = paragraphs.map { p ->
                val sb = StringBuilder()
                appendNodeText(p, sb)
                sb.toString().trimEnd()
            }
            return lines.joinToString("\n").replace(multiBlankLines, "\n\n").trim()
        }
        val sb = StringBuilder()
        appendNodeText(container, sb)
        return sb.toString()
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(multiBlankLines, "\n\n")
            .trim()
    }

    private fun hasMeaningfulTextOutsideParagraphs(container: Element): Boolean {
        val clone = container.clone()
        clone.select("p, script, style, noscript").remove()
        return clone.text().any { !it.isWhitespace() && it != '\u3000' }
    }

    private fun appendNodeText(node: Node, sb: StringBuilder) {
        when (node) {
            is TextNode -> {
                sb.append(node.text())
            }
            is Element -> {
                when (node.tagName().lowercase()) {
                    "br" -> sb.append("\n")
                    "hr" -> sb.append("\n──────────\n")
                    "ruby" -> {
                        val rt = node.select("rt").text().trim()
                        val rbText = buildString {
                            for (child in node.childNodes()) {
                                if (child is Element) {
                                    val tag = child.tagName().lowercase()
                                    if (tag == "rt" || tag == "rp") continue
                                    append(child.text())
                                } else if (child is TextNode) {
                                    append(child.text())
                                }
                            }
                        }.trim()
                        if (rbText.isNotEmpty() && rt.isNotEmpty()) {
                            sb.append("｜").append(rbText).append("《").append(rt).append("》")
                        } else {
                            sb.append(rbText.ifEmpty { node.text() })
                        }
                    }
                    "script", "style", "noscript" -> Unit
                    "div", "p" -> {
                        if (sb.isNotEmpty() && !sb.endsWith("\n")) {
                            sb.append("\n")
                        }
                        for (child in node.childNodes()) {
                            appendNodeText(child, sb)
                        }
                        if (sb.isNotEmpty() && !sb.endsWith("\n")) {
                            sb.append("\n")
                        }
                    }
                    else -> {
                        for (child in node.childNodes()) {
                            appendNodeText(child, sb)
                        }
                    }
                }
            }
        }
    }

    /**
     * Renders stored text containing ｜base《ruby》 markers into readable Japanese text
     * according to the user's ruby preference.
     */
    fun renderForDisplay(rawText: String, showRuby: Boolean): String {
        if (rawText.isEmpty() || !rawText.contains('｜')) return rawText
        return rubyPattern.replace(rawText) { match ->
            val base = match.groupValues[1]
            val ruby = match.groupValues[2]
            if (showRuby) "$base（$ruby）" else base
        }
    }
}
