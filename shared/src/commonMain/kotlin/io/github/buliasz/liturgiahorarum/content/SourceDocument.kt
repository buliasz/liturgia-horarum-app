// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

/** A problem found in the source files; [line] is 1-based when known. */
data class ContentProblem(val path: String, val line: Int?, val message: String) {
    override fun toString(): String = if (line != null) "$path:$line: $message" else "$path: $message"
}

class ContentCompilationException(val problems: List<ContentProblem>) :
    Exception(problems.take(20).joinToString("\n") + if (problems.size > 20) "\n… (${problems.size} problems)" else "")

/**
 * A Markdown source file: YAML front matter between `---` lines, then optional text and `#` / `##` sections.
 * Headings inside a ``` fence are not headings. Section bodies have surrounding blank lines removed.
 */
class SourceDocument(
    val path: String,
    val frontMatter: String,
    val frontMatterLine: Int,
    /** Text before the first heading. */
    val preamble: Section?,
    val sections: List<Section>,
) {
    data class Section(val level: Int, val title: String, val line: Int, val body: String)

    companion object {
        fun parse(path: String, text: String): SourceDocument {
            val lines = text.replace("\r\n", "\n").split('\n')
            if (lines.firstOrNull() != "---") {
                throw ContentCompilationException(listOf(ContentProblem(path, 1, "the file must start with a '---' line (front matter)")))
            }
            val end = (1 until lines.size).firstOrNull { lines[it] == "---" }
                ?: throw ContentCompilationException(listOf(ContentProblem(path, 1, "front matter is not closed with a '---' line")))

            val sections = mutableListOf<Section>()
            var level = 0
            var title = ""
            var headingLine = end + 2
            val body = mutableListOf<String>()
            var fence = false

            fun flush() {
                var from = 0
                var to = body.size
                while (from < to && body[from].isEmpty()) from++
                while (to > from && body[to - 1].isEmpty()) to--
                sections += Section(level, title, headingLine, body.subList(from, to).joinToString("\n"))
            }

            for (i in end + 1 until lines.size) {
                val line = lines[i]
                if (!fence && (line.startsWith("# ") || line.startsWith("## "))) {
                    flush()
                    level = if (line.startsWith("# ")) 1 else 2
                    title = line.substringAfter(' ').trim()
                    headingLine = i + 1
                    body.clear()
                    continue
                }
                if (line.startsWith("```")) {
                    if (fence) {
                        if (line == "```") fence = false
                    } else {
                        fence = true
                    }
                }
                body += line
            }
            flush()
            val preamble = sections.removeAt(0).takeIf { it.body.isNotEmpty() }
            return SourceDocument(path, lines.subList(1, end).joinToString("\n"), 2, preamble, sections)
        }
    }
}
