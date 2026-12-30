// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import io.github.buliasz.liturgiahorarum.content.ContentCompiler
import io.github.buliasz.liturgiahorarum.db.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.DayOfWeek

/** The Immaculate Heart of Mary: the Saturday after the Sacred Heart, in days after Easter Sunday. */
private const val IMMACULATE_HEART_EASTER_OFFSET = 69

class LiturgyService(
    private val database: AppDatabase,
    private val settings: SharedSettings
) {
    private val queries = database.appDatabaseQueries

    /** False for a book: only the chosen texts are written, without the lists to choose from. */
    internal var interactive = true

    private val labels: Map<String, String> by lazy {
        queries.getAllLabels().executeAsList().associate { it.key to it.text }
    }

    /** Calendar rules from the FeastRule table, grouped by rule name. */
    private val feastRules: Map<String, List<FeastRule>> by lazy {
        queries.getAllFeastRules().executeAsList().groupBy { it.rule }
    }

    private fun packInfo(key: String): String? = queries.getPackInfo(key).executeAsOneOrNull()?.value_

    /**
     * False for a package without office texts: a build without bundled texts and no source added yet,
     * or a package that so far holds only labels and places.
     */
    val hasContent: Boolean by lazy { queries.hasOfficeTexts().executeAsOne() }

    /** Language of the texts of the open package. */
    val contentLanguage: String get() = packageInfo.language ?: "pl"

    /** A date as written in the offices: in the language of the texts. */
    fun formatDate(date: LocalDate): String = date.formatDisplay(contentLanguage)

    val packageInfo: ContentPackageInfo by lazy {
        ContentPackageInfo(
            id = packInfo(PackInfoKeys.PACKAGE_ID),
            name = packInfo(PackInfoKeys.PACKAGE_NAME),
            version = packInfo(PackInfoKeys.PACKAGE_VERSION),
            language = packInfo(PackInfoKeys.LANGUAGE),
            schemaVersion = packInfo(PackInfoKeys.SCHEMA_VERSION)?.toIntOrNull(),
            engine = packInfo(PackInfoKeys.ENGINE) ?: PackageEngine.LITURGY_OF_THE_HOURS,
        )
    }

    /** True when the open package is a Breviarium Romanum 1962 ([io.github.buliasz.liturgiahorarum.rubrics1962.Breviary1962Service] reads it). */
    val isBreviary1962: Boolean get() = packageInfo.engine == PackageEngine.RUBRICS_1962

    /**
     * First rule named [rule] whose non-null columns all equal the given celebration values.
     * A null argument only matches rule rows that leave that column empty (wildcard).
     */
    private fun findRule(rule: String, name: String?, date: String? = null, place: String? = null): FeastRule? =
        feastRules[rule]?.firstOrNull { r ->
            (r.feast_name == null || r.feast_name == (name ?: "")) &&
                (r.date == null || r.date == date) &&
                (r.feast_place == null || r.feast_place == (place ?: ""))
        }

    private fun hasRule(rule: String, name: String?, date: String? = null, place: String? = null): Boolean =
        findRule(rule, name, date, place) != null

    private fun inRuleYears(rule: FeastRule?, year: Int): Boolean =
        rule != null && (rule.arg ?: "").split(',').any { it.trim() == year.toString() }

    /** The rules that put a celebration on another day each year; the date of the rule is only the key of its rows. */
    private val moveableRules: List<FeastRule> by lazy {
        feastRules[FeastRules.EASTER_OFFSET].orEmpty() + feastRules[FeastRules.FIRST_WEEKDAY_FROM].orEmpty()
    }

    /** The day a moveable rule puts its celebration on in [year]; null for a malformed arg. */
    private fun moveableDate(rule: FeastRule, year: Int): LocalDate? {
        val arg = rule.arg?.trim() ?: return null
        if (rule.rule == FeastRules.EASTER_OFFSET) return arg.toIntOrNull()?.let { getEasterDate(year).plusDays(it) }
        val from = dateInYear(arg.substringBefore(' '), year) ?: return null
        val weekday = DayOfWeek.entries.firstOrNull { it.name.equals(arg.substringAfter(' ').trim(), ignoreCase = true) } ?: return null
        return from.plusDays((weekday.ordinal - from.dayOfWeek.ordinal + 7) % 7)
    }

    /** "MM-DD" in [year]; null when it is not a date of that year. */
    private fun dateInYear(mmDd: String, year: Int): LocalDate? = runCatching { LocalDate.parse("$year-${mmDd.trim()}") }.getOrNull()

    /** Moveable rules whose celebration falls on [date]. */
    private fun moveableRulesOn(date: LocalDate): List<FeastRule> =
        moveableRules.filter { it.date != null && moveableDate(it, date.year) == date }

    /** False for a row whose celebration is kept on its date only in some years, when the year of [date] is not one of them. */
    private fun isActiveInYear(row: FeastHeaderRow, date: LocalDate): Boolean {
        val sundays = findRule(FeastRules.ACTIVE_IF_SUNDAY, row.feastName, row.date, row.feastPlace)
        if (sundays != null && sundays.arg.orEmpty().split(',').none { dateInYear(it, date.year)?.dayOfWeek == DayOfWeek.SUNDAY }) return false
        val offsets = findRule(FeastRules.ACTIVE_ON_EASTER_OFFSET, row.feastName, row.date, row.feastPlace) ?: return true
        return offsets.arg.orEmpty().split(',').any { days -> days.trim().toIntOrNull()?.let { getEasterDate(date.year).plusDays(it) } == date }
    }

    /** A solemnity that cannot be kept on [source], its date; [target] is null when the package has rows for the day it is kept on. */
    private class Transfer(val row: FeastHeaderRow, val source: LocalDate, val target: LocalDate?)

    /** Results of [transfersIn] by the year and the chosen places. */
    private var knownTransfers: Map<String, List<Transfer>> = emptyMap()

    /**
     * The solemnities of [year] that give way to a day of higher rank: a Sunday of Advent, Lent or Easter, Ash Wednesday, Holy
     * Week, the octave of Easter, or a moveable solemnity. They are kept on the closest following day that is not a Sunday, a
     * solemnity or a feast; Saint Joseph in Holy Week on the Saturday before Palm Sunday (Universal Norms on the Liturgical Year, 5, 56 and 60).
     * A package rule that puts the celebration on another day that year comes first.
     */
    private fun transfersIn(year: Int): List<Transfer> {
        val key = "$year ${settings.diocese} ${settings.congregation}"
        return knownTransfers[key] ?: findTransfers(year).also { knownTransfers = knownTransfers + (key to it) }
    }

    private fun findTransfers(year: Int): List<Transfer> {
        val transfers = mutableListOf<Transfer>()
        val moveableSolemnities = moveableRules.filter { it.date != null }.mapNotNull { rule ->
            val isSolemnity = queryFeastHeaderRowsByDate("MorningPrayer", rule.date!!)
                .any { isRowOfRule(it, rule) && it.feastType.orEmpty().contains(RankKeys.SOLEMNITY) && isKeptByEveryone(it) }
            if (isSolemnity) moveableDate(rule, year) else null
        }.toSet()
        val solemnities = queries.getMorningPrayerSolemnities().executeAsList()
            .map { FeastHeaderRow(it.date, it.feast_place, it.feast_name, it.feast_name_suffix, it.feast_type) }
            .filter { row -> moveableRules.none { isRowOfRule(row, it) } && !hasRule(FeastRules.NOT_IMPEDED, row.feastName) && !hasRule(FeastRules.LAST_SUNDAY_OF_OCTOBER, row.feastName) }
            .mapNotNull { row -> row.date?.let { dateInYear(it, year) }?.let { it to row } }
            .filter { (date, row) -> isActiveInYear(row, date) }
            // Of two solemnities on one day the one kept by everyone is moved first.
            .sortedWith(compareBy({ it.first }, { !isKeptByEveryone(it.second) }))
        for ((source, row) in solemnities) {
            fun isTaken(date: LocalDate) = date in moveableSolemnities || transfers.any { it.target == date && isKeptByEveryone(it.row) }
            if (!isPrivilegedDayImpedingSolemnity(source) && !isTaken(source)) continue
            val palmSunday = getEasterDate(year).minusDays(7)
            val target = when {
                hasOtherDayByRule(row, source) -> null
                row.date == "03-19" && source >= palmSunday && source < getEasterDate(year) -> palmSunday.minusDays(1)
                else -> generateSequence(source.plusDays(1)) { it.plusDays(1) }.first { date ->
                    date.dayOfWeek != DayOfWeek.SUNDAY && !isPrivilegedDayImpedingSolemnity(date) && !isTaken(date) &&
                        rowsOnTheirDay("MorningPrayer", date).none { isFeastOrSolemnity(it) && isKeptByEveryone(it) }
                }
            }
            transfers += Transfer(row, source, target)
        }
        return transfers
    }

    /** [row] without the places where the celebration has a lower rank; null when it is a solemnity nowhere. */
    private fun onlySolemnity(row: FeastHeaderRow): FeastHeaderRow? {
        val parts = parseFeasts("", row.feastPlace, row.feastName, row.feastNameSuffix, row.feastType, 0).filter { it.rankKey == RankKeys.SOLEMNITY }
        if (parts.isEmpty()) return null
        return row.copy(
            feastPlace = row.feastPlace?.let { parts.joinToString("|") { it.feastPlace.orEmpty() } },
            feastNameSuffix = parts.joinToString("|") { it.feastNameSuffix.orEmpty() },
            feastType = parts.joinToString("|") { RankKeys.SOLEMNITY },
        )
    }

    private fun isRowOfRule(row: FeastHeaderRow, rule: FeastRule): Boolean =
        rule.date == row.date && rule.feast_name == row.feastName && (rule.feast_place == null || rule.feast_place == row.feastPlace.orEmpty())

    private fun isFeastOrSolemnity(row: FeastHeaderRow): Boolean =
        row.feastType.orEmpty().split('|').any { it == RankKeys.SOLEMNITY || it == RankKeys.FEAST }

    /** Whether the package puts the celebration of [row] on a day other than [source] in the year of [source]. */
    private fun hasOtherDayByRule(row: FeastHeaderRow, source: LocalDate): Boolean =
        listOf(FeastRules.ACTIVE_IF_SUNDAY, FeastRules.ACTIVE_ON_EASTER_OFFSET).flatMap { feastRules[it].orEmpty() }.any { rule ->
            val date = rule.date?.takeIf { it != row.date }?.let { dateInYear(it, source.year) }
            date != null && rule.feast_name == row.feastName &&
                queryFeastHeaderRowsByDate("MorningPrayer", rule.date).any { it.feastName == row.feastName && isActiveInYear(it, date) }
        }

    /** True for a celebration of the whole Church or country, not only of a diocese, a town or an order, that is kept where the user is. */
    private fun isKeptByEveryone(row: FeastHeaderRow): Boolean = row.feastPlace.orEmpty().split('|').any { place ->
        (place.isEmpty() || dioceseById[PlaceGroupIds.ALL]?.general.orEmpty().any { it.equals(place, ignoreCase = true) }) &&
            filterFeast(feastInfo(0, "", place, row.feastName, null, row.feastType)) != null
    }

    /** The rows of [officeName] under the date of [date] and of the moveable celebrations of that day, before any transfer. */
    private fun rowsOnTheirDay(officeName: String, date: LocalDate): List<FeastHeaderRow> =
        queryFeastHeaderRowsByDate(officeName, date.mmDd()).filter { row -> isActiveInYear(row, date) && moveableRules.none { isRowOfRule(row, it) } } +
            moveableRulesOn(date).flatMap { rule -> queryFeastHeaderRowsByDate(officeName, rule.date!!).filter { isRowOfRule(it, rule) } }

    /** Whether [row] is a solemnity that is kept on another day than [date], the one of its rows; in the evening also its first Evening Prayer. */
    private fun isMovedFrom(date: LocalDate, isEvening: Boolean, row: FeastHeaderRow): Boolean {
        if (!row.feastType.orEmpty().contains(RankKeys.SOLEMNITY)) return false
        fun moved(day: LocalDate) = transfersIn(day.year).any { it.source == day && it.row.feastName == row.feastName }
        return moved(date) || isEvening && moved(date.plusDays(1))
    }

    /** The transferred solemnities offered on [date], each with the date of its rows; in the evening also those of the next day. */
    private fun transfersOn(date: LocalDate, isEvening: Boolean): List<Pair<Transfer, String>> {
        val ofDay = transfersIn(date.year).filter { it.target == date }.map { it to it.source.mmDd() }
        if (!isEvening) return ofDay
        val tomorrow = date.plusDays(1)
        return ofDay + transfersIn(tomorrow.year).filter { it.target == tomorrow }.map { it to it.source.minusDays(1).mmDd() }
    }

    private val fixedTexts: Map<String, FixedText> by lazy {
        queries.getAllFixedTexts().executeAsList().associateBy { it.key }
    }

    /**
     * Shown in place of a text the package does not have, when the package defines the label
     * `text.missing` (the open texts do: many parts are not available in an open edition yet).
     */
    private val missingText: String by lazy {
        labels["text.missing"]?.let { "<span style=\"color: gray; font-style: italic\">$it</span>" } ?: ""
    }

    /** Fixed (ordinary) text of the package, e.g. "our-father"; empty when missing. */
    fun fixedText(key: String): String = fixedTexts[key]?.text ?: ""

    /**
     * The fixed text [key] in the form of [date]: `<key>-holy-thursday`, `<key>-good-friday` and `<key>-holy-saturday`
     * on these days, `<key>-easter-octave` in the octave of Easter and `<key>-easter` in Eastertide; the ordinary text
     * at other times and in a package without these forms.
     */
    private fun seasonalFixedText(key: String, date: LocalDate): String {
        val forms = listOfNotNull(
            triduumDayKey(date)?.let { "$key-$it" },
            "$key-easter-octave".takeIf { isEasterOctave(date) },
            "$key-easter".takeIf { isEastertide(date) },
            key,
        )
        return forms.firstNotNullOfOrNull { fixedTexts[it]?.text }.orEmpty()
    }

    private val teDeumVersions: List<FixedText> by lazy {
        fixedTexts.values.filter { it.key.startsWith("te-deum.") }.sortedBy { it.key.substringAfter('.').toInt() }
    }

    private val marianAnthems: List<FixedText> by lazy {
        fixedTexts.values.filter { it.key.startsWith("marian-anthem.") }.sortedBy { it.key.substringAfter('.').toInt() }
    }

    /** The Marian anthem of Eastertide (Regina caeli); null in a package without it. */
    private val easterMarianAnthem: FixedText? by lazy { fixedTexts["marian-anthem-easter"] }

    private fun psalmInfos(role: String) = queries.getFixedPsalms(role).executeAsList()
        .map { PsalmInfo(it.name, it.summary, it.verset, it.verset_address, it.text) }

    internal val invitatoryPsalms: List<PsalmInfo> by lazy { psalmInfos("invitatory") }
    private val complementaryPsalms: Map<String, PsalmInfo> by lazy { psalmInfos("complementary").associateBy { it.name } }

    private data class PlaceGroupTags(val id: String, val name: String, val general: List<String>, val specific: List<String>)

    private fun loadPlaceGroups(kind: String): List<PlaceGroupTags> {
        val tags = queries.getPlaceTags(kind).executeAsList().groupBy { it.group_id }
        return queries.getPlaceGroups(kind).executeAsList().map { g ->
            val t = tags[g.id].orEmpty()
            PlaceGroupTags(g.id, g.name, t.filter { it.scope == "general" }.map { it.tag }, t.filter { it.scope == "specific" }.map { it.tag })
        }
    }

    private val dioceses: List<PlaceGroupTags> by lazy { loadPlaceGroups("diocese") }
    private val congregations: List<PlaceGroupTags> by lazy { loadPlaceGroups("congregation") }
    private val dioceseById by lazy { dioceses.associateBy { it.id } }
    private val congregationById by lazy { congregations.associateBy { it.id } }

    /** Id of the selected group; also accepts a group name (settings saved before ids existed). */
    private fun selectedGroupId(groups: List<PlaceGroupTags>, value: String): String =
        groups.firstOrNull { it.id == value }?.id ?: groups.firstOrNull { it.name == value }?.id ?: value

    private fun choices(groups: List<PlaceGroupTags>): List<PlaceChoice> {
        val special = listOf(PlaceGroupIds.ALL, PlaceGroupIds.NONE)
        val top = special.mapNotNull { id -> groups.firstOrNull { it.id == id } }
        val rest = groups.filter { it.id !in special }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        return (top + rest).map { PlaceChoice(it.id, it.name) }
    }

    /** Dioceses for the settings screen: "all" first, then by name. */
    fun dioceseChoices(): List<PlaceChoice> = choices(dioceses)

    /** Congregations for the settings screen: "all" and "none" first, then by name. */
    fun congregationChoices(): List<PlaceChoice> = choices(congregations)

    init {
        // Settings saved before place-group ids existed hold display names: store the id instead.
        selectedGroupId(dioceses, settings.diocese).let { if (it != settings.diocese) settings.diocese = it }
        selectedGroupId(congregations, settings.congregation).let { if (it != settings.congregation) settings.congregation = it }
    }

    /** Display text of a language-neutral key; pipe-separated keys are translated part by part. */
    fun label(key: String): String =
        if ('|' in key) key.split('|').joinToString("|") { labels[it] ?: it } else labels[key] ?: key

    private fun feastInfo(
        pos: Int,
        periodKey: String,
        place: String?,
        name: String?,
        suffix: String?,
        rankKey: String?,
        isGeneral: Boolean = true,
        periodLabel: String = label(periodKey),
    ) = FeastInfo(pos, periodKey, place, name, suffix, rankKey, isGeneral, periodLabel, rankKey?.let { label(it) })

    /**
     * The name of the season [periodKey] over the hour [officeName] of [date]. The days of the Triduum have the optional labels
     * `holy-thursday` (until None), `holy-thursday-evening` (Evening Prayer and Night Prayer), `good-friday`, `holy-saturday`
     * and `easter-vigil` (Night Prayer of Holy Saturday). Without them the name of the season stays; only the evening of Holy
     * Saturday, whose texts are under the season of Easter Sunday, has the name of the Triduum.
     */
    private fun periodLabel(periodKey: String, officeName: String, date: LocalDate): String {
        val day = triduumDayKey(date) ?: return label(periodKey)
        val key = when {
            day == "holy-thursday" && (officeName == "EveningPrayer" || officeName == "NightPrayer") -> "holy-thursday-evening"
            day == "holy-saturday" && officeName == "NightPrayer" -> "easter-vigil"
            else -> day
        }
        return labels[key] ?: label(if (periodKey == SeasonKeys.EASTER_DAY) SeasonKeys.PASCHAL_TRIDUUM else periodKey)
    }

    /**
     * The rubric on who prays the [hour] (`evening-prayer`, `night-prayer`) of a day of the Triduum: the optional label
     * `rubric.<hour>-<day>`, for example `rubric.evening-prayer-good-friday`.
     */
    private fun appendTriduumRubric(sb: StringBuilder, hour: String, date: LocalDate) {
        val rubric = triduumDayKey(date)?.let { labels["rubric.$hour-$it"] } ?: return
        sb.append("<div><span class=\"red\">$rubric</span><br/><br/></div>\n")
    }

    private data class MatchResult(val score: Int, val isGeneral: Boolean)

    private fun matchPlace(rowPlace: String?, activePlace: String?): Boolean {
        if (activePlace == null) return true
        if (rowPlace == activePlace) return true
        if (rowPlace != null && rowPlace.split('|').contains(activePlace)) return true
        return false
    }

    private fun <T> selectFeastRow(rows: List<T>, activePlace: String?, getPlace: (T) -> String?): T? {
        if (rows.isEmpty()) return null
        if (activePlace == null) return rows.firstOrNull()
        return rows.firstOrNull { matchPlace(getPlace(it), activePlace) } ?: rows.firstOrNull()
    }

    private fun isAdventLentOrEaster(date: LocalDate, isEvening: Boolean = false): Boolean {
        val lp = calculateLiturgicalPeriodWeek(date, isEvening)
        return SeasonKeys.isAdvent(lp) ||
               SeasonKeys.isLent(lp) ||
               SeasonKeys.isEaster(lp) ||
               lp == SeasonKeys.PENTECOST
    }

    private fun isPrivilegedDayImpedingSolemnity(date: LocalDate, isEvening: Boolean = false): Boolean {
        val easter = getEasterDate(date.year)
        val ashWednesday = easter.minusDays(46)
        val palmSunday = easter.minusDays(7)
        val divineMercySunday = easter.plusDays(7)
        if (date >= palmSunday && date <= divineMercySunday) return true
        if (date == ashWednesday) return true
        if (date.monthNumber == 11 && date.dayOfMonth == 2) return true
        // The evening of 24 December no longer belongs to the Sunday of Advent.
        if (date.dayOfWeek == DayOfWeek.SUNDAY && isAdventLentOrEaster(date, isEvening)) return true
        if (isEvening && date.dayOfWeek == DayOfWeek.SATURDAY) {
            val sundayDate = date.plusDays(1)
            if (sundayDate >= palmSunday && sundayDate <= divineMercySunday) return true
            if (isAdventLentOrEaster(sundayDate)) return true
        }
        return false
    }

    /**
     * The ranks stored for a celebration offered with the given rank: an additional memorial is stored as a memorial, and an
     * obligatory memorial may be offered as optional (see [withOptionalImmaculateHeart]).
     */
    private fun dbFeastTypes(feastType: String?): List<String> = when (feastType) {
        RankKeys.ADDITIONAL_MEMORIAL -> listOf(RankKeys.OPTIONAL_MEMORIAL, RankKeys.OBLIGATORY_MEMORIAL, RankKeys.ADDITIONAL_MEMORIAL)
        RankKeys.OPTIONAL_MEMORIAL -> listOf(RankKeys.OPTIONAL_MEMORIAL, RankKeys.OBLIGATORY_MEMORIAL)
        else -> listOf(resolveDbFeastType(feastType))
    }

    private fun resolveDbFeastType(feastType: String?): String {
        return when (feastType) {
            RankKeys.ADDITIONAL_MEMORIAL -> RankKeys.OPTIONAL_MEMORIAL
            else -> feastType ?: ""
        }
    }

    private fun resolveFeastDbDate(date: LocalDate, isEvening: Boolean, feastName: String?, feastPlace: String?, isSolemnity: Boolean): String {
        val mmDd = "${date.monthNumber.toString().padStart(2, '0')}-${date.dayOfMonth.toString().padStart(2, '0')}"
        if (feastName != null) {
            // Another celebration of the same name may be kept elsewhere: a rule with a place is only for that place.
            moveableRulesOn(date).firstOrNull { rule ->
                rule.feast_name == feastName && (rule.feast_place == null || feastPlace != null && matchPlace(rule.feast_place, feastPlace))
            }?.date?.let { return it }
            if (hasRule(FeastRules.LAST_SUNDAY_OF_OCTOBER, feastName)) {
                if (date.monthNumber == 10 && date.dayOfWeek == DayOfWeek.SATURDAY && isEvening && date.dayOfMonth in 24..30) return "10-24"
                if (date.monthNumber == 10 && date.dayOfWeek == DayOfWeek.SUNDAY && date.dayOfMonth in 25..31) return "10-25"
            }
            if (isSolemnity) transfersOn(date, isEvening).firstOrNull { (transfer, _) -> transfer.row.feastName == feastName }?.let { return it.second }
        }
        return mmDd
    }

    fun generateInvitatory(date: LocalDate, formattedDate: String = formatDate(date), selectedFeast: FeastInfo? = null): LiturgyResult {

        val allFeasts = getAvailableFeastsFromSuffixedTables("Invitatory", date)

        val activeFeast = selectedFeast ?: allFeasts.firstOrNull()

        val dayInfo = calculateLiturgicalDayInfo(date, false)
        val psalmsWeek = dayInfo.psalmsWeek
        val liturgicalPeriodWeek = activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek
        val feastName = activeFeast?.feastName
        val feastType = activeFeast?.rankKey

        val psalter = queries.getInvitatoryPsalter(psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
        val periodical = queries.getInvitatoryPeriodical(liturgicalPeriodWeek, psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
        val writtenRow = if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, false, feastName, activeFeast.feastPlace, feastType == RankKeys.SOLEMNITY)
            val rows = dbFeastTypes(feastType).flatMap { queries.getInvitatoryFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null
        val feastRow = writtenRow?.withCommonTexts(SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek))
        val commemoration = isCommemoration(activeFeast, date)
        val feast = if (commemoration) namedFeria("Invitatory", date)?.let { queries.getInvitatoryFeasts(date.mmDd(), it, "").executeAsList().firstOrNull() } else feastRow
        val paschal = SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)

        val ofDate = lateAdventSunday("Invitatory", date, activeFeast) { queries.getInvitatoryFeasts(date.mmDd(), it, "").executeAsList() }

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (Invitatory_Feasts) -> String?, periodSel: (Invitatory_Periodical) -> String?, psalterSel: ((Invitatory_Psalter) -> String?)? = null, ant: Boolean = false): String? {
            return feast?.let(feastSel)?.let { if (ant) ofCelebration("antiphon", it, paschal) else it } ?: periodical?.let(periodSel) ?: (psalterSel?.let { psalter?.let(it) })
        }

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: label(liturgicalPeriodWeek)}</div>")
        combinedText.append("<h2>${label("office.invitatory")}</h2>")

        val isSundayOrSolemnityOrFeast = date.dayOfWeek == DayOfWeek.SUNDAY ||
                feastType == RankKeys.SOLEMNITY ||
                feastType == RankKeys.FEAST ||
                (date.monthNumber == 10 && date.dayOfWeek == DayOfWeek.MONDAY && date.dayOfMonth >= 26)
        val rotatedPsalmName = when {
            feast?.psalm_name != null -> feast.psalm_name
            isSundayOrSolemnityOrFeast -> "Psalm 95"
            psalmsWeek == "1" -> "Psalm 95"
            psalmsWeek == "2" -> "Psalm 100"
            psalmsWeek == "3" -> "Psalm 24"
            psalmsWeek == "4" -> "Psalm 67"
            else -> periodical?.psalm_name ?: "Psalm 95"
        }
        val defaultPsalmIdx = invitatoryPsalms.indexOfFirst { it.name == rotatedPsalmName }.let { if (it >= 0) it else 0 }

        combinedText.append(
            fixedText("invitatory-opening")
        )

        val psalmChoice = fixedChoice(
            TextChoice.key(date, "invitatory", activeFeast?.feastPlace, feastName.orEmpty(), TextChoice.INVITATORY_PSALM),
            TextChoice.INVITATORY_PSALM, invitatoryPsalms.map { TextOption(it.name, "", mapOf("text" to it.text), it.name) }, defaultPsalmIdx,
            arranged(date, "invitatory", TextChoice.INVITATORY_PSALM),
        )
        appendChoiceList(combinedText, psalmChoice, label("rubric.invitatory-psalm"))

        val texts = HourTexts(
            own = mapOf("antiphon" to feast?.antiphon), day = mapOf("antiphon" to (periodical?.antiphon ?: psalter?.antiphon))
                .withTextsOfDate("Invitatory", date, ofDate?.let { mapOf("antiphon" to it.antiphon) }), paschal = paschal,
            written = mapOf("antiphon" to writtenRow?.antiphon),
        )
        val choice = textChoices("Invitatory", date, activeFeast, texts)[CommonElement.INVITATORY_ANTIPHON]
        val antiphonVariants = when {
            choice == null -> texts["antiphon"].orEmpty().split("|").map { it.trim() }.filter { it.isNotEmpty() }
            interactive -> choice.options.map { it.texts["antiphon"].orEmpty() }
            else -> listOf(choice.options[choice.selected].texts["antiphon"].orEmpty())
        }
        val defaultAntiphon = if (choice != null && interactive) choice.selected else 0

        appendChoiceList(combinedText, choice, label("rubric.antiphon"))

        val dbPsalmName = contentOf({ it.psalm_name }, { it.psalm_name }, { null })
        val dbPsalmText = contentOf({ it.psalm }, { it.psalm }, { null })

        fun renderInvitatoryPsalmBody(pInfo: PsalmInfo): String {
            val sb = StringBuilder()
            sb.append("<div class=\"centered\"><span class=\"red\">${pInfo.name}</span></div>\n")
            if (settings.isMoreDetailed) {
                sb.append("<div align=center><font color=red>${pInfo.summary}</font></div>")
                sb.append("<div class=aka><i>${pInfo.verset}</i> (${pInfo.versetAddress})\n</div><br/>")
            }
            sb.append("<br/>\n")
            val pText = if (dbPsalmName == pInfo.name && !dbPsalmText.isNullOrBlank()) dbPsalmText else pInfo.text
            if (antiphonVariants.isEmpty() && missingText.isNotEmpty()) {
                // No antiphon in the package: say so once instead of repeating an empty antiphon.
                val body = if (pText.length > 5) pText.substring(5) else pText
                sb.append("<div><span class=\"red\">${label("rubric.ant")}</span> $missingText<br/><br/></div>")
                sb.append(body.replace("[ANT]", ""))
            } else if (antiphonVariants.size <= 1) {
                var antiphonText = antiphonVariants.firstOrNull() ?: ""
                val firstAntiphon = "<div><span class=\"red\">${label("rubric.ant")}</span> $antiphonText<br/><br/></div>"
                if (antiphonText.endsWith("<span class=\"red\">†</span>")) {
                    antiphonText = antiphonText.dropLast("<span class=\"red\">†</span>".length)
                }
                val nextAntiphons = "<div><span class=\"red\">${label("rubric.ant")}</span> $antiphonText<br/><br/></div>"
                var text = firstAntiphon + if (pText.length > 5) pText.substring(5) else pText
                text = text.replace("[ANT]", nextAntiphons)
                sb.append(text)
            } else {
                for ((idx, ant) in antiphonVariants.withIndex()) {
                    var antText = ant
                    val firstAnt = "<div><span class=\"red\">${label("rubric.ant")}</span> $antText<br/><br/></div>"
                    if (antText.endsWith("<span class=\"red\">†</span>")) {
                        antText = antText.dropLast("<span class=\"red\">†</span>".length)
                    }
                    val nextAnt = "<div><span class=\"red\">${label("rubric.ant")}</span> $antText<br/><br/></div>"
                    var text = firstAnt + if (pText.length > 5) pText.substring(5) else pText
                    text = text.replace("[ANT]", nextAnt)
                    val displayStyle = if (idx == defaultAntiphon) "block" else "none"
                    sb.append("<div class=\"${choice?.cssClass(idx)}\" style=\"display:$displayStyle;\">\n$text\n</div>\n")
                }
            }
            return sb.toString()
        }

        for ((pIdx, pInfo) in invitatoryPsalms.withIndex()) {
            if (!interactive && pIdx != psalmChoice.selected) continue
            val display = if (pIdx == psalmChoice.selected) "block" else "none"
            combinedText.append("<div class=\"${psalmChoice.cssClass(pIdx)}\" style=\"display:$display;\">\n${renderInvitatoryPsalmBody(pInfo)}\n</div>\n")
        }

        appendChoiceScript(combinedText, listOfNotNull(psalmChoice, choice))
        return LiturgyResult.Success(finalizeHtml(combinedText.toString()), missingArrangements(date, "invitatory", listOfNotNull(psalmChoice, choice), texts))
    }

    fun generateOfficeOfReadings(date: LocalDate, formattedDate: String = formatDate(date), selectedFeast: FeastInfo? = null): LiturgyResult {

        if (date == getEasterDate(date.year)) {
            val combinedText = StringBuilder()
            combinedText.append("<div>$formattedDate</div>")
            combinedText.append("<div>${label(SeasonKeys.EASTER_DAY)}</div>")
            combinedText.append("<h2>${label("office.office-of-readings")}</h2>")
            combinedText.append(fixedText("easter-office-of-readings"))
            appendTeDeum(combinedText)
            combinedText.append(fixedText("easter-office-of-readings.ending"))
            return LiturgyResult.Success(finalizeHtml(combinedText.toString()))
        }

        val allFeasts = getAvailableFeastsFromSuffixedTables("OfficeOfReadings", date)

        val activeFeast = selectedFeast ?: allFeasts.firstOrNull()

        val dayInfo = calculateLiturgicalDayInfo(date, false)
        val psalmsWeek = dayInfo.psalmsWeek
        val liturgicalPeriodWeek = activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek
        val feastName = activeFeast?.feastName
        val feastType = activeFeast?.rankKey

        val psalter = queries.getOfficeOfReadingsPsalter(psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
        val periodical = queries.getOfficeOfReadingsPeriodical(liturgicalPeriodWeek, psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
            ?.with(daysAfterEpiphany(date, liturgicalPeriodWeek)?.let { queries.getOfficeOfReadingsPeriodical(SeasonKeys.AFTER_EPIPHANY, "", it.toString()).executeAsList().firstOrNull() })
        val writtenRow = if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, false, feastName, activeFeast.feastPlace, feastType == RankKeys.SOLEMNITY)
            val rows = dbFeastTypes(feastType).flatMap { queries.getOfficeOfReadingsFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null
        val feastRow = writtenRow?.withCommonTexts(SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek))
        val commemoration = isCommemoration(activeFeast, date)
        val feast = if (commemoration) namedFeria("OfficeOfReadings", date)?.let { queries.getOfficeOfReadingsFeasts(date.mmDd(), it, "").executeAsList().firstOrNull() } else feastRow
        val paschal = SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)

        val ofDate = lateAdventSunday("OfficeOfReadings", date, activeFeast) { queries.getOfficeOfReadingsFeasts(date.mmDd(), it, "").executeAsList() }

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (OfficeOfReadings_Feasts) -> String?, periodSel: (OfficeOfReadings_Periodical) -> String?, psalterSel: ((OfficeOfReadings_Psalter) -> String?)? = null): String? {
            return feast?.let(feastSel) ?: periodical?.let(periodSel) ?: (psalterSel?.let { psalter?.let(it) })
        }

        val lp = activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek
        val isLentVal = SeasonKeys.isLent(lp)
        val isSunday = date.dayOfWeek == DayOfWeek.SUNDAY

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: label(liturgicalPeriodWeek)}</div>")
        combinedText.append("<h2>${label("office.office-of-readings")}</h2>")

        appendOGodCome(combinedText, date, isEvening = false)
        val texts = HourTexts(
            own = mapOf("hymn" to feast?.hymn), day = mapOf("hymn" to (periodical?.hymn ?: psalter?.hymn))
                .withTextsOfDate("OfficeOfReadings", date, ofDate?.let { mapOf("hymn" to it.hymn) }), paschal = paschal,
            written = mapOf("hymn" to writtenRow?.hymn),
        )
        val choices = textChoices("OfficeOfReadings", date, activeFeast, texts)
        appendHymn(combinedText, texts["hymn"], choices[CommonElement.HYMN])

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        appendPsalms(combinedText) { text ->
            TextInheritance.find(text, listOf(
                { field -> psalmField(field) { n, col -> feast?.let { getPsalmColORFeast(it, n, col) } }
                    .let { ofCelebration(field, it, paschal) } },
                { field -> psalmField(field) { n, col -> periodical?.let { getPsalmColORPeriod(it, n, col) } } },
                { field -> psalmField(field) { n, col -> psalter?.let { getPsalmColORPsalter(it, n, col) } } },
            ))
        }

        combinedText.append("<div>${(ofDate?.verset ?: contentOf({ ofCelebration("verset", it.verset, paschal) }, { it.verset }, { it.verset }) ?: missingText).split("|")[0]}</div><br/>")

        fun readingText(i: Int, column: String): String? = TextInheritance.find("big_reading_${i}__$column", listOf(
            { field -> (feast ?: ofDate)?.let { ofCelebration(field, getBigReadingColFeast(it, i, field.substringAfter("__")), paschal) } },
            { field -> periodical?.let { getBigReadingColPeriod(it, i, field.substringAfter("__")) } },
        ))

        for (i in 1..3) {
            val title = readingText(i, "title")
            if (title.isNullOrBlank() && i == 3) continue
            
            combinedText.append("<div><span class=\"red\">${label("rubric.reading-$i")}</span></div><br/>")
            combinedText.append("<table style=\"width:100%\"><tr><td>${title ?: ""}</td>")
            if (settings.isMoreDetailed) {
                readingText(i, "address")?.let {
                    combinedText.append("<td align=\"right\"><font color=\"red\">$it</font></td>")
                }
            }
            combinedText.append("</tr></table><br/>\n")

            if (settings.isMoreDetailed) {
                readingText(i, "summary")?.let {
                    combinedText.append("<div align=center><font color=red>$it</font></div><br/>")
                }
            }

            val txt = readingText(i, "text")
            combinedText.append(txt?.replace("<div>", "<div class=\"aka\">") ?: missingText)
            combinedText.append("<br/>")

            if (settings.isMoreDetailed) {
                combinedText.append("<table style=\"width:100%\"><tr><td><font color=\"red\">${label("rubric.responsory")}</font></td>")
                readingText(i, "responsory_address")?.let {
                    combinedText.append("<td align=\"right\"><font color=\"red\">$it</font></td>")
                }
                combinedText.append("</tr></table><br/>\n")
            }
            combinedText.append("<div>${(readingText(i, "responsory") ?: missingText).split("|")[0]}</div><br/>")
        }

        // A commemoration: the reading of the saint with its responsory, after those of the weekday.
        val saintReading = if (commemoration) feastRow?.let { getBigReadingColFeast(it, 2, "text") } else null
        if (saintReading != null && activeFeast != null) {
            appendCommemorationTitle(combinedText, activeFeast)
            fun ofSaint(column: String) = feastRow?.let { getBigReadingColFeast(it, 2, column) }
            combinedText.append("<table style=\"width:100%\"><tr><td>${ofSaint("title") ?: ""}</td>")
            if (settings.isMoreDetailed) ofSaint("address")?.let { combinedText.append("<td align=\"right\"><font color=\"red\">$it</font></td>") }
            combinedText.append("</tr></table><br/>\n")
            if (settings.isMoreDetailed) ofSaint("summary")?.let { combinedText.append("<div align=center><font color=red>$it</font></div><br/>") }
            combinedText.append(saintReading.replace("<div>", "<div class=\"aka\">"))
            combinedText.append("<br/>")
            ofSaint("responsory")?.let {
                combinedText.append("<div>${it.split("|")[0]}</div><br/>")
            }
        }

        if ((isSunday && !isLentVal) || feastType == RankKeys.SOLEMNITY || feastType == RankKeys.FEAST) {
            appendTeDeum(combinedText)
        }

        val prayer = (if (saintReading != null) feastRow?.prayer else null)
            ?: ofDate?.prayer?.takeIf { isOfDateOnLateAdventSunday("OfficeOfReadings", "prayer", date) } ?: contentOf({ it.prayer }, { it.prayer })
        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${prayer ?: missingText}<br/><br/></div>\n")
        combinedText.append(fixedText("dismissal"))

        appendChoiceScript(combinedText, choices.values)
        return LiturgyResult.Success(finalizeHtml(combinedText.toString()), missingArrangements(date, "office-of-readings", choices.values, texts))
    }

    fun generateMorningPrayer(date: LocalDate, formattedDate: String = formatDate(date), selectedFeast: FeastInfo? = null): LiturgyResult {

        val allFeasts = getAvailableFeastsFromSuffixedTables("MorningPrayer", date)

        val activeFeast = selectedFeast ?: allFeasts.firstOrNull()

        val dayInfo = calculateLiturgicalDayInfo(date, false)
        val psalmsWeek = dayInfo.psalmsWeek
        val liturgicalPeriodWeek = activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek
        val feastName = activeFeast?.feastName
        val feastType = activeFeast?.rankKey

        val psalter = queries.getMorningPrayerPsalter(psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
        val periodical = queries.getMorningPrayerPeriodical(liturgicalPeriodWeek, psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
            ?.with(daysAfterEpiphany(date, liturgicalPeriodWeek)?.let { queries.getMorningPrayerPeriodical(SeasonKeys.AFTER_EPIPHANY, "", it.toString()).executeAsList().firstOrNull() })
        val writtenRow = if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, false, feastName, activeFeast.feastPlace, feastType == RankKeys.SOLEMNITY)
            val rows = dbFeastTypes(feastType).flatMap { queries.getMorningPrayerFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null
        val feastRow = writtenRow?.withCommonTexts(SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek))
        val commemoration = isCommemoration(activeFeast, date)
        val feast = if (commemoration) namedFeria("MorningPrayer", date)?.let { queries.getMorningPrayerFeasts(date.mmDd(), it, "").executeAsList().firstOrNull() } else feastRow
        val paschal = SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)

        val lateAdvent = if (isLateAdvent(date, isEvening = false)) {
            queries.getMorningPrayerPeriodical(SeasonKeys.LATE_ADVENT, "", date.weekday().toString()).executeAsList().firstOrNull()
        } else null
        val ofDate = lateAdventSunday("MorningPrayer", date, activeFeast) { queries.getMorningPrayerFeasts(date.mmDd(), it, "").executeAsList() }

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (MorningPrayer_Feasts) -> String?, periodSel: (MorningPrayer_Periodical) -> String?, psalterSel: (MorningPrayer_Psalter) -> String?): String? {
            return feast?.let(feastSel) ?: periodical?.let(periodSel) ?: psalter?.let(psalterSel)
        }

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: label(liturgicalPeriodWeek)}</div>")
        combinedText.append("<h2>${label("office.morning-prayer")}</h2>")

        appendOGodCome(combinedText, date, isEvening = false)
        
        val texts = HourTexts(
            own = feast?.let(::partsOf).orEmpty(), day = partsOf(periodical, psalter).withTextsOfDate("MorningPrayer", date, ofDate?.let(::partsOf)), paschal = paschal,
            written = writtenRow?.let(::partsOf).orEmpty(),
        )
        val choices = textChoices("MorningPrayer", date, activeFeast, texts)
        appendHymn(combinedText, texts["hymn"], choices[CommonElement.HYMN])

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        appendPsalms(combinedText) { text ->
            TextInheritance.find(text, listOf(
                { field -> psalmField(field) { n, col -> feast?.let { getPsalmColMFeast(it, n, col) } }
                    .let { ofCelebration(field, it, paschal) } },
                { field -> if (isOfDateOnLateAdventSunday("MorningPrayer", field, date)) psalmField(field) { n, col -> ofDate?.let { getPsalmColMFeast(it, n, col) } } else null },
                { field -> psalmField(field) { n, col -> lateAdvent?.let { getPsalmColMPeriod(it, n, col) } } },
                { field -> psalmField(field) { n, col -> periodical?.let { getPsalmColMPeriod(it, n, col) } } },
                { field -> psalmField(field) { n, col -> psalter?.let { getPsalmColMPsalter(it, n, col) } } },
            ))
        }

        appendShortReading(combinedText, texts, choices[CommonElement.SHORT_READING])
        appendCanticle(combinedText, fixedText("canticle-of-zechariah"), false,
            texts["opening_canticle_antiphon"], texts["closing_canticle_antiphon"], date, false, choices[CommonElement.CANTICLE_ANTIPHON])
        appendIntercessions(combinedText, texts, choices[CommonElement.INTERCESSIONS])

        combinedText.append(fixedText("our-father"))

        val prayer = ofDate?.prayer?.takeIf { isOfDateOnLateAdventSunday("MorningPrayer", "prayer", date) } ?: contentOf({ it.prayer }, { it.prayer }, { it.prayer })
        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${prayer ?: missingText}<br/><br/></div>\n")

        // A commemoration: the antiphon and the prayer of the saint, after the prayer of the weekday.
        if (commemoration && feastRow != null && activeFeast != null) {
            appendCommemorationTitle(combinedText, activeFeast)
            feastRow.opening_canticle_antiphon?.let {
                combinedText.append("<div><span class=\"red\">${label("rubric.ant")}</span> $it<br/><br/></div>\n")
            }
            feastRow.prayer?.let { combinedText.append("<div class=\"aka\">$it<br/><br/></div>\n") }
        }

        appendChoiceScript(combinedText, choices.values)
        return LiturgyResult.Success(finalizeHtml(combinedText.toString()), missingArrangements(date, "morning-prayer", choices.values, texts))
    }

    fun generateEveningPrayer(date: LocalDate, formattedDate: String = formatDate(date), selectedFeast: FeastInfo? = null): LiturgyResult {

        val allFeasts = getAvailableFeastsFromSuffixedTables("EveningPrayer", date)

        val activeFeast = selectedFeast ?: allFeasts.firstOrNull()

        val dayInfo = calculateLiturgicalDayInfo(date, true)
        val psalmsWeek = dayInfo.psalmsWeek
        val liturgicalPeriodWeek = activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek
        val feastName = activeFeast?.feastName
        val feastType = activeFeast?.rankKey

        val psalter = queries.getEveningPrayerPsalter(psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
        val periodical = queries.getEveningPrayerPeriodical(liturgicalPeriodWeek, psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
            ?.with(daysAfterEpiphany(date, liturgicalPeriodWeek)?.let { queries.getEveningPrayerPeriodical(SeasonKeys.AFTER_EPIPHANY, "", it.toString()).executeAsList().firstOrNull() })
        val writtenRow = if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, true, feastName, activeFeast.feastPlace, feastType == RankKeys.SOLEMNITY)
            val rows = dbFeastTypes(feastType).flatMap { queries.getEveningPrayerFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null
        val feastRow = writtenRow?.withCommonTexts(SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek))
        val commemoration = isCommemoration(activeFeast, date)
        val feast = if (commemoration) namedFeria("EveningPrayer", date)?.let { queries.getEveningPrayerFeasts(date.mmDd(), it, "").executeAsList().firstOrNull() } else feastRow
        val paschal = SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)

        val lateAdvent = if (isLateAdvent(date, isEvening = true)) {
            queries.getEveningPrayerPeriodical(SeasonKeys.LATE_ADVENT, "", date.weekday().toString()).executeAsList().firstOrNull()
        } else null
        val ofDate = lateAdventSunday("EveningPrayer", date, activeFeast) { queries.getEveningPrayerFeasts(date.mmDd(), it, "").executeAsList() }

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (EveningPrayer_Feasts) -> String?, periodSel: (EveningPrayer_Periodical) -> String?, psalterSel: (EveningPrayer_Psalter) -> String?): String? {
            return feast?.let(feastSel) ?: periodical?.let(periodSel) ?: psalter?.let(psalterSel)
        }

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: periodLabel(liturgicalPeriodWeek, "EveningPrayer", date)}</div>")
        combinedText.append("<h2>${label("office.evening-prayer")}</h2>")
        appendTriduumRubric(combinedText, "evening-prayer", date)

        appendOGodCome(combinedText, date, isEvening = true)
        
        val texts = HourTexts(
            own = feast?.let(::partsOf).orEmpty(), day = partsOf(periodical, psalter).withTextsOfDate("EveningPrayer", date, ofDate?.let(::partsOf)), paschal = paschal,
            written = writtenRow?.let(::partsOf).orEmpty(),
        )
        val choices = textChoices("EveningPrayer", date, activeFeast, texts)
        appendHymn(combinedText, texts["hymn"], choices[CommonElement.HYMN])

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        appendPsalms(combinedText) { text ->
            TextInheritance.find(text, listOf(
                { field -> psalmField(field) { n, col -> feast?.let { getPsalmColEFeast(it, n, col) } }
                    .let { ofCelebration(field, it, paschal) } },
                { field -> psalmField(field) { n, col -> lateAdvent?.let { getPsalmColEPeriod(it, n, col) } } },
                { field -> psalmField(field) { n, col -> periodical?.let { getPsalmColEPeriod(it, n, col) } } },
                { field -> psalmField(field) { n, col -> psalter?.let { getPsalmColEPsalter(it, n, col) } } },
            ))
        }

        appendShortReading(combinedText, texts, choices[CommonElement.SHORT_READING])
        appendCanticle(combinedText, fixedText("canticle-of-mary"), true,
            texts["opening_canticle_antiphon"], texts["closing_canticle_antiphon"], date, false, choices[CommonElement.CANTICLE_ANTIPHON])
        appendIntercessions(combinedText, texts, choices[CommonElement.INTERCESSIONS])

        combinedText.append(fixedText("our-father"))

        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${contentOf({ it.prayer }, { it.prayer }, { it.prayer }) ?: missingText}<br/><br/></div>\n")

        // A commemoration: the antiphon and the prayer of the saint, after the prayer of the weekday.
        if (commemoration && feastRow != null && activeFeast != null) {
            appendCommemorationTitle(combinedText, activeFeast)
            feastRow.opening_canticle_antiphon?.let {
                combinedText.append("<div><span class=\"red\">${label("rubric.ant")}</span> $it<br/><br/></div>\n")
            }
            feastRow.prayer?.let { combinedText.append("<div class=\"aka\">$it<br/><br/></div>\n") }
        }

        appendChoiceScript(combinedText, choices.values)
        return LiturgyResult.Success(finalizeHtml(combinedText.toString()), missingArrangements(date, "evening-prayer", choices.values, texts))
    }

    fun generateNightPrayer(date: LocalDate, formattedDate: String = formatDate(date), selectedFeast: FeastInfo? = null): LiturgyResult {

        val allFeasts = getAvailableFeastsFromSuffixedTables("NightPrayer", date)

        val activeFeast = selectedFeast ?: allFeasts.firstOrNull()

        val dayInfo = calculateLiturgicalDayInfo(date, true)
        val psalmsWeek = dayInfo.psalmsWeek
        val liturgicalPeriodWeek = activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek
        val feastName = activeFeast?.feastName
        val feastType = activeFeast?.rankKey

        val isSolemnity = feastType == RankKeys.SOLEMNITY
        val isEveOfSolemnity = if (isSolemnity && feastName != null) {
            val tomorrow = date.plusDays(1)
            val tomorrowDbDate = resolveFeastDbDate(tomorrow, false, feastName, activeFeast.feastPlace, feastType == RankKeys.SOLEMNITY)
            queries.getMorningPrayerFeastsByDate(tomorrowDbDate).executeAsList().any {
                it.feast_name == feastName && it.feast_type?.contains(RankKeys.SOLEMNITY) == true && matchPlace(it.feast_place, activeFeast.feastPlace)
            }
        } else false

        val weekdayStr = when {
            isSolemnity && !isEveOfSolemnity -> "0"
            date.dayOfWeek == DayOfWeek.SATURDAY || isEveOfSolemnity -> "6"
            hasRule(FeastRules.COMPLINE_AS_SATURDAY, feastName) -> "6"
            isSolemnity -> "0"
            else -> date.weekday().toString()
        }

        val psalter = queries.getNightPrayerPsalter(psalmsWeek, weekdayStr).executeAsList().firstOrNull()
        var periodical = queries.getNightPrayerPeriodical(liturgicalPeriodWeek, psalmsWeek, weekdayStr).executeAsList().firstOrNull()
        if (periodical == null && (isSolemnity || date.dayOfWeek == DayOfWeek.SATURDAY)) {
            val sundayPeriod = SeasonKeys.sundayOfWeek(liturgicalPeriodWeek)
            periodical = queries.getNightPrayerPeriodical(sundayPeriod, psalmsWeek, weekdayStr).executeAsList().firstOrNull()
                ?: queries.getNightPrayerPeriodical(SeasonKeys.ORDINARY_SUNDAY_3, "3", weekdayStr).executeAsList().firstOrNull()
        }
        val feast = if (isCommemoration(activeFeast, date)) {
            namedFeria("NightPrayer", date)?.let { queries.getNightPrayerFeasts(date.mmDd(), it, "").executeAsList().firstOrNull() }
        } else if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, true, feastName, activeFeast.feastPlace, feastType == RankKeys.SOLEMNITY)
            val rows = dbFeastTypes(feastType).flatMap { queries.getNightPrayerFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null

        val ofDate = lateAdventSunday("NightPrayer", date, activeFeast) { queries.getNightPrayerFeasts(date.mmDd(), it, "").executeAsList() }

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (NightPrayer_Feasts) -> String?, periodSel: (NightPrayer_Periodical) -> String?, psalterSel: (NightPrayer_Psalter) -> String?): String? {
            return feast?.let(feastSel) ?: periodical?.let(periodSel) ?: psalter?.let(psalterSel)
        }

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: periodLabel(liturgicalPeriodWeek, "NightPrayer", date)}</div>")
        combinedText.append("<h2>${label("office.night-prayer")}</h2>")
        appendTriduumRubric(combinedText, "night-prayer", date)

        appendOGodCome(combinedText, date, isEvening = true)
        
        val choices = mutableListOf<TextChoice>()
        val hymn = HourTexts(
            own = mapOf("hymn" to feast?.hymn),
            day = mapOf("hymn" to (periodical?.hymn ?: psalter?.hymn)).withTextsOfDate("NightPrayer", date, ofDate?.let { mapOf("hymn" to it.hymn) }),
        )
        appendHymn(combinedText, hymn["hymn"], variantChoice("night-prayer", CommonElement.HYMN, date, activeFeast, hymn)?.also { choices += it })

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        val ofSeason: TextSource = { field -> psalmField(field) { n, col -> periodical?.let { getPsalmColNPeriod(it, n, col) } } }
        val ofFeast: TextSource = { field -> psalmField(field) { n, col -> feast?.let { getPsalmColNFeast(it, n, col) } } }
        val ofFeastInSeason = if (SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)) withAlleluiaOfSeason(ofFeast, ofSeason) else ofFeast
        appendPsalms(combinedText) { text ->
            TextInheritance.find(text, listOf(
                ofFeastInSeason,
                ofSeason,
                { field -> psalmField(field) { n, col -> psalter?.let { getPsalmColNPsalter(it, n, col) } } },
            ))
        }

        combinedText.append("<table style=\"width:100%\"><tr>\n<td><span class=\"red\">${label("rubric.short-reading")}</span></td>\n")
        if (settings.isMoreDetailed) {
            TextInheritance.find("reading_address", listOf(
                { if (it == "reading") feast?.reading else feast?.reading_address },
                { if (it == "reading") periodical?.reading else periodical?.reading_address },
                { if (it == "reading") psalter?.reading else psalter?.reading_address },
            ))?.let {
                combinedText.append("<td align=\"right\"><font color=\"red\">$it</font></td>\n")
            }
        }
        combinedText.append("</tr></table><br/>\n")
        combinedText.append("<div class=\"aka\">${contentOf({ it.reading }, { it.reading }, { it.reading }) ?: missingText}<br/><br/></div>\n")

        combinedText.append("<div><span class=\"red\">${label("rubric.short-responsory")}</span><br/><br/></div>\n")
        combinedText.append("<div>${seasonalFixedText("compline-responsory", date)}<br/><br/></div>\n")

        combinedText.append(seasonalFixedText("canticle-of-simeon", date))

        val solemnityPrayer = if (isSolemnity && date.dayOfWeek != DayOfWeek.SUNDAY && !(isEveOfSolemnity && date.dayOfWeek == DayOfWeek.SATURDAY)) fixedText("compline-solemnity-prayer") else null
        val prayerText = feast?.prayer?.takeIf { it.isNotBlank() } ?: solemnityPrayer ?: contentOf({ it.prayer }, { it.prayer }, { it.prayer })
        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${prayerText ?: missingText}<br/><br/></div>\n")
        
        combinedText.append(fixedText("compline-blessing"))
        
        appendMarianAnthem(combinedText, date, choices)
        appendChoiceScript(combinedText, choices)

        return LiturgyResult.Success(finalizeHtml(combinedText.toString()), missingArrangements(date, "night-prayer", choices, hymn))
    }

    fun generateMinorOffice(date: LocalDate, formattedDate: String = formatDate(date), officeName: String, selectedFeast: FeastInfo? = null): LiturgyResult {
        if (officeName !in listOf("Terce", "Sext", "None")) {
            return LiturgyResult.Error("Invalid office name")
        }
        
        val allFeasts = getAvailableFeastsFromSuffixedTables(officeName, date)

        val activeFeast = selectedFeast ?: allFeasts.firstOrNull()

        val dayInfo = calculateLiturgicalDayInfo(date, false)
        val psalmsWeek = dayInfo.psalmsWeek
        val liturgicalPeriodWeek = activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek
        val feastName = activeFeast?.feastName
        val feastType = activeFeast?.rankKey

        val psalter = when(officeName) {
            "Terce" -> queries.getTercePsalter(psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
            "Sext" -> queries.getSextPsalter(psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
            "None" -> queries.getNonePsalter(psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
            else -> null
        }
        fun ofSeason(season: String, week: String, weekday: String): Any? = when (officeName) {
            "Terce" -> queries.getTercePeriodical(season, week, weekday).executeAsList().firstOrNull()
            "Sext" -> queries.getSextPeriodical(season, week, weekday).executeAsList().firstOrNull()
            "None" -> queries.getNonePeriodical(season, week, weekday).executeAsList().firstOrNull()
            else -> null
        }
        val periodical = ofSeason(liturgicalPeriodWeek, psalmsWeek, date.weekday().toString())
        val afterEpiphany = daysAfterEpiphany(date, liturgicalPeriodWeek)?.let { ofSeason(SeasonKeys.AFTER_EPIPHANY, "", it.toString()) }
        fun writtenUnderDate(name: String): List<Any> = when (officeName) {
            "Terce" -> queries.getTerceFeasts(date.mmDd(), name, "").executeAsList()
            "Sext" -> queries.getSextFeasts(date.mmDd(), name, "").executeAsList()
            else -> queries.getNoneFeasts(date.mmDd(), name, "").executeAsList()
        }
        val feast = if (isCommemoration(activeFeast, date)) {
            namedFeria(officeName, date)?.let(::writtenUnderDate)?.firstOrNull()
        } else if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, false, feastName, activeFeast.feastPlace, feastType == RankKeys.SOLEMNITY)
            when(officeName) {
                "Terce" -> selectFeastRow(dbFeastTypes(feastType).flatMap { queries.getTerceFeasts(feastDbDate, feastName, it).executeAsList() }, activeFeast.feastPlace) { it.feast_place }
                "Sext" -> selectFeastRow(dbFeastTypes(feastType).flatMap { queries.getSextFeasts(feastDbDate, feastName, it).executeAsList() }, activeFeast.feastPlace) { it.feast_place }
                "None" -> selectFeastRow(dbFeastTypes(feastType).flatMap { queries.getNoneFeasts(feastDbDate, feastName, it).executeAsList() }, activeFeast.feastPlace) { it.feast_place }
                else -> null
            }
        } else null

        val ofDate = lateAdventSunday(officeName, date, activeFeast, ::writtenUnderDate)

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        val isSolemnity = feastType == RankKeys.SOLEMNITY
        val useSundayWeek1Psalms = isSolemnity && (date.dayOfWeek == DayOfWeek.SUNDAY || hasRule(FeastRules.MINOR_HOURS_SUNDAY_PSALMS, feastName, resolveFeastDbDate(date, false, feastName, activeFeast?.feastPlace, isSolemnity = true)))
        val useComplementaryPsalms = isSolemnity && !useSundayWeek1Psalms

        val sundayWeek1Periodical = if (useSundayWeek1Psalms) {
            when (officeName) {
                "Terce" -> queries.getTercePeriodical(SeasonKeys.ORDINARY_SUNDAY_3, "3", "0").executeAsList().firstOrNull()
                "Sext" -> queries.getSextPeriodical(SeasonKeys.ORDINARY_SUNDAY_3, "3", "0").executeAsList().firstOrNull()
                "None" -> queries.getNonePeriodical(SeasonKeys.ORDINARY_SUNDAY_3, "3", "0").executeAsList().firstOrNull()
                else -> null
            }
        } else null

        fun getComplementaryPsalmInfo(i: Int): PsalmInfo? {
            if (!useComplementaryPsalms) return null
            val defaultName = when (officeName) {
                "Terce" -> when (i) {
                    1 -> "Psalm 120"
                    2 -> "Psalm 121"
                    3 -> findRule(FeastRules.TERCE_PSALM_3, feastName)?.arg ?: "Psalm 122"
                    else -> null
                }
                "Sext" -> when (i) {
                    1 -> "Psalm 123"
                    2 -> "Psalm 124"
                    3 -> "Psalm 125"
                    else -> null
                }
                "None" -> when (i) {
                    1 -> "Psalm 126"
                    2 -> "Psalm 127"
                    3 -> "Psalm 128"
                    else -> null
                }
                else -> null
            } ?: return null
            return complementaryPsalms[defaultName]
        }

        val ofFeast: TextSource = { field -> feast?.let { ofCelebration(field, getMinorFeastCol(it, field), SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)) } }
        // The daytime psalms may stand in the seasons or only in the four-week psalter.
        val ofDay = listOf<TextSource>(
            { field -> ofDate?.takeIf { isOfDateOnLateAdventSunday(officeName, field, date) }?.let { getMinorFeastCol(it, field) } },
            { field -> afterEpiphany?.let { getMinorPeriodCol(it, field) } },
            { field -> periodical?.let { getMinorPeriodCol(it, field) } },
            { field -> psalter?.let { getMinorPsalterCol(it, field) } },
        )
        fun textOf(field: String): String? = TextInheritance.find(field, listOf(ofFeast) + ofDay)

        fun psalmText(field: String): String? {
            val complementary = field.substringAfter("psalm_").substringBefore("__").toIntOrNull()?.let(::getComplementaryPsalmInfo)
            val below = when {
                field.endsWith("antiphon") -> ofDay
                sundayWeek1Periodical != null -> listOf<TextSource>({ getMinorPeriodCol(sundayWeek1Periodical, it) })
                complementary != null -> listOf<TextSource>({ psalmInfoCol(complementary, it.substringAfter("__")) })
                else -> ofDay
            }
            return TextInheritance.find(field, listOf(ofFeast) + below)
        }

        val title = when(officeName) {
            "Terce" -> label("office.terce")
            "Sext" -> label("office.sext")
            "None" -> label("office.none")
            else -> ""
        }

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: label(liturgicalPeriodWeek)}</div>")
        combinedText.append("<h2>$title</h2>")

        appendOGodCome(combinedText, date, isEvening = false)
        
        val hymn = HourTexts(
            own = mapOf("hymn" to feast?.let { getMinorFeastCol(it, "hymn") }),
            day = mapOf("hymn" to TextInheritance.find("hymn", ofDay)),
        )
        val hymnChoice = variantChoice(officeName.lowercase(), CommonElement.HYMN, date, activeFeast, hymn)
        appendHymn(combinedText, hymn["hymn"], hymnChoice)

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        appendPsalms(combinedText, ::psalmText)

        combinedText.append("<table style=\"width:100%\"><tr>\n<td><span class=\"red\">${label("rubric.short-reading")}</span></td>\n")
        if (settings.isMoreDetailed) {
            textOf("reading_address")?.let {
                combinedText.append("<td align=\"right\"><font color=\"red\">$it</font></td>\n")
            }
        }
        combinedText.append("</tr></table><br/>\n")
        combinedText.append("<div class=\"aka\">${textOf("reading") ?: missingText}<br/><br/></div>\n")

        combinedText.append("<div>${(textOf("verset") ?: missingText).split("|")[0]}</div><br/>")

        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${textOf("prayer") ?: missingText}<br/><br/></div>\n")
        combinedText.append(fixedText("dismissal"))
        appendChoiceScript(combinedText, listOfNotNull(hymnChoice))

        return LiturgyResult.Success(finalizeHtml(combinedText.toString()), missingArrangements(date, officeName.lowercase(), listOfNotNull(hymnChoice), hymn))
    }

    private data class FeastRowCols(
        val liturgicalPeriodWeek: String,
        val feastPlace: String?,
        val feastName: String?,
        val feastNameSuffix: String?,
        val feastType: String?
    )

    private data class FeastHeaderRow(
        val date: String?,
        val feastPlace: String?,
        val feastName: String?,
        val feastNameSuffix: String?,
        val feastType: String?
    )

    private fun queryFeastHeaderRowsByDate(officeName: String, mmDd: String): List<FeastHeaderRow> {
        return when (officeName) {
            "Invitatory" -> queries.getInvitatoryFeastsByDate(mmDd).executeAsList().map { FeastHeaderRow(it.date, it.feast_place, it.feast_name, it.feast_name_suffix, it.feast_type) }
            "MorningPrayer" -> queries.getMorningPrayerFeastsByDate(mmDd).executeAsList().map { FeastHeaderRow(it.date, it.feast_place, it.feast_name, it.feast_name_suffix, it.feast_type) }
            "EveningPrayer" -> queries.getEveningPrayerFeastsByDate(mmDd).executeAsList().map { FeastHeaderRow(it.date, it.feast_place, it.feast_name, it.feast_name_suffix, it.feast_type) }
            "OfficeOfReadings" -> queries.getOfficeOfReadingsFeastsByDate(mmDd).executeAsList().map { FeastHeaderRow(it.date, it.feast_place, it.feast_name, it.feast_name_suffix, it.feast_type) }
            "NightPrayer" -> queries.getNightPrayerFeastsByDate(mmDd).executeAsList().map { FeastHeaderRow(it.date, it.feast_place, it.feast_name, it.feast_name_suffix, it.feast_type) }
            "Terce" -> queries.getTerceFeastsByDate(mmDd).executeAsList().map { FeastHeaderRow(it.date, it.feast_place, it.feast_name, it.feast_name_suffix, it.feast_type) }
            "Sext" -> queries.getSextFeastsByDate(mmDd).executeAsList().map { FeastHeaderRow(it.date, it.feast_place, it.feast_name, it.feast_name_suffix, it.feast_type) }
            "None" -> queries.getNoneFeastsByDate(mmDd).executeAsList().map { FeastHeaderRow(it.date, it.feast_place, it.feast_name, it.feast_name_suffix, it.feast_type) }
            else -> emptyList()
        }
    }

    fun getAvailableFeastsFromSuffixedTables(officeName: String, date: LocalDate): List<FeastInfo> {
        val mmDd = "${date.monthNumber.toString().padStart(2, '0')}-${date.dayOfMonth.toString().padStart(2, '0')}"
        val isEvening = officeName == "EveningPrayer" || officeName == "NightPrayer"
        val isSunday = date.dayOfWeek == DayOfWeek.SUNDAY
        val isSaturday = date.dayOfWeek == DayOfWeek.SATURDAY
        val isSundayOffice = isSunday || (isSaturday && isEvening)
        val isLastSundayOfOctober = date.monthNumber == 10 && isSunday && date.dayOfMonth in 25..31
        val isLastSaturdayEveningOfOctober = date.monthNumber == 10 && isSaturday && isEvening && date.dayOfMonth in 24..30
        val isLastSundayCelebration = isLastSundayOfOctober || isLastSaturdayEveningOfOctober

        val dayInfo = calculateLiturgicalDayInfo(date, isEvening)
        val liturgicalPeriodWeek = dayInfo.liturgicalPeriodWeek

        val fRows = queryFeastHeaderRowsByDate(officeName, mmDd).toMutableList()
        if (isLastSundayCelebration) {
            val canonicalMoveableDate = if (isLastSaturdayEveningOfOctober) "10-24" else "10-25"
            if (mmDd != canonicalMoveableDate) {
                val moveableRows = queryFeastHeaderRowsByDate(officeName, canonicalMoveableDate).filter { row ->
                    hasRule(FeastRules.LAST_SUNDAY_OF_OCTOBER, row.feastName)
                }
                fRows.addAll(moveableRows)
            }
        }

        // Celebrations kept on this date only in some years, e.g. Immaculate Conception on Dec 9 only when Dec 8 is Sunday,
        // Holy Family on Dec 30 only when Dec 25 is Sunday (no Sunday in Christmas Octave)
        fRows.removeAll { row -> row.date == mmDd && !isActiveInYear(row, date) }

        // Moveable celebrations: offered on their day of the year, not on the date of their rows.
        fRows.removeAll { row ->
            moveableRules.any { r ->
                r.date == row.date && r.feast_name == row.feastName &&
                    (r.feast_place == null || r.feast_place == (row.feastPlace ?: ""))
            }
        }
        // Kept by everyone here they come first, so that they are the default among celebrations of the same rank.
        val (moveableHere, moveableElsewhere) = moveableRulesOn(date).flatMap { rule ->
            queryFeastHeaderRowsByDate(officeName, rule.date!!).filter { row ->
                row.feastName == rule.feast_name && (rule.feast_place == null || rule.feast_place == (row.feastPlace ?: ""))
            }
        }.partition { row ->
            row.feastPlace.orEmpty().split("|").any { place ->
                filterFeast(feastInfo(0, liturgicalPeriodWeek, place, row.feastName, null, row.feastType))?.isGeneral == true
            }
        }
        fRows.addAll(0, moveableHere)
        fRows.addAll(moveableElsewhere)

        // Solemnities that give way to a day of higher rank: offered on the day they are transferred to.
        fRows.removeAll { row -> row.date == mmDd && isMovedFrom(date, isEvening, row) }
        val (transferredHere, transferredElsewhere) = transfersOn(date, isEvening).flatMap { (transfer, rowDate) ->
            queryFeastHeaderRowsByDate(officeName, rowDate).filter { it.feastName == transfer.row.feastName }.mapNotNull(::onlySolemnity)
        }.distinct().partition(::isKeptByEveryone)
        fRows.addAll(0, transferredHere)
        fRows.addAll(transferredElsewhere)

        val defaultFeastPlace = if (isLastSundayCelebration) {
            packInfo(PackInfoKeys.LAST_SUNDAY_OF_OCTOBER_FERIA_PLACE)
        } else null

        val isLateAdventOrChristmasOctave = date.monthNumber == 12 && (date.dayOfMonth in 17..24 || date.dayOfMonth in 29..31)
        val isLentWeekday = SeasonKeys.isLent(calculateLiturgicalPeriodWeek(date, false))
        val hasNamedDecemberFeria = !isSundayOffice && isLateAdventOrChristmasOctave && fRows.any { row ->
            hasRule(FeastRules.REPLACES_FERIA, row.feastName)
        }

        val candidates = mutableListOf<FeastInfo>()
        if (!hasNamedDecemberFeria) {
            val replacement = feastRules[FeastRules.REPLACES_DEFAULT_OPTION_IN_YEARS]
                ?.firstOrNull { it.date == mmDd && inRuleYears(it, date.year) }
            if (replacement != null) {
                candidates.add(
                    feastInfo(
                        pos = 0,
                        periodKey = liturgicalPeriodWeek,
                        place = replacement.feast_place,
                        name = replacement.feast_name,
                        suffix = replacement.feast_name_suffix,
                        rankKey = replacement.feast_type,
                        isGeneral = true
                    )
                )
            } else {
                candidates.add(
                    feastInfo(
                        pos = 0,
                        periodKey = liturgicalPeriodWeek,
                        place = defaultFeastPlace,
                        name = null,
                        suffix = null,
                        rankKey = null,
                        isGeneral = true,
                        periodLabel = periodLabel(liturgicalPeriodWeek, officeName, date),
                    )
                )
            }
        }

        var pos = 1
        for (row in fRows) {
            val fn = row.feastName ?: ""
            val ft = row.feastType ?: ""

            // 0. Celebrations the package skips in particular years
            if (inRuleYears(findRule(FeastRules.SKIP_IN_YEARS, fn, row.date, row.feastPlace), date.year)) continue

            // 1. Moveable solemnities tied to the last Sunday of October
            if (hasRule(FeastRules.LAST_SUNDAY_OF_OCTOBER, fn)) {
                if (!isLastSundayCelebration || date.monthNumber != 10) continue
            }

            // 2. Our Lady on Saturday: only in the daytime of Saturdays in Ordinary Time (GILH 240)
            if (hasRule(FeastRules.SATURDAY_MEMORIAL, fn) && ft.contains(RankKeys.OPTIONAL_MEMORIAL)) {
                if (!isSaturday || isEvening || !SeasonKeys.isOrdinary(liturgicalPeriodWeek)) continue
            }

            // 3. Sunday precedence: Sunday office suppresses any celebration lower than Solemnity
            if (isSundayOffice && !ft.contains(RankKeys.SOLEMNITY)) {
                continue
            }

            // 4. Privileged liturgical days impede even Solemnities
            if (isPrivilegedDayImpedingSolemnity(date, isEvening) && !hasRule(FeastRules.NOT_IMPEDED, fn)) {
                continue
            }

            // 5. On the weekdays of Lent, 17-24 December and in the octave of Christmas a memorial is only commemorated
            // (see isCommemoration), also when the row gives a rank for each of several places
            val effectiveFeastType = if (!isSundayOffice && (isLateAdventOrChristmasOctave || isLentWeekday)) {
                row.feastType?.split("|")?.joinToString("|") { if (it in RankKeys.memorials) RankKeys.ADDITIONAL_MEMORIAL else it }
            } else {
                row.feastType
            }

            val parsed = parseFeasts(
                liturgicalPeriodWeek,
                row.feastPlace,
                row.feastName,
                row.feastNameSuffix,
                effectiveFeastType,
                pos++
            )
            candidates.addAll(parsed)
        }

        // A local obligatory memorial elsewhere celebrated as a feria: offer the feria for that place, unless the feria is
        // offered anyway.
        val feriaIsOffered = isOnlyCommemorated(date) || isPrivilegedDayImpedingSolemnity(date, isEvening)
        val feriaOptionPlace = if (isSundayOffice || feriaIsOffered) null else fRows.firstNotNullOfOrNull { row ->
            if ((row.feastType ?: "").startsWith(RankKeys.OBLIGATORY_MEMORIAL))
                findRule(FeastRules.ADDS_FERIA_OPTION, row.feastName, row.date, row.feastPlace)?.arg
            else null
        }
        if (feriaOptionPlace != null) {
            candidates.add(
                feastInfo(
                    pos = pos++,
                    periodKey = liturgicalPeriodWeek,
                    place = feriaOptionPlace,
                    name = null,
                    suffix = null,
                    rankKey = null,
                    isGeneral = false
                )
            )
        }

        val todayFeasts = if (isEvening) getAvailableFeastsFromSuffixedTables("MorningPrayer", date) else emptyList()
        fun isOfToday(candidate: FeastInfo) = candidate.feastName != null && todayFeasts.any { it.matches(candidate) }

        val kept = withoutRepeated(candidates.mapNotNull { filterFeast(it) }, ::isOfToday)
        // Where a celebration of this list is not kept on this day, the office is what it would be without it.
        val elsewhere = fRows.firstNotNullOfOrNull { row ->
            findRule(FeastRules.WEEKDAY_ELSEWHERE, row.feastName, row.date, row.feastPlace)?.arg?.let { row.feastName to it }
        }
        val others = elsewhere?.let { (name, place) ->
            filterHighestRank(kept.filter { it.isGeneral && it.feastName != name })
                .filter { other -> !isOfToday(other) && kept.none { it.feastPlace == place && it.feastName == other.feastName } }
                .mapNotNull { filterFeast(it.copy(feastPlace = place))?.copy(isGeneral = false) }
        }.orEmpty()
        val filteredCandidates = withOptionalImmaculateHeart(kept + others, date)
        if (!isEvening) {
            return withDefaultFirst(filterHighestRank(filteredCandidates))
        }

        // First Vespers of a solemnity kept by everyone here outrank those of any lower celebration of today. Next to a solemnity
        // kept only in some places, a celebration of today stays on the list. A weekday (no rank) stays too: it is offered for
        // places that keep the solemnity on another day.
        val isKeptOnlyByOthers = { feast: FeastInfo ->
            feast.feastName == elsewhere?.first && selectedGroupId(dioceses, settings.diocese) != PlaceGroupIds.ALL &&
                filterFeast(feast.copy(feastPlace = elsewhere?.second)) != null
        }
        val isEveOfSolemnity = filteredCandidates.any {
            it.isGeneral && it.rankKey == RankKeys.SOLEMNITY && !isOfToday(it) && !isKeptOnlyByOthers(it)
        }
        val offered = filteredCandidates.filterNot {
            isEveOfSolemnity && !it.rankKey.isNullOrEmpty() && it.rankKey != RankKeys.SOLEMNITY && isOfToday(it)
        }
        val allowedIds = filterHighestRank(offered).mapTo(mutableSetOf()) { it.id }
        offered.filter { isOfToday(it) }.mapTo(allowedIds) { it.id }

        return withDefaultFirst(offered.filter { it.id in allowedIds })
    }

    /**
     * When the Immaculate Heart of Mary falls on the day of another obligatory memorial, both are optional that year (Notification of
     * the Congregation for Divine Worship, 1998). The Immaculate Heart comes first, before the weekday, so that it is the
     * default. A memorial that is obligatory only in some places does not change the Immaculate Heart for the others.
     */
    private fun withOptionalImmaculateHeart(feasts: List<FeastInfo>, date: LocalDate): List<FeastInfo> {
        val names = moveableRulesOn(date)
            .filter { it.rule == FeastRules.EASTER_OFFSET && it.arg?.trim()?.toIntOrNull() == IMMACULATE_HEART_EASTER_OFFSET }
            .map { it.feast_name }
        val (hearts, others) = feasts.filter { it.rankKey == RankKeys.OBLIGATORY_MEMORIAL }.partition { it.feastName in names }
        if (hearts.none { it.isGeneral } || others.isEmpty()) return feasts

        val isOptionalHere = others.any { it.isGeneral }
        val changed = feasts.map {
            if (it !in others && !(isOptionalHere && it in hearts)) it
            else it.copy(rankKey = RankKeys.OPTIONAL_MEMORIAL, feastType = label(RankKeys.OPTIONAL_MEMORIAL))
        }
        // Where the other memorial is optional anyway, it is already on the list with that rank.
        val once = changed.filterIndexed { i, feast ->
            !feast.isGeneral || others.none { it.feastName == feast.feastName } ||
                changed.take(i).none { it.isGeneral && it.feastName == feast.feastName && it.rankKey == feast.rankKey }
        }
        val (first, rest) = once.partition { it.isGeneral && it.feastName in names && it.rankKey == RankKeys.OPTIONAL_MEMORIAL }
        return first + rest
    }

    /** The first celebration of a list is the default one: the first that is kept everywhere here, not only in a town or an order. */
    private fun withDefaultFirst(feasts: List<FeastInfo>): List<FeastInfo> {
        val default = feasts.indexOfFirst { it.isGeneral }
        return if (default <= 0) feasts else listOf(feasts[default]) + feasts.filterIndexed { i, _ -> i != default }
    }

    fun getDaytimeFeasts(date: LocalDate): List<FeastInfo> {
        return getAvailableFeastsFromSuffixedTables("MorningPrayer", date)
    }

    fun getEveningExtraFeasts(date: LocalDate): List<FeastInfo> {
        val eveningFeasts = getAvailableFeastsFromSuffixedTables("EveningPrayer", date)
        val todayDaytimeFeasts = getDaytimeFeasts(date)
        return eveningFeasts.filter { ef ->
            todayDaytimeFeasts.none { tf -> tf.matches(ef) }
        }
    }

    fun resolveOfficeFeast(officeName: String, date: LocalDate): FeastResolution {
        val todayChoiceId = settings.getSelectedFeastId(date)
        val tomorrowDate = date.plusDays(1)
        val tomorrowChoiceId = settings.getSelectedFeastId(tomorrowDate)

        val isEveningOffice = officeName == "EveningPrayer" || officeName == "NightPrayer"

        if (!isEveningOffice) {
            val todayFeasts = getAvailableFeastsFromSuffixedTables(officeName, date)
            if (todayFeasts.isEmpty()) {
                return FeastResolution.Direct(null)
            }
            val matched = if (todayChoiceId != null) {
                todayFeasts.firstOrNull { it.id == todayChoiceId }
                    ?: todayFeasts.firstOrNull { it.matches(getDaytimeFeasts(date).firstOrNull { df -> df.id == todayChoiceId } ?: it) }
            } else null
            return FeastResolution.Direct(matched ?: todayFeasts.first())
        }

        // Evening office: EveningPrayer or NightPrayer
        val eveningFeasts = getAvailableFeastsFromSuffixedTables(officeName, date)
        if (eveningFeasts.isEmpty()) {
            return FeastResolution.Direct(null)
        }
        if (eveningFeasts.size == 1) {
            return FeastResolution.Direct(eveningFeasts.first())
        }

        val todayDaytimeFeasts = getAvailableFeastsFromSuffixedTables("MorningPrayer", date)

        // Extra feasts in evening coming from tomorrow (not present in today's daytime)
        val tomorrowExtraFeasts = eveningFeasts.filter { ef ->
            todayDaytimeFeasts.none { tf -> tf.matches(ef) }
        }

        if (tomorrowExtraFeasts.isEmpty()) {
            // Normal evening office with same options as daytime
            val matched = if (todayChoiceId != null) {
                val todayChosenFeast = todayDaytimeFeasts.firstOrNull { it.id == todayChoiceId }
                eveningFeasts.firstOrNull { it.id == todayChoiceId }
                    ?: eveningFeasts.firstOrNull { todayChosenFeast != null && it.matches(todayChosenFeast) }
            } else null
            return FeastResolution.Direct(matched ?: eveningFeasts.first())
        }

        // Tomorrow has Solemnity / Sunday options (tomorrowExtraFeasts is NOT empty)
        val tomorrowDaytimeFeasts = getAvailableFeastsFromSuffixedTables("MorningPrayer", tomorrowDate)
        val effectiveTomorrowChoiceId = tomorrowChoiceId ?: tomorrowDaytimeFeasts.firstOrNull()?.id
        val tomorrowChosenFeast = tomorrowDaytimeFeasts.firstOrNull { it.id == effectiveTomorrowChoiceId }

        val matchingTomorrowSolemnity = tomorrowExtraFeasts.firstOrNull { ef ->
            ef.id == effectiveTomorrowChoiceId || (tomorrowChosenFeast != null && ef.matches(tomorrowChosenFeast))
        }

        if (tomorrowChoiceId != null && matchingTomorrowSolemnity != null) {
            return FeastResolution.Direct(matchingTomorrowSolemnity)
        }

        if (todayChoiceId != null) {
            val todayChosenFeast = todayDaytimeFeasts.firstOrNull { it.id == todayChoiceId }
            val matchedToday = eveningFeasts.firstOrNull { it.id == todayChoiceId }
                ?: eveningFeasts.firstOrNull { todayChosenFeast != null && it.matches(todayChosenFeast) }
            if (matchedToday != null) {
                return FeastResolution.Direct(matchedToday)
            }
        }

        if (matchingTomorrowSolemnity != null) {
            return FeastResolution.Direct(matchingTomorrowSolemnity)
        }

        // Tomorrow the user keeps something that has no first Evening Prayer: tonight belongs to today.
        val ofToday = if (tomorrowChoiceId != null && tomorrowChosenFeast != null) eveningFeasts.firstOrNull { it !in tomorrowExtraFeasts } else null
        return FeastResolution.Direct(ofToday ?: eveningFeasts.first())
    }

    fun generateEpub(startDate: LocalDate, endDate: LocalDate): EpubGenerationResult {
        if (startDate > endDate) {
            return EpubGenerationResult.Error(SharedText.endDateBeforeStart)
        }

        val book = LiturgyService(database, settings).also { it.interactive = false }
        val offices = listOf(
            "Invitatory",
            "OfficeOfReadings",
            "MorningPrayer",
            "Terce",
            "Sext",
            "None",
            "EveningPrayer",
            "NightPrayer"
        )
        val chapters = mutableListOf<EpubChapter>()
        var date = startDate
        while (date <= endDate) {
            for (office in offices) {
                val feast = when (val resolution = resolveOfficeFeast(office, date)) {
                    is FeastResolution.Direct -> resolution.feast
                    is FeastResolution.SelectionRequired -> resolution.feasts.firstOrNull()
                }
                val result = when (office) {
                    "Invitatory" -> book.generateInvitatory(date, formatDate(date), feast)
                    "OfficeOfReadings" -> book.generateOfficeOfReadings(date, formatDate(date), feast)
                    "MorningPrayer" -> book.generateMorningPrayer(date, formatDate(date), feast)
                    "Terce", "Sext", "None" -> book.generateMinorOffice(date, formatDate(date), office, feast)
                    "EveningPrayer" -> book.generateEveningPrayer(date, formatDate(date), feast)
                    else -> book.generateNightPrayer(date, formatDate(date), feast)
                }
                val success = result as? LiturgyResult.Success ?: return EpubGenerationResult.Error(
                    (result as? LiturgyResult.Error)?.message ?: SharedText.officeGenerationFailed
                )
                val title = "${formatDate(date)} — ${officeTitle(office)}"
                chapters += EpubChapter(
                    fileName = "${date.year}-${date.monthNumber.toString().padStart(2, '0')}-${date.dayOfMonth.toString().padStart(2, '0')}_${office}.xhtml",
                    title = title,
                    content = epubXhtml(title, success.html)
                )
            }
            date = date.plusDays(1)
        }

        val title = SharedText.epubTitle(
            formatDate(startDate),
            if (startDate == endDate) null else formatDate(endDate),
            contentLanguage
        )
        return EpubGenerationResult.Success(createEpub(title, chapters))
    }

    private fun officeTitle(name: String): String = when (name) {
        "Invitatory" -> label("office.invitatory")
        "OfficeOfReadings" -> label("office.office-of-readings")
        "MorningPrayer" -> label("office.morning-prayer")
        "Terce" -> label("office.terce")
        "Sext" -> label("office.sext")
        "None" -> label("office.none")
        "EveningPrayer" -> label("office.evening-prayer")
        "NightPrayer" -> label("office.night-prayer")
        else -> name
    }

    private fun parseFeasts(
        lp: String,
        fp: String?,
        fn: String?,
        fns: String?,
        ft: String?,
        pos: Int
    ): List<FeastInfo> {
        if (fp == null) {
            return listOf(feastInfo(pos, lp, null, fn, fns, ft))
        }

        val fps = fp.split("|")
        val fnss = (fns ?: "").split("|")
        val fts = (ft ?: "").split("|").toMutableList()
        
        var lastFT = ""
        val res = mutableListOf<FeastInfo>()
        
        for (i in fps.indices) {
            if (i < fts.size && fts[i].isNotEmpty()) {
                lastFT = fts[i]
            } else if (i < fts.size) {
                fts[i] = lastFT
            }
            
            res.add(feastInfo(
                pos,
                lp,
                fps[i],
                fn,
                if (i < fnss.size) fnss[i] else "",
                if (i < fts.size) fts[i] else lastFT
            ))
        }
        return res
    }

    /**
     * A package may have rows for everyone and for the chosen place of the same celebration, or offer the weekday for that place. One
     * is enough: the row that is also on the list of the day ([isOfToday]), then the one for the place; the weekday without a place.
     * The places of one row all stay.
     */
    private fun withoutRepeated(feasts: List<FeastInfo>, isOfToday: (FeastInfo) -> Boolean): List<FeastInfo> {
        val rows = feasts.filter { it.isGeneral }.groupBy { it.feastName to it.rankKey }.mapValues { (key, same) ->
            val candidates = same.filter(isOfToday).ifEmpty { same }
            (candidates.firstOrNull { it.feastPlace.isNullOrEmpty() == (key.first == null) } ?: candidates.first()).cursorPosition
        }
        return feasts.filter { !it.isGeneral || it.cursorPosition == rows[it.feastName to it.rankKey] }
    }

    private fun filterHighestRank(feasts: List<FeastInfo>): List<FeastInfo> {
        if (feasts.isEmpty()) return feasts
        val maxGeneralRank = feasts.filter { it.isGeneral }.maxOfOrNull { getRank(it.rankKey) } ?: 0
        return feasts.filter { !it.isGeneral || getRank(it.rankKey) >= maxGeneralRank }
    }

    private fun getRank(ft: String?): Int {
        if (ft == null) return 0
        return when (ft) {
            RankKeys.SOLEMNITY -> 3
            RankKeys.FEAST -> 2
            RankKeys.OBLIGATORY_MEMORIAL -> 1
            else -> 0
        }
    }

    private fun filterFeast(feast: FeastInfo): FeastInfo? {
        val fp = feast.feastPlace ?: return feast.copy(isGeneral = true)
        val dr = filterDiocese(fp)
        val cr = filterCongregation(fp)
        
        if (dr.score < 0 || cr.score < 0) return null
        
        val isGeneral = dr.isGeneral && cr.isGeneral
        return feast.copy(isGeneral = isGeneral)
    }

    private fun filterDiocese(fp: String): MatchResult {
        val d = selectedGroupId(dioceses, settings.diocese)
        if (d == PlaceGroupIds.ALL) {
            dioceseById[PlaceGroupIds.ALL]?.let { all ->
                if (all.general.any { fp.equals(it, ignoreCase = true) }) return MatchResult(1, true)
                if (all.specific.any { fp.equals(it, ignoreCase = true) }) return MatchResult(1, false)
            }
            for (group in dioceses) {
                if (group.id == PlaceGroupIds.ALL) continue
                if ((group.general + group.specific).any { fp.equals(it, ignoreCase = true) }) return MatchResult(1, false)
            }
            return MatchResult(0, true)
        }

        dioceseById[d]?.let { user ->
            if (user.general.any { fp.equals(it, ignoreCase = true) }) return MatchResult(1, true)
            if (user.specific.any { fp.equals(it, ignoreCase = true) }) return MatchResult(1, false)
        }

        if (dioceseById[PlaceGroupIds.ALL]?.specific?.any { fp.equals(it, ignoreCase = true) } == true) return MatchResult(1, false)

        for (group in dioceses) {
            if (group.id == d || group.id == PlaceGroupIds.ALL) continue
            if ((group.general + group.specific).any { fp.equals(it, ignoreCase = true) }) return MatchResult(-1, false)
        }
        return MatchResult(0, true)
    }

    private fun filterCongregation(fp: String): MatchResult {
        val c = selectedGroupId(congregations, settings.congregation)
        if (c == PlaceGroupIds.ALL) {
            for (id in listOf(PlaceGroupIds.ALL, PlaceGroupIds.NONE)) {
                if (congregationById[id]?.general?.any { fp.equals(it, ignoreCase = true) } == true) return MatchResult(1, true)
            }
            for (group in congregations) {
                if (group.id == PlaceGroupIds.ALL || group.id == PlaceGroupIds.NONE) continue
                if (group.general.any { fp.equals(it, ignoreCase = true) }) return MatchResult(1, false)
            }
            return MatchResult(0, true)
        }

        if (congregationById[c]?.general?.any { fp.equals(it, ignoreCase = true) } == true) return MatchResult(1, true)

        for (group in congregations) {
            if (group.id == c || group.id == PlaceGroupIds.ALL) continue
            if (group.general.any { fp.equals(it, ignoreCase = true) }) return MatchResult(-1, false)
        }
        return MatchResult(0, true)
    }

    private fun finalizeHtml(body: String): String {
        val th = if (settings.isNightMode) headerNight else headerDay
        val fontCss = settings.currentAppFont.fontFamilyCss
        val fontStyle = "  <style>body, p, div, table, td, th, select, option, span { font-family: $fontCss; }</style>\n"
        return xhtmlHeader + fontStyle + th + body + xhtmlFooter
    }

    /**
     * Te Deum with all versions of the package in the document (no native bridge needed);
     * the first is shown and a button inside each text (onClick="teDeumNext()") cycles through them.
     */
    private fun appendTeDeum(sb: StringBuilder) {
        val versions = teDeumVersions
        if (versions.isEmpty()) return
        for ((idx, version) in versions.withIndex()) {
            val display = if (idx == 0) "block" else "none"
            sb.append("<div id=\"teDeum_$idx\" class=\"teDeum_variant\" style=\"display:$display;\">${version.text}</div>\n")
        }
        sb.append("<script type=\"text/javascript\">\n" +
                "    function teDeumNext() {\n" +
                "        var n = ${versions.size}, cur = 0;\n" +
                "        for (var i = 0; i < n; i++) { var el = document.getElementById('teDeum_' + i); if (el && el.style.display !== 'none') cur = i; }\n" +
                "        for (var j = 0; j < n; j++) { var e = document.getElementById('teDeum_' + j); if (e) e.style.display = (j === (cur + 1) % n) ? 'block' : 'none'; }\n" +
                "    }\n" +
                "</script>\n")
    }

    /**
     * A memorial (or an optional commemoration, a rank of some orders) on a weekday of Lent, on 17-24 December and in the
     * octave of Christmas is only commemorated: the office is that of the weekday, and the reading, the antiphon and the
     * prayer of the saint may be added (General Instruction of the Liturgy of the Hours, 238-239).
     */
    private fun isCommemoration(feast: FeastInfo?, date: LocalDate): Boolean =
        feast?.rankKey in setOf(RankKeys.ADDITIONAL_MEMORIAL, RankKeys.OPTIONAL_COMMEMORATION) && isOnlyCommemorated(date)

    /** The weekday of [date] whose texts are written as a celebration (rule `replaces-feria`), for example "17 December". */
    private fun namedFeria(officeName: String, date: LocalDate): String? =
        queryFeastHeaderRowsByDate(officeName, date.mmDd()).firstOrNull { hasRule(FeastRules.REPLACES_FERIA, it.feastName) }?.feastName

    /** The texts of the date for a Sunday of 17-24 December (see [isOfDateOnLateAdventSunday]); null on other days and without them. */
    private fun <T> lateAdventSunday(officeName: String, date: LocalDate, feast: FeastInfo?, rows: (String) -> List<T>): T? {
        val isEvening = officeName == "EveningPrayer" || officeName == "NightPrayer"
        val isSundayOffice = date.dayOfWeek == DayOfWeek.SUNDAY || isEvening && date.dayOfWeek == DayOfWeek.SATURDAY
        if (feast?.feastName != null || !isSundayOffice || !isLateAdvent(date, isEvening)) return null
        return namedFeria(officeName, date)?.let(rows)?.firstOrNull()
    }

    /** [this], the texts of the Sunday, with those that go by the date in their place. */
    private fun Map<String, String?>.withTextsOfDate(officeName: String, date: LocalDate, ofDate: Map<String, String?>?): Map<String, String?> =
        this + ofDate.orEmpty().filter { (field, text) -> text != null && isOfDateOnLateAdventSunday(officeName, field, date) }

    private val commonTexts by lazy { CommonTexts(queries) }

    /**
     * What the memorial [feast] may take from the Commons at the hour [officeName] ("Invitatory", "MorningPrayer", …)
     * in place of the texts of the weekday (General Instruction of the Liturgy of the Hours, 235). Empty for other
     * celebrations, for hours that take nothing from the memorial, on days when it is only commemorated (238-239),
     * and for a package without Commons.
     */
    fun commonChoices(officeName: String, date: LocalDate, feast: FeastInfo?): List<CommonChoice> {
        val commons = commonsOf(officeName, date, feast) ?: return emptyList()
        val name = feast?.feastName ?: return emptyList()
        val isEvening = officeName == "EveningPrayer"
        val dbDate = resolveFeastDbDate(date, isEvening, name, feast.feastPlace, isSolemnity = false)
        val ranks = dbFeastTypes(feast.rankKey)

        val easter = SeasonKeys.isEaster(calculateLiturgicalDayInfo(date, isEvening).liturgicalPeriodWeek)
        fun <T> row(query: (String) -> List<T>, place: (T) -> String?): T? =
            selectFeastRow(ranks.flatMap(query), feast.feastPlace, place)
        val own: Map<String, String?> = when (officeName) {
            "Invitatory" -> row({ queries.getInvitatoryFeasts(dbDate, name, it).executeAsList() }) { it.feast_place }
                ?.withCommonTexts(easter)?.let { mapOf("antiphon" to it.antiphon) }
            "OfficeOfReadings" -> row({ queries.getOfficeOfReadingsFeasts(dbDate, name, it).executeAsList() }) { it.feast_place }
                ?.withCommonTexts(easter)?.let { mapOf("hymn" to it.hymn) }
            "MorningPrayer" -> row({ queries.getMorningPrayerFeasts(dbDate, name, it).executeAsList() }) { it.feast_place }
                ?.withCommonTexts(easter)?.let { mapOf("hymn" to it.hymn, "reading" to it.reading, "opening_canticle_antiphon" to it.opening_canticle_antiphon,
                    "intercessions" to it.intercessions) }
            "EveningPrayer" -> row({ queries.getEveningPrayerFeasts(dbDate, name, it).executeAsList() }) { it.feast_place }
                ?.withCommonTexts(easter)?.let { mapOf("hymn" to it.hymn, "reading" to it.reading, "opening_canticle_antiphon" to it.opening_canticle_antiphon,
                    "intercessions" to it.intercessions) }
            else -> null
        }.orEmpty()

        return commonTexts.choices(
            commons.hour, commons.ids,
            easter = easter,
            ownText = { own[it] },
            inEastertide = { field, text -> eastertideTexts.of(field, text) },
            fillName = commons.fillName,
        )
    }

    /** The Commons a memorial may use at an hour, the preferred one first; [saints]: the kinds of saints it is about, if known. */
    private class MemorialCommons(val hour: String, val ids: List<String>, val saints: Set<String>, val fillName: (String) -> String)

    /** Null when the celebration takes nothing from the Commons (see [commonChoices]). */
    private fun commonsOf(officeName: String, date: LocalDate, feast: FeastInfo?): MemorialCommons? {
        val name = feast?.feastName ?: return null
        if (feast.rankKey !in RankKeys.memorials || isOnlyCommemorated(date)) return null
        val hour = ContentCompiler.hours.firstOrNull { it.second == officeName }?.first ?: return null
        val dbDate = resolveFeastDbDate(date, officeName == "EveningPrayer", name, feast.feastPlace, isSolemnity = false)
        val ranks = dbFeastTypes(feast.rankKey)
        fun hasRank(rowRank: String?) = rowRank.orEmpty().split('|').any { it in ranks }

        val links = queries.getFeastCommons(dbDate, name).executeAsList().filter { hasRank(it.feast_type) }
        val link = selectFeastRow(links, feast.feastPlace) { it.feast_place } ?: return null
        val ids = links.filter { it.feast_place == link.feast_place && it.feast_name_suffix == link.feast_name_suffix &&
            it.feast_type == link.feast_type }.map { it.common_id }
        val forms = queries.getFeastNameForms(dbDate, name).executeAsList()
            .filter { it.feast_place == link.feast_place && it.feast_name_suffix == link.feast_name_suffix && it.feast_type == link.feast_type }
            .associate { it.form to it.text }
        val saints = queries.getFeastSaints(dbDate, name).executeAsList()
            .filter { it.feast_place == link.feast_place && it.feast_name_suffix == link.feast_name_suffix && it.feast_type == link.feast_type }
            .map { it.saint }.toSet()
        return MemorialCommons(hour, ids, saints) { CommonTexts.fillName(it, forms, label(name)) }
    }

    /** True when the package has Commons, so that memorials have texts to choose from. */
    val hasCommons: Boolean by lazy { queries.getCommons().executeAsList().isNotEmpty() }

    /**
     * Texts of the parts of an hour by column: of the celebration ([own]) and of the weekday ([day]). [written] are those of
     * the celebration as they are in the package, with the references to the Commons.
     */
    private inner class HourTexts(
        own: Map<String, String?>, val day: Map<String, String?>, val paschal: Boolean = false,
        private val written: Map<String, String?> = emptyMap(),
    ) {
        val own: Map<String, String?> = own.mapValues { (field, text) -> alleluia(field, text) }

        /** The responsory of the celebration as it is in the package, to compare it with those of the Commons. */
        val storedResponsory: String? = own["responsory"]

        /** What the hour has without any choice: the text of the celebration, or else of the weekday. */
        operator fun get(field: String): String? = TextInheritance.find(field, listOf(own::get, day::get))

        /** Whether the celebration refers here to a text its Common does not have in this season. */
        fun isMissingInCommon(field: String): Boolean = own[field] == null && CommonReference.PREFIX in written[field].orEmpty()

        fun alleluia(field: String, text: String?): String? = ofCelebration(field, text, paschal)
    }

    /** The texts of the weekday with those of the day after the Epiphany in their place; the psalms stay those of the weekday. */
    private fun MorningPrayer_Periodical.with(day: MorningPrayer_Periodical?): MorningPrayer_Periodical = if (day == null) this else copy(
        hymn = day.hymn ?: hymn, reading = day.reading ?: reading, reading_address = if (day.reading != null) day.reading_address else reading_address,
        responsory = day.responsory ?: responsory,
        opening_canticle_antiphon = day.opening_canticle_antiphon ?: opening_canticle_antiphon,
        closing_canticle_antiphon = day.closing_canticle_antiphon ?: closing_canticle_antiphon,
        intercessions = day.intercessions ?: intercessions, prayer = day.prayer ?: prayer,
    )

    /** The texts of the weekday with those of the day after the Epiphany in their place; the psalms stay those of the weekday. */
    private fun EveningPrayer_Periodical.with(day: EveningPrayer_Periodical?): EveningPrayer_Periodical = if (day == null) this else copy(
        hymn = day.hymn ?: hymn, reading = day.reading ?: reading, reading_address = if (day.reading != null) day.reading_address else reading_address,
        responsory = day.responsory ?: responsory,
        opening_canticle_antiphon = day.opening_canticle_antiphon ?: opening_canticle_antiphon,
        closing_canticle_antiphon = day.closing_canticle_antiphon ?: closing_canticle_antiphon,
        intercessions = day.intercessions ?: intercessions, prayer = day.prayer ?: prayer,
    )

    private fun OfficeOfReadings_Periodical.with(day: OfficeOfReadings_Periodical?): OfficeOfReadings_Periodical = if (day == null) this else copy(
        hymn = day.hymn ?: hymn, verset = day.verset ?: verset, prayer = day.prayer ?: prayer,
        big_reading_1__title = if (day.big_reading_1__text != null) day.big_reading_1__title else big_reading_1__title,
        big_reading_1__address = if (day.big_reading_1__text != null) day.big_reading_1__address else big_reading_1__address,
        big_reading_1__summary = if (day.big_reading_1__text != null) day.big_reading_1__summary else big_reading_1__summary,
        big_reading_1__text = if (day.big_reading_1__text != null) day.big_reading_1__text else big_reading_1__text,
        big_reading_1__responsory_address = if (day.big_reading_1__text != null) day.big_reading_1__responsory_address else big_reading_1__responsory_address,
        big_reading_1__responsory = if (day.big_reading_1__text != null) day.big_reading_1__responsory else big_reading_1__responsory,
        big_reading_2__title = if (day.big_reading_2__text != null) day.big_reading_2__title else big_reading_2__title,
        big_reading_2__address = if (day.big_reading_2__text != null) day.big_reading_2__address else big_reading_2__address,
        big_reading_2__summary = if (day.big_reading_2__text != null) day.big_reading_2__summary else big_reading_2__summary,
        big_reading_2__text = if (day.big_reading_2__text != null) day.big_reading_2__text else big_reading_2__text,
        big_reading_2__responsory_address = if (day.big_reading_2__text != null) day.big_reading_2__responsory_address else big_reading_2__responsory_address,
        big_reading_2__responsory = if (day.big_reading_2__text != null) day.big_reading_2__responsory else big_reading_2__responsory,
    )

    private fun partsOf(row: MorningPrayer_Feasts): Map<String, String?> = mapOf(
        "hymn" to row.hymn, "reading" to row.reading, "reading_address" to row.reading_address, "responsory" to row.responsory,
        "opening_canticle_antiphon" to row.opening_canticle_antiphon, "closing_canticle_antiphon" to row.closing_canticle_antiphon,
        "intercessions" to row.intercessions,
    )

    private fun partsOf(row: EveningPrayer_Feasts): Map<String, String?> = mapOf(
        "hymn" to row.hymn, "reading" to row.reading, "reading_address" to row.reading_address, "responsory" to row.responsory,
        "opening_canticle_antiphon" to row.opening_canticle_antiphon, "closing_canticle_antiphon" to row.closing_canticle_antiphon,
        "intercessions" to row.intercessions,
    )

    private fun partsOf(season: MorningPrayer_Periodical?, psalter: MorningPrayer_Psalter?): Map<String, String?> = mapOf(
        "hymn" to (season?.hymn ?: psalter?.hymn),
        "reading" to (season?.reading ?: psalter?.reading),
        "reading_address" to (season?.reading_address ?: psalter?.reading_address.takeIf { season?.reading == null }),
        "responsory" to (season?.responsory ?: psalter?.responsory),
        "opening_canticle_antiphon" to (season?.opening_canticle_antiphon ?: psalter?.opening_canticle_antiphon),
        "closing_canticle_antiphon" to (season?.closing_canticle_antiphon ?: psalter?.closing_canticle_antiphon),
        "intercessions" to (season?.intercessions ?: psalter?.intercessions),
    )

    private fun partsOf(season: EveningPrayer_Periodical?, psalter: EveningPrayer_Psalter?): Map<String, String?> = mapOf(
        "hymn" to (season?.hymn ?: psalter?.hymn),
        "reading" to (season?.reading ?: psalter?.reading),
        "reading_address" to (season?.reading_address ?: psalter?.reading_address.takeIf { season?.reading == null }),
        "responsory" to (season?.responsory ?: psalter?.responsory),
        "opening_canticle_antiphon" to (season?.opening_canticle_antiphon ?: psalter?.opening_canticle_antiphon),
        "closing_canticle_antiphon" to (season?.closing_canticle_antiphon ?: psalter?.closing_canticle_antiphon),
        "intercessions" to (season?.intercessions ?: psalter?.intercessions),
    )

    /** The parts of the hour the user may choose: in a memorial from its Commons or from the weekday, elsewhere one of the variants of a text. */
    private fun textChoices(officeName: String, date: LocalDate, feast: FeastInfo?, texts: HourTexts): Map<CommonElement, TextChoice> {
        val hour = ContentCompiler.hours.first { it.second == officeName }.first
        val variants = listOf(CommonElement.HYMN, CommonElement.INVITATORY_ANTIPHON)
            .mapNotNull { element -> variantChoice(hour, element, date, feast, texts)?.let { element to it } }.toMap()
        return variants + memorialChoices(officeName, date, feast, texts)
    }

    /** The variants of one text (of the celebration or of the weekday) to choose from; null when there is only one. */
    private fun variantChoice(hour: String, element: CommonElement, date: LocalDate, feast: FeastInfo?, texts: HourTexts): TextChoice? {
        val main = element.fields.first()
        val variants = texts[main].orEmpty().split("|").map { it.trim() }.filter { it.isNotEmpty() }
        if (variants.size < 2) return null
        val source = if (texts.own[main] != null) TextOption.PROPER else TextOption.WEEKDAY
        val options = titled(variants.mapIndexed { i, text -> numbered(source, "", i, mapOf(main to text)) }, main)
        val key = TextChoice.key(date, hour, feast?.feastPlace, feast?.feastName.orEmpty(), element.id)
        return fixedChoice(key, element.id, options, 0, arranged(date, hour, element.id))
    }

    /** A choice from [options] that shows the option number [default] until the user or the Hebdomadarz ([arranged]) chooses. */
    private fun fixedChoice(key: String, part: String, options: List<TextOption>, default: Int, arranged: Arrangement?): TextChoice {
        val saved = settings.getTextChoice(key)
        fun indexOf(matches: (TextOption) -> Boolean) = options.indexOfFirst(matches).takeIf { it >= 0 }
        val own = indexOf { it.id == saved }
        val followed = if (own == null && arranged != null) indexOf { it.hash == arranged.value } else null
        return TextChoice(key, part, options, own ?: followed ?: default, arranged.takeIf { own == null && followed == null })
    }

    /** What the Hebdomadarz has chosen for the [part] of the [hour]. */
    private fun arranged(date: LocalDate, hour: String, part: String): Arrangement? =
        settings.arrangements.of(date, hour).firstOrNull { it.element == part }

    /**
     * The choices of the Hebdomadarz for the [hour] that are not followed for want of the text. Where the hour has nothing to
     * choose, the only one of its [texts] may be the chosen one. Parts this version does not know are not reported.
     */
    private fun missingArrangements(date: LocalDate, hour: String, choices: Collection<TextChoice>, texts: HourTexts): List<Arrangement> =
        settings.arrangements.of(date, hour).filter { arrangement ->
            val choice = choices.firstOrNull { it.part == arrangement.element }
            val element = CommonElement.entries.firstOrNull { it.id == arrangement.element }
            when {
                choice != null -> choice.missing != null
                element != null -> arrangement.value != TextHash.of(element.fields.mapNotNull { field -> texts[field]?.let { field to it } }.toMap())
                else -> arrangement.element == TextChoice.INVITATORY_PSALM || arrangement.element == TextChoice.MARIAN_ANTHEM
            }
        }

    /**
     * The parts of the hour the user may choose for the memorial [feast]: from its Commons or from the weekday
     * (General Instruction of the Liturgy of the Hours, 235). A part with a proper text is left out. The text given in
     * the memorial stands for the text of the Common it is a copy of; when it differs from what the Common has in this
     * season, it is an option of its own, so that nothing changes until the user chooses. Where the memorial refers to a text
     * its Common does not have in this season, the text of the weekday comes first. The versions meant for another kind of saint
     * are left out, unless the memorial gives one or the user or the Hebdomadarz has chosen it; the ids of the others stay the same.
     */
    private fun memorialChoices(officeName: String, date: LocalDate, feast: FeastInfo?, texts: HourTexts): Map<CommonElement, TextChoice> {
        val commons = commonsOf(officeName, date, feast) ?: return emptyMap()
        fun isProper(field: String): Boolean =
            (if (field == "responsory") texts.storedResponsory else texts.own[field])?.takeIf { it.isNotBlank() }
                ?.let { !commonTexts.isCopy(it, commons.ids, commons.hour, field) } ?: false

        return CommonTexts.elementsOf(commons.hour).mapNotNull { element ->
            val main = element.fields.first()
            if (isProper(main)) return@mapNotNull null
            val hasVariants = element == CommonElement.HYMN || element == CommonElement.INVITATORY_ANTIPHON
            /** The texts of the part as they are [of] the celebration or the weekday, one map for each variant. */
            fun variantsOf(of: (String) -> String?): List<Map<String, String>> {
                val text = of(main)?.takeIf { it.isNotBlank() } ?: return emptyList()
                return if (hasVariants) text.split("|").map { it.trim() }.filter { it.isNotEmpty() }.map { mapOf(main to it) }
                else listOf(element.fields.mapNotNull { field -> of(field)?.let { field to it } }.toMap())
            }

            val fromCommons = commonTexts.variants(commons.hour, element, commons.ids, texts.paschal, commons.fillName)
            val options = fromCommons.map { variant ->
                val found = variant.texts.mapValues { (field, text) -> texts.alleluia(field, text).orEmpty() }.toMutableMap()
                if (element == CommonElement.CANTICLE_ANTIPHON) found.getOrPut("closing_canticle_antiphon") { found.getValue(main) }
                val number = if (variant.number == 1) "" else "/${variant.number}"
                val note = variant.saints.joinToString(", ") { label("$SAINT_LABEL_PREFIX$it") }.ifEmpty { null }
                TextOption("${TextOption.COMMON_PREFIX}${variant.commonId}$number", variant.commonName, found, note = note)
            }.toMutableList()

            val given = mutableListOf<String>()
            val inMemorial = mutableListOf<TextOption>()
            if (!texts.own[main].isNullOrBlank()) variantsOf { texts[it] }.forEach { written ->
                val copied = fromCommons.indexOfFirst { commonTexts.isCopyOf(written.getValue(main), it.source) }
                val option = if (copied >= 0) options[copied].copy(texts = written).also { options[copied] = it }
                    else numbered(TextOption.MEMORIAL, SharedText.memorialText(contentLanguage), inMemorial.size, written).also { inMemorial += it }
                given += option.id
            }
            val key = TextChoice.key(date, commons.hour, feast?.feastPlace, feast?.feastName.orEmpty(), element.id)
            val saved = settings.getTextChoice(key)
            // A proper responsory stays with whichever reading is chosen.
            val responsory = texts.own["responsory"].takeIf { element == CommonElement.SHORT_READING && isProper("responsory") }
            fun offered(option: TextOption) = if (responsory == null) option else option.copy(texts = option.texts + ("responsory" to responsory))
            val arranged = arranged(date, commons.hour, element.id)
            fun isArranged(option: TextOption) = arranged != null && offered(option).hash == arranged.value

            val hidden = CommonTexts.unfitting(fromCommons, commons.saints).map { options[fromCommons.indexOf(it)] }
                .filter { it.id != saved && it.id !in given && !isArranged(it) }
            options.removeAll(hidden)
            if (options.isEmpty() && inMemorial.isEmpty()) return@mapNotNull null
            options.addAll(0, inMemorial)
            val ofDay = variantsOf { texts.day[it] }
            ofDay.forEachIndexed { i, day -> options += numbered(TextOption.WEEKDAY, SharedText.weekdayText(contentLanguage), i, day) }

            val all = titled(options.map(::offered), main, hidden)

            fun indexOf(id: String?) = all.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            val own = indexOf(saved)
            val followed = if (own == null && arranged != null) all.indexOfFirst { it.hash == arranged.value }.takeIf { it >= 0 } else null
            val selected = own ?: followed
                ?: indexOf(TextOption.WEEKDAY).takeIf { !settings.preferCommonTexts || texts.isMissingInCommon(main) }
                ?: indexOf(given.firstOrNull()) ?: 0
            element to TextChoice(key, element.id, all, selected, arranged.takeIf { own == null && followed == null })
        }.toMap()
    }

    private fun numbered(id: String, name: String, index: Int, texts: Map<String, String>) =
        TextOption(if (index == 0) id else "$id/${index + 1}", name, texts)

    /**
     * [options] with a title for each of the texts that come from one source: the beginning and the saints it is for; the same
     * titles get the line that differs. The texts are counted without the [hidden] ones.
     */
    private fun titled(options: List<TextOption>, main: String, hidden: List<TextOption> = emptyList()): List<TextOption> =
        options.groupBy { it.source }.values.flatMap { group ->
            if (group.size == 1) return@flatMap group
            fun position(option: TextOption) = option.number - 1 - hidden.count { it.source == option.source && it.number < option.number }
            fun tidy(title: String) = title.replace(Regex("[ ,;*/]+\\.\\.\\.$"), "...")
            fun beginning(option: TextOption) = tidy(getOptionTitle(option.texts.getValue(main), position(option), maxLength = if (option.note == null) 35 else 25))
            val titles = group.associate { it.id to beginning(it) + it.note?.let { note -> " ($note)" }.orEmpty() }.toMutableMap()
            group.groupBy { titles.getValue(it.id).substringAfter(". ") }.values.filter { it.size > 1 }.forEach { same ->
                TextTitles.differences(same.map { it.texts.getValue(main) }).forEachIndexed { i, difference ->
                    if (difference == null) return@forEachIndexed
                    val line = tidy(shortened(difference.line, 25))
                    val told = difference.stanza?.let { SharedText.stanzaText(contentLanguage, it, line) } ?: line
                    titles[same[i].id] = "${tidy(getOptionTitle(same[i].texts.getValue(main), position(same[i]), maxLength = 18))} (${listOfNotNull(same[i].note, told).joinToString("; ")})"
                }
            }
            group.map { it.copy(title = titles.getValue(it.id)) }
        }

    /** The list of the options of [choice], after [label] if given; the closed list always shows the chosen one. */
    private fun appendChoiceList(sb: StringBuilder, choice: TextChoice?, label: String? = null) {
        if (choice == null || !interactive || choice.options.size < 2) return
        sb.append("<div>")
        if (label != null) sb.append("<span class=\"red\">$label</span> ")
        sb.append("<select class=\"text-choice\" style=\"max-width:100%;\" data-key=\"${escapeAttribute(choice.key)}\" ")
        sb.append("data-part=\"${choice.part}\" onChange=\"textChoiceSelected(this, true);\">\n")
        choice.options.forEachIndexed { i, option ->
            val grouped = option.title != null && option.name.isNotEmpty()
            if (grouped && choice.options.getOrNull(i - 1)?.name != option.name) sb.append("  <optgroup label=\"${escapeAttribute(option.name)}\">\n")
            val selected = if (i == choice.selected) " selected=\"selected\"" else ""
            sb.append("  <option value=\"${escapeAttribute(option.id)}\"$selected>${(option.title ?: option.name).replace("<", "&lt;")}</option>\n")
            if (grouped && choice.options.getOrNull(i + 1)?.name != option.name) sb.append("  </optgroup>\n")
        }
        sb.append("</select><br/><br/></div>\n")
    }

    /** [render] with the texts of every option of [choice], the chosen one shown; without a choice, with [texts]. */
    private fun choiceHtml(choice: TextChoice?, texts: (String) -> String?, render: ((String) -> String?) -> String): String = when {
        choice == null -> render(texts)
        !interactive || choice.options.size < 2 -> render { choice.options[choice.selected].texts[it] }
        else -> choice.options.withIndex().joinToString("") { (i, option) ->
            val display = if (i == choice.selected) "block" else "none"
            "<div class=\"${choice.cssClass(i)}\" style=\"display:$display;\">\n${render { option.texts[it] }}</div>\n"
        }
    }

    /**
     * Shows the option chosen in a list and gives it to the app to remember. A page opened again by the system
     * (e.g. after the screen is turned) first asks the app for the choices made since it was written.
     */
    private fun appendChoiceScript(sb: StringBuilder, choices: Collection<TextChoice>) {
        if (!interactive || choices.none { it.options.size > 1 }) return
        sb.append("""
            <script type="text/javascript">
              function textChoiceSelected(list, save) {
                for (var i = 0; i < list.options.length; i++) {
                  var parts = document.getElementsByClassName('choice-' + list.getAttribute('data-part') + '-' + i);
                  for (var j = 0; j < parts.length; j++) parts[j].style.display = (i === list.selectedIndex) ? 'block' : 'none';
                }
                if (save && window.Android && Android.saveTextChoice) Android.saveTextChoice(list.getAttribute('data-key'), list.value);
              }
              (function() {
                if (!window.Android || !Android.getTextChoice) return;
                var lists = document.getElementsByClassName('text-choice');
                for (var i = 0; i < lists.length; i++) {
                  var saved = Android.getTextChoice(lists[i].getAttribute('data-key'));
                  for (var j = 0; j < lists[i].options.length; j++) {
                    if (saved && lists[i].options[j].value === saved) { lists[i].selectedIndex = j; textChoiceSelected(lists[i], false); }
                  }
                }
              })();
            </script>
        """.trimIndent() + "\n")
    }

    private fun escapeAttribute(text: String): String =
        text.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    private fun appendShortReading(sb: StringBuilder, texts: HourTexts, choice: TextChoice?) {
        sb.append("<table style=\"width:100%\"><tr>\n<td><span class=\"red\">${label("rubric.short-reading")}</span></td>\n")
        if (settings.isMoreDetailed) {
            val address = choiceHtml(choice, texts::get) { text -> text("reading_address")?.let { "<font color=\"red\">$it</font>" }.orEmpty() }
            if (address.isNotEmpty()) sb.append("<td align=\"right\">$address</td>\n")
        }
        sb.append("</tr></table><br/>\n")
        appendChoiceList(sb, choice)
        sb.append(choiceHtml(choice, texts::get) { text ->
            "<div class=\"aka\">${text("reading") ?: missingText}<br/><br/></div>\n" +
                "<div><span class=\"red\">${label("rubric.short-responsory")}</span><br/><br/></div>\n" +
                "<div>${text("responsory") ?: missingText}<br/><br/></div>\n"
        })
    }

    private fun appendIntercessions(sb: StringBuilder, texts: HourTexts, choice: TextChoice?) {
        sb.append("<div><span class=\"red\">${label("rubric.intercessions")}</span><br/><br/></div>\n")
        appendChoiceList(sb, choice)
        sb.append(choiceHtml(choice, texts::get) { text -> "<div>${text("intercessions") ?: missingText}<br/><br/></div>\n" })
    }

    /** Puts the texts of the Commons in place of the references of a celebration's row (its key: [date] to [type]). */
    private fun commonResolver(
        hour: String, easter: Boolean, date: String?, place: String?, name: String?, suffix: String?, type: String?,
    ): (field: String, text: String?) -> String? {
        val forms by lazy {
            queries.getFeastNameForms(date, name).executeAsList()
                .filter { it.feast_place == place && it.feast_name_suffix == suffix && it.feast_type == type }
                .associate { it.form to it.text }
        }
        return { field, text ->
            commonTexts.resolve(text, hour, field, easter) { CommonTexts.fillName(it, forms, label(name.orEmpty())) }
        }
    }

    private fun Invitatory_Feasts.withCommonTexts(easter: Boolean): Invitatory_Feasts {
        val text = commonResolver("invitatory", easter, date, feast_place, feast_name, feast_name_suffix, feast_type)
        return copy(
            antiphon = text("antiphon", antiphon),
        )
    }

    private fun OfficeOfReadings_Feasts.withCommonTexts(easter: Boolean): OfficeOfReadings_Feasts {
        val text = commonResolver("office-of-readings", easter, date, feast_place, feast_name, feast_name_suffix, feast_type)
        return copy(
            hymn = text("hymn", hymn),
        )
    }

    private fun MorningPrayer_Feasts.withCommonTexts(easter: Boolean): MorningPrayer_Feasts {
        val text = commonResolver("morning-prayer", easter, date, feast_place, feast_name, feast_name_suffix, feast_type)
        return copy(
            hymn = text("hymn", hymn),
            reading = text("reading", reading),
            reading_address = text("reading_address", reading_address),
            responsory = text("responsory", responsory),
            opening_canticle_antiphon = text("opening_canticle_antiphon", opening_canticle_antiphon),
            closing_canticle_antiphon = text("closing_canticle_antiphon", closing_canticle_antiphon),
            intercessions = text("intercessions", intercessions),
        )
    }

    private fun EveningPrayer_Feasts.withCommonTexts(easter: Boolean): EveningPrayer_Feasts {
        val text = commonResolver("evening-prayer", easter, date, feast_place, feast_name, feast_name_suffix, feast_type)
        return copy(
            hymn = text("hymn", hymn),
            reading = text("reading", reading),
            reading_address = text("reading_address", reading_address),
            responsory = text("responsory", responsory),
            opening_canticle_antiphon = text("opening_canticle_antiphon", opening_canticle_antiphon),
            closing_canticle_antiphon = text("closing_canticle_antiphon", closing_canticle_antiphon),
            intercessions = text("intercessions", intercessions),
        )
    }

    /** Days when a memorial is at most commemorated: weekdays of Lent, 17-24 December and the octave of Christmas. */
    private fun isOnlyCommemorated(date: LocalDate): Boolean =
        SeasonKeys.isLent(calculateLiturgicalPeriodWeek(date, false)) || (date.monthNumber == 12 && date.dayOfMonth >= 17)

    private fun appendCommemorationTitle(sb: StringBuilder, feast: FeastInfo) {
        val title = listOfNotNull(labels["rubric.commemoration"], feast.feastName?.let { label(it) }).joinToString(": ")
        sb.append("<div class=\"centered\"><span class=\"red\">$title</span><br/><br/></div>\n")
    }

    private val eastertideTexts by lazy { EastertideTexts(labels["rubric.alleluia"], labels["rubric.capital-words"]) }

    /** The text of a [field] of a celebration, in Eastertide ([paschal]) with its alleluia. */
    private fun ofCelebration(field: String, text: String?, paschal: Boolean): String? =
        if (text != null && paschal) eastertideTexts.of(field, text) else text

    private fun appendOGodCome(sb: StringBuilder, date: LocalDate, isEvening: Boolean) {
        sb.append(fixedText("o-god-come"))
        if (!isOpeningWithoutAlleluia(date, isEvening)) {
            sb.append("<div>${label("rubric.alleluia")}<br/><br/></div>")
        } else {
            sb.append("<br/>")
        }
    }

    /** The three psalms of an hour with their antiphons; [text] gives a text by its column. */
    private fun appendPsalms(sb: StringBuilder, text: (field: String) -> String?) {
        for (i in 1..3) {
            fun of(column: String) = text("psalm_${i}__$column")
            of("opening_antiphon")?.let { sb.append("<div class=\"aka\"><span class=\"red\">$i ${label("rubric.ant-numbered")} </span>$it</div>") }
            of("psalm_name")?.let { sb.append("<div class=\"centered\"><p><span class=\"red\">$it</span></p></div>") }
            if (settings.isMoreDetailed) {
                of("summary")?.let { sb.append("<div align=center><font color=red>$it</font></div>") }
                of("verset")?.let { verset ->
                    sb.append("<div class=aka><i>$verset</i>")
                    of("verset_address")?.let { sb.append(" ($it)") }
                    sb.append("\n</div><br/>")
                }
            }
            of("psalm_text")?.let { sb.append(it) }
            of("closing_antiphon")?.let { sb.append("<div class=\"aka\"><span class=\"red\">${label("rubric.ant")} </span>$it<br/><br/></div>") }
        }
    }

    /**
     * Night Prayer of a celebration in Eastertide: the threefold alleluia of the season is said once before all the psalms of
     * [ofFeast] and once after them, in place of its antiphons, when these have no alleluia.
     */
    private fun withAlleluiaOfSeason(ofFeast: TextSource, ofSeason: TextSource): TextSource {
        val numbers = 1..3
        val antiphons = numbers.flatMap { listOf(ofFeast("psalm_${it}__opening_antiphon"), ofFeast("psalm_${it}__closing_antiphon")) }.filterNotNull()
        val opening = ofSeason("psalm_1__opening_antiphon")
        val closing = numbers.firstNotNullOfOrNull { ofSeason("psalm_${it}__closing_antiphon") }
        val hasAlleluia = opening != null && closing != null && eastertideTexts.hasAlleluia(opening) && eastertideTexts.hasAlleluia(closing)
        if (!hasAlleluia || antiphons.isEmpty() || antiphons.any(eastertideTexts::hasAlleluia)) return ofFeast
        val last = numbers.lastOrNull { ofFeast("psalm_${it}__psalm_name") != null }
        return { field ->
            when {
                !field.endsWith("antiphon") -> ofFeast(field)
                last == null -> null
                field == "psalm_1__opening_antiphon" -> opening
                field == "psalm_${last}__closing_antiphon" -> closing
                else -> null
            }
        }
    }

    /** [column] of the psalm a field such as `psalm_2__verset` is about. */
    private fun psalmField(field: String, column: (n: Int, column: String) -> String?): String? =
        column(field.substringAfter("psalm_").substringBefore("__").toInt(), field.substringAfter("__"))

    private fun psalmInfoCol(psalm: PsalmInfo, column: String): String? = when (column) {
        "psalm_name" -> psalm.name
        "summary" -> psalm.summary
        "verset" -> psalm.verset
        "verset_address" -> psalm.versetAddress
        "psalm_text" -> psalm.text
        else -> null
    }

    /** [text] cut after a whole word when it is longer than [maxLength]. */
    private fun shortened(text: String, maxLength: Int): String {
        if (text.length <= maxLength) return text
        val truncated = text.substring(0, maxLength)
        val lastSpace = truncated.lastIndexOf(' ')
        return (if (lastSpace > 10) truncated.substring(0, lastSpace) else truncated) + "..."
    }

    private fun getOptionTitle(htmlText: String, index: Int, defaultPrefix: String = label("rubric.variant-option"), maxLength: Int = 35): String {
        var clean = htmlText.replace(Regex("<[^>]+>"), " ")
        clean = clean.replace("\u00A0", " ").replace("&nbsp;", " ")
        clean = clean.replace(Regex("\\s+"), " ").trim()
        clean = clean.replace(Regex("^[0-9]+[\\.\\s]*"), "").trim()
        val incipit = shortened(clean, maxLength)
        return if (incipit.isNotBlank()) {
            "${index + 1}. $incipit"
        } else {
            "$defaultPrefix ${index + 1}"
        }
    }

    /** The hymn, from [choice] when there are several to choose from. */
    private fun appendHymn(sb: StringBuilder, hymn: String?, choice: TextChoice?) {
        val text = hymn.orEmpty().split("|").map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: missingText
        if (choice == null && text.isEmpty()) return
        val ownVariants = choice != null && interactive && choice.options.all { it.name.isEmpty() }
        if (!ownVariants) sb.append("<div> <span class=\"red\">${label("rubric.hymn")}</span><br/><br/></div>\n")
        appendChoiceList(sb, choice, label("rubric.hymn").takeIf { ownVariants })
        sb.append(choiceHtml(choice, { text }) { of -> "<div>${of("hymn")}</div>\n" })
    }

    /** The Marian anthem after Night Prayer: Regina caeli in Eastertide (General Instruction, 92), at other times one of the user's choice. */
    private fun appendMarianAnthem(sb: StringBuilder, date: LocalDate, choices: MutableList<TextChoice>) {
        val anthems = easterMarianAnthem?.takeIf { isEastertide(date) }?.let(::listOf) ?: marianAnthems
        if (anthems.isEmpty()) return
        val key = TextChoice.key(date, "night-prayer", null, "", TextChoice.MARIAN_ANTHEM)
        val options = anthems.map { TextOption(it.key, "", mapOf("text" to it.text), it.title.orEmpty()) }
        val choice = fixedChoice(key, TextChoice.MARIAN_ANTHEM, options, date.dayOfYear % options.size,
            arranged(date, "night-prayer", TextChoice.MARIAN_ANTHEM)).also { choices += it }
        val title = label("rubric.marian-anthem")
        if (interactive && options.size > 1) appendChoiceList(sb, choice, title)
        else sb.append("<div><span class=\"red\">$title</span><br/><br/></div>\n")
        sb.append(choiceHtml(choice, { null }) { of -> "<div>${of("text")}</div>\n" })
    }

    private fun appendCanticle(
        sb: StringBuilder, ct: String, isE: Boolean, oa: String?, ca: String?, date: LocalDate, isN: Boolean, choice: TextChoice? = null,
    ) {
        sb.append("<div><span class=\"red\">${label(if (isE) "rubric.canticle-of-mary" else if (isN) "rubric.canticle-of-simeon" else "rubric.canticle-of-zechariah")}</span><br/><br/></div>\n")
        appendChoiceList(sb, choice)
        fun antiphon(field: String, text: String?) = choiceHtml(choice, { text }) { of ->
            "<div><span class=\"red\">${label("rubric.ant")} </span>${getAbcValue(of(field) ?: "", date, isE).ifBlank { missingText }}<br/><br/></div>\n"
        }
        sb.append(antiphon("opening_canticle_antiphon", oa))
        sb.append(ct)
        sb.append(antiphon("closing_canticle_antiphon", ca))
    }

    private fun getAbcValue(ants: String, date: LocalDate, isE: Boolean): String {
        val a = ants.split("|").map { it.trim() }
        if (a.size <= 1) return a.firstOrNull() ?: ""
        val idx = yearAbcNumber(date, isE)
        return if (idx < a.size && a[idx].isNotBlank()) a[idx] else a.firstOrNull { it.isNotBlank() } ?: a[0]
    }

    private fun yearAbcNumber(date: LocalDate, isE: Boolean): Int {
        val das = firstAdventSunday(date.year).minusDays(1)
        val ly = if (date.compareTo(das) < 0 || (date == das && !isE)) date.year else date.year + 1
        return (ly + 2) % 3
    }

    private fun firstAdventSunday(year: Int): LocalDate {
        var d = LocalDate(year, 12, 25)
        d = d.minusDays(1)
        d = d.minusDays(d.weekday() + 3 * 7)
        return d
    }

    private fun getPsalmColORFeast(row: OfficeOfReadings_Feasts, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColORPeriod(row: OfficeOfReadings_Periodical, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColORPsalter(row: OfficeOfReadings_Psalter, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColMFeast(row: MorningPrayer_Feasts, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColMPeriod(row: MorningPrayer_Periodical, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColMPsalter(row: MorningPrayer_Psalter, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColEFeast(row: EveningPrayer_Feasts, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColEPeriod(row: EveningPrayer_Periodical, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColEPsalter(row: EveningPrayer_Psalter, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColNFeast(row: NightPrayer_Feasts, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColNPeriod(row: NightPrayer_Periodical, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            3 -> when (col) {
                "opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_name" -> row.psalm_3__psalm_name
                "summary" -> row.psalm_3__summary
                "verset" -> row.psalm_3__verset
                "verset_address" -> row.psalm_3__verset_address
                "psalm_text" -> row.psalm_3__psalm_text
                "closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getPsalmColNPsalter(row: NightPrayer_Psalter, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_name" -> row.psalm_1__psalm_name
                "summary" -> row.psalm_1__summary
                "verset" -> row.psalm_1__verset
                "verset_address" -> row.psalm_1__verset_address
                "psalm_text" -> row.psalm_1__psalm_text
                "closing_antiphon" -> row.psalm_1__closing_antiphon
                else -> null
            }
            2 -> when (col) {
                "opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_name" -> row.psalm_2__psalm_name
                "summary" -> row.psalm_2__summary
                "verset" -> row.psalm_2__verset
                "verset_address" -> row.psalm_2__verset_address
                "psalm_text" -> row.psalm_2__psalm_text
                "closing_antiphon" -> row.psalm_2__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getBigReadingColFeast(row: OfficeOfReadings_Feasts, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "title" -> row.big_reading_1__title
                "address" -> row.big_reading_1__address
                "summary" -> row.big_reading_1__summary
                "text" -> row.big_reading_1__text
                "responsory_address" -> row.big_reading_1__responsory_address
                "responsory" -> row.big_reading_1__responsory
                else -> null
            }
            2 -> when (col) {
                "title" -> row.big_reading_2__title
                "address" -> row.big_reading_2__address
                "summary" -> row.big_reading_2__summary
                "text" -> row.big_reading_2__text
                "responsory_address" -> row.big_reading_2__responsory_address
                "responsory" -> row.big_reading_2__responsory
                else -> null
            }
            3 -> when (col) {
                "title" -> row.big_reading_3__title
                "address" -> row.big_reading_3__address
                "summary" -> row.big_reading_3__summary
                "text" -> row.big_reading_3__text
                "responsory_address" -> row.big_reading_3__responsory_address
                "responsory" -> row.big_reading_3__responsory
                else -> null
            }
            else -> null
        }
    }

    private fun getBigReadingColPeriod(row: OfficeOfReadings_Periodical, n: Int, col: String): String? {
        return when (n) {
            1 -> when (col) {
                "title" -> row.big_reading_1__title
                "address" -> row.big_reading_1__address
                "summary" -> row.big_reading_1__summary
                "text" -> row.big_reading_1__text
                "responsory_address" -> row.big_reading_1__responsory_address
                "responsory" -> row.big_reading_1__responsory
                else -> null
            }
            2 -> when (col) {
                "title" -> row.big_reading_2__title
                "address" -> row.big_reading_2__address
                "summary" -> row.big_reading_2__summary
                "text" -> row.big_reading_2__text
                "responsory_address" -> row.big_reading_2__responsory_address
                "responsory" -> row.big_reading_2__responsory
                else -> null
            }
            3 -> when (col) {
                "title" -> row.big_reading_3__title
                "address" -> row.big_reading_3__address
                "summary" -> row.big_reading_3__summary
                "text" -> row.big_reading_3__text
                "responsory_address" -> row.big_reading_3__responsory_address
                "responsory" -> row.big_reading_3__responsory
                else -> null
            }
            else -> null
        }
    }

    private fun getMinorFeastCol(row: Any, col: String): String? {
        return when (row) {
            is Terce_Feasts -> when (col) {
                "hymn" -> row.hymn
                "reading_address" -> row.reading_address
                "reading" -> row.reading
                "verset" -> row.verset
                "prayer" -> row.prayer
                "psalm_1__opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_1__psalm_name" -> row.psalm_1__psalm_name
                "psalm_1__summary" -> row.psalm_1__summary
                "psalm_1__verset" -> row.psalm_1__verset
                "psalm_1__verset_address" -> row.psalm_1__verset_address
                "psalm_1__psalm_text" -> row.psalm_1__psalm_text
                "psalm_1__closing_antiphon" -> row.psalm_1__closing_antiphon
                "psalm_2__opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_2__psalm_name" -> row.psalm_2__psalm_name
                "psalm_2__summary" -> row.psalm_2__summary
                "psalm_2__verset" -> row.psalm_2__verset
                "psalm_2__verset_address" -> row.psalm_2__verset_address
                "psalm_2__psalm_text" -> row.psalm_2__psalm_text
                "psalm_2__closing_antiphon" -> row.psalm_2__closing_antiphon
                "psalm_3__opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_3__psalm_name" -> row.psalm_3__psalm_name
                "psalm_3__summary" -> row.psalm_3__summary
                "psalm_3__verset" -> row.psalm_3__verset
                "psalm_3__verset_address" -> row.psalm_3__verset_address
                "psalm_3__psalm_text" -> row.psalm_3__psalm_text
                "psalm_3__closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            is Sext_Feasts -> when (col) {
                "hymn" -> row.hymn
                "reading_address" -> row.reading_address
                "reading" -> row.reading
                "verset" -> row.verset
                "prayer" -> row.prayer
                "psalm_1__opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_1__psalm_name" -> row.psalm_1__psalm_name
                "psalm_1__summary" -> row.psalm_1__summary
                "psalm_1__verset" -> row.psalm_1__verset
                "psalm_1__verset_address" -> row.psalm_1__verset_address
                "psalm_1__psalm_text" -> row.psalm_1__psalm_text
                "psalm_1__closing_antiphon" -> row.psalm_1__closing_antiphon
                "psalm_2__opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_2__psalm_name" -> row.psalm_2__psalm_name
                "psalm_2__summary" -> row.psalm_2__summary
                "psalm_2__verset" -> row.psalm_2__verset
                "psalm_2__verset_address" -> row.psalm_2__verset_address
                "psalm_2__psalm_text" -> row.psalm_2__psalm_text
                "psalm_2__closing_antiphon" -> row.psalm_2__closing_antiphon
                "psalm_3__opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_3__psalm_name" -> row.psalm_3__psalm_name
                "psalm_3__summary" -> row.psalm_3__summary
                "psalm_3__verset" -> row.psalm_3__verset
                "psalm_3__verset_address" -> row.psalm_3__verset_address
                "psalm_3__psalm_text" -> row.psalm_3__psalm_text
                "psalm_3__closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            is None_Feasts -> when (col) {
                "hymn" -> row.hymn
                "reading_address" -> row.reading_address
                "reading" -> row.reading
                "verset" -> row.verset
                "prayer" -> row.prayer
                "psalm_1__opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_1__psalm_name" -> row.psalm_1__psalm_name
                "psalm_1__summary" -> row.psalm_1__summary
                "psalm_1__verset" -> row.psalm_1__verset
                "psalm_1__verset_address" -> row.psalm_1__verset_address
                "psalm_1__psalm_text" -> row.psalm_1__psalm_text
                "psalm_1__closing_antiphon" -> row.psalm_1__closing_antiphon
                "psalm_2__opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_2__psalm_name" -> row.psalm_2__psalm_name
                "psalm_2__summary" -> row.psalm_2__summary
                "psalm_2__verset" -> row.psalm_2__verset
                "psalm_2__verset_address" -> row.psalm_2__verset_address
                "psalm_2__psalm_text" -> row.psalm_2__psalm_text
                "psalm_2__closing_antiphon" -> row.psalm_2__closing_antiphon
                "psalm_3__opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_3__psalm_name" -> row.psalm_3__psalm_name
                "psalm_3__summary" -> row.psalm_3__summary
                "psalm_3__verset" -> row.psalm_3__verset
                "psalm_3__verset_address" -> row.psalm_3__verset_address
                "psalm_3__psalm_text" -> row.psalm_3__psalm_text
                "psalm_3__closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getMinorPeriodCol(row: Any, col: String): String? {
        return when (row) {
            is Terce_Periodical -> when (col) {
                "hymn" -> row.hymn
                "reading_address" -> row.reading_address
                "reading" -> row.reading
                "verset" -> row.verset
                "prayer" -> row.prayer
                "psalm_1__opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_1__psalm_name" -> row.psalm_1__psalm_name
                "psalm_1__summary" -> row.psalm_1__summary
                "psalm_1__verset" -> row.psalm_1__verset
                "psalm_1__verset_address" -> row.psalm_1__verset_address
                "psalm_1__psalm_text" -> row.psalm_1__psalm_text
                "psalm_1__closing_antiphon" -> row.psalm_1__closing_antiphon
                "psalm_2__opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_2__psalm_name" -> row.psalm_2__psalm_name
                "psalm_2__summary" -> row.psalm_2__summary
                "psalm_2__verset" -> row.psalm_2__verset
                "psalm_2__verset_address" -> row.psalm_2__verset_address
                "psalm_2__psalm_text" -> row.psalm_2__psalm_text
                "psalm_2__closing_antiphon" -> row.psalm_2__closing_antiphon
                "psalm_3__opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_3__psalm_name" -> row.psalm_3__psalm_name
                "psalm_3__summary" -> row.psalm_3__summary
                "psalm_3__verset" -> row.psalm_3__verset
                "psalm_3__verset_address" -> row.psalm_3__verset_address
                "psalm_3__psalm_text" -> row.psalm_3__psalm_text
                "psalm_3__closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            is Sext_Periodical -> when (col) {
                "hymn" -> row.hymn
                "reading_address" -> row.reading_address
                "reading" -> row.reading
                "verset" -> row.verset
                "prayer" -> row.prayer
                "psalm_1__opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_1__psalm_name" -> row.psalm_1__psalm_name
                "psalm_1__summary" -> row.psalm_1__summary
                "psalm_1__verset" -> row.psalm_1__verset
                "psalm_1__verset_address" -> row.psalm_1__verset_address
                "psalm_1__psalm_text" -> row.psalm_1__psalm_text
                "psalm_1__closing_antiphon" -> row.psalm_1__closing_antiphon
                "psalm_2__opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_2__psalm_name" -> row.psalm_2__psalm_name
                "psalm_2__summary" -> row.psalm_2__summary
                "psalm_2__verset" -> row.psalm_2__verset
                "psalm_2__verset_address" -> row.psalm_2__verset_address
                "psalm_2__psalm_text" -> row.psalm_2__psalm_text
                "psalm_2__closing_antiphon" -> row.psalm_2__closing_antiphon
                "psalm_3__opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_3__psalm_name" -> row.psalm_3__psalm_name
                "psalm_3__summary" -> row.psalm_3__summary
                "psalm_3__verset" -> row.psalm_3__verset
                "psalm_3__verset_address" -> row.psalm_3__verset_address
                "psalm_3__psalm_text" -> row.psalm_3__psalm_text
                "psalm_3__closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            is None_Periodical -> when (col) {
                "hymn" -> row.hymn
                "reading_address" -> row.reading_address
                "reading" -> row.reading
                "verset" -> row.verset
                "prayer" -> row.prayer
                "psalm_1__opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_1__psalm_name" -> row.psalm_1__psalm_name
                "psalm_1__summary" -> row.psalm_1__summary
                "psalm_1__verset" -> row.psalm_1__verset
                "psalm_1__verset_address" -> row.psalm_1__verset_address
                "psalm_1__psalm_text" -> row.psalm_1__psalm_text
                "psalm_1__closing_antiphon" -> row.psalm_1__closing_antiphon
                "psalm_2__opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_2__psalm_name" -> row.psalm_2__psalm_name
                "psalm_2__summary" -> row.psalm_2__summary
                "psalm_2__verset" -> row.psalm_2__verset
                "psalm_2__verset_address" -> row.psalm_2__verset_address
                "psalm_2__psalm_text" -> row.psalm_2__psalm_text
                "psalm_2__closing_antiphon" -> row.psalm_2__closing_antiphon
                "psalm_3__opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_3__psalm_name" -> row.psalm_3__psalm_name
                "psalm_3__summary" -> row.psalm_3__summary
                "psalm_3__verset" -> row.psalm_3__verset
                "psalm_3__verset_address" -> row.psalm_3__verset_address
                "psalm_3__psalm_text" -> row.psalm_3__psalm_text
                "psalm_3__closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }

    private fun getMinorPsalterCol(row: Any, col: String): String? {
        return when (row) {
            is Terce_Psalter -> when (col) {
                "hymn" -> row.hymn
                "reading_address" -> row.reading_address
                "reading" -> row.reading
                "verset" -> row.verset
                "prayer" -> row.prayer
                "psalm_1__opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_1__psalm_name" -> row.psalm_1__psalm_name
                "psalm_1__summary" -> row.psalm_1__summary
                "psalm_1__verset" -> row.psalm_1__verset
                "psalm_1__verset_address" -> row.psalm_1__verset_address
                "psalm_1__psalm_text" -> row.psalm_1__psalm_text
                "psalm_1__closing_antiphon" -> row.psalm_1__closing_antiphon
                "psalm_2__opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_2__psalm_name" -> row.psalm_2__psalm_name
                "psalm_2__summary" -> row.psalm_2__summary
                "psalm_2__verset" -> row.psalm_2__verset
                "psalm_2__verset_address" -> row.psalm_2__verset_address
                "psalm_2__psalm_text" -> row.psalm_2__psalm_text
                "psalm_2__closing_antiphon" -> row.psalm_2__closing_antiphon
                "psalm_3__opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_3__psalm_name" -> row.psalm_3__psalm_name
                "psalm_3__summary" -> row.psalm_3__summary
                "psalm_3__verset" -> row.psalm_3__verset
                "psalm_3__verset_address" -> row.psalm_3__verset_address
                "psalm_3__psalm_text" -> row.psalm_3__psalm_text
                "psalm_3__closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            is Sext_Psalter -> when (col) {
                "hymn" -> row.hymn
                "reading_address" -> row.reading_address
                "reading" -> row.reading
                "verset" -> row.verset
                "prayer" -> row.prayer
                "psalm_1__opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_1__psalm_name" -> row.psalm_1__psalm_name
                "psalm_1__summary" -> row.psalm_1__summary
                "psalm_1__verset" -> row.psalm_1__verset
                "psalm_1__verset_address" -> row.psalm_1__verset_address
                "psalm_1__psalm_text" -> row.psalm_1__psalm_text
                "psalm_1__closing_antiphon" -> row.psalm_1__closing_antiphon
                "psalm_2__opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_2__psalm_name" -> row.psalm_2__psalm_name
                "psalm_2__summary" -> row.psalm_2__summary
                "psalm_2__verset" -> row.psalm_2__verset
                "psalm_2__verset_address" -> row.psalm_2__verset_address
                "psalm_2__psalm_text" -> row.psalm_2__psalm_text
                "psalm_2__closing_antiphon" -> row.psalm_2__closing_antiphon
                "psalm_3__opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_3__psalm_name" -> row.psalm_3__psalm_name
                "psalm_3__summary" -> row.psalm_3__summary
                "psalm_3__verset" -> row.psalm_3__verset
                "psalm_3__verset_address" -> row.psalm_3__verset_address
                "psalm_3__psalm_text" -> row.psalm_3__psalm_text
                "psalm_3__closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            is None_Psalter -> when (col) {
                "hymn" -> row.hymn
                "reading_address" -> row.reading_address
                "reading" -> row.reading
                "verset" -> row.verset
                "prayer" -> row.prayer
                "psalm_1__opening_antiphon" -> row.psalm_1__opening_antiphon
                "psalm_1__psalm_name" -> row.psalm_1__psalm_name
                "psalm_1__summary" -> row.psalm_1__summary
                "psalm_1__verset" -> row.psalm_1__verset
                "psalm_1__verset_address" -> row.psalm_1__verset_address
                "psalm_1__psalm_text" -> row.psalm_1__psalm_text
                "psalm_1__closing_antiphon" -> row.psalm_1__closing_antiphon
                "psalm_2__opening_antiphon" -> row.psalm_2__opening_antiphon
                "psalm_2__psalm_name" -> row.psalm_2__psalm_name
                "psalm_2__summary" -> row.psalm_2__summary
                "psalm_2__verset" -> row.psalm_2__verset
                "psalm_2__verset_address" -> row.psalm_2__verset_address
                "psalm_2__psalm_text" -> row.psalm_2__psalm_text
                "psalm_2__closing_antiphon" -> row.psalm_2__closing_antiphon
                "psalm_3__opening_antiphon" -> row.psalm_3__opening_antiphon
                "psalm_3__psalm_name" -> row.psalm_3__psalm_name
                "psalm_3__summary" -> row.psalm_3__summary
                "psalm_3__verset" -> row.psalm_3__verset
                "psalm_3__verset_address" -> row.psalm_3__verset_address
                "psalm_3__psalm_text" -> row.psalm_3__psalm_text
                "psalm_3__closing_antiphon" -> row.psalm_3__closing_antiphon
                else -> null
            }
            else -> null
        }
    }
}
