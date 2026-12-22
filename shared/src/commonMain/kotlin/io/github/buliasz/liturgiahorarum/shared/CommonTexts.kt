// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import io.github.buliasz.liturgiahorarum.db.AppDatabaseQueries

/** Season of the texts of a Common used in Eastertide (CommonText.season; '' is the rest of the year). */
const val COMMON_SEASON_EASTER = "easter"

/**
 * A part of an hour that a memorial without a text of its own may take from the Commons
 * (General Instruction of the Liturgy of the Hours, 235). [fields] are the columns of the part, the main one first.
 */
enum class CommonElement(val fields: List<String>) {
    INVITATORY_ANTIPHON(listOf("antiphon")),
    HYMN(listOf("hymn")),
    /** The short reading together with the responsory that answers it. */
    SHORT_READING(listOf("reading", "reading_address", "responsory")),
    CANTICLE_ANTIPHON(listOf("opening_canticle_antiphon", "closing_canticle_antiphon")),
    INTERCESSIONS(listOf("intercessions")),
}

/** The texts one Common offers for a part of an hour: column → text, with the saint's name filled in. */
data class CommonOption(val commonId: String, val commonName: String, val texts: Map<String, String>)

/** A part of the hour with the Commons to choose from, the preferred one first. */
data class CommonChoice(val element: CommonElement, val options: List<CommonOption>)

/** Reads the Commons of a package. [LiturgyService.commonChoices] knows when they may be used. */
internal class CommonTexts(private val queries: AppDatabaseQueries) {

    private val names: Map<String, String> by lazy { queries.getCommons().executeAsList().associate { it.id to it.name } }

    private val texts = mutableMapOf<String, Map<Triple<String, String, String>, String>>()

    /** (season, hour, field) → text of the Common [id]. */
    private fun textsOf(id: String) = texts.getOrPut(id) {
        queries.getCommonTexts(id).executeAsList().associate { Triple(it.season, it.hour, it.field_) to it.text }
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

    private fun textFor(id: String, hour: String, field: String, easter: Boolean): String? {
        val texts = textsOf(id)
        if (!easter) return texts[Triple("", hour, field)]
        // Without texts for Eastertide it is not known what the Common has then.
        if (texts.keys.none { it.first == COMMON_SEASON_EASTER }) return null
        return texts[Triple(COMMON_SEASON_EASTER, hour, field)] ?: texts[Triple("", hour, field)]
    }

    private fun isCopy(own: String, commonIds: List<String>, hour: String, field: String): Boolean {
        val patterns = commonIds.flatMap { id -> listOf("", COMMON_SEASON_EASTER).mapNotNull { textsOf(id)[Triple(it, hour, field)] } }
            .flatMap { it.split("|") }.filter { it.isNotBlank() }.map { copyPattern(it) }
        return own.split("|").filter { it.isNotBlank() }.all { part -> patterns.any { it.matches(plain(part)) } }
    }

    companion object {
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
