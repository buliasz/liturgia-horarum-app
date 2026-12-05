// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import kotlin.test.Test
import kotlin.test.assertEquals

class MarkupTest {

    @Test
    fun testInlineAbbreviations() {
        assertEquals(
            "<span class=\"red\">R.</span> <b>Lord</b>, <i>have mercy</i>.<br/>Amen <a href=\"x\">link</a>",
            Markup.inline("{R.} **Lord**, //have mercy//.\\Amen <a href=\"x\">link</a>")
        )
    }

    @Test
    fun testFieldModes() {
        assertEquals(FieldMode.VERSE, Markup.modeOf("psalm_2__psalm_text"))
        assertEquals(FieldMode.STANZA, Markup.modeOf("hymn"))
        assertEquals(FieldMode.PARAGRAPHS, Markup.modeOf("big_reading_1__text"))
        assertEquals(FieldMode.INLINE, Markup.modeOf("prayer"))
    }

    @Test
    fun testVerseStanzasAndIndent() {
        val source = "Praise the Lord, *\n  all you nations.\n\nFor great is His love {†}\n  and His faithfulness."
        val html = "<div class=nwc>Praise the Lord, *<br/></div>\n" +
            "<div class=wci>all you nations.<br/><br/></div>\n" +
            "\n" +
            "<div class=nwc>For great is His love <span class=\"red\">†</span><br/></div>\n" +
            "<div class=wci>and His faithfulness.<br/><br/></div>"
        assertEquals(html, Markup.decodeField(source, FieldMode.VERSE))
    }

    @Test
    fun testHymnVariantsAndParagraphs() {
        assertEquals(
            "<div>Line one<br/></div>\n<div>Line two<br/><br/></div>|<div>Other hymn<br/><br/></div>",
            Markup.decodeField("Line one\nLine two\n|\nOther hymn", FieldMode.STANZA)
        )
        assertEquals(
            "<div>\nFirst.\n<br/></div>\n\n<div>\nSecond.<br/></div>",
            Markup.decodeField("First.\n\nSecond.", FieldMode.PARAGRAPHS)
        )
    }

    @Test
    fun testExactFormAndEmptyVariants() {
        assertEquals("|<b>a</b>\n\n<div>x", Markup.decodeField("```surowy\n|**a**\n\n<div>x\n```", FieldMode.VERSE))
        assertEquals("a||b", Markup.decodeField("a\n|\n\n|\nb", FieldMode.INLINE))
        assertEquals("", Markup.decodeField("", FieldMode.STANZA))
    }
}
