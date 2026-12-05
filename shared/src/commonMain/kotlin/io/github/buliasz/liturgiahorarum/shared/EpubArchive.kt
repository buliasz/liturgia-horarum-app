// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import kotlinx.datetime.Clock
import kotlin.random.Random

internal data class EpubChapter(
    val fileName: String,
    val title: String,
    val content: String
)

sealed class EpubGenerationResult {
    data class Success(val data: ByteArray) : EpubGenerationResult()
    data class Error(val message: String) : EpubGenerationResult()
}

internal fun createEpub(title: String, chapters: List<EpubChapter>): ByteArray {
    val entries = mutableListOf(
        ZipEntry("mimetype", "application/epub+zip".encodeToByteArray())
    )
    val navItems = chapters.map { chapter ->
        entries += ZipEntry("OEBPS/${chapter.fileName}", chapter.content.encodeToByteArray())
        """<li><a href="${xmlEscape(chapter.fileName)}">${xmlEscape(chapter.title)}</a></li>"""
    }.joinToString("\n")

    val manifestItems = chapters.mapIndexed { index, chapter ->
        """<item id="chapter$index" href="${xmlEscape(chapter.fileName)}" media-type="application/xhtml+xml"/>"""
    }.joinToString("\n")
    val spineItems = chapters.indices.joinToString("\n") { index ->
        """<itemref idref="chapter$index"/>"""
    }

    entries += ZipEntry(
        "OEBPS/nav.xhtml",
        """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>${xmlEscape(title)}</title></head>
<body><nav epub:type="toc" id="toc"><h1>${xmlEscape(title)}</h1><ol>
$navItems
</ol></nav></body></html>""".encodeToByteArray()
    )
    entries += ZipEntry(
        "OEBPS/content.opf",
        """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="book-id">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="book-id">urn:uuid:${createUuid()}</dc:identifier>
<dc:title>${xmlEscape(title)}</dc:title>
<dc:language>pl</dc:language>
<dc:creator>Liturgia Horarum</dc:creator>
<meta property="dcterms:modified">${Clock.System.now().toString().substringBefore('.')}</meta>
</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
$manifestItems
</manifest>
<spine>
$spineItems
</spine>
</package>""".encodeToByteArray()
    )
    entries.add(1, ZipEntry("META-INF/container.xml", """<?xml version="1.0" encoding="utf-8"?>
<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>""".encodeToByteArray()))

    return createStoredZip(entries)
}

private fun createUuid(): String {
    val bytes = Random.nextBytes(16)
    bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x40).toByte()
    bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
    val hex = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
}

internal fun epubXhtml(title: String, html: String): String {
    val withoutScripts = html.replace(
        Regex("<script\\b[^>]*>.*?</script\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        ""
    ).replace(
        Regex("<select\\b[^>]*>.*?</select\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        ""
    )
    return withoutScripts
        .replace("<html>", """<html xmlns="http://www.w3.org/1999/xhtml">""")
        .replace("<title></title>", "<title>${xmlEscape(title)}</title>")
        .replace(Regex("&nbsp;", RegexOption.IGNORE_CASE), "&#160;")
        .replace(Regex("<br(?=[\\s>])([^>]*)>", RegexOption.IGNORE_CASE)) { match ->
            val attributes = match.groupValues[1].trim().removeSuffix("/").trim()
            "<br${if (attributes.isNotEmpty()) " $attributes" else ""}/>"
        }
        .replace(Regex("<hr(?=[\\s>])([^>]*)>", RegexOption.IGNORE_CASE)) { match ->
            val attributes = match.groupValues[1].trim().removeSuffix("/").trim()
            "<hr${if (attributes.isNotEmpty()) " $attributes" else ""}/>"
        }
        .replace(Regex("<[^>]+>")) { tag -> quoteUnquotedAttributes(tag.value) }
}

private fun quoteUnquotedAttributes(tag: String): String {
    val result = StringBuilder(tag.length + 16)
    var index = 0
    var quote: Char? = null
    while (index < tag.length) {
        val character = tag[index]
        if (quote != null) {
            result.append(character)
            if (character == quote) quote = null
            index++
        } else if (character == '"' || character == '\'') {
            quote = character
            result.append(character)
            index++
        } else if (character == '=') {
            result.append(character)
            index++
            while (index < tag.length && tag[index].isWhitespace()) {
                result.append(tag[index++])
            }
            if (index < tag.length && tag[index] != '"' && tag[index] != '\'') {
                result.append('"')
                while (index < tag.length && !tag[index].isWhitespace() && tag[index] != '>' &&
                    !(tag[index] == '/' && index + 1 < tag.length && tag[index + 1] == '>')
                ) {
                    result.append(tag[index++])
                }
                result.append('"')
            }
        } else {
            result.append(character)
            index++
        }
    }
    return result.toString()
}

private fun xmlEscape(value: String): String = value
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&apos;")

private data class ZipEntry(val name: String, val data: ByteArray)

private data class CentralDirectoryEntry(
    val name: ByteArray,
    val size: Int,
    val crc: Int,
    val localHeaderOffset: Int
)

private fun createStoredZip(entries: List<ZipEntry>): ByteArray {
    val output = ByteWriter()
    val directory = mutableListOf<CentralDirectoryEntry>()

    for (entry in entries) {
        val name = entry.name.encodeToByteArray()
        val crc = crc32(entry.data)
        val offset = output.size
        output.writeUInt32(0x04034b50)
        output.writeUInt16(20)
        output.writeUInt16(0x0800)
        output.writeUInt16(0)
        output.writeUInt16(0)
        output.writeUInt16(0x21)
        output.writeUInt32(crc)
        output.writeUInt32(entry.data.size)
        output.writeUInt32(entry.data.size)
        output.writeUInt16(name.size)
        output.writeUInt16(0)
        output.write(name)
        output.write(entry.data)
        directory += CentralDirectoryEntry(name, entry.data.size, crc, offset)
    }

    val directoryOffset = output.size
    for (entry in directory) {
        output.writeUInt32(0x02014b50)
        output.writeUInt16(20)
        output.writeUInt16(20)
        output.writeUInt16(0x0800)
        output.writeUInt16(0)
        output.writeUInt16(0)
        output.writeUInt16(0x21)
        output.writeUInt32(entry.crc)
        output.writeUInt32(entry.size)
        output.writeUInt32(entry.size)
        output.writeUInt16(entry.name.size)
        output.writeUInt16(0)
        output.writeUInt16(0)
        output.writeUInt16(0)
        output.writeUInt16(0)
        output.writeUInt32(0)
        output.writeUInt32(entry.localHeaderOffset)
        output.write(entry.name)
    }

    val directorySize = output.size - directoryOffset
    output.writeUInt32(0x06054b50)
    output.writeUInt16(0)
    output.writeUInt16(0)
    output.writeUInt16(directory.size)
    output.writeUInt16(directory.size)
    output.writeUInt32(directorySize)
    output.writeUInt32(directoryOffset)
    output.writeUInt16(0)
    return output.toByteArray()
}

private fun crc32(data: ByteArray): Int {
    var crc = -1
    for (byte in data) {
        crc = crc xor (byte.toInt() and 0xff)
        repeat(8) {
            crc = if (crc and 1 != 0) (crc ushr 1) xor 0xedb88320.toInt() else crc ushr 1
        }
    }
    return crc.inv()
}

private class ByteWriter {
    private var bytes = ByteArray(1024)
    var size: Int = 0
        private set

    fun writeUInt16(value: Int) {
        writeByte(value)
        writeByte(value ushr 8)
    }

    fun writeUInt32(value: Int) {
        writeByte(value)
        writeByte(value ushr 8)
        writeByte(value ushr 16)
        writeByte(value ushr 24)
    }

    fun write(data: ByteArray) {
        ensureCapacity(data.size)
        data.copyInto(bytes, size)
        size += data.size
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)

    private fun writeByte(value: Int) {
        ensureCapacity(1)
        bytes[size++] = value.toByte()
    }

    private fun ensureCapacity(additional: Int) {
        val required = size + additional
        if (required > bytes.size) {
            var capacity = bytes.size
            while (capacity < required) capacity *= 2
            bytes = bytes.copyOf(capacity)
        }
    }
}
