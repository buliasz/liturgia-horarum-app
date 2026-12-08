// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.rubrics1962

/** The office of a day according to the rubrics of 1960: what is said at Lauds and at Vespers. */
data class DayOrdo(
    /** Data file of the office of the day (`Sancti/12-08.txt`, `Tempora/Adv2-0.txt`, `Commune/C10.txt`). */
    val winner: String,
    /** Its rank line: name;;rank;;number;;common. */
    val rank: String,
    /** Commemorations at Lauds (data files). */
    val laudsCommemorations: List<String>,
    /** Data file of the office of Vespers: the day's (second Vespers) or the next day's (first Vespers). */
    val vespersWinner: String,
    /** 1: first Vespers (of the next day), 3: second Vespers. */
    val vespera: Int,
    /** Commemorations at Vespers; those of the next day are prefixed with `next:`. */
    val vespersCommemorations: List<String>,
    /** The concurrence as Divinum Officium words it ("Vespera de præcedenti; commemoratio de sequenti"). */
    val concurrence: String,
    /** Name of the office and its class ("Dominica II Adventus, I. classis"). */
    val headline: String,
)

/** The calendar of the Breviarium Romanum according to the rubrics of 1960, read from a package's data files. */
class Breviary1962Calendar(private val data: DoData) {
    /** The ordo of a date (Gregorian year, month 1-12, day). */
    fun ordo(year: Int, month: Int, day: Int): DayOrdo = Ordo1962(data).ordo(year, month, day)

    /** The text of an hour on a date (Latin). */
    fun hour(year: Int, month: Int, day: Int, hour: Hour1962): HourText = Hours1962(data).hour(year, month, day, hour)

    /** The name of the office of a data file (`Sancti/12-08.txt`): the first field of its [Rank]. */
    fun officeName(file: String): String {
        val reader = object : SetupString(data) {}
        return (reader.setupstring(SetupString.LATIN, file)["Rank"] ?: "").substringBefore(";;").trim()
    }
}

/**
 * Occurrence and concurrence of offices according to the rubrics of 1960: a port of `occurrence`, `concurrence`,
 * `climit1960`, `extract_common`, `setheadline` and `rankname` of Divinum Officium (horas/horascommon.pl), limited to
 * the version "Rubrics 1960 - 1960" and the general calendar. Branches of other versions are left out; the order of
 * the remaining conditions follows the Perl code, so that the results stay identical.
 */
internal open class Ordo1962(data: DoData) : SetupString(data) {
    protected val directorium = Directorium(data)

    // State of the Perl code (globals of horascommon.pl).
    /** $C10 of precedence(): the variant of the office of Our Lady on Saturday for the season. */
    protected var c10 = "C10"
    protected var rank = 0.0
    protected var comrank = 0.0
    protected var communetype = ""
    protected var tname = ""
    protected var sname = ""
    protected var sanctoraloffice = false
    protected var trank = mutableListOf<String>()
    protected var srank = mutableListOf<String>()
    protected var trankS = ""
    protected var commemoentries = mutableListOf<String>()
    protected var tempora: Map<String, String> = emptyMap()
    protected var saint: Map<String, String> = emptyMap()
    protected var scriptura = ""
    protected var laudesonly = ""
    protected var transfervigil = ""
    protected var vespera = 0
    protected var cvespera = 0
    protected var tvesp = 0
    protected var svesp = 0
    protected val tomorrowname = mutableListOf("", "", "", "")

    protected var cwinner = ""
    protected var crank = 0.0
    protected var ccommemoentries = mutableListOf<String>()

    protected fun MutableList<String>.at(i: Int): String = getOrElse(i) { "" }
    private fun MutableList<String>.n(i: Int): Double = num(getOrNull(i))
    private fun MutableList<String>.set2(value: Double) {
        while (size < 3) add("")
        this[2] = fmt(value)
    }
    private fun fmt(d: Double): String = if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()
    private fun ranks(s: String?): MutableList<String> = perlSplit(s, ";;").toMutableList()
    protected fun String.has(p: String) = rx(p).containsMatchIn(this)
    protected fun String.hasCs(p: String) = rxCs(p).containsMatchIn(this)

    /** The ordo of one date. A new instance is needed for every date. */
    fun ordo(y: Int, m: Int, d: Int): DayOrdo {
        year = y
        month = m
        day = d
        dayofweek = DoDate.dayOfWeek(day, month, year)
        setDayname()
        c10 = c10For(dayname[0])
        hora = "Laudes"
        occurrence(false)
        winnerSections = officestring(LATIN, winner)
        val headline = headline()
        val lauds = Triple(winner, winnerSections["Rank"] ?: "", commemoentries.toList())

        hora = "Vespera"
        setDayname()
        concurrence()
        val verdict = Regex(".*?(Vespera|A capitulo)", RegexOption.DOT_MATCHES_ALL).replaceFirst(dayname[3], "$1")
            .takeIf { it.contains("Vespera") || it.contains("A capitulo") } ?: ""
        return DayOrdo(
            winner = lauds.first,
            rank = lauds.second,
            laudsCommemorations = lauds.third,
            vespersWinner = winner,
            vespera = vespera,
            vespersCommemorations = commemoentries + ccommemoentries.map { "next:$it" },
            concurrence = verdict,
            headline = headline,
        )
    }

    /** The C10 variant of precedence(). */
    protected fun c10For(week: String): String = "C10" + when {
        week.has("Adv") -> "a"
        month == 1 || (month == 2 && day == 1) -> "b"
        week.has("(Epi|Quad)") -> "c"
        week.has("Pasc") -> "Pasc"
        else -> ""
    }

    protected fun setDayname() {
        dayname.clear()
        dayname.addAll(listOf(DoDate.week(day, month, year), "", "", ""))
    }

    // ---- occurrence ---------------------------------------------------------------------------------

    private fun sancti(x: String) = if (x.isNotEmpty() && !x.has("tempora")) "Sancti/$x" else if (x.isNotEmpty()) "Tempora/" + x.replace("Tempora/", "") else x

    protected fun occurrence(tomorrow: Boolean) {
        var transfer = ""
        var tempTransfer: String
        var transfered = ""
        val sday: String
        val weekname: String
        if (tomorrow) {
            sday = DoDate.nextSday(month, day, year)
            weekname = DoDate.week(day, month, year, tomorrow = true)
            tomorrowname[0] = weekname
            dayofweek = (DoDate.dayOfWeek(day, month, year) + 1) % 7
        } else {
            sday = DoDate.sday(month, day, year)
            weekname = dayname[0]
            dayofweek = DoDate.dayOfWeek(day, month, year)
        }
        val officename = mutableListOf(weekname, "", "", "")
        transfervigil = ""

        var permTransferS = directorium.get("tempora", version, sday).replace(Regex(";;.*"), "")
        Regex("::([a-g])").find(permTransferS)?.let { m ->
            permTransferS = permTransferS.replaceFirst("::${m.groupValues[1]}", "")
            val litdom = m.groupValues[1]
            val (ed, em) = DoDate.easter(year)
            val easter = em * 100 + ed
            val letter = (easter - 319 + if (em == 4) 1 else 0).mod(7)
            val letters = "abcdefg"
            val wanted = if (DoDate.leapYear(year) && Regex("^(?:01|02-[01]|02-2[01239])").containsMatchIn(sday)) letters[(letter - 6).mod(7)] else letters[letter]
            if (!litdom.contains(wanted)) permTransferS = ""
        }
        val permTransfers = perlSplit(permTransferS, "~").map { if (it.isNotEmpty() && !it.has("tempora")) "Sancti/$it" else it }.toMutableList()
        var permTransfer = if (permTransfers.isEmpty()) "" else permTransfers.removeAt(0)

        var transfersS = directorium.get("transfer", version, sday, year)
        val transferSource = Regex(";;(.*)").find(transfersS)?.groupValues?.get(1)
        transfersS = transfersS.replace(Regex(";;(.*)"), "")
        var transfers = perlSplit(transfersS, "~").map(::sancti).toMutableList()
        if (transfersS.isNotEmpty()) {
            if (!transferSource.isNullOrEmpty()) {
                permTransfer = ""
                permTransfers.clear()
            }
            if (transfers.isNotEmpty() && transfers[0].endsWith("v") && !latinFileExists(transfers[0])) {
                if (!(DoDate.leapYear(year) && transfers[0].contains("02-23v"))) {
                    transfervigil = transfers.removeAt(0).removeSuffix("v") + ".txt"
                }
                transfer = ""
            } else {
                transfer = if (transfers.isEmpty()) "" else transfers.removeAt(0)
            }
        }

        // Temporal
        var tday = "Tempora/" + weekname + if (!weekname.has("Nat")) "-$dayofweek" else ""
        tempTransfer = directorium.get("transfer", version, tday, year).ifEmpty { directorium.get("tempora", version, tday) }
        tempTransfer = tempTransfer.replace(Regex(";;.*"), "")
        if (tempTransfer.contains("~")) {
            val tr = perlSplit(tempTransfer, "~").toMutableList()
            tempTransfer = if (tr.isEmpty()) "" else tr.removeAt(0)
            if (tr.isNotEmpty() && tr[0].has("Tempora")) tday = tr.removeAt(0)
            transfers = if (transfers.isNotEmpty()) mutableListOf(transfers.size.toString()) else tr
        }
        var tfile = if (tempTransfer.has("Tempora")) tempTransfer else tday
        if (permTransfer.isNotEmpty() && permTransfer.has("tempora") && directorium.transferred(permTransfer, year, version).isEmpty()) {
            tfile = permTransfer
        } else if (transfer.has("tempora")) {
            tfile = transfer
            transfer = if (transfers.isEmpty()) "" else transfers.removeAt(0)
        } else if (directorium.transferred(tfile, year, version).isNotEmpty()) {
            transfered = tfile
            tfile = ""
        }
        if (tfile.isNotEmpty() && (latinFileExists(tfile) || weekname.has("Epi0"))) {
            tname = "$tfile.txt"
            if (tomorrow) {
                tvesp = 1
                tempora = officestring(LATIN, tname, true)
            } else {
                tvesp = if (hora.has("(Vespera|Completorium)")) 3 else 2
                tempora = officestring(LATIN, tname)
            }
            trankS = tempora["Rank"] ?: ""
            trank = ranks(trankS)
        } else {
            trankS = ""
            tempora = emptyMap()
            tname = ""
            trank = mutableListOf()
        }

        // Sanctoral
        var srankS: String
        commemoentries = perlSplit(directorium.get("kalendar", version, sday), "~").map(::sancti).toMutableList()
        var sfile = if (commemoentries.isEmpty()) "" else commemoentries.removeAt(0)
        if (permTransfer.isNotEmpty() && permTransfer.contains("Sancti") && directorium.transferred(permTransfer, year, version).isEmpty()) {
            sfile = permTransfer
            commemoentries = permTransfers.toMutableList()
        } else if (transfer.contains("Sancti")) {
            sfile = transfer
            commemoentries = transfers.toMutableList()
        } else if (sfile.isNotEmpty() && directorium.transferred(sfile, year, version).isNotEmpty()) {
            transfered = sfile
            sfile = ""
        }
        if ((day == 23 || day == 22) && month == 2 && DoDate.leapYear(year)) {
            sfile = if (sfile.contains("02-23o")) "" else if (sfile.contains("02-23")) "Sancti/02-23r" else sfile
            commemoentries = commemoentries.filter { !it.contains("02-23o") }.toMutableList()
        }

        if ((sfile.isNotEmpty() && latinFileExists(sfile)) || !tempTransfer.hasCs("Tempora")) {
            if (sfile.isNotEmpty()) {
                sname = "$sfile.txt"
                saint = setupstring(LATIN, sname)
                srankS = saint["Rank"] ?: ""
                srank = ranks(srankS)
            } else {
                saint = emptyMap()
                srankS = ""
                srank = mutableListOf()
            }
            if (srank.at(0).has("in.*octava") && Regex("Quad\\d|Quadp3-[3-6]").containsMatchIn(tname)) {
                sfile = if (commemoentries.isEmpty()) "" else commemoentries.removeAt(0)
                if (sfile.isNotEmpty() && latinFileExists(sfile)) {
                    sname = "$sfile.txt"
                    saint = setupstring(LATIN, sname)
                    srankS = saint["Rank"] ?: ""
                    srank = ranks(srankS)
                } else {
                    srankS = ""
                    saint = emptyMap()
                    srank = mutableListOf()
                }
            }
            if (tempTransfer.isNotEmpty() && !tempTransfer.hasCs("Tempora")) {
                tempTransfer = "Sancti/$tempTransfer"
                if (latinFileExists(tempTransfer)) {
                    val tt = setupstring(LATIN, "$tempTransfer.txt")
                    val ttRank = ranks(tt["Rank"])
                    if (ttRank.n(2) >= srank.n(2)) {
                        commemoentries.add(0, sfile)
                        sname = "$tempTransfer.txt"
                        saint = tt
                        srankS = tt["Rank"] ?: ""
                        srank = ttRank
                    } else {
                        commemoentries.add(0, tempTransfer)
                    }
                }
            }
            if (tomorrow) {
                svesp = 1
                if (month == 11 && day == 1) {
                    srank.set2(1.0)
                    srankS = ""
                } else if (month == 12 && day == 23) {
                    srankS = ""
                    saint = emptyMap()
                    sname = ""
                    srank = mutableListOf()
                }
            } else if (hora.has("(Vespera|Completorium)")) {
                svesp = 3
                if ((srankS.has("vigilia") && !sname.hasCs("08\\-09")) ||
                    (srank.n(2) < 2 && trankS.isNotEmpty() && !(month == 1 && day > 6 && day < 13))
                ) {
                    srankS = ""
                    saint = emptyMap()
                    sname = ""
                    srank = mutableListOf()
                } else if (dayofweek == 6 && month == 11 && srankS.has("Omnium Fidelium defunctorum")) {
                    srank.set2(1.0)
                    srankS = ""
                }
            } else {
                svesp = 2
            }

            if ((trank.n(2) >= 6 && srank.n(2) < 6) ||
                (!trankS.has("Dominica(?!.*Trinitatis)|Feria|Sabbato|In Octava") && (trank.n(2) >= 6 && srank.n(2) < 2.1)) ||
                ((srankS.has("vigil") && dayofweek == 0 && month < 12) || (srankS.has("(infra octavam|in octava)") && (month < 12 || day < 25))) ||
                (dayofweek == 0 && ((trank.n(2) >= 6 && srank.n(2) < 6) || (trank.n(2) >= 5 && srank.n(2) < 5)))
            ) {
                srankS = ""
                saint = emptyMap()
                sname = ""
                srank = mutableListOf()
                commemoentries = mutableListOf()
            } else if ((srank.n(2) >= 6 && trank.n(2) < 6 && !(trank.n(2) == 2.1 || trank.n(2) == 3.9 || trank.n(2) == 4.9 || trank.at(0).has("Dominica"))) ||
                (trank.at(0).has("Dominica") && !dayname[0].has("Nat1") && trank.n(2) <= 5 && srank.n(2) >= 5 && (saint["Rule"] ?: "").has("Festum Domini"))
            ) {
                tname = ""
                trankS = ""
                trank = mutableListOf()
                tempora = emptyMap()
            }
        } else {
            srankS = ""
            saint = emptyMap()
            sname = ""
            srank = mutableListOf()
        }

        // In Festo Sanctae Mariae Sabbato
        if (dayofweek == 6 && trank.n(2) < 1.4 && srank.n(2) < 1.4 && transfervigil.isEmpty()) {
            if (!tomorrow) scriptura = tname
            if (trank.n(2) == 1.15) {
                tname = tname.removeSuffix(".txt")
                commemoentries.add(0, tname)
                commemoratio = tname
                comrank = trank.n(2)
            }
            trankS = "Sanctæ Mariæ Sabbato;;Simplex;;1.3;;vide $c10"
            tempora = tempora + ("Rank" to trankS)
            tname = "Commune/$c10.txt"
            trank = ranks(trankS)
        }

        if (tname.has("Nat1") && day > 28) {
            sname = "Tempora/Nat$day"
            saint = setupstring(LATIN, sname)
            srankS = saint["Rank"] ?: ""
            srank = ranks(srankS)
        } else if (dayname[0].hasCs("Adv|Quad") && srank.n(2) > 6 && !sname.hasCs("12-24") && !(saint["Rule"] ?: "").hasCs("Patronus")) {
            srank.set2(6.01)
        }
        if (tname.has("Epi1\\-0") && srank.n(2) == 5.6) srank.set2(2.9)

        sanctoraloffice = when {
            srank.n(2) == 0.0 || srank.n(2) <= 1.1 || trank.at(0).has("Sanctæ Mariæ Sabbato") -> false
            srank.n(2) > trank.n(2) -> true
            trank.at(0).has("Dominica") && !dayname[0].has("Nat1") ->
                (trank.n(2) <= 5 && (srank.n(2) >= 6 || (srank.n(2) >= 5 && (saint["Rule"] ?: "").has("Festum Domini")))) ||
                    srank.at(0).hasCs("Conceptione Immaculata")
            else -> false
        }

        if (sanctoraloffice) {
            rank = srank.n(2)
            officename[1] = "${srank.at(0)} ${srank.at(1)}"
            winner = sname
            vespera = svesp
            extractCommon(srank.at(3), dayname[0].hasCs("Pasc"))
            if (winner.hasCs("01-12t") && hora.has("laudes")) {
                commemoentries.add(0, "Sancti/01-06.txt")
                commemoratio = "Sancti/01-06.txt"
                comrank = 5.6
            } else if (srank.n(2) < 7 && !sname.hasCs("01-01") &&
                trank.n(2) >= (if (srank.n(2) >= 5) 2.1 else 1.5) &&
                !(srank.at(0).has("Sangu") && trank.at(0).has("Cor[dp]"))
            ) {
                commemoentries.add(0, tname)
                commemoratio = tname
                comrank = trank.n(2)
                cvespera = tvesp
                officename[2] = "Commemoratio: ${trank.at(0)}"
                if (tfile.has("Pasc5\\-[13]")) officename[2] = officename[2].replaceFirst(":", " ad Laudes & Matutinum:")
                if (trank.at(0).hasCs("Quattuor.*Sept")) officename[2] = officename[2].replaceFirst(":", " ad Laudes tantum:")
            } else if (commemoentries.isNotEmpty() && commemoentries[0].isNotEmpty()) {
                val transferedC = commemoentries[0]
                commemoratio = "$transferedC.txt"
                val cr = ranks(setupstring(LATIN, "$transferedC.txt")["Rank"])
                comrank = cr.n(2)
                cvespera = svesp
                officename[2] = "Commemoratio: ${cr.at(0)}"
                if (cr.n(2) < 6) officename[2] = officename[2].replaceFirst(":", " ad Laudes tantum:")
            } else if (transfered.isNotEmpty()) {
                if (!hora.has("Vespera|Completorium")) {
                    val t = officestring(LATIN, "$transfered.txt")
                    officename[2] = if (t.isNotEmpty()) "Transfer: ${ranks(t["Rank"]).at(0)}" else "Transfer: $tday file not found"
                }
                commemoratio = ""
                comrank = 0.0
            } else {
                comrank = 0.0
                commemoratio = ""
            }
            if (officename[2].isEmpty() && transfervigil.isNotEmpty()) {
                val vw = setupstring(LATIN, transfervigil)
                Regex("!.*?(Vigilia .*)").find(vw["Oratio Vigilia"] ?: "")?.let { officename[2] = "Commemoratio: ${it.groupValues[1]}" }
            }
            val comm = saint["Commemoratio 2"]?.takeIf { it.isNotEmpty() } ?: saint["Commemoratio"]
            if (officename[2].isEmpty() && !comm.isNullOrEmpty()) {
                var first = comm.split('\n')[0]
                Regex("@([a-z0-9/\\-]+?):", RegexOption.IGNORE_CASE).find(first)?.let {
                    first = "!Commemoratio " + (setupstring(LATIN, "${it.groupValues[1]}.txt")["Officium"] ?: "")
                }
                if (first.startsWith("!Commemoratio ")) {
                    officename[2] = "Commemoratio: " + first.removePrefix("!Commemoratio ")
                    officename[2] = officename[2].replaceFirst(":", " ad Laudes tantum:")
                }
            }
            if ((hora.isEmpty() || hora.has("matutinum") || (officename[2].isEmpty() && !hora.has("Vespera|Completorium"))) && rank < 7 && trank.at(0).isNotEmpty()) {
                scriptura = tname
                if (!runCatching { rx(trank.at(0)).containsMatchIn(officename[2]) }.getOrDefault(false)) officename[3] = "Tempora: ${trank.at(0)}\n"
            }
        } else {
            if (!hora.has("Vespera") && trank.n(2) < 1.5 && transfervigil.isNotEmpty()) {
                // As in Divinum Officium, the vigil's rank is lost here (a hash reference assigned to a hash).
                tname = transfervigil
                trankS = ""
                trank = mutableListOf()
            }
            rank = trank.n(2)
            officename[1] = "${trank.at(0)}\t${trank.at(1)}"
            winner = tname
            vespera = tvesp
            extractCommon(trank.at(3), dayname[0].hasCs("Pasc"))
            if (vespera == 1 && rank >= 6 && comrank < 5) {
                commemoratio = ""
                srank.set2(0.0)
                commemoentries = mutableListOf()
            }
            var climit = climit1960(sname)
            laudesonly = if (srank.at(0).has("vigil") && !srank.at(0).has("Epiph")) {
                if (dayname[0].has("(Adv|Quad[0-6])") || (dayname[0].has("Quadp3") && dayofweek >= 4) || trank.at(0).hasCs("Quattuor Temporum Sept")) " ad Missam tantum" else " ad Laudes tantum"
            } else if (climit == 2) " ad Laudes tantum" else ""
            val rule = tempora["Rule"] ?: ""
            if (srank.n(2) != 0.0 && climit != 0 && !rule.has("omit.*? commemoratio") && !rule.has("No commemoratio")) {
                if (hora.has("laudes") || climit == 1) {
                    commemoentries.add(0, sname)
                    commemoratio = sname
                    comrank = srank.n(2)
                    cvespera = svesp
                }
                val comm = if (srank.at(0).hasCs("^In Commemoratione")) "" else "Commemoratio:"
                officename[2] = "$comm ${srank.at(0)}"
                if ((trank.n(2) >= 5 && srank.n(2) < 2) || climit == 2) officename[2] = officename[2].replaceFirst(":", "$laudesonly:")
                if (officename[2].has("Januarii")) officename[2] = ""
            } else if (commemoentries.isNotEmpty() && commemoentries[0].isNotEmpty() && !rule.has("omit.*? commemoratio") && !rule.has("No commemoratio")) {
                commemoratio = "${commemoentries[0]}.txt"
                climit = climit1960(commemoratio)
                if (climit != 0) {
                    laudesonly = if (climit == 2) " ad Laudes tantum" else ""
                    val cr = ranks(setupstring(LATIN, commemoratio)["Rank"])
                    comrank = cr.n(2)
                    cvespera = svesp
                    officename[2] = "Commemoratio: ${cr.at(0)}"
                    if ((trank.n(2) >= 5 && cr.n(2) < 2) || climit == 2) officename[2] = officename[2].replaceFirst(":", "$laudesonly:")
                } else {
                    commemoratio = ""
                    commemoentries = mutableListOf()
                }
            } else if (transfered.isNotEmpty()) {
                if (!hora.has("Vespera|Completorium")) {
                    val t = officestring(LATIN, "$transfered.txt")
                    officename[2] = if (t.isNotEmpty()) "Transfer: ${ranks(t["Rank"]).at(0)}" else "Transfer: $transfered file not found"
                }
                commemoratio = ""
                comrank = 0.0
            } else {
                commemoratio = ""
                comrank = 0.0
            }
            if (winner.hasCs("Epi1\\-0a") && (hora.has("laudes") || (vespera == 3 && day != 12))) {
                commemoentries.add(0, "Sancti/01-06.txt")
                commemoratio = "Sancti/01-06.txt"
                comrank = 5.6
            }
        }

        if (month == 1 && day < 14 && !officename[0].has("Epi")) officename[0] = "Nat$day"
        if (tomorrow) {
            for (i in 0..3) tomorrowname[i] = officename[i]
        } else {
            for (i in 0..3) dayname[i] = officename[i]
        }
    }

    /** extract_common */
    private fun extractCommon(field: String, paschal: Boolean) {
        var type = ""
        var c = ""
        val genuine = Regex("^(ex|vide)\\s*(?!Sancti)((?:[a-z\\s]*/)?C[0-9]+[a-z]*-*[123]*)", RegexOption.IGNORE_CASE).find(field)
        val pseudo = Regex("(ex|vide)\\s*Sancti(?:M|OP|Cist)?/(.*)\\s*$", RegexOption.IGNORE_CASE).find(field)
        val other = Regex("(ex|vide)\\s*(.*)\\s*$", RegexOption.IGNORE_CASE).find(field)
        when {
            genuine != null -> {
                type = genuine.groupValues[1]
                c = genuine.groupValues[2]
                if (paschal && latinFileExists("Commune/${c}p")) c += "p"
                if (c.isNotEmpty()) c = "Commune/$c.txt"
            }
            pseudo != null -> {
                type = pseudo.groupValues[1]
                c = "Sancti/${pseudo.groupValues[2]}.txt"
            }
            other != null -> {
                type = other.groupValues[1]
                val name = other.groupValues[2].replace(Regex("Tempora(?:M|OP|Cist)?/", RegexOption.IGNORE_CASE), "")
                c = if (!name.has("Sancti|Commune")) "Tempora/$name.txt" else "$name.txt"
            }
        }
        communetype = type
        commune = c
    }

    /** climit1960: 0 no commemoration, 1 commemoration, 2 commemoration at Lauds only. */
    private fun climit1960(c: String): Int {
        if (c.isEmpty()) return 0
        if (!c.has("sancti")) return 1
        if (c.hasCs("7-16") && winner.hasCs("C10")) return 0
        val w = setupstring(LATIN, winner)
        if (!winner.has("tempora|C10")) return 1
        val r = ranks(setupstring(LATIN, c)["Rank"])
        if ((w["Rank"] ?: "").has("Dominica")) {
            if ((!hora.has("(Vespera|Completorium)") && r.n(2) >= 5) || r.n(2) >= 6) return 1
            if (hora.has("Laudes") && r.n(2) >= 5 && rank < 6) return 1
        } else if (r.n(2) >= 6) {
            return 1
        } else if (r.n(2) > 1) {
            return 2
        }
        return 0
    }

    // ---- concurrence --------------------------------------------------------------------------------

    protected fun txt(commemo: String) = if (!latinFileExistsExact(commemo) && !commemo.has("txt$")) "$commemo.txt" else commemo

    /** `-e "$datafolder/Latin/$commemo"`: the name as given is a file (only names with `.txt` are). */
    protected fun latinFileExistsExact(name: String) = name.endsWith(".txt") && latinFileExists(name)

    protected fun concurrence() {
        occurrence(true)
        cwinner = winner
        crank = rank
        val ccomrank = comrank
        val ccommune = commune
        val ccommunetype = communetype
        val ctrank = trank.toMutableList()
        ccommemoentries = commemoentries.toMutableList()
        val csanctoraloffice = sanctoraloffice
        var cwinnerMap = if (csanctoraloffice) saint else tempora
        var cwrank = if (csanctoraloffice) srank.toMutableList() else ctrank.toMutableList()

        occurrence(false)
        var winnerMap = if (sanctoraloffice) saint else tempora
        winnerSections = winnerMap
        val wrank = if (sanctoraloffice) srank.toMutableList() else trank.toMutableList()

        if (wrank.at(0).has("(?<!Albis )In Octava") && (rank > 5 || wrank.at(0).has("Asc|Nat|Cord"))) {
            rank = 4.99
            wrank.set2(4.99)
        }

        if (ctrank.at(0).has("(?<!De )Dominica|Trinitatis") && !ctrank.at(0).has("Dominica Resurrectionis")) {
            if (sanctoraloffice && !srank.at(0).has("infra octavam Nativitatis$")) {
                if (commemoentries.isNotEmpty() && commemoentries[0].has("tempora")) {
                    commemoentries.removeAt(0)
                    if (commemoentries.isNotEmpty()) {
                        commemoratio = commemoentries[0]
                        comrank = ranks(setupstring(LATIN, commemoratio)["Rank"]).n(2)
                    } else {
                        commemoratio = ""
                        comrank = 0.0
                    }
                }
            } else {
                winnerMap = emptyMap()
                winner = ""
                rank = 0.0
            }
            tempora = emptyMap()
            trank = mutableListOf("")
            tname = ""
        }

        val cRule = cwinnerMap["Rule"] ?: ""
        val cRank = cwinnerMap["Rank"] ?: ""
        val wRule = winnerMap["Rule"] ?: ""
        val wRank = winnerMap["Rank"] ?: ""

        if (cRule.has("No prima vespera") ||
            cwrank.n(2) < (if (cwrank.at(0).has("Dominica") || (cRule.has("Festum Domini") && dayofweek == 6)) 5.0 else 6.0) ||
            (cRank.has("Feria|Sabbato|Vigilia|Quat[t]*uor") && !cRank.has("in Vigilia Epi|in octava|infra octavam|Dominica|C10")) ||
            (cRank.has("infra octavam|Vigilia Pent") && !cRank.has("Dominica") && sanctoraloffice == csanctoraloffice &&
                wRank.has("infra octavam|post Octavam Asc|Quat.*Pent|Dominica (Resurrectionis|Pentecostes)")) ||
            winner.hasCs("01-01") ||
            (cRank.has("C10") && wRank.has("C1[01]")) ||
            cRank.has("Dominica Resurrectionis|Patrocinii S. Joseph") ||
            (cRank.has("octav") && !cRank.has("dominica|cum Octava") && cwrank.n(2) < 6)
        ) {
            vespera = 3
            if (!(dayname[2].has("Dominica|Advent|Quadr|Pass|Asc") || (comrank >= 2.1 && !dayname[2].has("ad Laudes|Rogatio")))) dayname[2] = ""
            cwrank = mutableListOf()
            cwinnerMap = emptyMap()
            cwinner = ""
            crank = 0.0
            cvespera = 0
            ccommemoentries = mutableListOf()
        } else if (!sanctoraloffice && !csanctoraloffice && !cwinner.hasCs("C10")) {
            if (crank >= rank || (tempora["Rule"] ?: "").has("No secunda vespera")) {
                vespera = 1
                tvesp = 1
                cvespera = 0
                winner = cwinner
                if (crank < 7 && crank != 6.5 && crank != 6.0 && comrank > 2 && !cRule.has("no commemoratio")) {
                    val hodie = if (comrank >= ccomrank) "hodiernorum tantum" else "tantum"
                    tomorrowname[3] = "Vespera de sequenti; Commemoratio Sanctorum $hodie"
                    dayname[3] = tomorrowname[3]
                } else {
                    tomorrowname[3] = "Vespera de sequenti."
                    commemoentries = mutableListOf()
                    commemoratio = ""
                }
                for (i in 0..3) dayname[i] = tomorrowname[i]
                rank = crank
                commune = ccommune
                communetype = ccommunetype
                cwinner = ""
                cwinnerMap = emptyMap()
            } else {
                vespera = 3
                tvesp = 3
                dayname[3] = "Vespera de Tempore præcedenti; nihil de sequenti"
                cwinnerMap = emptyMap()
                cwrank = mutableListOf()
                cwinner = ""
                crank = 0.0
                cvespera = 0
            }
        } else {
            val cwRankName = cwrank.at(0)
            if (rank >= 6 && crank >= 6 && crank > rank && sanctoraloffice && !csanctoraloffice && cwRankName.has("Dominica")) {
                vespera = 3
                cvespera = 1
                commemoratio = cwinner
                dayname[2] = "Commemoratio: $cwRankName"
                dayname[3] = "Vespera de præcedenti; commemoratio de sequenti" + if (cRank.has("Dominica")) " Dominica" else ""
            } else if ((rank >= (if (dayofweek < 6) 6.0 else 7.0) && crank < 6) ||
                (rank >= 6 && crank != 0.0 && crank < rank && wRule.has("Festum Domini") && cRule.has("Festum Domini")) ||
                (cRank.has("Dominica") && !dayname[0].has("Nat1") && crank <= 5 && rank >= 5 && wRule.has("Festum Domini")) ||
                (rank >= 5 && !winner.has("feria|in.*octava") && crank < 2.1) ||
                (winner.hasCs("Pent02-5") && cwinner.hasCs("07-01\\."))
            ) {
                dayname[3] = "Vespera de præcedenti; nihil de sequenti"
                cwinner = ""
                cwinnerMap = emptyMap()
                vespera = 3
                crank = 0.0
                cvespera = 0
                ccommemoentries = mutableListOf()
            } else if ((rank < 2 && !(rank == 1.15 && winner.has("tempora"))) ||
                ((cwRankName.has("Dominica") || cRule.has("Festum Domini")) &&
                    (rank < (if (crank >= 6) 6.0 else 5.0) || wrank.at(0).has("Dominica") || wRule.has("Festum Domini"))) ||
                (crank >= 6 && !(rank == 1.15 || rank == 2.1 || rank == 2.99 || rank == 3.9 || rank >= 4.2) && !cwRankName.has("Dominica|feria|in.*octava")) ||
                cwinner.hasCs("12-25|01-01") ||
                (crank >= 5 && !(rank == 1.15 || rank == 2.1 || rank >= 2.99) && !cwRankName.has("Dominica|feria|in.*octava"))
            ) {
                for (i in 0..3) dayname[i] = tomorrowname[i]
                vespera = 1
                cvespera = 3
                if ((comrank == 1.15 || comrank == 2.1 || comrank == 2.99 || comrank == 3.9) && !cwinner.hasCs("12-25|01-01") &&
                    !(cwinner.hasCs("07-01") && trank.at(0).hasCs("Sangu|Cor[dp]"))
                ) {
                    dayname[3] = "Vespera de sequenti; commemoratio de off. priv. tantum"
                } else {
                    dayname[3] = "Vespera de sequenti; nihil de præcedenti"
                    commemoratio = ""
                    comrank = 0.0
                    commemoentries = mutableListOf()
                }
                rank = crank
                commune = ccommune
                communetype = ccommunetype
                winner = cwinner
                cwinner = ""
                cwinnerMap = emptyMap()
            } else if (rank >= crank) {
                vespera = 3
                cvespera = 1
                commemoratio = cwinner
                dayname[2] = "Commemoratio: $cwRankName"
                dayname[3] = "Vespera de præcedenti; commemoratio de sequenti" + if (cRank.has("Dominica")) " Dominica" else ""
            } else {
                vespera = 1
                commemoratio = winner
                cvespera = 3
                tomorrowname[2] = "Commemoratio: ${wrank.at(0)}"
                winner = cwinner
                cwinner = commemoratio
                for (i in 0..3) dayname[i] = tomorrowname[i]
                rank = crank
                commune = ccommune
                communetype = ccommunetype
                dayname[3] = "Vespera de sequenti; commemoratio de præcedenti"
            }
        }

        if (hora.has("completorium")) {
            dayname[3] = ""
            dayname[2] = ""
        }

        if (vespera == 3) {
            // In 1960 no commemoration of the next day's saints at second Vespers.
            ccommemoentries = ccommemoentries.filter { false }.toMutableList()
            val ranklimit = when {
                wrank.at(0).has("Dominica|feria|in.*octava") -> 2.0
                rank >= 6 -> 4.2
                rank >= 5 -> 2.1
                else -> 2.0
            }
            commemoentries = commemoentries.mapNotNull { c ->
                if (c.has("tempora") && ((trank.n(2) < 2 && trank.n(2) != 1.15) || trank.at(0).has("Rogatio|Quattuor.*Sept"))) return@mapNotNull null
                val commemo = txt(c)
                val cstr = officestring(LATIN, commemo)
                if (cstr.isEmpty()) return@mapNotNull null
                val cr = ranks(cstr["Rank"])
                val keep = !((cr.n(2) < ranklimit && !(cr.n(2) == 1.15 || cr.n(2) == 2.1 || cr.n(2) == 2.99 || cr.n(2) == 3.9)) ||
                    (cstr["Rule"] ?: "").has("No secunda vespera"))
                if (keep) commemo else null
            }.toMutableList()
        } else {
            val ranklimit = when {
                rank >= 6 && !cwrank.at(0).has("Dominica|feria|in.*octava") -> 4.2
                rank >= 5 && !cwrank.at(0).has("Dominica|feria|in.*octava") -> 2.99
                else -> 2.0
            }
            commemoentries = commemoentries.mapNotNull { c ->
                if (c.has("tempora") && trank.n(2) != 1.15 && (trank.n(2) < 2 || trank.at(0).has("Rogatio|Quattuor.*Sept"))) return@mapNotNull null
                val commemo = txt(c)
                val cstr = officestring(LATIN, commemo)
                if (cstr.isEmpty()) return@mapNotNull null
                val cr = ranks(cstr["Rank"])
                val keep = !((cr.n(2) < ranklimit && !(cr.n(2) == 1.15 || cr.n(2) == 2.1 || cr.n(2) == 2.99 || cr.n(2) == 3.9)) ||
                    (cstr["Rule"] ?: "").has("No secunda vespera") || cr.at(0).has("De VII di|Die VII infra"))
                if (keep) commemo else null
            }.toMutableList()
            val ranklimit2 = when {
                cwrank.at(0).has("Dominica|feria|in.*octava") -> 1.1
                rank >= 6 -> 4.2
                rank >= 5 -> 2.2
                else -> 1.1
            }
            ccommemoentries = ccommemoentries.mapNotNull { c ->
                val commemo = txt(c)
                val cstr = officestring(LATIN, commemo, true)
                val cstrRank = cstr["Rank"] ?: ""
                if ((commemo.has("tempora") || (cstrRank.has("infra octavam") && !cwrank.at(0).has("infra octavam") && !srank.at(0).hasCs("In Commemoratio.*Defunctorum"))) &&
                    !cstrRank.has("Dominica")
                ) return@mapNotNull null
                if (cstr.isEmpty()) return@mapNotNull null
                val cr = ranks(cstrRank)
                val keep = !(cr.n(2) < ranklimit2 || (cstr["Rule"] ?: "").has("No prima vespera") || !cstrRank.has("Dominica") ||
                    (cstrRank.has("Feria|Sabbato|Vigilia|Quat[t]*uor Temp") && !cstrRank.has("in Vigilia Epi|in octava|Dominica")))
                if (keep) commemo else null
            }.toMutableList()
        }
    }

    // ---- headline -----------------------------------------------------------------------------------

    private fun headline(): String {
        val r = winnerSections["Rank"] ?: ""
        val officium = Regex("^(.*?);").find(r)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() } ?: r
        return "$officium, ${rankname()}"
    }

    private fun rankname(): String {
        val latname = (setupstring(LATIN, winner)["Rank"] ?: "").replace(Regex(";;.*", RegexOption.DOT_MATCHES_ALL), "")
        val t = setupstring(LATIN, "Psalterium/Comment.txt")
        val ranktable = perlSplit(t["Festa"], "\n")
        fun table(i: Double) = ranktable.getOrElse(i.toInt()) { "" }
        var rankname: String
        if (!latname.has("(?:Die|Feria|Sabbato|^In Octava)") && (!winner.hasCs("Pasc[07]-[1-6]") || dayofweek == 0)) {
            var i = rank
            if (winner.hasCs("Pasc5-3")) i = 5.0
            if (!winner.hasCs("Pasc5-3") && latname.has("feria")) i = 0.0
            rankname = table(i)
            if (latname.has("Vigilia Epi")) {
                rankname = table(2.0) + " ${t["Vigilia"]} II. ${t["classis"]}"
            } else if (latname.has("^In Vigilia") && rank <= 2.5) {
                rankname = table(1.0)
            }
        } else if (commune.hasCs("C10")) {
            rankname = table(1.0)
        } else if (winner.hasCs("Pasc[07]-[1-6]")) {
            rankname = "${t["Dies Octavæ"]} I. ${t["classis"]}"
        } else if (winner.hasCs("Pasc6-6")) {
            rankname = table(6.0)
        } else if (winner.hasCs("Pasc5-3")) {
            rankname = table(5.0)
        } else if (month == 12 && day > 16 && day < 25 && dayofweek != 0) {
            rankname = table(5.0)
        } else {
            rankname = table(if (rank == 4.9) 5.0 else rank)
        }
        return rankname.replace("\n", "")
    }
}
