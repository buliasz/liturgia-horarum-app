// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

/**
 * A celebration option for a given day and office.
 *
 * [periodKey] and [rankKey] are language-neutral keys used by the engine;
 * [liturgicalPeriodWeek] and [feastType] are their display labels from the content package.
 */
data class FeastInfo(
    val cursorPosition: Int,
    val periodKey: String,
    val feastPlace: String?,
    val feastName: String?,
    val feastNameSuffix: String?,
    val rankKey: String?,
    val isGeneral: Boolean = true,
    val liturgicalPeriodWeek: String = periodKey,
    val feastType: String? = rankKey
) {
    val id: String get() = "$periodKey-$feastPlace-$feastName-$rankKey-$isGeneral"

    val isSolemnity: Boolean get() = rankKey == RankKeys.SOLEMNITY
    val isSolemnityOrFeast: Boolean get() = rankKey == RankKeys.SOLEMNITY || rankKey == RankKeys.FEAST

    fun matches(other: FeastInfo): Boolean {
        return this.id == other.id || (this.feastName == other.feastName && this.feastPlace == other.feastPlace)
    }

    fun getHtmlDescription(): String {
        if (feastName == null) {
            return liturgicalPeriodWeek
        }
        var ret = ""
        if (feastPlace != null) {
            ret = "$feastPlace"
        }
        if (feastType != null) {
            if (ret.isNotEmpty()) ret += "<br/>"
            ret += "<b>$feastType</b> "
        }
        if (ret.isNotEmpty()) ret += "<br/>"
        ret += "<b>$feastName</b>"
        if (feastNameSuffix != null && feastNameSuffix != "") {
            ret += "<br/>$feastNameSuffix"
        }
        return ret
    }
}

/** A diocese or congregation the user can choose in settings. */
data class PlaceChoice(val id: String, val name: String)

/** Ids of the special place groups every package provides. */
object PlaceGroupIds {
    /** "All dioceses" / "all congregations": show every celebration. */
    const val ALL = "all"
    /** "No congregation". */
    const val NONE = "none"
}

sealed class LiturgyResult {
    /**
     * [missingArrangements]: choices of the Hebdomadarz that could not be followed, because this celebration in this
     * package does not offer the text; [html] shows the default there.
     */
    data class Success(val html: String, val missingArrangements: List<Arrangement> = emptyList()) : LiturgyResult()
    data class SelectionRequired(val feasts: List<FeastInfo>, val officeName: String) : LiturgyResult()
    data class Error(val message: String) : LiturgyResult()
}

sealed class FeastResolution {
    data class Direct(val feast: FeastInfo?) : FeastResolution()
    data class SelectionRequired(val feasts: List<FeastInfo>, val officeName: String) : FeastResolution()
}

/** Psalm shown outside the day's psalmody (invitatory or complementary psalmody). */
data class PsalmInfo(
    val name: String,
    val summary: String,
    val verset: String,
    val versetAddress: String,
    val text: String
)
