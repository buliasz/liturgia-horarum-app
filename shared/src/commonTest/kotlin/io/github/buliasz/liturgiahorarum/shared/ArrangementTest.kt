// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import kotlinx.datetime.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The choices of the Hebdomadarz: their JSON, which of two changes wins, and the storage. */
class ArrangementTest {
    private val today = LocalDate(2026, 6, 19)

    private fun hymn(value: String?, number: Long, time: Long = 1000, date: LocalDate = today) =
        Arrangement(date, "morning-prayer", "hymn", value, number, time)

    private fun read(json: String) = assertIs<ArrangementMessage.Read>(ArrangementJson.read(json))

    // JSON

    @Test
    fun testJsonIsShortAndReadsBack() {
        val all = listOf(hymn("AbC-_123", 5), Arrangement(today, "morning-prayer", "intercessions", null, 6, 1001),
            Arrangement(today.plusDays(1), "night-prayer", "marian-anthem", "zzzzzzzz", 7, 1002))
        val json = ArrangementJson.write(all.reversed())
        assertEquals("""{"v":1,"days":{"2026-06-19":{"morning-prayer":{"hymn":["AbC-_123",5,1000],"intercessions":[null,6,1001]}},""" +
            """"2026-06-20":{"night-prayer":{"marian-anthem":["zzzzzzzz",7,1002]}}}}""", json)
        assertEquals(ArrangementMessage.Read(all, 0), ArrangementJson.read(json))
        assertEquals(ArrangementMessage.Read(emptyList(), 0), ArrangementJson.read(ArrangementJson.write(emptyList())))
        // A value that looks like another type is still a text.
        for (value in listOf("null", "true", "12345678", "1.5")) {
            assertEquals(listOf(hymn(value, 1)), read(ArrangementJson.write(listOf(hymn(value, 1)))).arrangements)
        }
        assertEquals(listOf(hymn("a", 1)), read(" {\n \"v\": 1,\n \"days\": {\"2026-06-19\": {\"morning-prayer\": {\"hymn\": [\"a\", 1, 1000]}}}\n}\n").arrangements)
    }

    @Test
    fun testAllChoicesOfEightDaysAreAFewKilobytes() {
        val parts = mapOf("invitatory" to 2, "office-of-readings" to 1, "morning-prayer" to 4, "terce" to 1, "sext" to 1, "none" to 1,
            "evening-prayer" to 4, "night-prayer" to 2)
        val all = (0..7).flatMap { day -> parts.flatMap { (hour, count) -> CommonElement.entries.take(count).map {
            Arrangement(today.plusDays(day), hour, it.id, "AbCdEfGh", 1000, 1_800_000_000) } } }
        assertEquals(128, all.size)
        val json = ArrangementJson.write(all)
        assertTrue(json.length < 8000, "${json.length} bytes")
        assertEquals(all.toSet(), read(json).arrangements.toSet())
    }

    @Test
    fun testUnknownDataIsSkippedOrKept() {
        val message = read("""{"v":1,"term":{"number":3},"days":{"2026-06-19":{"morning-prayer":{"hymn":["a",1,1000,{"by":"x"}],"later-element":["b",2,1000]},
            "later-hour":{"hymn":["c",3,1000]}}}}""")
        assertEquals(0, message.ignored)
        assertEquals(listOf("a", "b", "c"), message.arrangements.map { it.value })
        assertEquals(message.arrangements.toSet(), read(ArrangementJson.write(message.arrangements)).arrangements.toSet())
        assertEquals(ArrangementMessage.NewerFormat, ArrangementJson.read("""{"v":2,"other":[]}"""))
    }

    @Test
    fun testInvalidEntriesDoNotSpoilTheOthers() {
        val message = read("""{"v":1,"days":{"2026-02-30":{"morning-prayer":{"hymn":["a",1,1]}},"tomorrow":{},"2026-06-20":[],"2026-06-21":{"sext":7},
            "2026-06-19":{"morning-prayer":{"hymn":["good",1,1000],"e1":["a",0,1],"e2":["a",-1,1],"e3":["a",1,-1],"e4":["a",1],"e5":"a","e6":[["a"],1,1],
            "e7":["a","x",1],"e8":["a",1.5,1],"e9":["a",99999999999999999999,1],"e10":["",1,1],"e11":["<script>",1,1],"E12":["a",1,1],"e13":["a\nb",1,1],"e14":{}}}}}""")
        assertEquals(listOf(hymn("good", 1)), message.arrangements)
        assertEquals(18, message.ignored)
    }

    @Test
    fun testMalformedMessages() {
        val valid = ArrangementJson.write(listOf(hymn("a", 1)))
        val bad = listOf("", " ", "null", "[]", "{}", "text", "{\"v\":1}", "{\"v\":1,\"days\":[]}", "{\"v\":0,\"days\":{}}", "{\"v\":\"x\",\"days\":{}}", "{\"days\":{}}",
            "\u0000\u0001", "{\"v\":1,\"days\":{\"a\":&x {}, \"b\":*x}}", "[".repeat(50_000), "{\"v\":1,\"days\":" + "{\"a\":".repeat(20_000),
            " ".repeat(ArrangementJson.MAX_LENGTH) + valid)
        for (json in bad) assertEquals(ArrangementMessage.Malformed, ArrangementJson.read(json), json.take(60))
        // A message cut off anywhere is never taken for a complete one.
        for (length in 0 until valid.length) assertEquals(ArrangementMessage.Malformed, ArrangementJson.read(valid.take(length)), valid.take(length))
    }

    @Test
    fun testDamagedMessagesNeverThrow() {
        val valid = ArrangementJson.write(listOf(hymn("a", 1), hymn("b", 2, date = today.plusDays(1))))
        val random = Random(1)
        val signs = "{}[]\",:\\0a-&*!|>%@`#? \n\t\u0000\u00A0\uD800"
        repeat(5000) {
            val damaged = StringBuilder(valid)
            repeat(random.nextInt(1, 5)) { damaged[random.nextInt(damaged.length)] = signs.random(random) }
            ArrangementJson.read(damaged.toString())
        }
    }

    @Test
    fun testAnArrangementHasOnlyValuesThatCanBeWritten() {
        for (value in listOf("", "a b", "\"", "ą", "a".repeat(65))) assertFailsWith<IllegalArgumentException> { hymn(value, 1) }
        assertFailsWith<IllegalArgumentException> { hymn("a", 0) }
        assertFailsWith<IllegalArgumentException> { hymn("a", Arrangement.MAX_NUMBER + 1) }
        assertFailsWith<IllegalArgumentException> { hymn("a", 1).copy(element = "Hymn") }
    }

    // Which change wins

    @Test
    fun testTheNumberCountsBeforeTheClock() {
        assertTrue(hymn("a", 2, time = 10).isNewerThan(hymn("b", 1, time = 9_999_999)), "the clock of the later author is behind")
        assertTrue(hymn("a", 2, time = 11).isNewerThan(hymn("b", 2, time = 10)))
        assertTrue(hymn("b", 2).isNewerThan(hymn("a", 2)) && !hymn("a", 2).isNewerThan(hymn("b", 2)), "the same number and time")
        assertTrue(hymn("a", 2).isNewerThan(hymn(null, 2)))
        assertTrue(!hymn("a", 2).isNewerThan(hymn("a", 2)))
    }

    @Test
    fun testTheOrderAndRepetitionOfMessagesDoNotMatter() {
        val changes = listOf(hymn("a", 1), hymn("b", 2, 5), hymn("c", 2, 5), hymn(null, 2, 5), hymn("d", 2, 4), hymn("e", 1, 99_999),
            hymn("f", 1, date = today.plusDays(1)), hymn(null, 3, date = today.plusDays(1)))
        val random = Random(2)
        repeat(200) {
            val store = ArrangementStore(FakeSettings())
            val messages = (changes + changes.shuffled(random).take(4)).shuffled(random)
            if (it % 2 == 0) messages.forEach { change -> store.merge(listOf(change), today) }
            else messages.chunked(3).forEach { message -> store.merge(message, today) }
            assertEquals(listOf(hymn("c", 2, 5), hymn(null, 3, date = today.plusDays(1))), store.all())
        }
    }

    // Storage

    @Test
    fun testArrangementsAreStoredApartFromTheUsersChoices() {
        val stored = FakeSettings()
        val settings = SharedSettings(stored)
        val key = TextChoice.key(today, "morning-prayer", null, "", "hymn")
        settings.setTextChoice(key, "weekday/2")
        assertEquals(emptyList(), settings.arrangements.all())
        assertEquals(setOf(key), stored.keys, "reading writes nothing")

        settings.arrangements.merge(listOf(hymn("a", 1)), today)
        val restarted = SharedSettings(stored)
        assertEquals(listOf(hymn("a", 1)), restarted.arrangements.all())
        assertEquals("weekday/2", restarted.getTextChoice(key))
        // Another instance over the same settings (the page of a prayer has its own) sees the change.
        restarted.arrangements.merge(listOf(hymn("b", 2)), today)
        assertEquals("b", settings.arrangements.of(today, "morning-prayer").single().value)

        settings.arrangements.clear()
        assertEquals(emptyList(), restarted.arrangements.all())
        assertEquals("weekday/2", restarted.getTextChoice(key))
        settings.removeTextChoice(key)
        assertNull(settings.getTextChoice(key))
        settings.contentSourceId = "x"
        settings.removeTextChoice("contentSourceId")
        assertEquals("x", settings.contentSourceId)
    }

    @Test
    fun testMergeTellsWhatChanged() {
        val store = ArrangementStore(FakeSettings())
        assertEquals(listOf(hymn("a", 1)), store.merge(listOf(hymn("a", 1)), today))
        assertEquals(emptyList(), store.merge(listOf(hymn("a", 1)), today))
        assertEquals(listOf(hymn("b", 2)), store.merge(listOf(hymn("a", 1), hymn("b", 2)), today))
        assertEquals(emptyList(), store.merge(listOf(hymn("c", 1, time = 5000)), today))
        assertEquals(emptyList(), store.of(today, "evening-prayer"))
    }

    @Test
    fun testAWithdrawnChoiceStaysWithdrawn() {
        val store = ArrangementStore(FakeSettings())
        val first = store.arrange(today, "morning-prayer", "hymn", "a", now = 1000, today)
        val withdrawn = store.arrange(today, "morning-prayer", "hymn", null, now = 10, today) // the clock was set back
        assertEquals(listOf(1L, 2L), listOf(first.number, withdrawn.number))
        assertEquals(emptyList(), store.of(today, "morning-prayer"))
        store.merge(listOf(first), today)
        assertEquals(listOf(withdrawn), store.all())
        // A change made with knowledge of others comes after all of them.
        store.merge(listOf(Arrangement(today, "sext", "hymn", "x", 40, 1)), today)
        assertEquals(41, store.arrange(today, "morning-prayer", "hymn", "b", now = 5, today).number)
        assertEquals("b", store.of(today, "morning-prayer").single().value)
        store.merge(listOf(hymn("z", Arrangement.MAX_NUMBER)), today)
        assertEquals("last", store.arrange(today, "morning-prayer", "hymn", "last", now = 2000, today).value)
        assertEquals("last", store.of(today, "morning-prayer").single().value, "there is no higher number: the clock decides")
    }

    @Test
    fun testOldAndFarDaysAreNotKept() {
        val store = ArrangementStore(FakeSettings())
        val days = listOf(-2, -1, 0, ArrangementStore.DAYS_AHEAD, ArrangementStore.DAYS_AHEAD + 1).map { hymn("a", 1, date = today.plusDays(it)) }
        store.merge(days, today)
        assertEquals(days.subList(1, 4), store.all())
        store.merge(emptyList(), today.plusDays(2))
        assertEquals(days.subList(3, 4), store.all())
    }

    @Test
    fun testTheStorageHasALimitAndIsAlwaysReadable() {
        val store = ArrangementStore(FakeSettings())
        val name = "a".repeat(36)
        val flood = (0..14).flatMap { day -> (1000..1099).map { i ->
            Arrangement(today.plusDays(day), "$name$i", "$name$i", "v".repeat(64), Arrangement.MAX_NUMBER, 253_402_300_799) } }
        store.merge(flood, today)
        assertEquals(flood.take(ArrangementStore.MAX_ENTRIES), store.all(), "the nearest days are kept")
        assertTrue(ArrangementJson.write(store.all()).length < ArrangementJson.MAX_LENGTH)
    }

    @Test
    fun testDamagedStorageIsEmpty() {
        val stored = FakeSettings()
        stored.putString("hebdomadarz.arrangements", "{\"v\":1,")
        val store = ArrangementStore(stored)
        assertEquals(emptyList(), store.all())
        store.merge(listOf(hymn("a", 1)), today)
        assertEquals(listOf(hymn("a", 1)), store.all())
    }

    // The hash of a text

    @Test
    fun testTheHashOfATextNeverChanges() {
        // Fixed values: the same on Android and iOS, and in every version of the app.
        assertEquals("rs39RkoY", TextHash.of(mapOf("hymn" to "Seed hymn.")))
        assertEquals("w_qBY0KQ", TextHash.of(mapOf("reading" to "Zażółć gęślą jaźń, İıßẞ Ǆ \uD83C\uDF39", "responsory" to "<b>℣.</b> Ὦ")))
    }

    @Test
    fun testTheHashIsOfTheWords() {
        fun hash(text: String) = TextHash.of(mapOf("hymn" to text))
        val hash = hash("1 Green leaves,\nred roses.")
        for (same in listOf("<b>1</b>&nbsp;Green leaves,<br/>red\u00A0roses.", "  1 Green\tleaves,\r\n\r\n<span class=\"red\"></span>red roses. <br>")) assertEquals(hash, hash(same))
        for (other in listOf("1 Green leaves, red roses", "1 green leaves, red roses.", "2 Green leaves, red roses.")) assertNotEquals(hash, hash(other))
        assertEquals("a < b & c <", TextHash.plain("a < b & c <"))
        assertEquals("a <b", TextHash.plain("a <b"))

        assertNotEquals(TextHash.of(mapOf("reading" to "A", "responsory" to "B")), TextHash.of(mapOf("reading" to "A", "responsory" to "C")))
        assertNotEquals(TextHash.of(mapOf("reading" to "A")), TextHash.of(mapOf("responsory" to "A")))
        assertEquals(TextHash.of(mapOf("reading" to "A", "responsory" to "B")), TextHash.of(mapOf("responsory" to "B", "reading" to "A", "reading_address" to " ")))
        assertTrue(Arrangement.isValid("sext", "hymn", hash, 1, 0))
    }
}
