package io.github.buliasz.liturgiahorarum.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class EastertideTextsTest {

    private val texts = EastertideTexts("Alleluia.", "Lord, Mary")
    private fun red(mark: String) = "<span class=\"red\">$mark</span>"
    private fun short(first: String, repeated: String, verse: String, response: String) =
        "${red("V.\u00A0\u00A0 ")}\n$first<br/>\n${red("R. ")}\n$repeated<br/>\n${red("V. ")}\n$verse<br/>\n${red("R. ")}\n$response<br/>\n" +
            "${red("V. ")} Glory to the Father.<br/>\n${red("R. ")}\n$repeated"

    @Test
    fun testShortResponsoryHasTheDoubleAlleluiaAsItsResponse() {
        fun check(first: String, second: String, expected: String, by: EastertideTexts = texts) = assertEquals(
            short("$expected ${red("*")} Alleluia, alleluia.", "$expected ${red("/")} Alleluia, alleluia.", "In the beginning.", "Alleluia, alleluia."),
            by.of("responsory", short("$first ${red("*")} $second", "$first ${red("/")} $second", "In the beginning.", second)),
        )
        check("The Word was made flesh", "And dwelt among us.", "The Word was made flesh and dwelt among us.")
        check("Hail, full of grace,", "Lord of all.", "Hail, full of grace, Lord of all.")
        check("Show us the way.", "Lead us.", "Show us the way. Lead us.")
        check("The Word was made flesh", "And dwelt among us", "The Word was made flesh And dwelt among us.", EastertideTexts("alleluia", null))
    }

    @Test
    fun testVersicleAndLongResponsory() {
        assertEquals(
            "<div>${red("V. ")} \nHe is risen. Alleluia.<br/>\n</div><div>${red("R. ")} \nAs he said! Alleluia.<br/><br/>\n</div>",
            texts.of("verset", "<div>${red("V. ")} \nHe is risen.<br/>\n</div><div>${red("R. ")} \nAs he said!<br/><br/>\n</div>"),
        )
        assertEquals(
            "<div>${red("R. ")}\nRejoice, ${red("*")} He lives. ${red("/")} Alleluia.<br/>\n</div><div>${red("V. ")}\nSing.<br/></div><div>${red("R.")} He lives. ${red("/")} Alleluia.</div>",
            texts.of("big_reading_2__responsory", "<div>${red("R. ")}\nRejoice, ${red("*")} He lives.<br/>\n</div><div>${red("V. ")}\nSing.<br/></div><div>${red("R.")} He lives.</div>"),
        )
        // The repeated part written only with its star.
        assertEquals(
            "${red("R.")} A river, ${red("*")} the holy place. ${red("/")} Alleluia.<br/>\n${red("V.")} God is there ${red("*")} the holy place. ${red("/")} Alleluia.",
            texts.of("big_reading_1__responsory", "${red("R.")} A river, ${red("*")} the holy place.<br/>\n${red("V.")} God is there ${red("*")} the holy place."),
        )
    }

    @Test
    fun testTextsThatStayAsTheyAre() {
        val done = "${red("V.")} He is risen, alleluia.<br/>${red("R.")} As he said."
        assertEquals(done, texts.of("verset", done))
        assertEquals("No voices here.", texts.of("responsory", "No voices here."))
        assertEquals("No voices here.", texts.of("verset", "No voices here."))
        assertEquals("A prayer.", texts.of("prayer", "A prayer."))
        assertEquals("Rejoice.", EastertideTexts(null, null).of("antiphon", "Rejoice."))
        assertEquals("Rejoice, alleluia.|Sing, alleluia.", texts.of("antiphon", "Rejoice.|Sing, alleluia."))
    }
}
