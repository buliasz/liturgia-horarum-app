// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import io.github.buliasz.liturgiahorarum.db.AppDatabaseQueries

/** Season of the texts of a Common used in Eastertide (CommonText.season; '' is the rest of the year). */
const val COMMON_SEASON_EASTER = "easter"

/** `saint.<kind>` in the labels of a package is the name of a kind of saints, as shown next to a text for them ("for a bishop"). */
internal const val SAINT_LABEL_PREFIX = "saint."

/**
 * A part of an hour that a memorial without a text of its own may take from the Commons
 * (General Instruction of the Liturgy of the Hours, 235). [fields] are the columns of the part, the main one first;
 * [id] names the part in the saved choices, so it must never change.
 */
enum class CommonElement(val id: String, val fields: List<String>) {
    INVITATORY_ANTIPHON("invitatory-antiphon", listOf("antiphon")),
    HYMN("hymn", listOf("hymn")),
    /** The short reading together with the responsory that answers it. */
    SHORT_READING("short-reading", listOf("reading", "reading_address", "responsory")),
    CANTICLE_ANTIPHON("canticle-antiphon", listOf("opening_canticle_antiphon", "closing_canticle_antiphon")),
    INTERCESSIONS("intercessions", listOf("intercessions")),
}

/**
 * `@common <id> <number>`: in a text of a celebration it stands for that variant (counted from 1) of the same field of
 * the same hour of the Common [commonId]. The database keeps it as written; [LiturgyService] puts the text in its place.
 */
internal data class CommonReference(val commonId: String, val number: Int) {
    override fun toString() = "$PREFIX$commonId $number"

    companion object {
        const val PREFIX = "@common "
        private val syntax = Regex("@common +(\\S+) +([1-9][0-9]{0,2})")

        /** The reference [text] consists of; null for any other text. */
        fun parse(text: String): CommonReference? =
            syntax.matchEntire(text.trim())?.destructured?.let { (id, number) -> CommonReference(id, number.toInt()) }
    }
}

/** The texts one Common offers for a part of an hour: column → text, with the saint's name filled in. */
data class CommonOption(val commonId: String, val commonName: String, val texts: Map<String, String>)

/** A part of the hour with the Commons to choose from, the preferred one first. */
data class CommonChoice(val element: CommonElement, val options: List<CommonOption>)

/**
 * One text of a Common for a part of an hour: its [number] (from 1), the main text as in the package and the kinds of
 * [saints] it is for (none: for every saint).
 */
internal data class CommonVariant(
    val commonId: String, val commonName: String, val number: Int, val source: String, val texts: Map<String, String>,
    val saints: List<String> = emptyList(),
)

/** Reads the Commons of a package. [LiturgyService.commonChoices] knows when they may be used. */
internal class CommonTexts(private val queries: AppDatabaseQueries) {

    private val names: Map<String, String> by lazy { queries.getCommons().executeAsList().associate { it.id to it.name } }

    private val texts = mutableMapOf<String, Map<Triple<String, String, String>, String>>()

    /** (season, hour, field) → text of the Common [id]. */
    private fun textsOf(id: String) = texts.getOrPut(id) {
        queries.getCommonTexts(id).executeAsList().associate { Triple(it.season, it.hour, it.field_) to it.text }
    }

    private val versions = mutableMapOf<String, Map<Triple<String, String, String>, Map<Int, List<String>>>>()

    /** (season, hour, field) → number of the version → the kinds of saints it is for. */
    private fun versionsOf(id: String) = versions.getOrPut(id) {
        queries.getCommonVersions(id).executeAsList().groupBy { Triple(it.season, it.hour, it.field_) }
            .mapValues { (_, rows) -> rows.groupBy({ it.number.toInt() }, { it.saint }) }
    }

    /**
     * The parts of [hour] that may be taken from the Commons [commonIds]. [ownText] gives the text stored with the
     * celebration: a part with a proper text (one that is not a copy of a text of these Commons) is left out.
     */
    fun choices(
        hour: String,
        commonIds: List<String>,
        easter: Boolean,
        ownText: (field: String) -> String?,
        withAlleluia: (String) -> String,
        fillName: (String) -> String,
    ): List<CommonChoice> = elementsOf(hour).mapNotNull { element ->
        val main = element.fields.first()
        val own = ownText(main)
        if (!own.isNullOrBlank() && !isCopy(own, commonIds, hour, main)) return@mapNotNull null
        val options = commonIds.mapNotNull { id ->
            val found = element.fields.mapNotNull { field ->
                textFor(id, hour, field, easter)?.takeIf { it.isNotBlank() }?.let { text ->
                    val named = fillName(text)
                    field to if (easter && field.endsWith("antiphon")) withAlleluia(named) else named
                }
            }.toMap()
            if (main in found) CommonOption(id, names[id] ?: id, found) else null
        }
        if (options.isEmpty()) null else CommonChoice(element, options)
    }

    /** Every text the Commons [commonIds] offer for [element] of [hour]; the texts of one variant belong together. */
    fun variants(
        hour: String, element: CommonElement, commonIds: List<String>, easter: Boolean, fillName: (String) -> String,
    ): List<CommonVariant> = commonIds.flatMap { id ->
        val parts = element.fields.associateWith { textFor(id, hour, it, easter)?.split("|").orEmpty() }
        val mainField = element.fields.first()
        val main = parts.getValue(mainField)
        val season = if (easter && Triple(COMMON_SEASON_EASTER, hour, mainField) in textsOf(id)) COMMON_SEASON_EASTER else ""
        val saints = versionsOf(id)[Triple(season, hour, mainField)].orEmpty()
        main.mapIndexedNotNull { i, source ->
            if (source.isBlank()) return@mapIndexedNotNull null
            val found = parts.mapNotNull { (field, texts) ->
                (texts.getOrNull(i) ?: texts.firstOrNull())?.takeIf { it.isNotBlank() }?.let { field to fillName(it.trim()) }
            }.toMap()
            CommonVariant(id, names[id] ?: id, i + 1, source, found, saints[i + 1].orEmpty())
        }
    }

    /** True when [own], a text of a celebration, is a copy of [source], a text of a Common with its placeholders. */
    fun isCopyOf(own: String, source: String): Boolean = copyPattern(source).matches(plain(own))

    /**
     * The [text] of a celebration with the texts of the Commons in place of its references; null when none of its
     * variants has a text (a Common without a text for Eastertide): the hour then takes the text of the day.
     */
    fun resolve(text: String?, hour: String, field: String, easter: Boolean, fillName: (String) -> String): String? {
        if (text == null || CommonReference.PREFIX !in text) return text
        return text.split("|").mapNotNull { part ->
            val reference = CommonReference.parse(part) ?: return@mapNotNull part
            textFor(reference.commonId, hour, field, easter)?.split("|")?.getOrNull(reference.number - 1)
                ?.takeIf { it.isNotBlank() }?.let(fillName)
        }.takeIf { it.isNotEmpty() }?.joinToString("|")
    }

    private fun textFor(id: String, hour: String, field: String, easter: Boolean): String? {
        val texts = textsOf(id)
        if (!easter) return texts[Triple("", hour, field)]
        // Without texts for Eastertide it is not known what the Common has then.
        if (texts.keys.none { it.first == COMMON_SEASON_EASTER }) return null
        return texts[Triple(COMMON_SEASON_EASTER, hour, field)] ?: texts[Triple("", hour, field)]
    }

    /** True when each variant of [own] is a copy of a text of the Commons [commonIds], of any season. */
    fun isCopy(own: String, commonIds: List<String>, hour: String, field: String): Boolean {
        val patterns = commonIds.flatMap { id -> listOf("", COMMON_SEASON_EASTER).mapNotNull { textsOf(id)[Triple(it, hour, field)] } }
            .flatMap { it.split("|") }.filter { it.isNotBlank() }.map { copyPattern(it) }
        return own.split("|").filter { it.isNotBlank() }.all { part -> patterns.any { it.matches(plain(part)) } }
    }

    companion object {
        /**
         * The [variants] that are not for a saint of the kinds [saints]. Without a known kind, and in a Common that has no
         * version for it, nothing is left out.
         */
        fun unfitting(variants: List<CommonVariant>, saints: Set<String>): List<CommonVariant> =
            variants.groupBy { it.commonId }.values.flatMap { ofCommon ->
                val (fitting, other) = ofCommon.filter { it.saints.isNotEmpty() }.partition { variant -> variant.saints.any { it in saints } }
                if (fitting.isEmpty()) emptyList() else other
            }

        /** `[NAME:genitive]`: the saint's name in that form, `[TITLE:genitive]`: "saint" or "blessed"; no form: nominative. */
        private val placeholder = Regex("\\[(NAME|TITLE)(?::([a-z]+))?]( ?)")

        /** Parts of each hour that a memorial may take from the Commons; the other hours take nothing (236). */
        fun elementsOf(hour: String): List<CommonElement> = when (hour) {
            "invitatory" -> listOf(CommonElement.INVITATORY_ANTIPHON)
            "office-of-readings" -> listOf(CommonElement.HYMN)
            "morning-prayer", "evening-prayer" -> listOf(
                CommonElement.HYMN, CommonElement.SHORT_READING, CommonElement.CANTICLE_ANTIPHON, CommonElement.INTERCESSIONS,
            )
            else -> emptyList()
        }

        /**
         * Puts the saint's name in place of the placeholders. A form the package does not have becomes
         * "N." with the undeclined [title] in brackets.
         */
        fun fillName(text: String, forms: Map<String, String>, title: String): String = placeholder.replace(text) { match ->
            val (kind, form, space) = match.destructured
            val case = form.ifEmpty { "nominative" }
            when (kind) {
                "NAME" -> (forms[case] ?: "N. ($title)") + space
                else -> if (case in forms) forms["title-$case"]?.let { it + space }.orEmpty() else ""
            }
        }

        /** Words only: copies differ in markup, punctuation and the alleluia of Eastertide. */
        private fun plain(text: String): String = text.replace(Regex("<[^>]*>"), " ").lowercase()
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ").replace(Regex("\\ballelu[ij]a\\b"), " ")
            .replace(Regex(" +"), " ").trim()

        private fun copyPattern(text: String): Regex {
            val parts = text.split(placeholder).map { Regex.escape(plain(it)) }
            return Regex(parts.joinToString(" ?.{1,120}? ?"))
        }
    }
}
