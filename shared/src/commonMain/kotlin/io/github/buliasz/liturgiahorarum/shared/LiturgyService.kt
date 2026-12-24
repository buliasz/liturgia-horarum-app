// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import io.github.buliasz.liturgiahorarum.content.ContentCompiler
import io.github.buliasz.liturgiahorarum.db.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.DayOfWeek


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

    /** The day a rule `easter-offset` puts its celebration on in [year]; null for a malformed arg. */
    private fun easterOffsetDate(rule: FeastRule, year: Int): LocalDate? =
        rule.arg?.trim()?.toIntOrNull()?.let { getEasterDate(year).plusDays(it) }

    /** Rules `easter-offset` whose celebration falls on [date]. */
    private fun easterOffsetRulesOn(date: LocalDate): List<FeastRule> =
        feastRules[FeastRules.EASTER_OFFSET].orEmpty().filter { it.date != null && easterOffsetDate(it, date.year) == date }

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

    private val teDeumVersions: List<FixedText> by lazy {
        fixedTexts.values.filter { it.key.startsWith("te-deum.") }.sortedBy { it.key.substringAfter('.').toInt() }
    }

    private val marianAnthems: List<FixedText> by lazy {
        fixedTexts.values.filter { it.key.startsWith("marian-anthem.") }.sortedBy { it.key.substringAfter('.').toInt() }
    }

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
        isGeneral: Boolean = true
    ) = FeastInfo(pos, periodKey, place, name, suffix, rankKey, isGeneral, label(periodKey), rankKey?.let { label(it) })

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

    private fun isAdventLentOrEaster(date: LocalDate): Boolean {
        val lp = calculateLiturgicalPeriodWeek(date, false)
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
        if (date.dayOfWeek == DayOfWeek.SUNDAY && isAdventLentOrEaster(date)) return true
        if (isEvening && date.dayOfWeek == DayOfWeek.SATURDAY) {
            val sundayDate = date.plusDays(1)
            if (sundayDate >= palmSunday && sundayDate <= divineMercySunday) return true
            if (isAdventLentOrEaster(sundayDate)) return true
        }
        return false
    }

    /** The ranks stored for a celebration offered with the given rank (an additional memorial is stored as a memorial). */
    private fun dbFeastTypes(feastType: String?): List<String> = when (feastType) {
        RankKeys.ADDITIONAL_MEMORIAL -> listOf(RankKeys.OPTIONAL_MEMORIAL, RankKeys.OBLIGATORY_MEMORIAL)
        else -> listOf(resolveDbFeastType(feastType))
    }

    private fun resolveDbFeastType(feastType: String?): String {
        return when (feastType) {
            RankKeys.ADDITIONAL_MEMORIAL -> RankKeys.OPTIONAL_MEMORIAL
            else -> feastType ?: ""
        }
    }

    private fun resolveFeastDbDate(date: LocalDate, isEvening: Boolean, feastName: String?): String {
        val mmDd = "${date.monthNumber.toString().padStart(2, '0')}-${date.dayOfMonth.toString().padStart(2, '0')}"
        if (feastName != null) {
            easterOffsetRulesOn(date).firstOrNull { it.feast_name == feastName }?.date?.let { return it }
            if (hasRule(FeastRules.LAST_SUNDAY_OF_OCTOBER, feastName)) {
                if (date.monthNumber == 10 && date.dayOfWeek == DayOfWeek.SATURDAY && isEvening && date.dayOfMonth in 24..30) return "10-24"
                if (date.monthNumber == 10 && date.dayOfWeek == DayOfWeek.SUNDAY && date.dayOfMonth in 25..31) return "10-25"
            }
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
            val feastDbDate = resolveFeastDbDate(date, false, feastName)
            val rows = dbFeastTypes(feastType).flatMap { queries.getInvitatoryFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null
        val feastRow = writtenRow?.withCommonTexts(SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek))
        val commemoration = isLentCommemoration(activeFeast, date)
        val feast = if (commemoration) null else feastRow
        val paschal = SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (Invitatory_Feasts) -> String?, periodSel: (Invitatory_Periodical) -> String?, psalterSel: ((Invitatory_Psalter) -> String?)? = null, ant: Boolean = false): String? {
            return feast?.let(feastSel)?.let { if (ant && paschal) withAlleluia(it) else it } ?: periodical?.let(periodSel) ?: (psalterSel?.let { psalter?.let(it) })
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

        combinedText.append("<div>\n")
        combinedText.append("<span class=\"red\">${label("rubric.invitatory-psalm")}</span> ")
        combinedText.append("<select id=\"selectInvitatoryPsalm\" onChange=\"invitatoryPsalmSelected(this.selectedIndex);\">\n")
        for (pInfo in invitatoryPsalms) {
            combinedText.append("  <option>${pInfo.name}</option>\n")
        }
        combinedText.append("</select>\n")
        combinedText.append("<br/><br/></div>\n")

        val texts = HourTexts(
            own = mapOf("antiphon" to feast?.antiphon), day = mapOf("antiphon" to (periodical?.antiphon ?: psalter?.antiphon)), paschal = paschal,
            written = mapOf("antiphon" to writtenRow?.antiphon),
        )
        val choice = textChoices("Invitatory", date, activeFeast, texts)[CommonElement.INVITATORY_ANTIPHON]
        val antiphonVariants = when {
            choice == null -> texts["antiphon"].orEmpty().split("|").map { it.trim() }.filter { it.isNotEmpty() }
            interactive -> choice.options.map { it.texts["antiphon"].orEmpty() }
            else -> listOf(choice.options[choice.selected].texts["antiphon"].orEmpty())
        }
        val defaultAntiphon = if (choice != null && interactive) choice.selected else 0

        if (choice != null && antiphonVariants.size > 1) {
            combinedText.append("<div><span class=\"red\">${label("rubric.antiphon")}</span></div>\n")
            appendChoiceList(combinedText, choice)
        } else if (antiphonVariants.size > 1) {
            combinedText.append("<div>\n")
            combinedText.append("<span class=\"red\">${label("rubric.antiphon")}</span> ")
            combinedText.append("<select id=\"selectInvitatory\" onChange=\"invitatorySelected(this.selectedIndex);\">\n")
            for ((idx, ant) in antiphonVariants.withIndex()) {
                val title = getOptionTitle(ant, idx, label("rubric.antiphon-option"))
                combinedText.append("  <option>$title</option>\n")
            }
            combinedText.append("</select>\n")
            combinedText.append("<br/><br/></div>\n")
        }

        val dbPsalmName = contentOf({ it.psalm_name }, { it.psalm_name }, { null })
        val dbPsalmText = contentOf({ it.psalm }, { it.psalm }, { null })

        fun antiphonClass(idx: Int) = if (choice != null) choice.cssClass(idx) else "invitatory_ant_$idx"

        fun renderInvitatoryPsalmBody(pInfo: PsalmInfo, includeAntiphonIds: Boolean): String {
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
                    val idAttr = if (includeAntiphonIds) "id=\"invitatory_$idx\" " else ""
                    sb.append("<div ${idAttr}class=\"${antiphonClass(idx)}\" style=\"display:$displayStyle;\">\n$text\n</div>\n")
                }
            }
            return sb.toString()
        }

        for ((pIdx, pInfo) in invitatoryPsalms.withIndex()) {
            val pDisplayStyle = if (pIdx == defaultPsalmIdx) "block" else "none"
            val body = renderInvitatoryPsalmBody(pInfo, includeAntiphonIds = (pIdx == defaultPsalmIdx))
            combinedText.append("<div id=\"invitatory_psalm_$pIdx\" style=\"display:$pDisplayStyle;\">\n$body\n</div>\n")
        }

        combinedText.append("<script type=\"text/javascript\">\n")
        combinedText.append("  function invitatoryPsalmSelected(idx) {\n")
        combinedText.append("    for (var i = 0; i < ${invitatoryPsalms.size}; i++) {\n")
        combinedText.append("      var el = document.getElementById('invitatory_psalm_' + i);\n")
        combinedText.append("      if (el) el.style.display = (i === idx) ? 'block' : 'none';\n")
        combinedText.append("    }\n")
        combinedText.append("  }\n")
        combinedText.append("  document.getElementById('selectInvitatoryPsalm').selectedIndex = $defaultPsalmIdx;\n")
        if (choice == null && antiphonVariants.size > 1) {
            combinedText.append("  function invitatorySelected(idx) {\n")
            combinedText.append("    for (var i = 0; i < ${antiphonVariants.size}; i++) {\n")
            combinedText.append("      var els = document.getElementsByClassName('invitatory_ant_' + i);\n")
            combinedText.append("      for (var j = 0; j < els.length; j++) {\n")
            combinedText.append("        els[j].style.display = (i === idx) ? 'block' : 'none';\n")
            combinedText.append("      }\n")
            combinedText.append("    }\n")
            combinedText.append("  }\n")
        }
        combinedText.append("</script>\n")

        appendChoiceScript(combinedText, listOfNotNull(choice).associateBy { it.element })
        return LiturgyResult.Success(finalizeHtml(combinedText.toString()))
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
        val writtenRow = if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, false, feastName)
            val rows = dbFeastTypes(feastType).flatMap { queries.getOfficeOfReadingsFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null
        val feastRow = writtenRow?.withCommonTexts(SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek))
        val commemoration = isLentCommemoration(activeFeast, date)
        val feast = if (commemoration) null else feastRow
        val paschal = SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (OfficeOfReadings_Feasts) -> String?, periodSel: (OfficeOfReadings_Periodical) -> String?, psalterSel: ((OfficeOfReadings_Psalter) -> String?)? = null, ant: Boolean = false): String? {
            return feast?.let(feastSel)?.let { if (ant && paschal) withAlleluia(it) else it } ?: periodical?.let(periodSel) ?: (psalterSel?.let { psalter?.let(it) })
        }

        val lp = activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek
        val isLentVal = SeasonKeys.isLent(lp)
        val isSunday = date.dayOfWeek == DayOfWeek.SUNDAY

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: label(liturgicalPeriodWeek)}</div>")
        combinedText.append("<h2>${label("office.office-of-readings")}</h2>")

        appendOGodCome(combinedText, isLentVal)
        val texts = HourTexts(
            own = mapOf("hymn" to feast?.hymn), day = mapOf("hymn" to (periodical?.hymn ?: psalter?.hymn)), paschal = paschal,
            written = mapOf("hymn" to writtenRow?.hymn),
        )
        val choices = textChoices("OfficeOfReadings", date, activeFeast, texts)
        appendHymn(combinedText, texts["hymn"], choices[CommonElement.HYMN])

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        appendPsalms(combinedText, 
            { i: Int -> contentOf({ getPsalmColORFeast(it, i, "opening_antiphon") }, { getPsalmColORPeriod(it, i, "opening_antiphon") }, { getPsalmColORPsalter(it, i, "opening_antiphon") }, ant = true) },
            { i: Int -> contentOf({ getPsalmColORFeast(it, i, "psalm_name") }, { getPsalmColORPeriod(it, i, "psalm_name") }, { getPsalmColORPsalter(it, i, "psalm_name") }) },
            { i: Int -> contentOf({ getPsalmColORFeast(it, i, "summary") }, { getPsalmColORPeriod(it, i, "summary") }, { getPsalmColORPsalter(it, i, "summary") }) },
            { i: Int -> contentOf({ getPsalmColORFeast(it, i, "verset") }, { getPsalmColORPeriod(it, i, "verset") }, { getPsalmColORPsalter(it, i, "verset") }) },
            { i: Int -> contentOf({ getPsalmColORFeast(it, i, "verset_address") }, { getPsalmColORPeriod(it, i, "verset_address") }, { getPsalmColORPsalter(it, i, "verset_address") }) },
            { i: Int -> contentOf({ getPsalmColORFeast(it, i, "psalm_text") }, { getPsalmColORPeriod(it, i, "psalm_text") }, { getPsalmColORPsalter(it, i, "psalm_text") }) },
            { i: Int -> contentOf({ getPsalmColORFeast(it, i, "closing_antiphon") }, { getPsalmColORPeriod(it, i, "closing_antiphon") }, { getPsalmColORPsalter(it, i, "closing_antiphon") }, ant = true) }
        )

        combinedText.append("<div>${(contentOf({ it.verset }, { it.verset }, { it.verset }) ?: missingText).split("|")[0]}</div><br/>")

        for (i in 1..3) {
            val title = contentOf({ getBigReadingColFeast(it, i, "title") }, { getBigReadingColPeriod(it, i, "title") })
            if (title.isNullOrBlank() && i == 3) continue
            
            combinedText.append("<div><span class=\"red\">${label("rubric.reading-$i")}</span></div><br/>")
            combinedText.append("<table style=\"width:100%\"><tr><td>${title ?: ""}</td>")
            if (settings.isMoreDetailed) {
                contentOf({ getBigReadingColFeast(it, i, "address") }, { getBigReadingColPeriod(it, i, "address") })?.let {
                    combinedText.append("<td align=\"right\"><font color=\"red\">$it</font></td>")
                }
            }
            combinedText.append("</tr></table><br/>\n")

            if (settings.isMoreDetailed) {
                contentOf({ getBigReadingColFeast(it, i, "summary") }, { getBigReadingColPeriod(it, i, "summary") })?.let {
                    combinedText.append("<div align=center><font color=red>$it</font></div><br/>")
                }
            }

            val txt = contentOf({ getBigReadingColFeast(it, i, "text") }, { getBigReadingColPeriod(it, i, "text") })
            combinedText.append(txt?.replace("<div>", "<div class=\"aka\">") ?: missingText)
            combinedText.append("<br/>")

            if (settings.isMoreDetailed) {
                combinedText.append("<table style=\"width:100%\"><tr><td><font color=\"red\">${label("rubric.responsory")}</font></td>")
                contentOf({ getBigReadingColFeast(it, i, "responsory_address") }, { getBigReadingColPeriod(it, i, "responsory_address") })?.let {
                    combinedText.append("<td align=\"right\"><font color=\"red\">$it</font></td>")
                }
                combinedText.append("</tr></table><br/>\n")
            }
            combinedText.append("<div>${(contentOf({ getBigReadingColFeast(it, i, "responsory") }, { getBigReadingColPeriod(it, i, "responsory") }) ?: missingText).split("|")[0]}</div><br/>")
        }

        // A commemoration in Lent: the reading of the saint with its responsory, after those of the weekday.
        val saintReading = if (commemoration) feastRow?.let { getBigReadingColFeast(it, 2, "text") } else null
        if (saintReading != null && activeFeast != null) {
            appendCommemorationTitle(combinedText, activeFeast)
            combinedText.append("<table style=\"width:100%\"><tr><td>${feastRow?.let { getBigReadingColFeast(it, 2, "title") } ?: ""}</td></tr></table><br/>\n")
            combinedText.append(saintReading.replace("<div>", "<div class=\"aka\">"))
            combinedText.append("<br/>")
            feastRow?.let { getBigReadingColFeast(it, 2, "responsory") }?.let {
                combinedText.append("<div>${it.split("|")[0]}</div><br/>")
            }
        }

        if ((isSunday && !isLentVal) || feastType == RankKeys.SOLEMNITY || feastType == RankKeys.FEAST) {
            appendTeDeum(combinedText)
        }

        val prayer = (if (saintReading != null) feastRow?.prayer else null) ?: contentOf({ it.prayer }, { it.prayer })
        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${prayer ?: missingText}<br/><br/></div>\n")
        combinedText.append(fixedText("dismissal"))

        appendChoiceScript(combinedText, choices)
        return LiturgyResult.Success(finalizeHtml(combinedText.toString()))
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
        val writtenRow = if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, false, feastName)
            val rows = dbFeastTypes(feastType).flatMap { queries.getMorningPrayerFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null
        val feastRow = writtenRow?.withCommonTexts(SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek))
        val commemoration = isLentCommemoration(activeFeast, date)
        val feast = if (commemoration) null else feastRow
        val paschal = SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (MorningPrayer_Feasts) -> String?, periodSel: (MorningPrayer_Periodical) -> String?, psalterSel: (MorningPrayer_Psalter) -> String?, ant: Boolean = false): String? {
            return feast?.let(feastSel)?.let { if (ant && paschal) withAlleluia(it) else it } ?: periodical?.let(periodSel) ?: psalter?.let(psalterSel)
        }

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: label(liturgicalPeriodWeek)}</div>")
        combinedText.append("<h2>${label("office.morning-prayer")}</h2>")

        appendOGodCome(combinedText, SeasonKeys.isLent(activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek))
        
        val texts = HourTexts(
            own = feast?.let(::partsOf).orEmpty(), day = partsOf(periodical, psalter), paschal = paschal,
            written = writtenRow?.let(::partsOf).orEmpty(),
        )
        val choices = textChoices("MorningPrayer", date, activeFeast, texts)
        appendHymn(combinedText, texts["hymn"], choices[CommonElement.HYMN])

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        appendPsalms(combinedText, 
            { i: Int -> contentOf({ getPsalmColMFeast(it, i, "opening_antiphon") }, { getPsalmColMPeriod(it, i, "opening_antiphon") }, { getPsalmColMPsalter(it, i, "opening_antiphon") }, ant = true) },
            { i: Int -> contentOf({ getPsalmColMFeast(it, i, "psalm_name") }, { getPsalmColMPeriod(it, i, "psalm_name") }, { getPsalmColMPsalter(it, i, "psalm_name") }) },
            { i: Int -> contentOf({ getPsalmColMFeast(it, i, "summary") }, { getPsalmColMPeriod(it, i, "summary") }, { getPsalmColMPsalter(it, i, "summary") }) },
            { i: Int -> contentOf({ getPsalmColMFeast(it, i, "verset") }, { getPsalmColMPeriod(it, i, "verset") }, { getPsalmColMPsalter(it, i, "verset") }) },
            { i: Int -> contentOf({ getPsalmColMFeast(it, i, "verset_address") }, { getPsalmColMPeriod(it, i, "verset_address") }, { getPsalmColMPsalter(it, i, "verset_address") }) },
            { i: Int -> contentOf({ getPsalmColMFeast(it, i, "psalm_text") }, { getPsalmColMPeriod(it, i, "psalm_text") }, { getPsalmColMPsalter(it, i, "psalm_text") }) },
            { i: Int -> contentOf({ getPsalmColMFeast(it, i, "closing_antiphon") }, { getPsalmColMPeriod(it, i, "closing_antiphon") }, { getPsalmColMPsalter(it, i, "closing_antiphon") }, ant = true) }
        )

        appendShortReading(combinedText, texts, choices[CommonElement.SHORT_READING])
        appendCanticle(combinedText, fixedText("canticle-of-zechariah"), false,
            texts["opening_canticle_antiphon"], texts["closing_canticle_antiphon"], date, false, choices[CommonElement.CANTICLE_ANTIPHON])
        appendIntercessions(combinedText, texts, choices[CommonElement.INTERCESSIONS])

        combinedText.append(fixedText("our-father"))

        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${contentOf({ it.prayer }, { it.prayer }, { it.prayer }) ?: missingText}<br/><br/></div>\n")

        // A commemoration in Lent: the antiphon and the prayer of the saint, after the prayer of the weekday.
        if (commemoration && feastRow != null && activeFeast != null) {
            appendCommemorationTitle(combinedText, activeFeast)
            feastRow.opening_canticle_antiphon?.let {
                combinedText.append("<div><span class=\"red\">${label("rubric.ant")}</span> $it<br/><br/></div>\n")
            }
            feastRow.prayer?.let { combinedText.append("<div class=\"aka\">$it<br/><br/></div>\n") }
        }

        appendChoiceScript(combinedText, choices)
        return LiturgyResult.Success(finalizeHtml(combinedText.toString()))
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
        val writtenRow = if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, true, feastName)
            val rows = dbFeastTypes(feastType).flatMap { queries.getEveningPrayerFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null
        val feastRow = writtenRow?.withCommonTexts(SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek))
        val commemoration = isLentCommemoration(activeFeast, date)
        val feast = if (commemoration) null else feastRow
        val paschal = SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (EveningPrayer_Feasts) -> String?, periodSel: (EveningPrayer_Periodical) -> String?, psalterSel: (EveningPrayer_Psalter) -> String?, ant: Boolean = false): String? {
            return feast?.let(feastSel)?.let { if (ant && paschal) withAlleluia(it) else it } ?: periodical?.let(periodSel) ?: psalter?.let(psalterSel)
        }

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: label(liturgicalPeriodWeek)}</div>")
        combinedText.append("<h2>${label("office.evening-prayer")}</h2>")

        appendOGodCome(combinedText, SeasonKeys.isLent(activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek))
        
        val texts = HourTexts(
            own = feast?.let(::partsOf).orEmpty(), day = partsOf(periodical, psalter), paschal = paschal,
            written = writtenRow?.let(::partsOf).orEmpty(),
        )
        val choices = textChoices("EveningPrayer", date, activeFeast, texts)
        appendHymn(combinedText, texts["hymn"], choices[CommonElement.HYMN])

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        appendPsalms(combinedText, 
            { i: Int -> contentOf({ getPsalmColEFeast(it, i, "opening_antiphon") }, { getPsalmColEPeriod(it, i, "opening_antiphon") }, { getPsalmColEPsalter(it, i, "opening_antiphon") }, ant = true) },
            { i: Int -> contentOf({ getPsalmColEFeast(it, i, "psalm_name") }, { getPsalmColEPeriod(it, i, "psalm_name") }, { getPsalmColEPsalter(it, i, "psalm_name") }) },
            { i: Int -> contentOf({ getPsalmColEFeast(it, i, "summary") }, { getPsalmColEPeriod(it, i, "summary") }, { getPsalmColEPsalter(it, i, "summary") }) },
            { i: Int -> contentOf({ getPsalmColEFeast(it, i, "verset") }, { getPsalmColEPeriod(it, i, "verset") }, { getPsalmColEPsalter(it, i, "verset") }) },
            { i: Int -> contentOf({ getPsalmColEFeast(it, i, "verset_address") }, { getPsalmColEPeriod(it, i, "verset_address") }, { getPsalmColEPsalter(it, i, "verset_address") }) },
            { i: Int -> contentOf({ getPsalmColEFeast(it, i, "psalm_text") }, { getPsalmColEPeriod(it, i, "psalm_text") }, { getPsalmColEPsalter(it, i, "psalm_text") }) },
            { i: Int -> contentOf({ getPsalmColEFeast(it, i, "closing_antiphon") }, { getPsalmColEPeriod(it, i, "closing_antiphon") }, { getPsalmColEPsalter(it, i, "closing_antiphon") }, ant = true) }
        )

        appendShortReading(combinedText, texts, choices[CommonElement.SHORT_READING])
        appendCanticle(combinedText, fixedText("canticle-of-mary"), true,
            texts["opening_canticle_antiphon"], texts["closing_canticle_antiphon"], date, false, choices[CommonElement.CANTICLE_ANTIPHON])
        appendIntercessions(combinedText, texts, choices[CommonElement.INTERCESSIONS])

        combinedText.append(fixedText("our-father"))

        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${contentOf({ it.prayer }, { it.prayer }, { it.prayer }) ?: missingText}<br/><br/></div>\n")

        // A commemoration in Lent: the antiphon and the prayer of the saint, after the prayer of the weekday.
        if (commemoration && feastRow != null && activeFeast != null) {
            appendCommemorationTitle(combinedText, activeFeast)
            feastRow.opening_canticle_antiphon?.let {
                combinedText.append("<div><span class=\"red\">${label("rubric.ant")}</span> $it<br/><br/></div>\n")
            }
            feastRow.prayer?.let { combinedText.append("<div class=\"aka\">$it<br/><br/></div>\n") }
        }

        appendChoiceScript(combinedText, choices)
        return LiturgyResult.Success(finalizeHtml(combinedText.toString()))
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
            val tomorrowDbDate = resolveFeastDbDate(tomorrow, false, feastName)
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
        val feast = if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, true, feastName)
            val rows = dbFeastTypes(feastType).flatMap { queries.getNightPrayerFeasts(feastDbDate, feastName, it).executeAsList() }
            selectFeastRow(rows, activeFeast.feastPlace) { it.feast_place }
        } else null

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        fun contentOf(feastSel: (NightPrayer_Feasts) -> String?, periodSel: (NightPrayer_Periodical) -> String?, psalterSel: (NightPrayer_Psalter) -> String?): String? {
            return feast?.let(feastSel) ?: periodical?.let(periodSel) ?: psalter?.let(psalterSel)
        }

        val combinedText = StringBuilder()
        combinedText.append("<div>$formattedDate</div>")
        combinedText.append("<div>${activeFeast?.getHtmlDescription() ?: label(liturgicalPeriodWeek)}</div>")
        combinedText.append("<h2>${label("office.night-prayer")}</h2>")

        appendOGodCome(combinedText, SeasonKeys.isLent(activeFeast?.periodKey ?: dayInfo.liturgicalPeriodWeek))
        
        appendHymn(combinedText, contentOf({ it.hymn }, { it.hymn }, { it.hymn }))

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        appendPsalms(combinedText, 
            { i: Int -> contentOf({ getPsalmColNFeast(it, i, "opening_antiphon") }, { getPsalmColNPeriod(it, i, "opening_antiphon") }, { getPsalmColNPsalter(it, i, "opening_antiphon") }) },
            { i: Int -> contentOf({ getPsalmColNFeast(it, i, "psalm_name") }, { getPsalmColNPeriod(it, i, "psalm_name") }, { getPsalmColNPsalter(it, i, "psalm_name") }) },
            { i: Int -> contentOf({ getPsalmColNFeast(it, i, "summary") }, { getPsalmColNPeriod(it, i, "summary") }, { getPsalmColNPsalter(it, i, "summary") }) },
            { i: Int -> contentOf({ getPsalmColNFeast(it, i, "verset") }, { getPsalmColNPeriod(it, i, "verset") }, { getPsalmColNPsalter(it, i, "verset") }) },
            { i: Int -> contentOf({ getPsalmColNFeast(it, i, "verset_address") }, { getPsalmColNPeriod(it, i, "verset_address") }, { getPsalmColNPsalter(it, i, "verset_address") }) },
            { i: Int -> contentOf({ getPsalmColNFeast(it, i, "psalm_text") }, { getPsalmColNPeriod(it, i, "psalm_text") }, { getPsalmColNPsalter(it, i, "psalm_text") }) },
            { i: Int -> contentOf({ getPsalmColNFeast(it, i, "closing_antiphon") }, { getPsalmColNPeriod(it, i, "closing_antiphon") }, { getPsalmColNPsalter(it, i, "closing_antiphon") }) }
        )

        combinedText.append("<table style=\"width:100%\"><tr>\n<td><span class=\"red\">${label("rubric.short-reading")}</span></td>\n")
        if (settings.isMoreDetailed) {
            contentOf({ it.reading_address }, { it.reading_address }, { it.reading_address })?.let {
                combinedText.append("<td align=\"right\"><font color=\"red\">$it</font></td>\n")
            }
        }
        combinedText.append("</tr></table><br/>\n")
        combinedText.append("<div class=\"aka\">${contentOf({ it.reading }, { it.reading }, { it.reading }) ?: missingText}<br/><br/></div>\n")

        combinedText.append("<div><span class=\"red\">${label("rubric.short-responsory")}</span><br/><br/></div>\n")
        combinedText.append("<div>${fixedText("compline-responsory")}<br/><br/></div>\n")

        combinedText.append(fixedText("canticle-of-simeon"))

        val solemnityPrayer = if (isSolemnity && date.dayOfWeek != DayOfWeek.SUNDAY && !(isEveOfSolemnity && date.dayOfWeek == DayOfWeek.SATURDAY)) fixedText("compline-solemnity-prayer") else null
        val prayerText = feast?.prayer?.takeIf { it.isNotBlank() } ?: solemnityPrayer ?: contentOf({ it.prayer }, { it.prayer }, { it.prayer })
        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${prayerText ?: missingText}<br/><br/></div>\n")
        
        combinedText.append(fixedText("compline-blessing"))
        
        if (marianAnthems.isNotEmpty()) {
            val selected = date.dayOfYear % marianAnthems.size
            combinedText.append("<div>\n" +
                    "<span class=\"red\">${label("rubric.marian-anthem")}</span> " +
                    "<select id=\"select\" onChange=\"anthemSelected(this.selectedIndex);\">\n" +
                    marianAnthems.joinToString("") { "  <option>${it.title ?: ""}</option>\n" } +
                    "</select>" +
                    "<br/><br/></div>")
            for ((idx, anthem) in marianAnthems.withIndex()) {
                val display = if (idx == selected) "block" else "none"
                combinedText.append("<div id=\"anthem_$idx\" class=\"anthem_variant\" style=\"display:$display;\">${anthem.text}</div>\n")
            }
            combinedText.append("<script type=\"text/javascript\">\n" +
                    "    function anthemSelected(idx) {\n" +
                    "        for (var i = 0; i < ${marianAnthems.size}; i++) {\n" +
                    "            var el = document.getElementById('anthem_' + i);\n" +
                    "            if (el) el.style.display = (i === idx) ? 'block' : 'none';\n" +
                    "        }\n" +
                    "    }\n" +
                    "   document.getElementById(\"select\").selectedIndex = $selected;\n" +
                    "</script>\n")
        }

        return LiturgyResult.Success(finalizeHtml(combinedText.toString()))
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
        val periodical = when(officeName) {
            "Terce" -> queries.getTercePeriodical(liturgicalPeriodWeek, psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
            "Sext" -> queries.getSextPeriodical(liturgicalPeriodWeek, psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
            "None" -> queries.getNonePeriodical(liturgicalPeriodWeek, psalmsWeek, date.weekday().toString()).executeAsList().firstOrNull()
            else -> null
        }
        val feast = if (feastName != null) {
            val feastDbDate = resolveFeastDbDate(date, false, feastName)
            when(officeName) {
                "Terce" -> selectFeastRow(dbFeastTypes(feastType).flatMap { queries.getTerceFeasts(feastDbDate, feastName, it).executeAsList() }, activeFeast.feastPlace) { it.feast_place }
                "Sext" -> selectFeastRow(dbFeastTypes(feastType).flatMap { queries.getSextFeasts(feastDbDate, feastName, it).executeAsList() }, activeFeast.feastPlace) { it.feast_place }
                "None" -> selectFeastRow(dbFeastTypes(feastType).flatMap { queries.getNoneFeasts(feastDbDate, feastName, it).executeAsList() }, activeFeast.feastPlace) { it.feast_place }
                else -> null
            }
        } else null

        if (psalter == null && periodical == null && feast == null) {
            return LiturgyResult.Error(SharedText.noDataForDate(date.formatDisplay()))
        }

        val paschal = SeasonKeys.isEaster(dayInfo.liturgicalPeriodWeek)
        fun contentOf(feastSel: (Any) -> String?, periodSel: (Any) -> String?, psalterSel: ((Any) -> String?)? = null, ant: Boolean = false): String? {
            return feast?.let { feastSel(it) }?.let { if (ant && paschal) withAlleluia(it) else it } ?: periodical?.let { periodSel(it) } ?: psalter?.let { psalterSel?.invoke(it) }
        }

        val isSolemnity = feastType == RankKeys.SOLEMNITY
        val useSundayWeek1Psalms = isSolemnity && (date.dayOfWeek == DayOfWeek.SUNDAY || hasRule(FeastRules.MINOR_HOURS_SUNDAY_PSALMS, feastName, date.mmDd()))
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

        fun minorPsalmCol(i: Int, col: String): String? {
            if (col == "opening_antiphon" || col == "closing_antiphon") {
                return contentOf({ getMinorFeastCol(it, "psalm_${i}__$col") }, { getMinorPeriodCol(it, "psalm_${i}__$col") }, { getMinorPsalterCol(it, "psalm_${i}__$col") })
            }
            val feastVal = feast?.let { getMinorFeastCol(it, "psalm_${i}__$col") }
            if (feastVal != null) return feastVal
            if (useSundayWeek1Psalms && sundayWeek1Periodical != null) {
                return getMinorPeriodCol(sundayWeek1Periodical, "psalm_${i}__$col")
            }
            if (useComplementaryPsalms) {
                val comp = getComplementaryPsalmInfo(i)
                if (comp != null) {
                    return when (col) {
                        "psalm_name" -> comp.name
                        "summary" -> comp.summary
                        "verset" -> comp.verset
                        "verset_address" -> comp.versetAddress
                        "psalm_text" -> comp.text
                        else -> null
                    }
                }
            }
            // The daytime psalms of the four-week psalter (open texts); the Polish texts keep them in the seasons.
            return periodical?.let { getMinorPeriodCol(it, "psalm_${i}__$col") }
                ?: psalter?.let { getMinorPsalterCol(it, "psalm_${i}__$col") }
        }

        val isLentVal = SeasonKeys.isLent(liturgicalPeriodWeek)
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

        appendOGodCome(combinedText, isLentVal)
        
        appendHymn(combinedText, contentOf({ getMinorFeastCol(it, "hymn") }, { getMinorPeriodCol(it, "hymn") }, { getMinorPsalterCol(it, "hymn") }))

        combinedText.append("<div><span class=\"red\">${label("rubric.psalmody")}</span><br/><br/></div>\n")
        appendPsalms(combinedText, 
            { i: Int -> minorPsalmCol(i, "opening_antiphon") },
            { i: Int -> minorPsalmCol(i, "psalm_name") },
            { i: Int -> minorPsalmCol(i, "summary") },
            { i: Int -> minorPsalmCol(i, "verset") },
            { i: Int -> minorPsalmCol(i, "verset_address") },
            { i: Int -> minorPsalmCol(i, "psalm_text") },
            { i: Int -> minorPsalmCol(i, "closing_antiphon") }
        )

        combinedText.append("<table style=\"width:100%\"><tr>\n<td><span class=\"red\">${label("rubric.short-reading")}</span></td>\n")
        if (settings.isMoreDetailed) {
            contentOf({ getMinorFeastCol(it, "reading_address") }, { getMinorPeriodCol(it, "reading_address") }, { getMinorPsalterCol(it, "reading_address") })?.let {
                combinedText.append("<td align=\"right\"><font color=\"red\">$it</font></td>\n")
            }
        }
        combinedText.append("</tr></table><br/>\n")
        combinedText.append("<div class=\"aka\">${contentOf({ getMinorFeastCol(it, "reading") }, { getMinorPeriodCol(it, "reading") }, { getMinorPsalterCol(it, "reading") }) ?: missingText}<br/><br/></div>\n")

        combinedText.append("<div>${(contentOf({ getMinorFeastCol(it, "verset") }, { getMinorPeriodCol(it, "verset") }, { getMinorPsalterCol(it, "verset") }) ?: missingText).split("|")[0]}</div><br/>")

        combinedText.append("<div class=\"centered\"><span class=\"red\">${label("rubric.prayer")}</span><br/><br/></div>\n")
        combinedText.append("<div class=\"aka\">${contentOf({ getMinorFeastCol(it, "prayer") }, { getMinorPeriodCol(it, "prayer") }, { getMinorPsalterCol(it, "prayer") }) ?: missingText}<br/><br/></div>\n")
        combinedText.append(fixedText("dismissal"))

        return LiturgyResult.Success(finalizeHtml(combinedText.toString()))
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

        // Moveable celebrations (`easter-offset`): offered on their day of the year, not on the date of their rows.
        fRows.removeAll { row ->
            feastRules[FeastRules.EASTER_OFFSET].orEmpty().any { r ->
                r.date == row.date && r.feast_name == row.feastName &&
                    (r.feast_place == null || r.feast_place == (row.feastPlace ?: ""))
            }
        }
        for (rule in easterOffsetRulesOn(date)) {
            fRows.addAll(queryFeastHeaderRowsByDate(officeName, rule.date!!).filter { row ->
                row.feastName == rule.feast_name && (rule.feast_place == null || rule.feast_place == (row.feastPlace ?: ""))
            })
        }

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
                        isGeneral = true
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

            // 1b/1c. Transferred celebrations, e.g. Immaculate Conception on Dec 9 only when Dec 8 is Sunday,
            // Holy Family on Dec 30 only when Dec 25 is Sunday (no Sunday in Christmas Octave)
            val activeIfSunday = findRule(FeastRules.ACTIVE_IF_SUNDAY, fn, row.date)
            if (activeIfSunday != null && row.date == mmDd) {
                val (m, d) = activeIfSunday.arg!!.split('-').map { it.toInt() }
                if (LocalDate(date.year, m, d).dayOfWeek != DayOfWeek.SUNDAY) continue
            }

            // 2. Saturday BVM on weekdays (only allowed on Saturday daytime)
            if (hasRule(FeastRules.SATURDAY_MEMORIAL, fn) && ft.contains(RankKeys.OPTIONAL_MEMORIAL)) {
                if (!isSaturday || isEvening) continue
            }

            // 3. Sunday precedence: Sunday office suppresses any celebration lower than Solemnity
            if (isSundayOffice && !ft.contains(RankKeys.SOLEMNITY)) {
                continue
            }

            // 4. Privileged liturgical days impede even Solemnities
            if (isPrivilegedDayImpedingSolemnity(date, isEvening) && !hasRule(FeastRules.NOT_IMPEDED, fn)) {
                continue
            }

            // 5. In Late Advent (Dec 17-24) and Christmas Octave (Dec 29-31), optional memorials become additional
            // memorials; on the weekdays of Lent every memorial does (it is only commemorated, see isLentCommemoration)
            val effectiveFeastType = if (
                !isSundayOffice && (
                    (isLateAdventOrChristmasOctave && ft == RankKeys.OPTIONAL_MEMORIAL) ||
                    (isLentWeekday && (ft == RankKeys.OPTIONAL_MEMORIAL || ft == RankKeys.OBLIGATORY_MEMORIAL))
                )
            ) {
                RankKeys.ADDITIONAL_MEMORIAL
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

        // A local obligatory memorial elsewhere celebrated as a feria: offer the feria for that place.
        val feriaOptionPlace = if (isSundayOffice) null else fRows.firstNotNullOfOrNull { row ->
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

        val filteredCandidates = candidates.mapNotNull { filterFeast(it) }
        if (!isEvening) {
            return filterHighestRank(filteredCandidates)
        }

        val todayFeasts = getAvailableFeastsFromSuffixedTables("MorningPrayer", date)
        val allowedIds = filterHighestRank(filteredCandidates).mapTo(mutableSetOf()) { it.id }
        allowedIds.addAll(
            filteredCandidates
                .filter { candidate ->
                    candidate.feastName != null && todayFeasts.any { it.matches(candidate) }
                }
                .map { it.id }
        )

        return filteredCandidates.filter { it.id in allowedIds }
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

        return FeastResolution.Direct(eveningFeasts.first())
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
     * A memorial on a weekday of Lent is only commemorated: the office is that of the weekday, and the reading,
     * the antiphon and the prayer of the saint may be added (General Instruction of the Liturgy of the Hours, 239).
     */
    private fun isLentCommemoration(feast: FeastInfo?, date: LocalDate): Boolean =
        feast?.rankKey == RankKeys.ADDITIONAL_MEMORIAL && SeasonKeys.isLent(calculateLiturgicalPeriodWeek(date, false))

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
        val dbDate = resolveFeastDbDate(date, isEvening, name)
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
            withAlleluia = ::withAlleluia,
            fillName = commons.fillName,
        )
    }

    /** The Commons a memorial may use at an hour, the preferred one first. */
    private class MemorialCommons(val hour: String, val ids: List<String>, val fillName: (String) -> String)

    /** Null when the celebration takes nothing from the Commons (see [commonChoices]). */
    private fun commonsOf(officeName: String, date: LocalDate, feast: FeastInfo?): MemorialCommons? {
        val name = feast?.feastName ?: return null
        if (feast.rankKey !in RankKeys.memorials || isOnlyCommemorated(date)) return null
        val hour = ContentCompiler.hours.firstOrNull { it.second == officeName }?.first ?: return null
        val dbDate = resolveFeastDbDate(date, officeName == "EveningPrayer", name)
        val ranks = dbFeastTypes(feast.rankKey)
        fun hasRank(rowRank: String?) = rowRank.orEmpty().split('|').any { it in ranks }

        val links = queries.getFeastCommons(dbDate, name).executeAsList().filter { hasRank(it.feast_type) }
        val link = selectFeastRow(links, feast.feastPlace) { it.feast_place } ?: return null
        val ids = links.filter { it.feast_place == link.feast_place && it.feast_name_suffix == link.feast_name_suffix &&
            it.feast_type == link.feast_type }.map { it.common_id }
        val forms = queries.getFeastNameForms(dbDate, name).executeAsList()
            .filter { it.feast_place == link.feast_place && it.feast_name_suffix == link.feast_name_suffix && it.feast_type == link.feast_type }
            .associate { it.form to it.text }
        return MemorialCommons(hour, ids) { CommonTexts.fillName(it, forms, label(name)) }
    }

    /** True when the package has Commons, so that memorials have texts to choose from. */
    val hasCommons: Boolean by lazy { queries.getCommons().executeAsList().isNotEmpty() }

    /**
     * Texts of the parts of an hour by column: of the celebration ([own]) and of the weekday ([day]). [written] are those of
     * the celebration as they are in the package, with the references to the Commons.
     */
    private inner class HourTexts(
        own: Map<String, String?>, val day: Map<String, String?>, val paschal: Boolean, private val written: Map<String, String?>,
    ) {
        val own: Map<String, String?> = own.mapValues { (field, text) -> alleluia(field, text) }

        /** What the hour has without any choice: the text of the celebration, or else of the weekday. */
        operator fun get(field: String): String? = own[field] ?: day[field]

        /** Whether the celebration refers here to a text its Common does not have in this season. */
        fun isMissingInCommon(field: String): Boolean = own[field] == null && CommonReference.PREFIX in written[field].orEmpty()

        fun alleluia(field: String, text: String?): String? =
            if (text != null && paschal && field.endsWith("antiphon")) withAlleluia(text) else text
    }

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
        "reading_address" to (season?.reading_address ?: psalter?.reading_address),
        "responsory" to (season?.responsory ?: psalter?.responsory),
        "opening_canticle_antiphon" to (season?.opening_canticle_antiphon ?: psalter?.opening_canticle_antiphon),
        "closing_canticle_antiphon" to (season?.closing_canticle_antiphon ?: psalter?.closing_canticle_antiphon),
        "intercessions" to (season?.intercessions ?: psalter?.intercessions),
    )

    private fun partsOf(season: EveningPrayer_Periodical?, psalter: EveningPrayer_Psalter?): Map<String, String?> = mapOf(
        "hymn" to (season?.hymn ?: psalter?.hymn),
        "reading" to (season?.reading ?: psalter?.reading),
        "reading_address" to (season?.reading_address ?: psalter?.reading_address),
        "responsory" to (season?.responsory ?: psalter?.responsory),
        "opening_canticle_antiphon" to (season?.opening_canticle_antiphon ?: psalter?.opening_canticle_antiphon),
        "closing_canticle_antiphon" to (season?.closing_canticle_antiphon ?: psalter?.closing_canticle_antiphon),
        "intercessions" to (season?.intercessions ?: psalter?.intercessions),
    )

    /**
     * The parts of the hour the user may choose for the memorial [feast]: from its Commons or from the weekday
     * (General Instruction of the Liturgy of the Hours, 235). A part with a proper text is left out. The text given in
     * the memorial stands for the text of the Common it is a copy of; when it differs from what the Common has in this
     * season, it is an option of its own, so that nothing changes until the user chooses. Where the memorial refers to a text
     * its Common does not have in this season, the text of the weekday comes first.
     */
    private fun textChoices(officeName: String, date: LocalDate, feast: FeastInfo?, texts: HourTexts): Map<CommonElement, TextChoice> {
        val commons = commonsOf(officeName, date, feast) ?: return emptyMap()
        fun isProper(field: String): Boolean =
            texts.own[field]?.takeIf { it.isNotBlank() }?.let { !commonTexts.isCopy(it, commons.ids, commons.hour, field) } ?: false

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
                TextOption("${TextOption.COMMON_PREFIX}${variant.commonId}$number", variant.commonName, found)
            }.toMutableList()

            var given: String? = null
            val inMemorial = mutableListOf<TextOption>()
            if (!texts.own[main].isNullOrBlank()) variantsOf { texts[it] }.forEach { written ->
                val copied = fromCommons.indexOfFirst { commonTexts.isCopyOf(written.getValue(main), it.source) }
                val option = if (copied >= 0) options[copied].copy(texts = written).also { options[copied] = it }
                    else numbered(TextOption.MEMORIAL, SharedText.memorialText(contentLanguage), inMemorial.size, written).also { inMemorial += it }
                if (given == null) given = option.id
            }
            if (options.isEmpty() && inMemorial.isEmpty()) return@mapNotNull null
            options.addAll(0, inMemorial)
            val ofDay = variantsOf { texts.day[it] }
            ofDay.forEachIndexed { i, day -> options += numbered(TextOption.WEEKDAY, SharedText.weekdayText(contentLanguage), i, day) }

            // A proper responsory stays with whichever reading is chosen.
            val responsory = texts.own["responsory"].takeIf { element == CommonElement.SHORT_READING && isProper("responsory") }
            val all = titled(if (responsory == null) options else options.map { it.copy(texts = it.texts + ("responsory" to responsory)) }, main)

            val key = TextChoice.key(date, commons.hour, feast?.feastPlace, feast?.feastName.orEmpty(), element)
            fun indexOf(id: String?) = all.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            val selected = indexOf(settings.getTextChoice(key))
                ?: indexOf(TextOption.WEEKDAY).takeIf { !settings.preferCommonTexts || texts.isMissingInCommon(main) }
                ?: indexOf(given) ?: 0
            element to TextChoice(key, element, all, selected)
        }.toMap()
    }

    private fun numbered(id: String, name: String, index: Int, texts: Map<String, String>) =
        TextOption(if (index == 0) id else "$id/${index + 1}", name, texts)

    /** [options] with a title for each of the texts that come from one source; the same beginnings get the line that differs. */
    private fun titled(options: List<TextOption>, main: String): List<TextOption> =
        options.groupBy { it.id.substringBefore('/') }.values.flatMap { group ->
            if (group.size == 1) return@flatMap group
            fun tidy(title: String) = title.replace(Regex("[ ,;*/]+\\.\\.\\.$"), "...")
            val titles = group.associate { it.id to tidy(getOptionTitle(it.texts.getValue(main), it.number - 1)) }.toMutableMap()
            group.groupBy { titles.getValue(it.id).substringAfter(". ") }.values.filter { it.size > 1 }.forEach { same ->
                TextTitles.differences(same.map { it.texts.getValue(main) }).forEachIndexed { i, difference ->
                    if (difference == null) return@forEachIndexed
                    val line = tidy(shortened(difference.line, 25))
                    val told = difference.stanza?.let { SharedText.stanzaText(contentLanguage, it, line) } ?: line
                    titles[same[i].id] = "${tidy(getOptionTitle(same[i].texts.getValue(main), same[i].number - 1, maxLength = 18))} ($told)"
                }
            }
            group.map { it.copy(title = titles.getValue(it.id)) }
        }

    /** The list of the options of [choice]; the closed list always shows the chosen one. */
    private fun appendChoiceList(sb: StringBuilder, choice: TextChoice?) {
        if (choice == null || !interactive || choice.options.size < 2) return
        sb.append("<div><select class=\"text-choice\" style=\"max-width:100%;\" data-key=\"${escapeAttribute(choice.key)}\" ")
        sb.append("data-part=\"${choice.element.id}\" onChange=\"textChoiceSelected(this, true);\">\n")
        choice.options.forEachIndexed { i, option ->
            val grouped = option.title != null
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
    private fun appendChoiceScript(sb: StringBuilder, choices: Map<CommonElement, TextChoice>) {
        if (!interactive || choices.values.none { it.options.size > 1 }) return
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

    /**
     * In Eastertide an antiphon of a celebration of the saints ends with alleluia (General Instruction of the
     * Liturgy of the Hours, 120): it is added when the text of the package does not have it already.
     */
    private fun withAlleluia(text: String): String {
        val word = labels["rubric.alleluia"]?.trim()?.trimEnd('.', '!')?.lowercase()
        if (word.isNullOrEmpty()) return text
        val ending = Regex("^(.*?)([.!?;:,]?)((?:\\s|<[^>]*>|†)*)$", RegexOption.DOT_MATCHES_ALL)
        return text.split("|").joinToString("|") { part ->
            if (part.isBlank() || part.contains(word, ignoreCase = true) || part.contains("allelu", ignoreCase = true)) part
            else ending.matchEntire(part)?.let { m ->
                val (body, stop, tail) = m.destructured
                "$body, $word${stop.ifEmpty { "." }.let { if (it == "," || it == ";" || it == ":") "." else it }}$tail"
            } ?: part
        }
    }

    private fun appendOGodCome(sb: StringBuilder, isL: Boolean) {
        sb.append(fixedText("o-god-come"))
        if (!isL) {
            sb.append("<div>${label("rubric.alleluia")}<br/><br/></div>")
        } else {
            sb.append("<br/>")
        }
    }

    private fun appendPsalms(
        sb: StringBuilder,
        oa: (Int) -> String?,
        pn: (Int) -> String?,
        s: (Int) -> String?,
        v: (Int) -> String?,
        va: (Int) -> String?,
        pt: (Int) -> String?,
        ca: (Int) -> String?
    ) {
        for (i in 1..3) {
            oa(i)?.let { sb.append("<div class=\"aka\"><span class=\"red\">$i ${label("rubric.ant-numbered")} </span>$it</div>") }
            pn(i)?.let { sb.append("<div class=\"centered\"><p><span class=\"red\">$it</span></p></div>") }
            if (settings.isMoreDetailed) {
                s(i)?.let { sb.append("<div align=center><font color=red>$it</font></div>") }
                v(i)?.let { valStr ->
                    sb.append("<div class=aka><i>$valStr</i>")
                    va(i)?.let { addr -> sb.append(" ($addr)") }
                    sb.append("\n</div><br/>")
                }
            }
            pt(i)?.let { sb.append(it) }
            ca(i)?.let { sb.append("<div class=\"aka\"><span class=\"red\">${label("rubric.ant")} </span>$it<br/><br/></div>") }
        }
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

    private fun appendHymn(sb: StringBuilder, hymnRaw: String?, choice: TextChoice? = null) {
        if (choice != null) {
            sb.append("<div> <span class=\"red\">${label("rubric.hymn")}</span><br/><br/></div>\n")
            appendChoiceList(sb, choice)
            sb.append(choiceHtml(choice, { null }) { text -> "<div>${text("hymn")}</div>\n" })
            return
        }
        if (hymnRaw.isNullOrBlank()) {
            if (missingText.isNotEmpty()) sb.append("<div> <span class=\"red\">${label("rubric.hymn")}</span><br/><br/></div>\n<div>$missingText</div>\n")
            return
        }

        val variants = hymnRaw.split("|").map { it.trim() }.filter { it.isNotEmpty() }
        if (variants.isEmpty()) return

        if (variants.size == 1) {
            sb.append("<div> <span class=\"red\">${label("rubric.hymn")}</span><br/><br/></div>\n")
            sb.append("<div>${variants[0]}</div>\n")
            return
        }

        sb.append("<div>\n")
        sb.append("<span class=\"red\">${label("rubric.hymn")}</span> ")
        sb.append("<select id=\"selectHymn\" onChange=\"hymnSelected(this.selectedIndex);\">\n")
        for ((idx, variant) in variants.withIndex()) {
            val title = getOptionTitle(variant, idx)
            sb.append("  <option>$title</option>\n")
        }
        sb.append("</select>\n")
        sb.append("<br/><br/></div>\n")

        for ((idx, variant) in variants.withIndex()) {
            val displayStyle = if (idx == 0) "block" else "none"
            sb.append("<div id=\"hymn_$idx\" class=\"hymn_variant\" style=\"display:$displayStyle;\">\n")
            sb.append(variant)
            sb.append("\n</div>\n")
        }

        sb.append("<script type=\"text/javascript\">\n")
        sb.append("  function hymnSelected(idx) {\n")
        sb.append("    for (var i = 0; i < ${variants.size}; i++) {\n")
        sb.append("      var el = document.getElementById('hymn_' + i);\n")
        sb.append("      if (el) el.style.display = (i === idx) ? 'block' : 'none';\n")
        sb.append("    }\n")
        sb.append("  }\n")
        sb.append("</script>\n")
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
