// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import com.russhwolf.settings.Settings
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeSettings : Settings {
    private val map = mutableMapOf<String, Any>()

    override val keys: Set<String> get() = map.keys
    override val size: Int get() = map.size
    override fun clear() = map.clear()
    override fun remove(key: String) { map.remove(key) }
    override fun hasKey(key: String): Boolean = map.containsKey(key)

    override fun putInt(key: String, value: Int) { map[key] = value }
    override fun getInt(key: String, defaultValue: Int): Int = map[key] as? Int ?: defaultValue
    override fun getIntOrNull(key: String): Int? = map[key] as? Int

    override fun putLong(key: String, value: Long) { map[key] = value }
    override fun getLong(key: String, defaultValue: Long): Long = map[key] as? Long ?: defaultValue
    override fun getLongOrNull(key: String): Long? = map[key] as? Long

    override fun putString(key: String, value: String) { map[key] = value }
    override fun getString(key: String, defaultValue: String): String = map[key] as? String ?: defaultValue
    override fun getStringOrNull(key: String): String? = map[key] as? String

    override fun putFloat(key: String, value: Float) { map[key] = value }
    override fun getFloat(key: String, defaultValue: Float): Float = map[key] as? Float ?: defaultValue
    override fun getFloatOrNull(key: String): Float? = map[key] as? Float

    override fun putDouble(key: String, value: Double) { map[key] = value }
    override fun getDouble(key: String, defaultValue: Double): Double = map[key] as? Double ?: defaultValue
    override fun getDoubleOrNull(key: String): Double? = map[key] as? Double

    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = map[key] as? Boolean ?: defaultValue
    override fun getBooleanOrNull(key: String): Boolean? = map[key] as? Boolean
}

class LiturgyServiceTest {

    private fun createTestDatabase(): Pair<AppDatabase, SqlDriver> {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        insertMinimalPackage(driver)
        return Pair(AppDatabase(driver), driver)
    }

    /** The smallest content package the engine needs besides the office tables. */
    private fun insertMinimalPackage(driver: SqlDriver) {
        listOf(
            "INSERT INTO PlaceGroup VALUES ('diocese', 'all', 'Wszystkie diecezje', 0)",
            "INSERT INTO PlaceGroup VALUES ('diocese', 'archidiecezja-bialostocka', 'Archidiecezja białostocka', 1)",
            "INSERT INTO PlaceGroup VALUES ('diocese', 'archidiecezja-krakowska', 'Archidiecezja krakowska', 2)",
            "INSERT INTO PlaceGroup VALUES ('congregation', 'all', 'Wszystkie zgromadzenia', 0)",
            "INSERT INTO PlaceGroup VALUES ('congregation', 'none', 'Bez zgromadzeń', 1)",
            "INSERT INTO PlaceGroup VALUES ('congregation', 'felicjanki', 'Felicjanki', 2)",
            "INSERT INTO PlaceTag VALUES ('diocese', 'all', 'general', 0, 'W Polsce')",
            "INSERT INTO PlaceTag VALUES ('diocese', 'archidiecezja-bialostocka', 'general', 0, 'W archidiecezji białostockiej')",
            "INSERT INTO PlaceTag VALUES ('diocese', 'archidiecezja-bialostocka', 'general', 1, 'W Polsce')",
            "INSERT INTO PlaceTag VALUES ('diocese', 'archidiecezja-krakowska', 'general', 0, 'W archidiecezji krakowskiej')",
            "INSERT INTO PlaceTag VALUES ('diocese', 'archidiecezja-krakowska', 'general', 1, 'W Polsce')",
            "INSERT INTO PlaceTag VALUES ('congregation', 'felicjanki', 'general', 0, 'W zakonach franciszkańskich')",
            "INSERT INTO FixedPsalm VALUES ('invitatory', 1, 'Psalm 95', 'A call to praise God', 'Exhort one another', 'Heb 3:13', '[ANT]\n<div>Oh come, let’s sing to Yahweh.<br/></div>\n[ANT]')",
        ).forEach { driver.execute(null, it, 0) }
    }

    @Test
    fun testAllDiocesesShowsCommonTextsWhenFeastsAreRegionalOnly() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE

        // Regional feast row in suffixed table
        driver.execute(
            null,
            """
            INSERT INTO OfficeOfReadings_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('05-19', 'W archidiecezji białostockiej', 'Św. Jerzego', 'feast')
            """.trimIndent(),
            0
        )

        val service = LiturgyService(database, settings)
        val feasts = service.getAvailableFeastsFromSuffixedTables("OfficeOfReadings", LocalDate(2025, 5, 19))
        assertEquals(2, feasts.size, "Should contain ordinary text (tekst zwykły) and regional feast")
        assertTrue(feasts.any { it.feastName == null }, "Should contain ordinary text (feastName == null)")
        assertTrue(feasts.any { it.feastName == "Św. Jerzego" }, "Should contain regional feast")

        val result = service.generateOfficeOfReadings(LocalDate(2025, 5, 19), "19 maja 2025", selectedFeast = feasts.last())
        assertTrue(result is LiturgyResult.Success, "Expected Success when generating office for regional feast")
    }

    @Test
    fun testAllDiocesesHidesCommonTextsWhenUniversalFeastExists() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE

        // Universal feast row in suffixed table
        driver.execute(
            null,
            """
            INSERT INTO OfficeOfReadings_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('05-03', 'W Polsce', 'NMP Królowej Polski', 'solemnity')
            """.trimIndent(),
            0
        )

        val service = LiturgyService(database, settings)
        val result = service.generateOfficeOfReadings(LocalDate(2025, 5, 3), "3 maja 2025")

        if (result is LiturgyResult.SelectionRequired) {
            assertTrue(result.feasts.none { it.feastName == null }, "Should not contain ordinary text for universal Solemnity")
        } else {
            assertTrue(result is LiturgyResult.Success)
        }
    }

    @Test
    fun testTheDefaultCelebrationIsOneKeptEverywhereHere() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = "archidiecezja-krakowska"
        settings.congregation = PlaceGroupIds.ALL
        for (table in listOf("MorningPrayer", "EveningPrayer")) {
            for ((place, name, rank) in listOf(
                Triple("In a town", "Local", RankKeys.SOLEMNITY), Triple("W zakonach franciszkańskich", "Of the order", RankKeys.OPTIONAL_MEMORIAL),
                Triple("W Polsce", "National", RankKeys.OBLIGATORY_MEMORIAL),
            )) driver.execute(null, "INSERT INTO ${table}_Feasts (date, feast_place, feast_name, feast_type) VALUES ('05-19', '$place', '$name', '$rank')", 0)
        }
        driver.execute(null, "INSERT INTO PlaceTag VALUES ('diocese', 'archidiecezja-krakowska', 'specific', 0, 'In a town')", 0)

        val service = LiturgyService(database, settings)
        val date = LocalDate(2025, 5, 19)
        assertEquals(listOf("National", "Local", "Of the order"), service.getDaytimeFeasts(date).map { it.feastName })
        for (office in listOf("MorningPrayer", "EveningPrayer")) {
            assertEquals("National", (service.resolveOfficeFeast(office, date) as FeastResolution.Direct).feast?.feastName, office)
        }
        // A celebration chosen by the user stays chosen.
        settings.setSelectedFeastId(date, service.getDaytimeFeasts(date).first { it.feastName == "Local" }.id)
        assertEquals("Local", (service.resolveOfficeFeast("EveningPrayer", date) as FeastResolution.Direct).feast?.feastName)
    }

    @Test
    fun testSpecificDioceseHidesCommonTextsForItsRegionalFeast() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = "archidiecezja-bialostocka"
        settings.congregation = PlaceGroupIds.NONE

        // Regional feast row in suffixed table
        driver.execute(
            null,
            """
            INSERT INTO OfficeOfReadings_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('05-19', 'W archidiecezji białostockiej', 'Św. Jerzego', 'feast')
            """.trimIndent(),
            0
        )

        val service = LiturgyService(database, settings)
        val result = service.generateOfficeOfReadings(LocalDate(2025, 5, 19), "19 maja 2025")

        assertTrue(result is LiturgyResult.Success, "Expected Success for specific diocese when its feast is celebrated")
    }

    @Test
    fun testAllCongregationsShowsCommonTextsWhenFeastsAreCongregationOnly() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.ALL

        // Congregation feast row in suffixed table
        driver.execute(
            null,
            """
            INSERT INTO OfficeOfReadings_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('10-04', 'W zakonach franciszkańskich', 'Św. Franciszka z Asyżu', 'solemnity')
            """.trimIndent(),
            0
        )

        val service = LiturgyService(database, settings)
        val feasts = service.getAvailableFeastsFromSuffixedTables("OfficeOfReadings", LocalDate(2025, 10, 4))
        assertEquals(2, feasts.size, "Should contain ordinary text and congregation feast")
        assertTrue(feasts.any { it.feastName == null }, "Should contain ordinary text (feastName == null)")
        assertTrue(feasts.any { it.feastName == "Św. Franciszka z Asyżu" }, "Should contain congregation feast")

        val result = service.generateOfficeOfReadings(LocalDate(2025, 10, 4), "4 października 2025", selectedFeast = feasts.last())
        assertTrue(result is LiturgyResult.Success, "Expected Success when generating office for congregation feast")
    }

    @Test
    fun testSpecificCongregationHidesCommonTextsForItsFeast() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = "felicjanki"

        // Congregation feast row in suffixed table
        driver.execute(
            null,
            """
            INSERT INTO OfficeOfReadings_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('10-04', 'W zakonach franciszkańskich', 'Św. Franciszka z Asyżu', 'solemnity')
            """.trimIndent(),
            0
        )

        val service = LiturgyService(database, settings)
        val result = service.generateOfficeOfReadings(LocalDate(2025, 10, 4), "4 października 2025")

        assertTrue(result is LiturgyResult.Success, "Expected Success for specific congregation when its feast is celebrated")
    }

    @Test
    fun testCalculateLiturgicalPeriodWeek() {
        // Ash Wednesday 2020
        assertEquals("ash-wednesday", calculateLiturgicalPeriodWeek(LocalDate(2020, 2, 26)))

        // Easter Sunday 2020
        assertEquals("easter-day", calculateLiturgicalPeriodWeek(LocalDate(2020, 4, 12)))

        // Holy Thursday 2020 (daytime vs evening)
        assertEquals("holy-week", calculateLiturgicalPeriodWeek(LocalDate(2020, 4, 9), isEvening = false))
        assertEquals("paschal-triduum", calculateLiturgicalPeriodWeek(LocalDate(2020, 4, 9), isEvening = true))

        // Saturday Evening 1st Vespers (2020-01-25)
        assertEquals("ordinary-week-2", calculateLiturgicalPeriodWeek(LocalDate(2020, 1, 25), isEvening = false))
        assertEquals("ordinary-sunday-3", calculateLiturgicalPeriodWeek(LocalDate(2020, 1, 25), isEvening = true))

        // Christmas 2020
        assertEquals("christmas-octave", calculateLiturgicalPeriodWeek(LocalDate(2020, 12, 25)))

        // Pentecost 2020
        assertEquals("pentecost", calculateLiturgicalPeriodWeek(LocalDate(2020, 5, 31)))
    }

    @Test
    fun testCalculatePsalmsWeek() {
        // Ash Wednesday 2020: IV tydzień psałterza
        assertEquals("4", calculatePsalmsWeek(LocalDate(2020, 2, 26)))

        // Easter Sunday 2020: psalter_week = 0 -> ""
        assertEquals("", calculatePsalmsWeek(LocalDate(2020, 4, 12)))

        // 3rd Sunday in Ordinary Time 2020-01-26: III tydzień psałterza
        assertEquals("3", calculatePsalmsWeek(LocalDate(2020, 1, 26)))

        // Saturday 2020-01-25 daytime vs evening
        assertEquals("2", calculatePsalmsWeek(LocalDate(2020, 1, 25), isEvening = false))
        assertEquals("3", calculatePsalmsWeek(LocalDate(2020, 1, 25), isEvening = true))
    }

    @Test
    fun testHymnVariantsRenderDropdownSelector() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())

        driver.execute(
            null,
            """
            INSERT INTO MorningPrayer_Feasts (date, feast_name, feast_type, hymn)
            VALUES ('05-19', 'Święto Testowe', 'feast', '<div>1. Pierwszy wariant hymnu</div> | <div>2. Drugi wariant hymnu</div>')
            """.trimIndent(),
            0
        )

        val service = LiturgyService(database, settings)
        val result = service.generateMorningPrayer(LocalDate(2025, 5, 19), "19 maja 2025")

        assertTrue(result is LiturgyResult.Success, "Expected Success")
        val html = result.html
        assertTrue(html.contains("data-part=\"hymn\""), "Should contain hymn dropdown selector")
        assertTrue(html.contains("Pierwszy wariant hymnu"), "Should contain first hymn title")
        assertTrue(html.contains("Drugi wariant hymnu"), "Should contain second hymn title")
        assertTrue(html.contains("class=\"choice-hymn-0\" style=\"display:block;\""), "Should show hymn variant 0")
        assertTrue(html.contains("class=\"choice-hymn-1\" style=\"display:none;\""), "Should hide hymn variant 1")
    }

    @Test
    fun testInvitatoryAlternativeAntiphonsRenderDropdownSelector() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())

        driver.execute(
            null,
            """
            INSERT INTO Invitatory_Feasts (date, feast_name, feast_type, antiphon, psalm)
            VALUES ('05-19', 'Święto Testowe', 'feast', 'Chrystus zmartwychwstał, alleluja | Uwielbiajmy Chrystusa Pana, alleluja', '<div>Psalm [ANT] tekst</div>')
            """.trimIndent(),
            0
        )

        val service = LiturgyService(database, settings)
        val result = service.generateInvitatory(LocalDate(2025, 5, 19), "19 maja 2025")

        assertTrue(result is LiturgyResult.Success, "Expected Success")
        val html = result.html
        assertTrue(html.contains("data-part=\"invitatory-antiphon\""), "Should contain invitatory antiphon dropdown selector")
        assertTrue(html.contains("Chrystus zmartwychwstał"), "Should contain first antiphon title")
        assertTrue(html.contains("Uwielbiajmy Chrystusa"), "Should contain second antiphon title")
    }

    @Test
    fun testOnlyASolemnityKeptByEveryoneSuppressesCurrentDayMemorialInTheEvening() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO PlaceTag (kind, group_id, scope, position, tag) VALUES ('diocese', '${PlaceGroupIds.ALL}', 'specific', 0, 'Elsewhere')",
            // The eve of a solemnity kept only in some places
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('11-18', '', 'Saint', 'obligatory-memorial')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('11-18', '', 'Saint', 'obligatory-memorial')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('11-18', 'Elsewhere', 'Local solemnity', 'solemnity')",
            // The eve of a solemnity kept by everyone
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('08-14', '', 'Saint', 'obligatory-memorial')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('08-14', '', 'Saint', 'obligatory-memorial')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('08-14', 'Elsewhere', 'Local saint', 'feast')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('08-14', 'Elsewhere', 'Local saint', 'feast')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('08-14', '', 'Solemnity', 'solemnity')",
            // The weekday for places that keep the solemnity on another day
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('01-05', 'Elsewhere', '5 January', '')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('01-05', 'Elsewhere', '5 January', '')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('01-05', '', 'Epiphany', 'solemnity')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)
        val vespers = { date: LocalDate -> service.getAvailableFeastsFromSuffixedTables("EveningPrayer", date).map { it.feastName } }

        assertEquals(listOf<String?>("Saint", "Local solemnity"), vespers(LocalDate(2026, 11, 18)))
        assertEquals(setOf<String?>("5 January", "Epiphany"), vespers(LocalDate(2028, 1, 5)).toSet())

        // Also when the saint was chosen for the day
        val date = LocalDate(2026, 8, 14)
        settings.setSelectedFeastId(date, service.getDaytimeFeasts(date).single { it.feastName == "Saint" }.id)
        assertEquals("Saint", (service.resolveOfficeFeast("MorningPrayer", date) as FeastResolution.Direct).feast?.feastName)
        assertEquals(listOf<String?>("Solemnity"), vespers(date))
        assertEquals("Solemnity", (service.resolveOfficeFeast("EveningPrayer", date) as FeastResolution.Direct).feast?.feastName)
    }

    @Test
    fun testEmptyDatabaseReturnsErrorInsteadOfNulls() {
        val (database, _) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        val service = LiturgyService(database, settings)

        val date = LocalDate(2026, 10, 14)

        val invitatory = service.generateInvitatory(date)
        assertTrue(invitatory is LiturgyResult.Error, "Invitatory should return Error for empty db")
        val language = SharedText.uiLanguage
        try {
            SharedText.uiLanguage = "pl"
            assertEquals("Brak danych dla daty Środa, 14 października 2026", (service.generateInvitatory(date) as LiturgyResult.Error).message)
            SharedText.uiLanguage = "en"
            assertEquals("No texts for Wednesday, 14 October 2026", (service.generateInvitatory(date) as LiturgyResult.Error).message)
        } finally {
            SharedText.uiLanguage = language
        }

        val or = service.generateOfficeOfReadings(date)
        assertTrue(or is LiturgyResult.Error, "OfficeOfReadings should return Error for empty db")

        val mp = service.generateMorningPrayer(date)
        assertTrue(mp is LiturgyResult.Error, "MorningPrayer should return Error for empty db")

        val ep = service.generateEveningPrayer(date)
        assertTrue(ep is LiturgyResult.Error, "EveningPrayer should return Error for empty db")

        val np = service.generateNightPrayer(date)
        assertTrue(np is LiturgyResult.Error, "NightPrayer should return Error for empty db")

        val terce = service.generateMinorOffice(date, officeName = "Terce")
        assertTrue(terce is LiturgyResult.Error, "Terce should return Error for empty db")
    }

    @Test
    fun testFormatDisplay() {
        val wednesday = LocalDate(2026, 10, 14)
        assertEquals("Środa, 14 października 2026", wednesday.formatDisplay("pl"))

        val sunday = LocalDate(2026, 1, 4)
        assertEquals("Niedziela, 4 stycznia 2026", sunday.formatDisplay("pl"))
        assertEquals("Sunday, 4 January 2026", sunday.formatDisplay("en"))
    }

    @Test
    fun testAppFontSettingsAndCss() {
        val settings = SharedSettings(FakeSettings())
        assertEquals(0, settings.appFont)
        assertEquals(AppFont.SYSTEM, settings.currentAppFont)
        assertEquals(5, settings.fontList.size)

        settings.appFont = 1
        assertEquals(AppFont.SERIF, settings.currentAppFont)
        assertTrue(settings.currentAppFont.fontFamilyCss.contains("Georgia"))

        settings.appFont = 3
        assertEquals(AppFont.ROUNDED, settings.currentAppFont)
        assertTrue(settings.currentAppFont.fontFamilyCss.contains("ui-rounded"))

        val (database, driver) = createTestDatabase()
        driver.execute(
            null,
            """
            INSERT INTO Invitatory_Feasts (date, feast_name, feast_type, antiphon, psalm)
            VALUES ('10-14', 'Test', 'obligatory-memorial', 'Antyfona', 'Psalm')
            """.trimIndent(),
            0
        )
        val service = LiturgyService(database, settings)
        val res = service.generateInvitatory(LocalDate(2026, 10, 14), "14 października 2026")
        assertTrue(res is LiturgyResult.Success)
        assertTrue(res.html.contains(settings.currentAppFont.fontFamilyCss))
    }

    @Test
    fun testTextZoomSettingsAndStepping() {
        val settings = SharedSettings(FakeSettings())
        assertEquals(SharedSettings.TEXT_ZOOM_DEFAULT, settings.textZoom)
        assertEquals(100, settings.textZoom)
        val step = SharedSettings.TEXT_ZOOM_STEP_PCT
        val min = settings.minTextZoom
        val max = settings.maxTextZoom
        assertTrue(settings.canZoomIn)
        assertTrue(settings.canZoomOut)

        // Zoom in step by step
        val zoomed = settings.zoomIn()
        assertEquals(100 + step, zoomed)
        assertEquals(100 + step, settings.textZoom)

        // Zoom out step
        val zoomedOut = settings.zoomOut()
        assertEquals(100, zoomedOut)
        assertEquals(100, settings.textZoom)

        // Clamp at maximum
        settings.textZoom = max
        assertEquals(false, settings.canZoomIn)
        assertEquals(max, settings.zoomIn())

        // Clamp at minimum
        settings.textZoom = min
        assertEquals(false, settings.canZoomOut)
        assertEquals(min, settings.zoomOut())
    }

    @Test
    fun testResolveOfficeFeastDaytimeAndEvening() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE

        // Setup 2 daytime feasts for 05-19
        driver.execute(
            null,
            """
            INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('05-19', 'W archidiecezji białostockiej', 'Św. Jerzego', 'feast')
            """.trimIndent(),
            0
        )
        // Setup EveningPrayer for 05-19 with:
        // 1. Św. Jerzego (from today)
        // 2. Św. Bernarda (Uroczystość from tomorrow 05-20)
        driver.execute(
            null,
            """
            INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('05-19', 'W archidiecezji białostockiej', 'Św. Jerzego', 'feast')
            """.trimIndent(),
            0
        )
        driver.execute(
            null,
            """
            INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('05-19', 'W archidiecezji krakowskiej', 'Św. Bernarda', 'solemnity')
            """.trimIndent(),
            0
        )
        // Setup MorningPrayer for 05-20 (tomorrow) with Św. Bernarda (Uroczystość) and Bł. Jana (Wspomnienie)
        driver.execute(
            null,
            """
            INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('05-20', 'W archidiecezji krakowskiej', 'Św. Bernarda', 'solemnity')
            """.trimIndent(),
            0
        )
        driver.execute(
            null,
            """
            INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) 
            VALUES ('05-20', 'W Polsce', 'Bł. Jana', 'optional-memorial')
            """.trimIndent(),
            0
        )

        val service = LiturgyService(database, settings)
        val today = LocalDate(2025, 5, 19)
        val tomorrow = LocalDate(2025, 5, 20)

        assertEquals(
            listOf("Św. Bernarda"),
            service.getEveningExtraFeasts(today).map { it.feastName }
        )
        assertTrue(service.getEveningExtraFeasts(LocalDate(2025, 5, 21)).isEmpty())

        // 1. Daytime without saved selection: returns Direct with default feast (first feast)
        val res1 = service.resolveOfficeFeast("MorningPrayer", today)
        assertTrue(res1 is FeastResolution.Direct)
        val todayFeasts = service.getDaytimeFeasts(today)
        assertEquals(todayFeasts.first().id, res1.feast?.id)

        // 2. Daytime with selected feast: returns Direct
        val jersyFeast = todayFeasts.first { it.feastName == "Św. Jerzego" }
        settings.setSelectedFeastId(today, jersyFeast.id)
        val res2 = service.resolveOfficeFeast("MorningPrayer", today)
        assertTrue(res2 is FeastResolution.Direct)
        assertEquals("Św. Jerzego", res2.feast?.feastName)

        // 3. Evening when today is selected (Św. Jerzego) and tomorrow is not explicitly selected:
        // Tonight belongs to today's selected feast (Św. Jerzego)
        val res3 = service.resolveOfficeFeast("EveningPrayer", today)
        assertTrue(res3 is FeastResolution.Direct)
        assertEquals("Św. Jerzego", res3.feast?.feastName)

        // 4. Evening when tomorrow's solemnity is selected (Św. Bernarda):
        // Automatically selects Św. Bernarda!
        val tomorrowFeasts = service.getDaytimeFeasts(tomorrow)
        val bernardFeast = tomorrowFeasts.first { it.feastName == "Św. Bernarda" }
        settings.setSelectedFeastId(tomorrow, bernardFeast.id)
        val res4 = service.resolveOfficeFeast("EveningPrayer", today)
        assertTrue(res4 is FeastResolution.Direct)
        assertEquals("Św. Bernarda", res4.feast?.feastName)

        // 5. Evening when tomorrow's memorial is selected (Bł. Jana - not solemnity):
        // Tonight belongs to today -> resolves to today's chosen feast (Św. Jerzego)!
        val janFeast = tomorrowFeasts.first { it.feastName == "Bł. Jana" }
        settings.setSelectedFeastId(tomorrow, janFeast.id)
        val res5 = service.resolveOfficeFeast("EveningPrayer", today)
        assertTrue(res5 is FeastResolution.Direct)
        assertEquals("Św. Jerzego", res5.feast?.feastName)

        // 6. Date transition: tomorrow's selection becomes today's selection when date is tomorrow
        assertEquals(janFeast.id, settings.getSelectedFeastId(tomorrow))
        val res6 = service.resolveOfficeFeast("MorningPrayer", tomorrow)
        assertTrue(res6 is FeastResolution.Direct)
        assertEquals("Bł. Jana", res6.feast?.feastName)
    }

    @Test
    fun testEasterOffsetCelebrationIsKeptOnItsDayOfTheYear() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn) VALUES ('05-31', '', 'Holy Day', 'solemnity', 'Hymn of the day')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn) VALUES ('05-30', '', 'Holy Day', 'solemnity', 'Hymn of the eve')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('05-31', 'Holy Day', 'easter-offset', '56')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('05-30', 'Holy Day', 'easter-offset', '55')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)

        // Easter 2027 is 28 March: the celebration is on 23 May, its eve on 22 May.
        assertEquals(listOf("Holy Day"), service.getDaytimeFeasts(LocalDate(2027, 5, 23)).mapNotNull { it.feastName })
        assertEquals(listOf("Holy Day"), service.getEveningExtraFeasts(LocalDate(2027, 5, 22)).mapNotNull { it.feastName })
        // Not on the key dates in a year when it does not fall there.
        assertTrue(service.getDaytimeFeasts(LocalDate(2027, 5, 31)).none { it.feastName == "Holy Day" })
        assertTrue(service.getEveningExtraFeasts(LocalDate(2027, 5, 30)).none { it.feastName == "Holy Day" })

        val morning = service.generateMorningPrayer(LocalDate(2027, 5, 23), selectedFeast = service.getDaytimeFeasts(LocalDate(2027, 5, 23)).first())
        assertTrue(morning is LiturgyResult.Success && morning.html.contains("Hymn of the day"))
        val evening = service.generateEveningPrayer(LocalDate(2027, 5, 22), selectedFeast = service.getEveningExtraFeasts(LocalDate(2027, 5, 22)).first())
        assertTrue(evening is LiturgyResult.Success && evening.html.contains("Hymn of the eve"))
    }

    @Test
    fun testSolemnityGivesWayToADayOfHigherRank() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        fun celebration(table: String, date: String, name: String, rank: String, hymn: String = "", place: String = "") =
            "INSERT INTO ${table}_Feasts (date, feast_place, feast_name, feast_type, hymn) VALUES ('$date', '$place', '$name', '$rank', '$hymn')"
        listOf(
            celebration("MorningPrayer", "03-19", "Joseph", "solemnity"),
            celebration("MorningPrayer", "03-25", "Annunciation", "solemnity", "Hymn of the day"),
            celebration("EveningPrayer", "03-24", "Annunciation", "solemnity", "Hymn before"),
            celebration("EveningPrayer", "03-25", "Annunciation", "solemnity", "Hymn of the evening"),
            celebration("MorningPrayer", "04-23", "Adalbert", "solemnity"),
            celebration("MorningPrayer", "04-24", "George", "solemnity", place = "There"),
            celebration("MorningPrayer", "04-25", "Mark", "feast"),
            celebration("MorningPrayer", "05-09", "Louise", "solemnity|feast", place = "There|W Polsce"),
            celebration("MorningPrayer", "06-12", "Sacred Heart", "solemnity"),
            celebration("MorningPrayer", "06-24", "John", "solemnity"),
            celebration("MorningPrayer", "12-08", "Conception", "solemnity"),
            celebration("MorningPrayer", "12-10", "Conception", "solemnity"),
            "INSERT INTO PlaceTag (kind, group_id, scope, position, tag) VALUES ('diocese', 'all', 'specific', 0, 'There')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-12', 'Sacred Heart', 'easter-offset', '68')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('12-10', 'Conception', 'active-if-sunday', '12-08')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)
        fun days(name: String, year: Int) = generateSequence(LocalDate(year, 1, 1)) { it.plusDays(1) }.takeWhile { it.year == year }
            .filter { date -> service.getDaytimeFeasts(date).any { it.feastName == name } }.map { it.mmDd() }.toList()

        // On its date; Holy Week (Easter 28 March 2027, 31 March 2024); a Sunday of Lent.
        assertEquals(listOf(listOf("03-25"), listOf("04-05"), listOf("04-08"), listOf("03-26")), listOf(2026, 2027, 2024, 2012).map { days("Annunciation", it) })
        // A Sunday of Lent, and Holy Week with Palm Sunday on 16 March 2008.
        assertEquals(listOf(listOf("03-20"), listOf("03-15")), listOf(2023, 2008).map { days("Joseph", it) })
        // The Second Sunday of Easter, and the Saturday of the octave, when Monday is a feast.
        assertEquals(listOf(listOf("04-24"), listOf("04-26")), listOf(2028, 2033).map { days("Adalbert", it) })
        // Two solemnities one after the other: the second gives way to the first.
        assertEquals(listOf(listOf("04-26"), listOf("04-27")), listOf(2028, 2033).map { days("George", it) })
        // The Sacred Heart is on 24 June 2033.
        assertEquals(listOf(listOf("06-24"), listOf("06-25")), listOf(2027, 2033).map { days("John", it) })
        assertEquals(listOf("Sacred Heart"), service.getDaytimeFeasts(LocalDate(2033, 6, 24)).map { it.feastName })
        // 9 May 2027 is a Sunday of Easter: only where it is a solemnity the celebration is moved.
        assertEquals(listOf("There"), service.getDaytimeFeasts(LocalDate(2027, 5, 10)).filter { it.feastName == "Louise" }.map { it.feastPlace })
        // The day given by the package comes first (8 December 2024 is a Sunday).
        assertEquals(listOf(listOf("12-08"), listOf("12-10")), listOf(2027, 2024).map { days("Conception", it) })

        fun evening(date: LocalDate) = service.getAvailableFeastsFromSuffixedTables("EveningPrayer", date).filter { it.feastName == "Annunciation" }
            .map { (service.generateEveningPrayer(date, selectedFeast = it) as LiturgyResult.Success).html }
        // 4 April 2027 is a Sunday of Easter: the Monday has no first Evening Prayer.
        assertEquals(emptyList(), evening(LocalDate(2027, 4, 4)))
        assertTrue(evening(LocalDate(2027, 4, 5)).single().contains("Hymn of the evening"))
        assertEquals(emptyList(), evening(LocalDate(2027, 3, 24)))
        assertTrue(evening(LocalDate(2026, 3, 24)).single().contains("Hymn before"))
        val morning = service.generateMorningPrayer(LocalDate(2027, 4, 5)) as LiturgyResult.Success
        assertTrue(morning.html.contains("Hymn of the day"))
    }

    @Test
    fun testWeekdayWhereAMoveableCelebrationIsNotKept() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO PlaceGroup (kind, id, name, position) VALUES ('diocese', 'here', 'Here', 1), ('diocese', 'abroad', 'Abroad', 2)",
            "INSERT INTO PlaceTag (kind, group_id, scope, position, tag) VALUES ('diocese', 'here', 'general', 0, 'Here'), ('diocese', 'abroad', 'specific', 0, 'Abroad')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-04', '', 'Solemnity', 'solemnity')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-03', '', 'Solemnity', 'solemnity')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-04', '', 'Solemnity', 'solemnity')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('05-26', '', 'Memorial', 'obligatory-memorial')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('05-26', '', 'Memorial', 'obligatory-memorial')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-04', 'Solemnity', 'easter-offset', '60')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-03', 'Solemnity', 'easter-offset', '59')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-04', 'Solemnity', 'weekday-elsewhere', 'Abroad')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-03', 'Solemnity', 'weekday-elsewhere', 'Abroad')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)
        fun offered(diocese: String, hour: String, day: Int): List<Pair<String?, String?>> {
            settings.diocese = diocese
            return service.getAvailableFeastsFromSuffixedTables(hour, LocalDate(2027, 5, day)).map { it.feastName to it.feastPlace?.ifEmpty { null } }
        }

        assertEquals(listOf<Pair<String?, String?>>("Solemnity" to null), offered("here", "MorningPrayer", 27))
        assertEquals(listOf("Solemnity" to null, null to "Abroad"), offered("abroad", "MorningPrayer", 27))
        assertEquals(listOf("Solemnity" to null, null to "Abroad"), offered("abroad", "EveningPrayer", 27))
        assertEquals(listOf("Solemnity" to null, null to "Abroad"), offered(PlaceGroupIds.ALL, "MorningPrayer", 27))
        // The evening before: abroad it is still that of the memorial.
        assertEquals(listOf<Pair<String?, String?>>("Solemnity" to null), offered("here", "EveningPrayer", 26))
        assertEquals(setOf<Pair<String?, String?>>("Solemnity" to null, "Memorial" to null), offered("abroad", "EveningPrayer", 26).toSet())

        settings.diocese = "abroad"
        fun vespers() = (service.resolveOfficeFeast("EveningPrayer", LocalDate(2027, 5, 26)) as FeastResolution.Direct).feast?.feastName
        assertEquals("Solemnity", vespers())
        settings.setSelectedFeastId(LocalDate(2027, 5, 27), service.getDaytimeFeasts(LocalDate(2027, 5, 27)).last().id)
        assertEquals("Memorial", vespers())
    }

    @Test
    fun testCelebrationKeptOnAWeekdayOfTheMonth() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        // The third Sunday of July. A celebration of the same name for everyone stays on its own date.
        listOf(
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn) VALUES ('07-18', 'There', 'Holy Day', 'solemnity', 'Hymn of the day')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn) VALUES ('07-17', 'There', 'Holy Day', 'solemnity', 'Hymn of the eve')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn) VALUES ('07-16', '', 'Holy Day', 'solemnity', 'Hymn for everyone')",
            "INSERT INTO PlaceTag (kind, group_id, scope, position, tag) VALUES ('diocese', 'all', 'specific', 0, 'There')",
            "INSERT INTO FeastRule (date, feast_place, feast_name, rule, arg) VALUES ('07-18', 'There', 'Holy Day', 'first-weekday-from', '07-15 sunday')",
            "INSERT INTO FeastRule (date, feast_place, feast_name, rule, arg) VALUES ('07-17', 'There', 'Holy Day', 'first-weekday-from', '07-14 saturday')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)
        fun days(year: Int) = (14..22).filter { day -> service.getDaytimeFeasts(LocalDate(year, 7, day)).any { it.feastName == "Holy Day" } }

        assertEquals(listOf(16, 18), days(2027))
        assertEquals(listOf(16), days(2028))
        assertEquals(listOf(15, 16), days(2029))
        assertEquals(listOf(16, 21), days(2030))

        // 16 July 2028 is a Sunday: both celebrations fall together, each with its own texts.
        val sunday = LocalDate(2028, 7, 16)
        val hymns = service.getDaytimeFeasts(sunday).filter { it.feastName == "Holy Day" }.associate { feast ->
            feast.feastPlace.orEmpty() to (service.generateMorningPrayer(sunday, selectedFeast = feast) as LiturgyResult.Success).html
        }
        assertEquals(setOf("", "There"), hymns.keys)
        assertTrue(hymns.getValue("").contains("Hymn for everyone"))
        assertTrue(hymns.getValue("There").contains("Hymn of the day"))

        val eve = LocalDate(2030, 7, 20)
        val evening = service.generateEveningPrayer(eve, selectedFeast = service.getEveningExtraFeasts(eve).single { it.feastName == "Holy Day" })
        assertTrue((evening as LiturgyResult.Success).html.contains("Hymn of the eve"))
    }

    @Test
    fun testDatedCelebrationActiveOnlyInSomeYears() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-28', '', 'After the Sacred Heart', 'solemnity')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('01-06', '', 'Weekday', 'optional-memorial')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('01-06', 'There', 'Weekday', 'optional-memorial')",
            "INSERT INTO PlaceTag (kind, group_id, scope, position, tag) VALUES ('diocese', 'all', 'specific', 0, 'There')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-28', 'After the Sacred Heart', 'active-on-easter-offset', '69, 70')",
            "INSERT INTO FeastRule (date, feast_place, feast_name, rule, arg) VALUES ('01-06', 'There', 'Weekday', 'active-if-sunday', '01-07,01-08')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)
        fun places(year: Int) = service.getDaytimeFeasts(LocalDate(year, 1, 6)).filter { it.feastName == "Weekday" }.map { it.feastPlace.orEmpty() }

        // 28 June is 69 days after Easter in 2025, 70 in 2014 and 92 in 2027.
        assertEquals(listOf(true, false, true), listOf(2025, 2027, 2014).map { year ->
            service.getDaytimeFeasts(LocalDate(year, 6, 28)).any { it.feastName == "After the Sacred Heart" }
        })
        // The rule is only for its place: 8 January 2023 and 7 January 2024 are Sundays, in 2025 neither day is.
        assertEquals(listOf(listOf("", "There"), listOf("", "There"), listOf("")), listOf(2023, 2024, 2025).map(::places))
    }

    @Test
    fun testSaturdayMemorialIsOfferedOnlyInOrdinaryTime() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        val ordinary = listOf(LocalDate(2027, 1, 16), LocalDate(2027, 2, 6), LocalDate(2027, 5, 22), LocalDate(2027, 11, 27))
        val otherSeasons = listOf(
            LocalDate(2027, 2, 13), // after Ash Wednesday
            LocalDate(2027, 3, 6), // Lent
            LocalDate(2030, 5, 25), // Eastertide
            LocalDate(2027, 5, 15), // the day before Pentecost
            LocalDate(2027, 12, 4), // Advent
            LocalDate(2027, 1, 2), // Christmas season
        )
        val friday = LocalDate(2027, 5, 21)
        (ordinary + otherSeasons + friday).forEach {
            driver.execute(null, "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('${it.mmDd()}', '', 'Our Lady', 'optional-memorial')", 0)
        }
        driver.execute(null, "INSERT INTO FeastRule (feast_name, rule) VALUES ('Our Lady', 'saturday-memorial')", 0)
        val service = LiturgyService(database, settings)

        assertEquals(ordinary, (ordinary + otherSeasons + friday).filter { date -> service.getDaytimeFeasts(date).any { it.feastName == "Our Lady" } })
    }

    @Test
    fun testMoveableCelebrationIsTheDefaultAmongEqualRanks() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('05-31', '', 'Fixed', 'feast')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-08', '', 'Moveable', 'feast')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('05-09', '', 'Sunday solemnity', 'solemnity')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('05-17', '', 'Moveable Sunday', 'solemnity')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-08', 'Moveable', 'easter-offset', '64')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('05-17', 'Moveable Sunday', 'easter-offset', '42')",
            "INSERT INTO FeastRule (feast_name, rule) VALUES ('Moveable Sunday', 'not-impeded')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)

        // Easter 2027 is 28 March. Both feasts stay on the list.
        assertEquals(listOf("Moveable", "Fixed"), service.getDaytimeFeasts(LocalDate(2027, 5, 31)).map { it.feastName })
        // A Sunday of Easter impedes solemnities without the rule `not-impeded`.
        assertEquals(listOf<String?>("Moveable Sunday"), service.getDaytimeFeasts(LocalDate(2027, 5, 9)).map { it.feastName })
    }

    @Test
    fun testImmaculateHeartOnAnotherObligatoryMemorialMakesBothOptional() {
        val (database, driver) = createTestDatabase()
        fun row(date: String, place: String, name: String, rank: String) = listOf("Invitatory", "MorningPrayer", "Terce").forEach { hour ->
            val (column, text) = if (hour == "Invitatory") "antiphon" to "Antiphon of $name" else "reading" to "Reading of $name"
            driver.execute(null, "INSERT INTO ${hour}_Feasts (date, feast_place, feast_name, feast_type, $column) " +
                "VALUES ('$date', '$place', '$name', '$rank', '$text')", 0)
        }
        row("06-13", "", "Immaculate Heart", "obligatory-memorial")
        row("06-05", "", "Boniface", "obligatory-memorial")
        row("06-05", "", "Our Lady", "optional-memorial")
        row("06-12", "In the diocese", "Local martyrs", "obligatory-memorial")
        row("06-24", "", "Baptist", "solemnity")
        listOf(
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-13', 'Immaculate Heart', 'easter-offset', '69')",
            "INSERT INTO PlaceGroup VALUES ('diocese', 'here', 'Here', 3), ('diocese', 'there', 'There', 4)",
            "INSERT INTO PlaceTag VALUES ('diocese', 'here', 'general', 0, 'In the diocese')",
        ).forEach { driver.execute(null, it, 0) }
        fun service(diocese: String) = LiturgyService(database, SharedSettings(FakeSettings()).also {
            it.diocese = diocese
            it.congregation = PlaceGroupIds.NONE
        })
        fun offered(service: LiturgyService, date: LocalDate) = service.getDaytimeFeasts(date).map { it.feastName to it.rankKey }
        val heart = "Immaculate Heart" to RankKeys.OPTIONAL_MEMORIAL
        val onlyHeart = "Immaculate Heart" to RankKeys.OBLIGATORY_MEMORIAL
        val weekday = null to null

        // Easter 2027 is 28 March: the Immaculate Heart is on 5 June. The first of the list is the default.
        val service = service(PlaceGroupIds.ALL)
        val boniface = LocalDate(2027, 6, 5)
        assertEquals(listOf(heart, weekday, "Boniface" to RankKeys.OPTIONAL_MEMORIAL, "Our Lady" to RankKeys.OPTIONAL_MEMORIAL), offered(service, boniface))
        for (feast in service.getDaytimeFeasts(boniface).filter { it.feastName in setOf("Immaculate Heart", "Boniface") }) {
            assertTrue((service.generateInvitatory(boniface, selectedFeast = feast) as LiturgyResult.Success).html.contains("Antiphon of ${feast.feastName}"))
            assertTrue((service.generateMorningPrayer(boniface, selectedFeast = feast) as LiturgyResult.Success).html.contains("Reading of ${feast.feastName}"))
        }
        // In other years both stay obligatory: the Immaculate Heart on 9 June 2029, Boniface on 5 June 2029.
        assertEquals(listOf(onlyHeart), offered(service, LocalDate(2029, 6, 9)))
        assertEquals(listOf<Pair<String?, String?>>("Boniface" to RankKeys.OBLIGATORY_MEMORIAL), offered(service, LocalDate(2029, 6, 5)))
        // A solemnity replaces the Immaculate Heart: 24 June 2028.
        assertEquals(listOf<Pair<String?, String?>>("Baptist" to RankKeys.SOLEMNITY), offered(service, LocalDate(2028, 6, 24)))

        // 12 June 2021: the other memorial is obligatory only in one diocese.
        val martyrs = LocalDate(2021, 6, 12)
        assertEquals(listOf(heart, weekday, "Local martyrs" to RankKeys.OPTIONAL_MEMORIAL), offered(service("here"), martyrs))
        assertEquals(listOf(onlyHeart), offered(service("there"), martyrs))
        assertEquals(listOf(onlyHeart, "Local martyrs" to RankKeys.OPTIONAL_MEMORIAL), offered(service, martyrs))
    }

    @Test
    fun testFirstVespersOfMoveableSolemnityAreTheDefault() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('05-26', '', 'Memorial', 'obligatory-memorial')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('05-26', '', 'Memorial', 'obligatory-memorial')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-03', '', 'Solemnity', 'solemnity')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-04', '', 'Solemnity', 'solemnity')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-03', 'Solemnity', 'easter-offset', '59')",
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('06-04', 'Solemnity', 'easter-offset', '60')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)
        val vespers = { date: LocalDate -> (service.resolveOfficeFeast("EveningPrayer", date) as FeastResolution.Direct).feast?.feastName }

        // Easter 2027 is 28 March, Easter 2028 is 16 April.
        assertEquals("Solemnity", vespers(LocalDate(2027, 5, 26)))
        assertEquals("Memorial", vespers(LocalDate(2028, 5, 26)))
    }

    @Test
    fun testChristmasEveOnASundayHasFirstVespersOfTheNativity() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn) VALUES ('12-24', '', 'Nativity', 'solemnity', 'Hymn of the eve')",
            "INSERT INTO NightPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn) VALUES ('12-24', '', 'Nativity', 'solemnity', 'Hymn of the night')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('12-24', '', 'Local solemnity', 'solemnity')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('12-25', '', 'Nativity', 'solemnity')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('12-17', '', 'Solemnity in Advent', 'solemnity')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)

        // A Sunday in 2028, a Saturday in 2033, a Friday in 2027.
        for (year in listOf(2027, 2028, 2033)) {
            val date = LocalDate(year, 12, 24)
            for (office in listOf("EveningPrayer", "NightPrayer")) {
                assertEquals("Nativity", (service.resolveOfficeFeast(office, date) as FeastResolution.Direct).feast?.feastName, "$office $year")
            }
            assertTrue((service.generateEveningPrayer(date) as LiturgyResult.Success).html.contains("Hymn of the eve"), "$year")
            assertTrue((service.generateNightPrayer(date) as LiturgyResult.Success).html.contains("Hymn of the night"), "$year")
        }
        // The Sunday of Advent still impedes solemnities: during the day, and on another Sunday also in the evening.
        assertEquals(listOf<String?>(null), service.getDaytimeFeasts(LocalDate(2028, 12, 24)).map { it.feastName })
        assertEquals(listOf<String?>(null), service.getAvailableFeastsFromSuffixedTables("EveningPrayer", LocalDate(2028, 12, 17)).map { it.feastName })
    }

    @Test
    fun testFirstVespersOfASolemnityReplaceVespersOfACommemoratedSaint() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('12-31', '', '31 December', '')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('12-31', '', 'Saint', 'optional-memorial')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('12-31', '', 'Saint', 'optional-memorial')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('12-31', '', 'Mother of God', 'solemnity')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('01-01', '', 'Mother of God', 'solemnity')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-23', '', 'Patron', 'solemnity')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-23', '', 'Patron', 'solemnity')",
            "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-23', '', 'Tomorrow', 'solemnity')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('06-24', '', 'Tomorrow', 'solemnity')",
            "INSERT INTO FeastRule (feast_name, rule) VALUES ('31 December', 'replaces-feria')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)
        val vespers = { date: LocalDate -> service.getAvailableFeastsFromSuffixedTables("EveningPrayer", date).map { it.feastName } }

        val date = LocalDate(2027, 12, 31)
        settings.setSelectedFeastId(date, service.getDaytimeFeasts(date).single { it.feastName == "Saint" }.id)
        assertEquals("Saint", (service.resolveOfficeFeast("MorningPrayer", date) as FeastResolution.Direct).feast?.feastName)
        assertEquals("Mother of God", (service.resolveOfficeFeast("EveningPrayer", date) as FeastResolution.Direct).feast?.feastName)
        assertEquals(listOf<String?>("Mother of God"), vespers(date))
        // Of two solemnities on consecutive days both stay on the list.
        assertEquals(listOf<String?>("Patron", "Tomorrow"), vespers(LocalDate(2027, 6, 23)))
    }

    @Test
    fun testMemorialInLentIsOnlyCommemorated() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        // Wednesday of the fourth week of Lent 2027.
        val date = LocalDate(2027, 3, 10)
        listOf(
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn, opening_canticle_antiphon, prayer) " +
                "VALUES ('03-10', '', 'Saint of Lent', 'obligatory-memorial', 'Hymn of the saint', 'Antiphon of the saint', 'Prayer of the saint')",
            "INSERT INTO MorningPrayer_Psalter (psalms_week, weekday, hymn, prayer) " +
                "VALUES ('${calculatePsalmsWeek(date)}', '${date.weekday()}', 'Hymn of the weekday', 'Prayer of the weekday')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)

        val options = service.getAvailableFeastsFromSuffixedTables("MorningPrayer", date)
        assertEquals(null, options.first().feastName, "The weekday is the default")
        val saint = options.single { it.feastName == "Saint of Lent" }
        assertEquals(RankKeys.ADDITIONAL_MEMORIAL, saint.rankKey)

        val html = (service.generateMorningPrayer(date, selectedFeast = saint) as LiturgyResult.Success).html
        assertTrue(html.contains("Hymn of the weekday") && !html.contains("Hymn of the saint"))
        assertTrue(html.indexOf("Prayer of the weekday") < html.indexOf("Antiphon of the saint"))
        assertTrue(html.indexOf("Antiphon of the saint") < html.indexOf("Prayer of the saint"))
    }

    @Test
    fun testEveryRankOfAMemorialIsOnlyCommemoratedInLent() {
        // Wednesday of the fourth week of Lent 2027; a row for two places has a rank for each.
        val date = LocalDate(2027, 3, 10)
        val ranks = mapOf(
            "optional-memorial|obligatory-memorial" to RankKeys.ADDITIONAL_MEMORIAL,
            "additional-memorial" to RankKeys.ADDITIONAL_MEMORIAL,
            "optional-commemoration" to RankKeys.OPTIONAL_COMMEMORATION,
        )
        for ((written, offered) in ranks) {
            val (database, driver) = createTestDatabase()
            val settings = SharedSettings(FakeSettings())
            settings.diocese = PlaceGroupIds.ALL
            settings.congregation = PlaceGroupIds.NONE
            val places = if ('|' in written) "|Somewhere" else ""
            listOf(
                "INSERT INTO EveningPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn, opening_canticle_antiphon, prayer) " +
                    "VALUES ('03-10', '$places', 'Saint of Lent', '$written', 'Hymn of the saint', 'Antiphon of the saint', 'Prayer of the saint')",
                "INSERT INTO EveningPrayer_Psalter (psalms_week, weekday, hymn, prayer) " +
                    "VALUES ('${calculatePsalmsWeek(date)}', '${date.weekday()}', 'Hymn of the weekday', 'Prayer of the weekday')",
            ).forEach { driver.execute(null, it, 0) }
            val service = LiturgyService(database, settings)

            val options = service.getAvailableFeastsFromSuffixedTables("EveningPrayer", date)
            assertEquals(null, options.first().feastName, "$written: the weekday is the default")
            val saints = options.filter { it.feastName == "Saint of Lent" }
            assertTrue(saints.isNotEmpty() && saints.all { it.rankKey == offered }, "$written: ${saints.map { it.rankKey }}")

            val html = (service.generateEveningPrayer(date, selectedFeast = saints.first()) as LiturgyResult.Success).html
            assertTrue(html.contains("Hymn of the weekday") && !html.contains("Hymn of the saint"), written)
            assertTrue(html.indexOf("Prayer of the weekday") in 0 until html.indexOf("Antiphon of the saint"), written)
            assertTrue(html.indexOf("Antiphon of the saint") < html.indexOf("Prayer of the saint"), written)
        }
    }

    @Test
    fun testWeekdayElsewhereIsNotOfferedTwiceInLent() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        driver.execute(null, "INSERT INTO PlaceTag (kind, group_id, scope, position, tag) VALUES ('diocese', '${PlaceGroupIds.ALL}', 'specific', 0, 'Elsewhere')", 0)
        for (date in listOf("03-10", "06-10")) {
            driver.execute(null, "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type) VALUES ('$date', '', 'Local saint', 'obligatory-memorial')", 0)
            driver.execute(null, "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('$date', 'Local saint', 'adds-feria-option', 'Elsewhere')", 0)
        }
        val service = LiturgyService(database, settings)

        // In Lent the weekday is always on the list; in Ordinary Time the rule adds it.
        assertEquals(listOf(null, "Local saint"), service.getDaytimeFeasts(LocalDate(2027, 3, 10)).map { it.feastName })
        assertEquals(listOf("Local saint", null), service.getDaytimeFeasts(LocalDate(2027, 6, 10)).map { it.feastName })
    }

    @Test
    fun testCelebrationOfACountryIsNotOfferedAbroadAndNothingIsOfferedTwice() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.congregation = PlaceGroupIds.NONE
        fun row(office: String, date: String, place: String, name: String, rank: String) =
            "INSERT INTO ${office}_Feasts (date, feast_place, feast_name, feast_type) VALUES ('$date', '$place', '$name', '$rank')"
        listOf(
            "INSERT INTO PlaceGroup VALUES ('diocese', 'abroad', 'Abroad', 3)",
            "INSERT INTO PlaceTag VALUES ('diocese', 'abroad', 'general', 0, 'Abroad')",
            // The weekday is kept abroad instead
            row("MorningPrayer", "10-13", "W Polsce", "Honoratus", "obligatory-memorial"),
            "INSERT INTO FeastRule (date, feast_name, rule, arg) VALUES ('10-13', 'Honoratus', 'adds-feria-option', 'Abroad')",
            // A second row abroad, and one that only the evening has
            row("MorningPrayer", "06-09", "", "Ephrem", "optional-memorial"),
            row("MorningPrayer", "06-09", "Abroad", "Ephrem", "optional-memorial"),
            row("MorningPrayer", "06-16", "", "Joseph", "optional-memorial"),
            row("EveningPrayer", "06-16", "Abroad", "Joseph", "optional-memorial"),
            row("EveningPrayer", "06-16", "", "Joseph", "optional-memorial"),
            // Two places of one row
            row("MorningPrayer", "06-23", "|Abroad", "Hedwig", "optional-memorial|optional-memorial"),
        ).forEach { driver.execute(null, it, 0) }
        fun offered(diocese: String, office: String, date: LocalDate): List<Pair<String?, String?>> {
            settings.diocese = diocese
            return LiturgyService(database, settings).getAvailableFeastsFromSuffixedTables(office, date).map { it.feastName to it.feastPlace }
        }

        assertEquals(listOf<Pair<String?, String?>>(null to null), offered("abroad", "MorningPrayer", LocalDate(2026, 10, 13)))
        assertEquals(listOf("Honoratus" to "W Polsce", null to "Abroad"), offered(PlaceGroupIds.ALL, "MorningPrayer", LocalDate(2026, 10, 13)))
        assertEquals(listOf(null to null, "Ephrem" to "Abroad"), offered("abroad", "MorningPrayer", LocalDate(2026, 6, 9)))
        assertEquals(listOf(null to null, "Joseph" to ""), offered("abroad", "EveningPrayer", LocalDate(2026, 6, 16)))
        assertEquals(listOf(null to null, "Hedwig" to "", "Hedwig" to "Abroad"), offered("abroad", "MorningPrayer", LocalDate(2026, 6, 23)))
    }

    @Test
    fun testMemorialInLateAdventIsAddedToTheTextsOfTheDate() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        // Monday; the texts of 21 December are written under the date, the season has others.
        val date = LocalDate(2026, 12, 21)
        val season = calculateLiturgicalDayInfo(date, false)
        val key = "'${season.liturgicalPeriodWeek}', '${season.psalmsWeek}', '${date.weekday()}'"
        listOf(
            "INSERT INTO FeastRule (feast_name, rule) VALUES ('21 December', 'replaces-feria')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_name, feast_type, hymn, prayer) VALUES ('12-21', '21 December', '', 'Hymn of the date', 'Prayer of the date')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type, hymn, opening_canticle_antiphon, prayer) " +
                "VALUES ('12-21', '', 'Saint of Advent', 'obligatory-memorial', 'Hymn of the saint', 'Antiphon of the saint', 'Prayer of the saint')",
            "INSERT INTO MorningPrayer_Periodical (liturgical_period_week, psalms_week, weekday, hymn, prayer) VALUES ($key, 'Hymn of the season', 'Prayer of the season')",
            "INSERT INTO OfficeOfReadings_Feasts (date, feast_name, feast_type, big_reading_2__text, prayer) " +
                "VALUES ('12-21', '21 December', '', 'Reading of the date', 'Prayer of the date')",
            "INSERT INTO OfficeOfReadings_Feasts (date, feast_place, feast_name, feast_type, big_reading_2__text, prayer) " +
                "VALUES ('12-21', '', 'Saint of Advent', 'obligatory-memorial', 'Reading of the saint', 'Prayer of the saint')",
            "INSERT INTO Terce_Feasts (date, feast_name, feast_type, prayer) VALUES ('12-21', '21 December', '', 'Prayer of the date')",
            "INSERT INTO Terce_Feasts (date, feast_place, feast_name, feast_type, prayer) VALUES ('12-21', '', 'Saint of Advent', 'obligatory-memorial', 'Prayer of the saint')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)

        val options = service.getAvailableFeastsFromSuffixedTables("MorningPrayer", date)
        assertEquals(listOf("21 December", "Saint of Advent"), options.map { it.feastName }, "The weekday is the default")
        val saint = options.last()
        assertEquals(RankKeys.ADDITIONAL_MEMORIAL, saint.rankKey)

        val morning = (service.generateMorningPrayer(date, selectedFeast = saint) as LiturgyResult.Success).html
        assertTrue(morning.contains("Hymn of the date") && !morning.contains("Hymn of the saint") && !morning.contains("of the season"))
        assertTrue(morning.indexOf("Prayer of the date") in 0 until morning.indexOf("Antiphon of the saint"))
        assertTrue(morning.indexOf("Antiphon of the saint") < morning.indexOf("Prayer of the saint"))

        val readings = (service.generateOfficeOfReadings(date, selectedFeast = saint) as LiturgyResult.Success).html
        assertTrue(readings.indexOf("Reading of the date") in 0 until readings.indexOf("Reading of the saint"))
        assertTrue(readings.contains("Prayer of the saint") && !readings.contains("Prayer of the date"))

        val terce = (service.generateMinorOffice(date, officeName = "Terce", selectedFeast = saint) as LiturgyResult.Success).html
        assertTrue(terce.contains("Prayer of the date") && !terce.contains("Prayer of the saint"))
    }

    @Test
    fun testTextsOfTheSaintsHaveAlleluiaInEastertide() {
        val voice = "<span class=\"red\">V.</span>"
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO Label VALUES ('rubric.alleluia', 'Alleluia.')",
            "INSERT INTO MorningPrayer_Feasts (date, feast_place, feast_name, feast_type, opening_canticle_antiphon, closing_canticle_antiphon) " +
                "VALUES ('05-05', '', 'Saint of May', 'obligatory-memorial', 'Blessed are the pure in heart.', 'Rejoice in the Lord, alleluia.')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)

        // 5 May 2027 is in Eastertide (Easter on 28 March).
        val easter = service.getAvailableFeastsFromSuffixedTables("MorningPrayer", LocalDate(2027, 5, 5)).single { it.feastName == "Saint of May" }
        val html = (service.generateMorningPrayer(LocalDate(2027, 5, 5), selectedFeast = easter) as LiturgyResult.Success).html
        assertTrue(html.contains("Blessed are the pure in heart, alleluia."))
        assertTrue(html.contains("Rejoice in the Lord, alleluia.") && !html.contains("alleluia, alleluia"))

        listOf(
            "INSERT INTO OfficeOfReadings_Feasts (date, feast_place, feast_name, feast_type, verset, big_reading_2__text, big_reading_2__responsory) " +
                "VALUES ('05-05', '', 'Saint of May', 'obligatory-memorial', '$voice Sing.', 'Reading', '$voice He lives.')",
            "INSERT INTO Terce_Feasts (date, feast_place, feast_name, feast_type, psalm_1__opening_antiphon, verset) " +
                "VALUES ('05-05', '', 'Saint of May', 'obligatory-memorial', 'Come to me.', '$voice Be glad.')",
        ).forEach { driver.execute(null, it, 0) }
        val readings = (service.generateOfficeOfReadings(LocalDate(2027, 5, 5), selectedFeast = easter) as LiturgyResult.Success).html
        assertTrue(readings.contains("Sing. Alleluia.") && readings.contains("He lives. <span class=\"red\">/</span> Alleluia."))
        val terce = (service.generateMinorOffice(LocalDate(2027, 5, 5), officeName = "Terce", selectedFeast = easter) as LiturgyResult.Success).html
        assertTrue(terce.contains("Come to me, alleluia.") && terce.contains("Be glad. Alleluia."))
    }

    @Test
    fun testNightPrayerOfACelebrationInEastertideHasOneAlleluiaForAllPsalms() {
        val (database, driver) = createTestDatabase()
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        listOf(
            "INSERT INTO NightPrayer_Feasts (date, feast_place, feast_name, feast_type, psalm_1__opening_antiphon, psalm_1__psalm_name, psalm_1__psalm_text, " +
                "psalm_1__closing_antiphon, psalm_2__opening_antiphon, psalm_2__psalm_name, psalm_2__psalm_text, psalm_2__closing_antiphon) " +
                "VALUES ('05-19', '', 'Solemnity of May', 'solemnity', 'Have mercy.', 'Psalm 4', 'First psalm', 'Have mercy.', 'By night.', 'Psalm 134', 'Second psalm', 'By night.')",
            "INSERT INTO NightPrayer_Periodical (liturgical_period_week, psalms_week, weekday, psalm_1__opening_antiphon, psalm_1__closing_antiphon) " +
                "VALUES ('easter-week-5', '1', '0', 'Alleluia, alleluia, alleluia.', 'Alleluia, alleluia, alleluia.')",
        ).forEach { driver.execute(null, it, 0) }
        val service = LiturgyService(database, settings)
        fun night(year: Int): String {
            val date = LocalDate(year, 5, 19)
            val feast = service.getAvailableFeastsFromSuffixedTables("NightPrayer", date).first { it.feastName == "Solemnity of May" }
            return (service.generateNightPrayer(date, selectedFeast = feast) as LiturgyResult.Success).html.substringAfter("rubric.psalmody")
        }

        // Easter 2028 is 16 April, Easter 2027 is 28 March: 19 May is before Pentecost, then after it.
        val afterPentecost = night(2027)
        assertEquals(listOf(2, 2), listOf("Have mercy.", "By night.").map { afterPentecost.split(it).size - 1 })
        val eastertide = night(2028)
        assertTrue("Have mercy." !in eastertide && "By night." !in eastertide)
        assertTrue("Alleluia" !in eastertide.substringAfter("First psalm").substringBefore("Second psalm"))
        assertTrue("Alleluia, alleluia" in eastertide.substringBefore("First psalm") && "Alleluia, alleluia" in eastertide.substringAfter("Second psalm"))
    }
}
