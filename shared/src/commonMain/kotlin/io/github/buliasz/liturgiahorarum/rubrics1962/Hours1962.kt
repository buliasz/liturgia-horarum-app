// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.rubrics1962

/** The hours of the Breviarium Romanum, in the names Divinum Officium gives them. */
/** The kinds of Matins lessons of gettype1960 (specmatins.pl). */
private const val LT1960_DEFAULT = 0
private const val LT1960_FERIAL = 1
private const val LT1960_SUNDAY = 2
private const val LT1960_SANCTORAL = 3
private const val LT1960_OCTAVEII = 4

/** The hours of the Breviarium Romanum: [doName] as Divinum Officium names them, [latinName] as shown. */
enum class Hour1962(val doName: String, val latinName: String) {
    MATUTINUM("Matutinum", "Matutinum"),
    LAUDES("Laudes", "Laudes"),
    PRIMA("Prima", "Prima"),
    TERTIA("Tertia", "Tertia"),
    SEXTA("Sexta", "Sexta"),
    NONA("Nona", "Nona"),
    VESPERA("Vespera", "Vesperae"),
    COMPLETORIUM("Completorium", "Completorium"),
}

/**
 * The text of one hour: its parts in order. A part is a fragment of HTML as Divinum Officium prints one cell of
 * the hour: lines separated by `<br/>` or newlines, with `<font class='…'>` for the red, large, small and
 * initial letters (`red`, `large`, `small`, `smallblack`, `initiale`, `italic`, `cross`).
 */
class HourText(val hour: Hour1962, val parts: List<String>)

/**
 * The hours of the Breviarium Romanum according to the rubrics of 1960 (Latin): a port of horas.pl, specials.pl,
 * the files of specials/, horasscripts.pl and the printing of webdia.pl of Divinum Officium, limited to the version
 * "Rubrics 1960 - 1960", Latin only and the default options of horas.setup (no priest, numbers of verses, no
 * flexa marks). The order of the conditions follows the Perl code, so that the text stays identical.
 *
 * A new instance is needed for every hour of every day, as Divinum Officium computes every page afresh.
 */
internal class Hours1962(data: DoData) : Ordo1962(data) {

    // ---- State of the Perl code ---------------------------------------------------------------------

    /** %winner, %commemoratio, %commune, %scriptura of precedence(). */
    private var wmap: MutableMap<String, String> = mutableMapOf()
    private var cmap: Map<String, String> = emptyMap()
    private var communeMap: Map<String, String> = emptyMap()
    private var smap: Map<String, String> = emptyMap()
    private var rule = ""
    private var communerule = ""
    private var duplex = 0
    private var laudes = 0

    /** @s of specials(): the script being built. */
    private val s = mutableListOf<String>()
    private var label = ""
    private var litaniaflag = false
    /** $main::precesferiales (preces.pl, specials.pl, orationes.pl). */
    private var precesferiales = false
    /** The lexical $precesferiales of horasscripts.pl, a different variable. */
    private var precesferialesScript = false
    private var psalmnum1 = 0
    private var octavam = ""
    private var collectcount = 0

    private val translations by lazy { setupstring(LATIN, "Psalterium/Common/Translate.txt") }
    private val prayers by lazy { setupstring(LATIN, "Psalterium/Common/Prayers.txt") }
    private val rubrics by lazy { setupstring(LATIN, "Psalterium/Common/Rubricae.txt") }
    private val precesTexts by lazy { setupstring(LATIN, "Psalterium/Special/Preces.txt") }
    private val comments by lazy { setupstring(LATIN, "Psalterium/Comment.txt") }
    private val alleluiaRegexp by lazy { "(?:" + Regex.escape(alleluia().lowercase()).let { lit -> lit } + "|allel[uú][ij]a)" }
    private val omitRegexp by lazy {
        val omits = perlSplit(comments["Preces"], "\n").getOrElse(1) { "" } + "|" + perlSplit(comments["Suffragium"], "\n").getOrElse(0) { "" }
        Regex("(?<![\\p{L}\\p{N}_])(?:$omits)(?![\\p{L}\\p{N}_])")
    }

    private fun Map<String, String>.v(k: String) = this[k] ?: ""

    /** The length in chars of the first code point of [t] (1 or 2). */
    private fun firstCodePointLength(t: String): Int = if (t.length > 1 && t[0].isHighSurrogate() && t[1].isLowSurrogate()) 2 else 1

    // ---- Entry --------------------------------------------------------------------------------------

    /** The text of [hour] on the date. */
    fun hour(y: Int, m: Int, d: Int, hour: Hour1962): HourText {
        year = y
        month = m
        day = d
        hora = hour.doName
        precedence()
        val script = getordinarium(hora)
        val built = specials(script)
        return HourText(hour, printContent(built))
    }

    // ---- precedence (horascommon.pl) ------------------------------------------------------------------

    private fun precedence() {
        dayofweek = DoDate.dayOfWeek(day, month, year)
        dayname.clear()
        dayname.addAll(listOf(DoDate.week(day, month, year), "", "", ""))
        c10 = c10For(dayname[0])
        if (hora.has("vespera|completorium")) concurrence() else occurrence(false)

        duplex = when {
            dayname[1].isNotEmpty() && !dayname[1].has("duplex") -> 1
            dayname[1].has("semiduplex") -> 2
            else -> 3
        }
        rule = ""
        communerule = ""
        if (winner.isNotEmpty()) {
            val flag = winner.has("tempora") && vespera == 1
            wmap = officestring(LATIN, winner, flag).toMutableMap()
            rule = wmap.v("Rule")
            if (winner.hasCs("12-28") && dayofweek == 0) rule = rule.replaceFirst("no Te Deum", "")
        } else {
            wmap = mutableMapOf()
        }
        winnerSections = wmap

        if (winner.hasCs("Sancti") && rule.has("Tempora none")) {
            commemoratio = ""
            scriptura = ""
            dayname[2] = ""
            commemoentries = mutableListOf()
        }
        if (wmap.v("Rule").has("No Sunday commemoratio") && dayofweek == 0) {
            commemoratio = ""
            dayname[2] = ""
            commemoentries = mutableListOf()
        }
        cmap = emptyMap()
        if (commemoratio.isNotEmpty()) {
            val flag = commemoratio.has("tempora") && tvesp == 1
            cmap = officestring(LATIN, commemoratio, flag)
            if (wmap.v("Rule").hasCs("Festum Domini") && cmap.v("Rule").has("Festum Domini")) {
                commemoratio = ""; cmap = emptyMap(); dayname[2] = ""; commemoentries = mutableListOf()
            }
            if (commemoratio.has("06-28r?") && dayofweek == 0) {
                commemoratio = ""; cmap = emptyMap(); dayname[2] = ""; commemoentries = mutableListOf()
            }
            if (vespera == svesp && vespera == 1 && cvespera == 3 && cmap.v("Rule").has("No second Vespera")) {
                commemoratio = ""; cmap = emptyMap(); dayname[2] = ""; commemoentries = mutableListOf()
            }
        }
        smap = emptyMap()
        if (scriptura.isNotEmpty()) {
            smap = officestring(LATIN, scriptura)
            if (dayname[2].isEmpty() && dayname[3].isEmpty() && !scriptura.hasCs("Nat0[12345]")) {
                dayname[3] = "Scriptura: ${smap.v("Rank")}  $scriptura".replace(Regex(";;.*", RegexOption.DOT_MATCHES_ALL), "")
            }
        }
        communeMap = emptyMap()
        if (commune.isNotEmpty()) {
            val cm = officestring(LATIN, commune).toMutableMap()
            if (cm.containsKey("Responsory7c")) {
                val a = perlSplit(cm["Responsory7"], "\n")
                val b = perlSplit(smap["Responsory1"], "\n")
                if (runCatching { rx(b.getOrElse(0) { "" }).containsMatchIn(a.getOrElse(0) { "" }) }.getOrDefault(false)) {
                    cm["Responsory7"] = cm.v("Responsory7c")
                }
            }
            communeMap = cm
            if (commune.hasCs("C10")) {
                rule += "ex $c10"
                rule = rule.replace(rx("Oratio Dominica"), "")
                wmap["Rank"] = "Sanctæ Mariæ Sabbato;;Simplex;;1.3;;ex $c10"
            }
            if (wmap.v("Rank").hasCs(";;ex\\s")) communerule = communeMap.v("Rule")
        }
        laudes = if (
            ((((dayname[0].has("Adv") && dayofweek != 0) || dayname[0].has("Quad") || (emberday() && !dayname[0].hasCs("Pasc"))) &&
                winner.has("tempora") && !wmap.v("Rank").has("(Beatæ|Sanctæ) Mariæ")) ||
                rule.has("Laudes 2"))
        ) 2 else 1
    }

    private fun emberday(): Boolean {
        val dow = DoDate.dayOfWeek(day, month, year)
        if (dow < 3 || dow == 4) return false
        if (dayname[0].has("Adv3|Quad1|Pasc7")) return true
        if (month != 9) return false
        return wmap.v("Rank").has("Quat[t]*uor") || cmap.v("Rank").has("Quat[t]*uor") || smap.v("Rank").has("Quat[t]*uor")
    }

    // ---- Texts of the language (LanguageTextTools.pm) ---------------------------------------------------

    private fun translate(nameIn: String): String {
        var name = nameIn
        var prefix = ""
        if (name.startsWith("$") || name.startsWith("&")) {
            prefix = name.substring(0, 1)
            name = name.substring(1)
        }
        val t = translations[name]?.replace(Regex("\\s*$"), "")
        return prefix + (if (t.isNullOrEmpty()) name else t)
    }

    private fun prayer(name: String): String = prayers[name]?.takeIf { it.isNotEmpty() } ?: name
    private fun rubric(name: String): String = rubrics[name]?.takeIf { it.isNotEmpty() } ?: name
    private fun prex(name: String): String = precesTexts[name]?.takeIf { it.isNotEmpty() } ?: name

    private fun alleluia(): String =
        Regex("^v. (.*?)\\..*", RegexOption.DOT_MATCHES_ALL).replace(prayer("Alleluia"), "$1")

    private fun alleluiaAnt(): String {
        val u = alleluia()
        val l = u.lowercase()
        return "$u, * $l, $l."
    }

    private fun ensureSingleAlleluia(text: String): String {
        if (text.isEmpty() || rx("$alleluiaRegexp\\p{P}?\\)?\\s*$").containsMatchIn(text)) return text
        return Regex("\\p{P}?\\s*$").replaceFirst(text, Regex.escapeReplacement(", " + alleluia().lowercase() + "."))
    }

    private fun ensureDoubleAlleluia(text: String): String {
        if (rx("$alleluiaRegexp[,.] $alleluiaRegexp\\p{P}?\\s*$").containsMatchIn(text)) return text
        var t = subFirst(Regex("\\s*\\*\\s*(.)"), text) { " " + it.groupValues[1].lowercase() }
        t = Regex("\\p{P}?\\s*$").replaceFirst(t, Regex.escapeReplacement(", * " + alleluia() + ", " + (alleluia() + ".").lowercase()))
        return t
    }

    private fun alleluiaRequired(): Boolean = dayname[0].has("Pasc") && !votive.hasCs("C(?:9|12)")

    private fun postprocessAnt(ant: String): String {
        if (ant.isEmpty()) return ant
        return if (alleluiaRequired()) ensureSingleAlleluia(ant) else ant
    }

    private fun postprocessVr(vr: String): String {
        if (vr.isEmpty() || !alleluiaRequired()) return vr
        val parts = perlSplitRegex(vr, Regex("(?=^\\s*R/?\\.)", RegexOption.MULTILINE))
        val versicle = ensureSingleAlleluia(parts.getOrElse(0) { "" })
        val response = ensureSingleAlleluia(parts.getOrElse(1) { "" })
        return versicle + "\n" + response
    }

    /** Perl split with a regex: trailing empty fields dropped; a zero-width match at 0 makes no leading field. */
    private fun perlSplitRegex(s: String, r: Regex): List<String> {
        if (s.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        var last = 0
        for (m in r.findAll(s)) {
            if (m.range.isEmpty() && m.range.first == 0) continue
            if (m.range.isEmpty() && m.range.first >= s.length) continue
            out += s.substring(last, m.range.first)
            last = m.range.last + 1
        }
        out += s.substring(last)
        return out.dropLastWhile { it.isEmpty() }
    }

    // ---- Small helpers ----------------------------------------------------------------------------------

    /** Perl `s/re/…/e` without /g: the first match replaced by [transform]. */
    private fun subFirst(r: Regex, input: String, transform: (MatchResult) -> String): String {
        val m = r.find(input) ?: return input
        return input.substring(0, m.range.first) + transform(m) + input.substring(m.range.last + 1)
    }

    private fun chompd(a: String?): String = (a ?: "").removeSuffix("\n").replace("\r", "")
    private fun rawLines(lang: String, path: String): List<String> {
        val sections = data.sections(lang, path) ?: return emptyList()
        val text = buildString {
            for (sct in sections) {
                if (sct.name != "__preamble") append("[").append(sct.name).append("]").append(sct.condition?.let { " ($it)" } ?: "").append("\n")
                append(sct.body)
            }
        }
        return perlSplit(text.removePrefix("﻿"), "\n").map { it.removeSuffix("\r") }
    }

    private fun septuagesimaVesp(): Boolean = dayofweek == 6 && hora.has("Vespera") &&
        ((vespera == 1 && dayname[0].has("Quadp1")) || (vespera == 3 && cwinner.has("Quadp1\\-0")))

    private fun triduumGloriaOmitted(): Boolean = dayname[0].has("Quad6") && dayofweek > 3 && vespera != 1

    private fun subdirname(subdir: String) = "$subdir/"

    private fun nooctnat(): Boolean = month < 12 || day < 25

    private fun checkcommemoratio(w: Map<String, String>): String =
        listOf("Commemoratio", "Commemoratio 1", "Commemoratio 2", "Commemoratio 3").map { w.v(it) }.firstOrNull { it.isNotEmpty() } ?: ""

    /** papal_rule: (plural, class, name) or null. */
    private fun papalRule(r: String, commemoration: Boolean = false): Triple<String, String, String>? {
        val classchar = if (commemoration) "C" else "O"
        val m = rx("${classchar}Papa(e)?([CMD])=(.*?);").find(r) ?: return null
        return Triple(m.groupValues[1], m.groupValues[2], m.groupValues[3])
    }

    private fun papalPrayer(plural: String, cls: String, name: String, type: String = "Oratio"): String {
        val common = setupstring(LATIN, subdirname("Commune") + "C4.txt")
        val num = if (plural.isNotEmpty()) "91" else "9"
        var p = common.v("$type$num")
        p = Regex(" N\\.([a-z ]+N\\.)*").replaceFirst(p, Regex.escapeReplacement(" $name"))
        p = if (!cls.has("M")) Regex("\\s*\\((.|~[\\s\\n\\r]*)*?\\)").replaceFirst(p, "") else p.replace("(", "").replace(")", "")
        return p
    }

    private fun papalAntiphonDumEsset(): String = setupstring(LATIN, subdirname("Commune") + "C4.txt").v("Ant 3 summi Pontificis")

    /** gettempora */
    private fun gettempora(caller: String): String {
        val d0 = dayname[0]
        var tname = when {
            Regex("^Adv[34]$").containsMatchIn(d0) && caller == "Invitatorium" -> "Adv3"
            d0.startsWith("Adv") && caller != "Doxology" && caller != "Nunc dimittis" -> "Adv"
            Regex("^Quad[56]").containsMatchIn(d0) && caller != "Doxology" -> "Quad5"
            Regex("^Quad(?!p)").containsMatchIn(d0) && caller != "Doxology" -> "Quad"
            d0.startsWith("Pasc6") || (d0.has("Pasc5") && dayofweek > 3 && !dayname[1].startsWith("Dominica")) -> "Asc"
            Regex("^Pasc[0-5]").containsMatchIn(d0) -> "Pasch"
            d0.startsWith("Pasc7") -> "Pent"
            else -> ""
        }
        if ((caller == "Psalmi minor" || caller == "Invitatorium" || caller == "Hymnus matutinum") && (tname == "Asc" || tname == "Pent")) tname = "Pasch"
        if (caller == "Lectio brevis Prima" && tname.isEmpty()) tname = "Per Annum"
        if (caller == "Hymnus major" && tname.isEmpty()) tname = "Day$dayofweek"
        if (Regex("^Capitulum|major$").containsMatchIn(caller) && tname.isEmpty()) {
            tname = if (dayofweek == 0 || (caller == "Capitulum minor" && dayname[1].has("Duplex") && !dayname[1].has("(Dominica|Vigilia)"))) "Dominica" else "Feria"
        }
        if (caller == "Doxology" || caller == "Prima responsory" || (caller != "Psalmi minor" && caller != "Nunc dimittis")) {
            if (d0.startsWith("Nat")) tname = if (day in 6..12) "Epi" else "Nat"
            else if (rx("^Epi[01]").containsMatchIn(d0) && day < 14) tname = "Epi"
        }
        if ((caller == "MM Capitulum" || caller == "Nunc dimittis") && tname.isNotEmpty()) {
            tname = " $tname"
            if (caller == "Nunc dimittis" && Regex("^Quad[34]").containsMatchIn(d0)) tname += "3"
        }
        return tname
    }

    // ---- getordinarium, specials (horas.pl, specials.pl) --------------------------------------------------

    private fun getordinarium(command: String): List<String> {
        val cmd = if (command.has("Tertia|Sexta|Nona")) "Minor" else command
        val script = processConditionalLines(rawLines("", "Ordinarium/$cmd"))
        return listOf("#Prelude", "") + script
    }

    private fun columnsel() = true

    private fun specials(t: List<String>, special: Boolean = false): List<String> {
        octavam = ""
        s.clear()
        val i = if (hora == "Laudes") " 2" else if (hora == "Vespera") " $vespera" else ""
        if (!special) wmap["Special $hora$i"]?.let { return loadspecial(it) }

        var specialflag = false
        var skipflag = false
        var tind = 0
        while (tind < t.size) {
            var item = t[tind++].trimEnd()
            if (!Regex("^\\s*#").containsMatchIn(item)) {
                if (!skipflag) s += item
                continue
            }
            if (skipflag) s += "\n"
            label = item
            skipflag = false

            if (item.hasCs("Capitulum")) {
                val m = Regex("Capitulum Versum 2(.*);?$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)).find(rule)
                if (m != null) {
                    val cv2hora = m.groupValues[1]
                    if (cv2hora.has("nisi ad Laudes") && hora == "Laudes") continue
                    if (!((cv2hora.has("ad Laudes tantum") && hora != "Laudes") ||
                            (cv2hora.has("ad Laudes et Vesperas") && !Regex("^(?:Laudes|Vespera)$").containsMatchIn(hora)))
                    ) {
                        if (hora != "Completorium") {
                            s += "#" + translate("Versus in loco")
                            s += wmap["Versum 2"] ?: communeMap.v("Versum 2")
                            s += ""
                        }
                        skipflag = true
                        continue
                    }
                }
            }

            val ite = Regex("#(.+?)(\\s|$)").find(item)?.groupValues?.get(1) ?: ""
            if (runCatching { rx("Omit.*? ${Regex.escape(ite)}").containsMatchIn(rule) }.getOrDefault(false) &&
                !(item.hasCs("Capitulum") && rule.has("Capitulum Versum 2( etiam ad Vesperas)?") &&
                    ((rx("Capitulum Versum 2( etiam ad Vesperas)?").find(rule)!!.groupValues[1].isNotEmpty() && hora == "Vespera") || hora == "Laudes")) &&
                (!rule.hasCs("Omit ad Matutinum") || hora == "Matutinum")
            ) {
                skipflag = true
                val comment = 1
                if (!runCatching { rx("Omit.*? ${Regex.escape(ite)} mute").containsMatchIn(rule) }.getOrDefault(false)) {
                    setcomment(label, "Preces", comment)
                } else {
                    s += label
                }
                continue
            }

            if (item.hasCs("Prelude")) {
                wmap["Prelude $hora"]?.let { s += it }
                continue
            }

            if (rule.has("Ave only") && item.has("incipit")) {
                setcomment(label, "Preces", 2)
                while (tind < t.size && !Regex("^\\s*#").containsMatchIn(t[tind])) {
                    if (!t[tind].has("(Pater|Credo)")) s += t[tind] else if (t[tind].has("Ave")) s += "\$Ave Maria"
                    tind++
                }
                continue
            }

            if (item.has("preces")) {
                skipflag = !preces(item)
                setcomment(label, "Preces", if (skipflag) 1 else 0)
                if (precesferiales && item.has("Dominicales") && !skipflag) s += "\$rubrica Preces flexis genibus"
                if (!skipflag) s += getpreces(hora, item.has("Dominicales"))
                continue
            }

            if (item.has("invitatorium")) {
                invitatorium()
                continue
            }

            if (item.has("psalm")) {
                psalmi()
                continue
            }

            if (item.has("Capitulum") && hora == "Prima") {
                s += capitulumPrima(item.has("Responsorium"))
                continue
            }

            if (item.has("Lectio brevis") && hora == "Completorium") {
                s += item
                s += setupstring(LATIN, "Psalterium/Special/Minor Special.txt").v("Lectio Completorium")
                continue
            }

            if (item.has("Capitulum") && Regex("^(?:Tertia|Sexta|Nona|Completorium)$", RegexOption.IGNORE_CASE).containsMatchIn(hora)) {
                if (hora == "Completorium") s += translate(item)
                s += capitulumMinor()
                continue
            }

            if (item.has("Capitulum") && Regex("^(?:Laudes|Vespera)$").containsMatchIn(hora)) {
                s += capitulumMajor()
            }

            if (item.has("Regula")) {
                s += translate(label)
                s += regula()
                if (!item.has("Lectio brevis")) continue
            }

            if (item.has("Lectio brevis") && hora == "Prima") {
                val (b, c) = lectioBrevisPrima()
                if (label.has("regula")) label = ""
                setcomment(label, "Source", c)
                if (label.isEmpty()) {
                    val comment = s.removeAt(s.size - 1)
                    var regula = s.removeAt(s.size - 1)
                    regula = Regex("\\.?:/\\s*$").replaceFirst(regula, Regex.escapeReplacement(" $comment:/"))
                    s += regula
                }
                s += b
                continue
            }

            if (item.hasCs("Hymnus")) {
                s += gethymn()
                continue
            }

            if (item.hasCs("Canticum")) {
                canticum(item)
                continue
            }

            if (item.hasCs("Oratio")) {
                val primeOrCompline = Regex("^(?:Prima|Completorium)$", RegexOption.IGNORE_CASE).containsMatchIn(hora)
                val triduum = rule.hasCs("Limit.*?Oratio")
                var special = false
                if (primeOrCompline && triduum) {
                    skipflag = true
                    special = true
                }
                if (!primeOrCompline || triduum) {
                    oratio(special)
                    continue
                }
            }

            if (item.has("Suffragium") && Regex("^(?:Laudes|Vespera)$").containsMatchIn(hora)) {
                // Never reached with the rubrics of 1960: the Ordinarium omits the suffragium.
                setcomment(label, "Suffragium", 0)
                s += "\n"
                continue
            }

            if (item.hasCs("Martyrologium")) {
                setcomment(label, "Martyrologium", 0)
                s += martyrologium()
                if (!rule.hasCs("ex C9")) { s += ""; s += "\$Pretiosa" }
                continue
            }

            if (item == "#Commemoratio defunctorum") {
                s += translate(label)
                s += setupstring(LATIN, "Psalterium/Special/Prima Special.txt").v("Commemoratio defunctorum")
                continue
            }

            if (item.hasCs("Antiphona finalis")) {
                if (litaniaflag || specialflag) continue
                s += "#" + translate("Antiphona finalis BMV")
                s += when {
                    dayname[0].has("Adv|Nat") || month == 1 || (month == 2 && day < 2) || (month == 2 && day == 2 && !hora.has("Completorium")) ->
                        "\$ant Alma Redemptoris Mater"
                    (month == 2 || month == 3 || dayname[0].has("Quad")) && !dayname[0].has("Pasc") -> "\$ant Ave Regina caelorum"
                    dayname[0].hasCs("Pasc") -> "\$ant Regina caeli"
                    else -> "\$ant Salve Regina"
                }
                s += "&Divinum_auxilium"
                continue
            }

            var flag = false
            if (votive.isEmpty() || votive == "Hodie") {
                if (month == 4 && day == 25 && (!dayname[0].has("Pasc0") || dayofweek > 1)) flag = true
                if (month == 4 && day == 27 && dayname[0].has("Pasc0") && dayofweek == 2) flag = true
                if (month == 4 && day == 26 && dayname[0].has("Pasc0") && dayofweek == 2) flag = true
                if (rule.has("Laudes Litania") && winner.hasCs("Sancti") && day != 25) rule = rule.replace(rx("Laudes Litania"), "")
            }

            s += translate(label)

            if (item.has("Conclusio") && hora == "Laudes" && month == 4 &&
                (rule.has("Laudes Litania") || cmap.v("Rule").has("Laudes Litania") || smap.v("Rule").has("Laudes Litania") || flag)
            ) {
                val w = precesTexts
                s += "\$Domine exaudi"; s += "&Benedicamus_Domino"; s += ""
                val lit = perlSplit(w["Litania"], "\n\n").toMutableList()
                lit += ""; lit += ""
                s += listOf(lit[0], lit[lit.size - 1], lit[1], lit[lit.size - 2], lit[2])
                skipflag = true
                litaniaflag = true
            }

            if (item.hasCs("Conclusio") && rule.has("Special Conclusio")) {
                s += wmap.v("Conclusio")
                skipflag = true
                specialflag = true
            }

            if (item.hasCs("Conclusio") && !commune.has("C9") && !votive.has("C9")) {
                val dirge = dirge()
                if ((dirge || (wmap.v("Rule").hasCs("Vesperae Defunctorum") && vespera == 3)) && hora == "Vespera") {
                    s += prayer("DefunctV")
                    skipflag = true
                    specialflag = true
                } else if ((dirge || wmap.v("Rule").hasCs("Matutinum et Laudes Defunctorum")) && hora == "Laudes") {
                    s += prayer("DefunctM")
                    skipflag = true
                    specialflag = true
                }
            }
        }
        return s.toList()
    }

    private fun dirge(): Boolean {
        if (!hora.has("Vespera|Laudes")) return false
        val sday = if (hora.has("Laudes")) DoDate.sday(month, day, year) else DoDate.nextSday(month, day, year)
        val line = listOf("dirge1", "dirge2", "dirge3").joinToString(" ") { directorium.get("transfer", version, it, year) }
        return Regex(sday).containsMatchIn(line)
    }

    private fun loadspecial(str: String): List<String> = perlSplit(str, "\n")

    /** setcomment */
    private fun setcomment(labelIn: String, commentName: String, ind: Int, prefix: String = "") {
        var lbl = labelIn
        if (ind > -1) {
            var i = ind
            if (commentName.has("Source") && votive.isNotEmpty() && votive != "Hodie") i = 7
            lbl = translate(lbl)
            var comment = perlSplit(comments[commentName], "\n").getOrElse(i) { "" }
            if (prefix.isNotEmpty()) comment = "$prefix $comment"
            lbl = if (Regex("\\}\\s*").containsMatchIn(lbl)) Regex("\\}\\s*$").replaceFirst(lbl, Regex.escapeReplacement(" $comment}"))
            else "$lbl{$comment}"
        }
        s += lbl
    }

    /** getproprium: (text, source) of [nameIn] from the winner, or with [flag] (or `ex`) from its common. */
    private fun getproprium(nameIn: String, flag: Boolean): Pair<String, Int> {
        var name = nameIn
        var w = ""
        var c = 0
        if (wmap.containsKey(name)) {
            w = wmap.v(name)
            c = if (winner.hasCs("Sancti")) 3 else 2
        }
        if (w.isNotEmpty()) return w to c

        if (communetype.isNotEmpty() && (communetype.has("^ex") || flag)) {
            var com = communeMap
            var cn = commune
            val substitute = when (name) {
                "Nocturn 1 Versum" -> "Versum 1"
                "Responsory TertiaM" -> "Nocturn 1 Versum"
                "Versum Tertia", "Responsory SextaM" -> "Nocturn 2 Versum"
                "Versum Sexta", "Responsory NonaM" -> "Nocturn 3 Versum"
                "Versum Nona" -> "Versum 2"
                else -> ""
            }
            var loop = 0
            while (w.isEmpty() && loop < 5) {
                loop++
                if (com.containsKey(name)) {
                    w = com.v(name)
                    c = 4
                    break
                } else if (cn.has("^C") && substitute.isNotEmpty() && com.containsKey(substitute)) {
                    w = com.v(substitute)
                    c = 4
                    name += " ex $substitute"
                    break
                } else if (!cn.has("^C")) {
                    val m = rx(";;(ex|vide)\\s*(C[0-9a-z]+)").find(com.v("Rank")) ?: rx(";;(ex|vide)\\s*(SanctiM?/.*?)\\s").find(com.v("Rank"))
                    if (m == null) break
                    val ctype = m.groupValues[1]
                    if (ctype == "vide" && !flag) break
                    val fn = m.groupValues[2]
                    cn = if (fn.has("^Sancti")) fn else subdirname("Commune") + fn
                    com = setupstring(LATIN, "$cn.txt")
                } else {
                    break
                }
            }
            if (w.isNotEmpty()) w = replaceNdot(w)
        }
        return w to c
    }

    private fun replaceNdot(sIn: String, nameIn: String = ""): String {
        var str = sIn
        if (!str.contains("N.")) return str
        var name = nameIn
        if (name.isEmpty()) name = wmap.v("Name")
        if (name.isEmpty()) name = cmap.v("Name")
        var names = perlSplit(name, "\n")
        names = when {
            Regex("^[OÓ],?\\s|O Doctor optime").containsMatchIn(str) && name.contains("Ant=") -> names.filter { it.contains("Ant=") }
            Regex("^L..*N\\.\\.").containsMatchIn(str) && name.contains("Invit=") -> names.filter { it.contains("Invit=") }
            else -> if (!name.contains("Oratio=")) names else names.filter { it.contains("Oratio=") }
        }
        var n0 = names.getOrElse(0) { "" }.replaceFirst(Regex("^.*?="), "")
        if (n0.isNotEmpty()) {
            n0 = n0.replace("\r", "").replace("\n", "")
            str = Regex("N\\. .*? N\\.").replaceFirst(str, Regex.escapeReplacement(n0))
            str = str.replace("N.", n0)
        }
        return str
    }

    private fun getantvers(item: String, ind: Int): String {
        var (w, _) = getproprium("$item $ind", true)
        if (w.isEmpty() && ind > 1) w = getproprium("$item ${4 - ind}", true).first
        if (w.isEmpty() && hora == "Vespera" && item.has("Ant") && winner.has("Tempora/Quadp[12]")) w = getseant()
        if (w.isEmpty()) w = getfrompsalterium(item, ind)
        return if (w.isNotEmpty()) {
            if (item.has("Versum")) postprocessVr(w) else postprocessAnt(w)
        } else "$item $ind missing"
    }

    private fun getseant(): String {
        val key = "seant" + month.toString().padStart(2, '0') + "-" + day.toString().padStart(2, '0')
        val d = runCatching { directorium.get("stransfer", version, key, year) }.getOrDefault("")
        if (d.isEmpty()) return ""
        return setupstring(LATIN, "Tempora/$d.txt").v("Ant 3")
    }

    private fun getfrompsalterium(item: String, ind: Int): String {
        val c = setupstring(LATIN, "Psalterium/Special/Major Special.txt")
        val name = gettempora("getfrompsalterium major") + " $item"
        return listOf("$name $ind", "$name 1", "$name 3", "$name 2").map { c.v(it) }.firstOrNull { it.isNotEmpty() } ?: ""
    }

    // ---- Psalms (specials/psalmi.pl) ------------------------------------------------------------------

    private fun psalmi() {
        psalmnum1 = 0
        if (hora == "Matutinum") {
            psalmiMatutinum()
        } else {
            val psalmi = if (Regex("^(?:Laudes|Vespera)$", RegexOption.IGNORE_CASE).containsMatchIn(hora)) psalmiMajor() else psalmiMinor()
            antetpsalm(psalmi, true)
        }
    }

    private fun psalmiMinor(): List<String> {
        val psalmiFile = setupstring(LATIN, "Psalterium/Psalmi/Psalmi minor.txt")
        var psalmiLines = perlSplit(psalmiFile[hora], "\n")
        var i = 2 * dayofweek
        if (hora == "Completorium" && dayofweek == 6 && wmap.v("Rank").has("Dominica") && !dayname[0].has("Nat")) i = 12
        if (rule.has("Psalmi\\s*(minores)*\\s*Dominica") ||
            (communerule.has("Psalmi\\s*(minores)*\\s*Dominica") && !rule.has("Psalmi\\s*(?:minores)*\\s*ex Psalterio"))
        ) i = 0
        if (rule.has("horas1960 feria") || (winner.has("Sancti|C[1-7]") && rank < 5) ||
            ((winner.has("Sancti|C[1-7]") || winner.has("Nat[23]")) && rank < 6 && hora != "Completorium")
        ) i = 2 * dayofweek
        if (hora == "Completorium" && dayofweek == 6 && wmap.v("Rank").has("Dominica") && !dayname[0].has("Nat")) i = 12
        var ant = chompd(psalmiLines.getOrNull(i))
        var psalms = chompd(psalmiLines.getOrNull(i + 1))
        if ((psalms.contains("117") && laudes == 2) || rule.has("Prima=53")) psalms = psalms.replaceFirst("117", "53")
        var comment = 0
        var prefix = ""

        if (hora == "Completorium") {
            if (winner.has("tempora") && dayofweek > 0 && wmap.v("Rank").has("Dominica") && rank < 6) {
                // nothing
            } else if ((rule.has("Psalmi\\s*(minores)*\\s*Dominica") || communerule.has("Psalmi\\s*(minores)*\\s*Dominica")) && rank >= 6) {
                ant = chompd(psalmiLines.getOrNull(0))
                psalms = chompd(psalmiLines.getOrNull(1))
                prefix = ""
                comment = 6
            }
            ant = wmap["Ant Completorium$vespera"]?.takeIf { it.isNotEmpty() } ?: wmap["Ant Completorium"]?.takeIf { it.isNotEmpty() } ?: ant
        }

        if (winner.has("tempora") || dayname[0].has("pasc")) {
            var ind = when (hora) {
                "Prima" -> 0
                "Tertia" -> 1
                "Sexta" -> 2
                "Nona" -> 4
                else -> -1
            }
            var name = gettempora("Psalmi minor")
            if (name == "Adv") {
                name = dayname[0]
                if (day in 17..23 && dayofweek != 0) name = "Adv4${dayofweek + 1}"
            }
            if (name == "Pasch" && (!dayname[0].has("Pasc7") || hora.has("Completorium"))) ind = 0
            if (name.isNotEmpty() && ind >= 0) {
                val antl = perlSplit(psalmiFile[name], "\n")
                ant = chompd(antl.getOrNull(ind))
                comment = 1
            }
        }

        ant = ant.replaceFirst(Regex("^.*?=\\s*"), "")
        var feastflag = 0
        if (hora != "Completorium") {
            var (w, c) = getproprium("Ant $hora", false)
            if (w.isEmpty() && !rule.has("Psalmi\\s*(?:minores)*\\s*ex Psalterio") && !(rank < 6 && dayofweek > 0)) {
                val r = getanthoras()
                w = r.first; c = r.second
            }
            if (w.isNotEmpty()) {
                ant = chompd(w)
                comment = c
            }
            if ((rule.has("Psalmi\\s*(?:minores)*\\s*Dominica") || communerule.has("Psalmi\\s*(?:minores)*\\s*Dominica")) &&
                !rule.has("Psalmi\\s*(?:minores)*\\s*ex Psalterio") && !(rank < 6 && dayofweek > 0)
            ) feastflag = 1
            if (rank < 6) feastflag = 0
            if (wmap.v("Rank").has("Dominica") && !dayname[0].has("Nat|Pasc6")) feastflag = 0
            if (feastflag == 1) prefix = translate("Psalmi Dominica, antiphonae") + " "
        }
        setcomment(label, "Source", comment, prefix)

        if (wmap.v("Rule").has("Minores sine Antiphona")) ant = ""
        Regex("(.*?);;", RegexOption.DOT_MATCHES_ALL).find(ant)?.let { ant = it.groupValues[1] }
        if (hora == "Prima") psalms = psalms.replace(Regex(",?\\[\\d+\\]"), "")
        val psalm = perlSplit(psalms, ",").toMutableList()
        if (hora == "Prima" && feastflag != 0) psalm[0] = "53"
        if (dayname[0].has("Pent01") && hora == "Prima" && dayname[0].has("(Epi|Pent)") && dayofweek == 0 &&
            !rule.has("Non dicitur Quicumque") && dayname[0].has("(Adv|Pent01|Pasc1)")
        ) psalm += "234"
        return listOf(ant + ";;" + psalm.joinToString(";"))
    }

    private fun getanthoras(): Pair<String, Int> {
        if (!rule.has("Antiphonas horas") && !communerule.has("Antiphonas horas")) return "" to 0
        if (rank < 6) return "" to 0
        var w = wmap.v("Ant Laudes")
        var c = if (winner.hasCs("Sancti")) 3 else 2
        if (w.isEmpty() && communetype.has("ex\\s*")) {
            w = communeMap.v("Ant Laudes")
            c = 4
        }
        val ant = perlSplit(w, "\n")
        val ind = when (hora) {
            "Prima" -> 0
            "Tertia" -> 1
            "Sexta" -> 2
            else -> 4
        }
        return (if (ant.size > 3) ant.getOrElse(ind) { "" } else "") to c
    }

    private fun psalmiMajor(): List<String> {
        val psalmiFile = setupstring(LATIN, "Psalterium/Psalmi/Psalmi major.txt")
        var name = hora
        if (hora == "Laudes") name += laudes
        var psalmi = perlSplit(psalmiFile["Day$dayofweek $name"], "\n").toMutableList()
        var comment = 0
        var prefix = translate("Psalmi et antiphonae") + " "
        var antiphones = mutableListOf<String>()
        var p = listOf<String>()
        var w = ""
        var c = 0

        if (hora == "Laudes" && month == 12 && day > 16 && day < 24 && dayofweek > 0) {
            antiphones = perlSplit(psalmiFile["Day$dayofweek Laudes3"], "\n").toMutableList()
            comment = 1
        }

        if (rule.hasCs("Psalmi ex Psalterio")) {
            p = emptyList()
            comment = 0
        } else {
            if (hora == "Vespera" && vespera == 3) {
                if (wmap.containsKey("Ant Vespera 3")) {
                    w = wmap.v("Ant Vespera 3")
                    c = if (winner.hasCs("Tempora")) 2 else 3
                } else if (!wmap.containsKey("Ant Vespera") && communetype.hasCs("ex")) {
                    val r = getproprium("Ant Vespera 3", true)
                    w = r.first; c = r.second
                }
            }
            if (w.isEmpty() && wmap.containsKey("Ant $hora")) {
                w = wmap.v("Ant $hora")
                c = if (winner.hasCs("Tempora")) 2 else 3
            }
            if (w.isEmpty() && communetype.isNotEmpty() && communetype.hasCs("ex")) {
                val r = getproprium("Ant $hora", true)
                w = r.first; c = r.second
            }
            if (w.isNotEmpty()) {
                antiphones = perlSplit(w, "\n").toMutableList()
                comment = c
            }
            if ((rule.has("Psalmi Dominica") || communeMap.v("Rule").has("Psalmi Dominica")) && antiphones.isNotEmpty() && c != 0 &&
                !Regex(";;\\s*[0-9]+").containsMatchIn(antiphones[0]) && !rule.has("Psalmi Feria|Psalmi ex Psalterio")
            ) {
                prefix = translate("Psalmi, antiphonae") + " "
                var h = hora
                if (hora == "Laudes") h += "1"
                p = perlSplit(psalmiFile["Day0 $h"], "\n")
            } else {
                p = psalmi.toList()
            }
        }
        val lim = 5
        if (antiphones.isNotEmpty()) {
            for (i in 0 until lim) {
                var aflag = false
                var pp = Regex(";;(.*)", RegexOption.DOT_MATCHES_ALL).find(p.getOrElse(i) { "" })?.groupValues?.get(1) ?: "missing"
                if (i == 4 && hora == "Vespera" && !rule.has("no Psalm5")) {
                    val m = if (vespera == 3) (rx("Psalm5 (Vespera3)=([0-9]+)").find(rule)
                        ?: (if (c == 4) rx("Psalm5 (Vespera3)=([0-9]+)").find(communeMap.v("Rule")) else null)) else null
                    val m2 = m ?: rx("Psalm5 (Vespera)=([0-9]+)").find(rule) ?: (if (c == 4) rx("Psalm5 (Vespera)=([0-9]+)").find(communeMap.v("Rule")) else null)
                    if (m2 != null) {
                        pp = m2.groupValues[2]
                        aflag = true
                    }
                }
                val a = antiphones.getOrElse(i) { "" }
                val value = when {
                    Regex(";;[0-9;\\n]+").containsMatchIn(a) && !aflag -> a
                    Regex("(.*?);;", RegexOption.DOT_MATCHES_ALL).find(a) != null -> Regex("(.*?);;", RegexOption.DOT_MATCHES_ALL).find(a)!!.groupValues[1] + ";;$pp"
                    else -> "$a;;$pp"
                }
                while (psalmi.size <= i) psalmi += ""
                psalmi[i] = value
            }
        }

        if (alleluiaRequired() && (!wmap.containsKey("Ant $hora") || commune.hasCs("C10")) && !communetype.has("ex")) {
            fun strip(idx: Int, repl: String = "") {
                if (idx < psalmi.size) psalmi[idx] = Regex(".*(?=;;)").replaceFirst(psalmi[idx], Regex.escapeReplacement(repl))
            }
            strip(0, alleluiaAnt())
            strip(1)
            strip(2)
            if (psalmi.isNotEmpty()) psalmi[psalmi.size - 1] = Regex(".*(?=;;)").replaceFirst(psalmi[psalmi.size - 1], "")
            strip(3)
        }

        if ((dayname[0].hasCs("Adv|Quad") || emberday()) && hora == "Laudes") prefix = "Laudes:$laudes $prefix"
        setcomment(label, "Source", comment, prefix)
        return psalmi
    }

    private fun antetpsalm(psalmi: List<String>, duplexf: Boolean) {
        var lastant = ""
        for (entry in psalmi) {
            val parts = entry.split(";;", limit = 2)
            var ant = parts[0]
            val psalms = parts.getOrElse(1) { "" }
            if (ant.isNotEmpty()) {
                if (lastant.isNotEmpty()) {
                    s.removeAt(s.size - 1)
                    s += "Ant. $lastant"
                    s += "\n"
                }
                ant = ant.replace(Regex("~?\\n"), " ")
                ant = postprocessAnt(ant)
                var antp = ant
                if (!duplexf) {
                    antp = antp.replace(Regex("\\s+\\*.*"), "")
                    antp = antp.replace(Regex(",$"), ".")
                }
                s += "Ant. $antp"
                lastant = ant.replaceFirst("* ", "")
            }
            val ps = perlSplit(psalms, ";")
            for ((i, p0) in ps.withIndex()) {
                var p = p0
                p = p.replace(Regex("[(\\-]"), ",")
                p = p.replaceFirst(")", "")
                if (i < ps.size - 1) p = "-$p"
                s += "&psalm($p)"
                s += "\n"
            }
        }
        if (lastant.isNotEmpty()) s[s.size - 1] = "Ant. $lastant"
    }

    // ---- Chapters, responsories, hymns (capitulis.pl, hymni.pl) -------------------------------------------

    private fun formatCapitulum(text: String): String {
        val lines = perlSplit(text, "\n").toMutableList()
        while (lines.size < 2) lines += ""
        lines[1] = Regex("^(?:[vV]\\.\\s*)?").replaceFirst(lines[1], "v. ")
        if (!lines.last().startsWith("\$Deo gratias")) lines += "\$Deo gratias"
        return lines.joinToString("\n")
    }

    private fun capitulumMajor(): String {
        var name = "Capitulum Laudes"
        if (winner.hasCs("12-25") && vespera == 1) name = "Capitulum Vespera 1"
        if (winner.hasCs("C12") && hora == "Vespera") name = "Capitulum Vespera"
        var (capit, c) = getproprium(name, true)
        if (capit.isEmpty()) {
            name = gettempora("Capitulum major") + " $hora"
            capit = setupstring(LATIN, "Psalterium/Special/Major Special.txt").v(name)
        }
        capit = formatCapitulum(capit)
        setcomment(label, "Source", c)
        return capit
    }

    /** postprocess_short_resp */
    private fun postprocessShortResp(capitIn: List<String>): List<String> {
        val capit = capitIn.map { it.replace(Regex("&Gloria1?"), "&Gloria1") }.toMutableList()
        if (!(alleluiaRequired() || (rule.hasCs("Responsory Breve cum Alleluja") && hora.has("Tertia|Sexta|Nona")))) return capit
        var rlines = 0
        var outer = false
        var inner = false
        for (idx in capit.indices) {
            val l = capit[idx]
            // (/^R\.br\./ ... (/^R\./ && ++$rlines >= 3)): three dots, the end is not tested on the starting line
            val outerVal: Boolean
            if (!outer) {
                outer = l.startsWith("R.br.")
                outerVal = outer
            } else {
                outerVal = true
                if (l.startsWith("R.") && ++rlines >= 3) outer = false
            }
            if (outerVal) {
                // (/^V\./ .. /^R\./): two dots, the end is tested on the starting line too
                val innerVal: Boolean
                if (!inner) {
                    if (l.startsWith("V.")) {
                        innerVal = true
                        inner = !l.startsWith("R.")
                    } else innerVal = false
                } else {
                    innerVal = true
                    if (l.startsWith("R.")) inner = false
                }
                if (innerVal && l.startsWith("R.")) capit[idx] = "R. " + prayer("Alleluia Duplex")
                else if (l.startsWith("R.")) capit[idx] = ensureDoubleAlleluia(l)
            } else if (Regex("^[VR]\\.").containsMatchIn(l) && !rule.hasCs("Responsory Breve cum Alleluja")) {
                capit[idx] = ensureSingleAlleluia(l)
            }
        }
        return capit
    }

    private fun minorResponsory(): String {
        val capit = setupstring(LATIN, "Psalterium/Special/Minor Special.txt")
        var name = gettempora("Capitulum minor") + " $hora"
        if (hora == "Completorium") name = "Completorium"
        var resp = ""
        val r1 = capit.v("Responsory $name")
        if (r1.isNotEmpty()) {
            resp = r1.replace(Regex("\\s*$"), "")
        } else {
            val rb = capit.v("Responsory breve $name")
            val vers = capit.v("Versum $name")
            if (rb.isNotEmpty() && vers.isNotEmpty()) {
                resp = Regex("\\s*$").replaceFirst(rb, Regex.escapeReplacement("\n_\n" + vers.replace(Regex("\\s*$"), "")))
            }
        }
        if (hora == "Completorium") {
            if (resp.isNotEmpty()) resp += "\n_\n"
            resp += capit.v("Versum 4")
        } else {
            var (wr, _) = getproprium("Responsory $hora", true)
            if (wr.isEmpty()) {
                val replace = mapOf("Tertia" to "Versum Tertia", "Sexta" to "Versum Sexta", "Nona" to "Versum Nona")
                wr = getproprium("Responsory Breve $hora", true).first
                if (wr.isNotEmpty()) wr = Regex("\\s*$").replaceFirst(wr, "\n_\n")
                wr += getproprium(replace[hora] ?: "", true).first
            }
            if (wr.isNotEmpty()) resp = wr
        }
        return postprocessShortResp(perlSplit(resp, "\n")).joinToString("\n")
    }

    private fun capitulumMinor(): String {
        val capitFile = setupstring(LATIN, "Psalterium/Special/Minor Special.txt")
        var name = gettempora("Capitulum minor") + " $hora"
        if (hora == "Completorium") name = "Completorium"
        var capit = capitFile.v(name).replace(Regex("\\s*$"), "")
        val comment = if (name.has("Dominica|Feria")) 5 else 1
        name = "Capitulum $hora"
        if (hora == "Tertia" && !votive.hasCs("C12")) name = name.replace("Tertia", "Laudes")
        val (w, c) = getproprium(name, true)
        if (w.isNotEmpty()) capit = w
        if (hora != "Completorium") setcomment(label, "Source", if (w.isNotEmpty()) c else comment)
        capit = formatCapitulum(capit)
        return capit + "\n_\n" + minorResponsory()
    }

    private fun gethymn(): String {
        var name: String
        var hymn = ""
        var hymnsource = ""
        var versum = ""
        var section = translate("Hymnus")
        if (hora == "Matutinum") {
            val r = hymnusmatutinum()
            hymn = r.first; name = r.second
            if (hymn.isEmpty()) hymnsource = "Matutinum"
            section = ""
        } else if (hora == "Laudes" || hora == "Vespera") {
            val r = hymnusmajor()
            hymn = r.first; name = "Hymnus " + r.second
            if (hymn.isEmpty()) hymnsource = "Major"
            section = "_\n!$section"
            val ind = if (hora == "Laudes") 2 else vespera
            versum = getantvers("Versum", ind)
        } else {
            name = "Hymnus $hora"
            if (hora == "Tertia" && dayname[0].has("Pasc7")) name = name.replaceFirst(" ", " Pasc7 ")
            hymnsource = if (hora == "Prima") "Prima" else "Minor"
            section = "#$section"
        }
        if (hymnsource.isNotEmpty()) {
            val h = setupstring(LATIN, "Psalterium/Special/$hymnsource Special.txt")
            hymn = h.v(name)
        }
        hymn = Regex("^(?:v\\.\\s*)?(\\p{Lu})").replaceFirst(hymn, "v. $1")
        hymn = hymn.replace(Regex("\\*\\s*"), "")
        hymn = hymn.replace(Regex("_\\n(?!!)"), "_\nr. ")
        var output = "$section\n$hymn"
        if (versum.isNotEmpty()) output += "_\n$versum"
        return output
    }

    private fun checkmtv(): String = if (wmap.v("Rule").hasCs("C[45]")) "1" else ""

    private fun hymnshift(n: Int): Boolean {
        val v = directorium.get("transfer", version, "Hy" + DoDate.sday(month, day, year), year)
        return Regex("$n(;;$dioecesis)?").containsMatchIn(v)
    }

    private fun hymnusmajor(): Pair<String, String> {
        var hymn = ""
        var name = "Hymnus"
        if (hora == "Vespera") name += checkmtv()
        if ((!wmap.containsKey("$name Vespera") && (vespera == 3 && !wmap.containsKey("$name Vespera 3"))) &&
            ((vespera == 3 && wmap.containsKey("Hymnus Vespera 3")) || wmap.containsKey("Hymnus Vespera"))
        ) name = "Hymnus"
        if (hymnshift(2)) {
            if (hora == "Laudes") name += " Matutinum"
            if (hora == "Vespera") name += " Laudes"
        } else if (hymnshift(3) && hora == "Laudes") {
            hymn = getproprium("$name Laudes", true).first
            var h1 = getproprium("$name Matutinum", true).first
            hymn = hymn.replaceFirst(Regex("^(v. )"), "")
            h1 = Regex("_(?!.*_).*", RegexOption.DOT_MATCHES_ALL).replaceFirst(h1, Regex.escapeReplacement("_\n$hymn"))
            hymn = h1
        } else {
            name += " $hora"
        }
        if (hora == "Vespera" && vespera == 3) hymn = getproprium("$name 3", true).first
        if (hymn.isEmpty()) hymn = getproprium(name, true).first
        if (hymn.isEmpty()) {
            name = gettempora("Hymnus major") + " $hora"
            if (name.has("Day0") && name.has("Laudes") &&
                (dayname[0].hasCs("Epi[2-6]") || dayname[0].has("Quadp") || wmap.v("Rank").has("Novembris") || wmap.v("Rank").has("Octobris"))
            ) name += " hiemalis"
        }
        return hymn to name
    }

    // ---- Canticles (horas.pl) ---------------------------------------------------------------------------

    private fun ant123Special(): String {
        if (month == 12 && day in 17..23 && winner.has("tempora")) {
            val specials = setupstring(LATIN, "Psalterium/Special/Major Special.txt")
            if (hora == "Laudes" && (day == 21 || day == 23)) return specials.v("Adv Ant ${day}L")
            if (hora == "Vespera") return specials.v("Adv Ant $day")
        } else if (winner.startsWith("Sancti") && vespera == 3) {
            val pr = papalRule(wmap.v("Rule"))
            if (pr != null && pr.second.has("C")) return papalAntiphonDumEsset()
        }
        return ""
    }

    private fun canticum(item: String) {
        val num = when (hora) {
            "Laudes" -> 2
            "Completorium" -> 4
            else -> 3
        }
        var ant: String
        var ant2 = ""
        if (hora == "Completorium") {
            s += "#" + translate(item.substring(1))
            val (w, _) = getproprium("Ant 4$vespera", false)
            if (w.isNotEmpty()) {
                val l = w.split("\n")
                ant = l[0]
                ant2 = l.getOrElse(1) { "" }
            } else {
                ant = setupstring(LATIN, "Psalterium/Special/Minor Special.txt").v("Ant 4")
            }
        } else {
            val comment = if (winner.has("sancti")) 3 else 2
            setcomment(item, "Source", comment, translate("Antiphona"))
            val key = if (num == 3) vespera else num
            ant = ant123Special()
            if (ant.isEmpty()) ant = getantvers("Ant", key)
        }
        antetpsalm(listOf("$ant;;${229 + num}"), true)
        if (ant2.isNotEmpty()) s[s.size - 1] = "Ant. $ant2"
    }

    // ---- Preces (specials/preces.pl) --------------------------------------------------------------------

    private fun preces(item: String): Boolean {
        if (winner.has("C12") || rule.has("Omit.*? Preces") || duplex > 2 || dayname[0].has("Pasc[67]")) return false
        precesferiales = false
        if (dayofweek != 0 && !(dayofweek == 6 && hora.has("vespera")) &&
            (!winner.has("sancti") && (rule.has("Preces") || dayname[0].has("Adv|Quad(?!p)") || emberday())) &&
            (dayofweek == 3 || dayofweek == 5 || emberday())
        ) {
            precesferiales = true
            return true
        }
        if (item.has("Dominicales")) {
            var dominicales = true
            if (commemoratio.isNotEmpty()) {
                val r = perlSplit(cmap["Rank"], ";;")
                if (num(r.getOrNull(2)) >= 3 || cmap.v("Rank").has("Octav") || checkcommemoratio(cmap).has("octav")) {
                    dominicales = false
                } else if (commemoentries.isNotEmpty()) {
                    for (commemo in commemoentries) {
                        val c = officestring(LATIN, txt(commemo), false)
                        val cr = perlSplit(c["Rank"], ";;")
                        if (num(cr.getOrNull(2)) >= 3 || c.v("Rank").has("Octav") || checkcommemoratio(c).has("octav")) dominicales = false
                    }
                }
            }
            if (dominicales && (!wmap.v("Rank").has("octav") || wmap.v("Rank").has("post octav")) && !checkcommemoratio(wmap).has("Octav")) {
                precesferiales = preces("Feriales")
                return true
            }
        }
        return false
    }

    private var precdomfer = -1

    private fun getpreces(h: String, flag: Boolean): String {
        val src: String
        val key: String
        when {
            Regex("^(?:Tertia|Sexta|Nona)$").containsMatchIn(h) -> { src = "Minor"; key = "Feriales" }
            Regex("^(?:Laudes|Vespera)$").containsMatchIn(h) -> { src = "Major"; key = "feriales $h" }
            h == "Completorium" -> { src = "Minor"; key = "Dominicales" }
            flag -> {
                if (precdomfer < 0) precdomfer = if (h == "Prima") 1 else 0
                src = "Prima"
                key = "Dominicales Prima " + ((precdomfer + 1) % 2 + 1)
                precdomfer++
            }
            else -> { src = "Prima"; key = "feriales Prima" }
        }
        return setupstring(LATIN, "Psalterium/Special/$src Special.txt").v("Preces $key")
    }

    // ---- Oratio and commemorations (specials/orationes.pl) -------------------------------------------------

    private fun numKey(d: Double): String = if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()

    private fun oratio(special: Boolean) {
        collectcount = 1
        var addconclusio = ""
        var w2: Map<String, String> = wmap
        val ind = if (hora == "Vespera") vespera else 2
        var w: String

        if (special) setcomment(label, "Preces", 2) else setcomment(label, "Source", if (winner.hasCs("Sancti")) 3 else 2)

        if (dayname[0].has("Epi1") && rule.has("Infra octavam Epiphaniæ Domini")) rule += "Oratio Dominica\n"
        if (rule.has("Oratio Dominica")) {
            var name = "${dayname[0]}-0"
            if (name.has("(?:Epi1|Nat)")) name = "Epi1-0a"
            w2 = setupstring(LATIN, subdirname("Tempora") + "$name.txt")
        }
        if (dayofweek > 0 && wmap.containsKey("OratioW") && rank < 5) {
            w = w2.v("OratioW")
        } else {
            w = w2.v("Oratio")
        }
        if (hora == "Matutinum" && wmap.containsKey("Oratio Matutinum")) {
            w = w2.v("Oratio Matutinum")
        } else if (w.isEmpty() || wmap.containsKey("Oratio $ind")) {
            w = w2.v("Oratio $ind")
        }
        if (w.isEmpty()) {
            var i = ind
            w = communeMap.v("Oratio $i")
            if (w.isEmpty()) { i = 4 - i; w = communeMap.v("Oratio $i") }
            if (w.isEmpty()) w = communeMap.v("Oratio")
        }
        var i = ind
        if (w.isEmpty()) {
            if (i == 2) {
                i = 3
                w = w2.v("Oratio $i")
            } else {
                w = w2.v("Oratio 2")
            }
            if (w.isEmpty()) { i = 4 - i; w = w2.v("Oratio $i") }
        }
        papalRule(w2.v("Rule"))?.let { (plural, cls, name) -> w = papalPrayer(plural, cls, name) }
        if (w.isEmpty() && commune.isNotEmpty()) {
            w = communeMap.v("Oratio")
            if (w.isEmpty()) w = communeMap.v("Oratio $ind")
        }
        if (winner.hasCs("Tempora") && w.isEmpty()) {
            val name = "${dayname[0]}-0"
            w2 = officestring(LATIN, subdirname("Tempora") + "$name.txt")
            w = w2.v("Oratio")
            if (w.isEmpty()) w = w2.v("Oratio 2")
        }
        if (w.contains("N.")) {
            var name = ""
            if (w2.containsKey("Name")) name = w2.v("Name")
            else papalRule(w2.v("Rule"))?.let { name = it.third }
            w = if (name.isNotEmpty()) replaceNdot(w, name) else w.replace("N.", setfont("red", "N."))
        }
        val commRegex = "!(" + Regex.escape(translate("Commemoratio")) + "|Commemoratio)"
        val m1 = rx("(?<prelude>.*?)$commRegex").let { Regex(it.pattern, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)) }.find(w)
        if (m1 != null && !hora.has("(laudes|vespera)")) {
            w = m1.groups["prelude"]!!.value.replaceFirst(Regex("\\s*_\\s*"), "")
        } else if (hora == "Laudes" && rx(commRegex).containsMatchIn(w)) {
            val m2 = Regex("(?<prelude>.*?)(precedenti|sequenti)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(w)
            if (m2 != null) w = m2.groups["prelude"]!!.value.replaceFirst(Regex("\\s*_\\s*"), "")
        }
        if (w.isEmpty()) w = "Oratio missing"

        val horamajor = hora == "Laudes" || hora == "Vespera"
        if (!rule.has("Limit.*?Oratio")) {
            if (!precesferiales) {
                s += "&Dominus_vobiscum"
            } else {
                s += perlSplit(prayer("Dominus"), "\n").getOrElse(4) { "" }
                precesferiales = false
            }
            s += "v. " + translate("Oremus")
        }
        if (horamajor && wmap.v("Rule").has("Sub unica conc")) {
            w = Regex("\\$(Per|Qui) .*?\\n").replaceFirst(w, "")
        }
        if (!w.startsWith("{")) {
            if (!Regex("^[$&#/!{]").containsMatchIn(w)) w = Regex("^(?:v. )?").replaceFirst(w, "v. ")
        }
        s += w
        if (rule.has("omit .*? commemoratio")) return

        val cc = mutableMapOf<String, String>()
        var ccind = 0
        val octavestring = "!.*?(O[ckt]t[aá]|" + translate("Octava") + ")"
        val sundaystring = "Dominic[aæ]|" + translate("Dominica")

        if (horamajor && rank < 7) {
            var c: String
            var cvesp = listOf(2)

            if (!((rank >= 6 && !dayname[0].hasCs("Pasc[07]|Pent01")) || wmap.v("Rule").has("nocomm1960"))) {
                c = when {
                    wmap.containsKey("Commemoratio $vespera") -> getrefs(wmap.v("Commemoratio $vespera"), vespera, wmap.v("Rule"))
                    wmap.containsKey("Commemoratio") && (vespera != 3 || winner.has("Tempora|C12") || wmap.v("Commemoratio").has("!.*O[ckt]ta")) ->
                        getrefs(wmap.v("Commemoratio"), vespera, wmap.v("Rule"))
                    else -> ""
                }
                if (c.isNotEmpty()) {
                    for (ic0 in prepareCommemorations(c)) {
                        var ic = ic0
                        if (ic.isEmpty() || Regex("^\\s*$").matches(ic) || (rx("$octavestring|!.*?$sundaystring").containsMatchIn(ic) && nooctnat()) ||
                            (rx("!.*?Vigil").containsMatchIn(ic) && winner.has("Sancti") && !winner.hasCs("08\\-14|06\\-23|06\\-28|08\\-09"))
                        ) continue
                        if (!ic.startsWith("!")) ic = "!$ic"
                        ccind++
                        val key = if (rx(sundaystring).containsMatchIn(ic)) 3000.0 else if (rx(octavestring).containsMatchIn(ic)) ccind + 7900.0 else ccind + 9900.0
                        cc[numKey(key)] = ic
                    }
                }
            }

            if (hora == "Vespera") {
                if (cwinner.isNotEmpty()) {
                    var key: Double
                    val cw = txt(cwinner)
                    c = getcommemoratio(cw, cvespera)
                    val cMap = officestring(LATIN, cw, cvespera == 1 && cw.has("tempora"))
                    if (c.isNotEmpty()) {
                        key = if (cMap.v("Rule").has("infra Octavam Epi")) 5600.0 else 9000.0
                        key = 10000 - key
                        ccind++
                        cc[numKey(key)] = c
                    }
                    if (!((rank >= 6 && !dayname[0].hasCs("Pasc[07]|Nat0?6")) || rule.has("no commemoratio") || cMap.v("Rule").has("nocomm1960"))) {
                        c = when {
                            cMap.containsKey("Commemoratio $cvespera") -> getrefs(cMap.v("Commemoratio $cvespera"), cvespera, cMap.v("Rule"))
                            cMap.containsKey("Commemoratio") && (cvespera != 3 || cw.has("Tempora") || cMap.v("Commemoratio").has("!.*O[ckt]ta")) ->
                                getrefs(cMap.v("Commemoratio"), cvespera, cMap.v("Rule"))
                            else -> ""
                        }
                        for (ic0 in prepareCommemorations(c)) {
                            var ic = ic0
                            if (ic.isEmpty() || Regex("^\\s*$").matches(ic) || (rx("$octavestring|!.*?$sundaystring").containsMatchIn(ic) && nooctnat()) ||
                                (rx("!.*?Vigil").containsMatchIn(ic) && cw.has("Sancti") && !cw.hasCs("08\\-14|06\\-23|06\\-28|08\\-09"))
                            ) continue
                            if (!ic.startsWith("!")) ic = "!$ic"
                            ccind++
                            val k = if (rx(sundaystring).containsMatchIn(ic)) 3000.0 else ccind + 9900.0
                            cc[numKey(k)] = ic
                        }
                    }
                }
                cvesp = listOf(1, 3)
            }

            for (cv in cvesp) {
                val centries = if (cv == 1) ccommemoentries else commemoentries
                for (commemo0 in centries.toList()) {
                    var key: Double
                    val commemo = txt(commemo0)
                    val cMap = officestring(LATIN, commemo, false)
                    c = getcommemoratio(commemo, cv)
                    val c2 = if (cv == 2) vigiliaCommemoratio(commemo) else ""
                    if (c.isEmpty()) c = c2
                    if (c.isNotEmpty()) {
                        val cr = perlSplit(cMap["Rank"], ";;")
                        key = if (rx(sundaystring).containsMatchIn(cr.getOrElse(0) { "" }) || commemo.hasCs("01-05\\.txt")) 7000.0
                        else num(cr.getOrNull(2)) * 1000
                        ccind++
                        key = 10000 - key + ccind
                        cc[numKey(key)] = c
                    } else {
                        continue
                    }
                    if (!((rank >= 6 && !dayname[0].hasCs("Pasc[07]")) || rule.has("no commemoratio") || cMap.v("Rule").has("nocomm1960"))) {
                        c = when {
                            cMap.containsKey("Commemoratio $cv") -> getrefs(cMap.v("Commemoratio $cv"), cv, cMap.v("Rule"))
                            cMap.containsKey("Commemoratio") && (cv != 3 || commemo.has("Tempora") || rx(octavestring).containsMatchIn(cMap.v("Commemoratio"))) ->
                                getrefs(cMap.v("Commemoratio"), cv, cMap.v("Rule"))
                            else -> ""
                        }
                        if (c.isNotEmpty()) {
                            for (ic0 in prepareCommemorations(c)) {
                                var ic = ic0
                                if (ic.isEmpty() || Regex("^\\s*$").matches(ic) || (rx("$octavestring|!.*?$sundaystring").containsMatchIn(ic) && nooctnat()) ||
                                    (rx("!.*?Vigil").containsMatchIn(ic) && commemo.has("Sancti") && !commemo.hasCs("08\\-14|06\\-23|06\\-28|08\\-09"))
                                ) continue
                                if (!ic.startsWith("!")) ic = "!$ic"
                                ccind++
                                val k = if (rx(sundaystring).containsMatchIn(ic)) 3000.0 else if (rx(octavestring).containsMatchIn(ic)) ccind + 7900.0 else ccind + 9900.0
                                cc[numKey(k)] = ic
                            }
                        }
                    }
                    if (dayofweek != 0 && cv == 2 && cMap.containsKey("Oratio Vigilia")) {
                        c = vigiliaCommemoratio(commemo)
                        if (c.isNotEmpty()) {
                            ccind++
                            cc[numKey(ccind + 8500.0)] = c
                        }
                    }
                }
            }

            val rk = perlSplit(wmap["Rank"], ";;")
            val r2 = num(rk.getOrNull(2))
            if ((r2 >= 5 || (dayname[1].has("Feria") && r2 >= 4)) && ccind > 1) {
                val keys = cc.keys.sorted()
                val first = keys.firstOrNull()
                if (first != null) {
                    val v = cc[first]!!
                    cc.clear()
                    cc[first] = v
                }
                ccind = 1
            }
        }

        for (key in cc.keys.sorted()) {
            if (s.isNotEmpty() && s.last().length > 3) s += "_"
            if (num(key) >= 900) {
                val (ostr, concl) = delconclusio(cc[key]!!, addconclusio)
                addconclusio = concl
                s += ostr
                collectcount++
            }
        }
        if (addconclusio.isNotEmpty()) s += addconclusio
    }

    private fun prepareCommemorations(cIn: String): List<String> {
        var c = cIn
        val redn = setfont("large", "N.")
        c = c.replace(" N. ", " $redn ")
        c = c.replace("\n!", "\n!!")
        c = c.replace(rx("!!Oratio"), "!Oratio")
        c = c.replace(Regex("\\\$Oremus\\s*\\n(v. )?"), "\\\$Oremus\nv. ")
        return c.split("!!")
    }

    private fun delconclusio(ostrIn: String, conclusioIn: String): Pair<String, String> {
        var ostr = ostrIn
        var conclusio = conclusioIn
        val m = Regex("^(\\$(?!Oremus).*?(\\n|$)((_|\\s*)(\\n|$))*)", RegexOption.MULTILINE).find(ostr)
        if (m != null) {
            conclusio = m.groupValues[1]
            ostr = ostr.removeRange(m.range)
        }
        return ostr to conclusio
    }

    private fun getcommemoratio(wdayIn: String, ind: Int): String {
        var wday = wdayIn
        val w = officestring(LATIN, wday, ind == 1)
        var c: MutableMap<String, String> = mutableMapOf()
        rx("no\\s+([\\p{L}\\p{M}\\p{N}_]+)?\\s*commemoratio").find(rule)?.let { m ->
            val g = m.groupValues[1]
            if ((g.isEmpty() || rx(g).containsMatchIn(wday)) && !(hora == "Vespera" && vespera == 3 && ind == 1)) return ""
        }
        if (hora == "Vespera" && ind == 3 && rank >= 6 && !w.v("Rank").has("Adv|Quad|Passio|Epi|Corp|Nat|Cord|Asc|Dominica|;;6")) return ""
        val rk = perlSplit(w["Rank"], ";;").toMutableList()
        val r2 = num(rk.getOrNull(2))
        if (r2 < 2.1 && r2 != 1.15 && (rk.getOrElse(1) { "" }.hasCs("Feria") ||
                (rk.getOrElse(0) { "" }.has("Infra Octav") && rank >= 5 && winner.has("Sancti") && !wmap.v("Rank").has("in.*Octava.*Epiphaniæ")))
        ) return ""
        val m3 = rx("(ex|vide)\\s+(.*)\\s*$").find(rk.getOrElse(3) { "" })
        if (m3 != null) {
            var file = m3.groupValues[2]
            rx("Comex=(.*?);").find(w.v("Rule"))?.let { if (rank < 5) file = it.groupValues[1] }
            if (Regex("^C[1-3](?![v\\d])").containsMatchIn(file) && dayname[0].has("Pasc")) file = file.replace(Regex("p?$"), "p")
            file = "$file.txt"
            if (file.startsWith("C")) file = subdirname("Commune") + file
            c = setupstring(LATIN, file).toMutableMap()
            if (cwinner.hasCs("C10") && file.hasCs("C6")) c["Versum 3"] = c.v("Versum 1")
            val m4 = rx(";;(ex|vide)\\s+(.*)\\s*$").find(c.v("Rank"))
            if (m4 != null) {
                var f2 = m4.groupValues[2]
                if (Regex("^C[1-3](?![v\\d])").containsMatchIn(f2) && dayname[0].has("Pasc")) f2 = f2.replace(Regex("p?$"), "p")
                f2 = "$f2.txt"
                if (f2.startsWith("C")) f2 = subdirname("Commune") + f2
                val c2 = setupstring(LATIN, f2)
                if (c.v("Oratio").isEmpty()) c["Oratio"] = c2.v("Oratio")
                for (i in 1..3) {
                    if (c.v("Ant $i").isEmpty()) c["Ant $i"] = c2.v("Ant $i")
                    if (c.v("Versum $i").isEmpty()) c["Versum $i"] = c2.v("Versum $i")
                }
                if (cwinner.hasCs("C10") && f2.hasCs("C6")) c["Versum 3"] = c.v("Versum 1")
            }
        }
        if (rank == 0.0) { if (rk.isEmpty()) rk += w.v("Officium") else rk[0] = w.v("Officium") }
        var o = w.v("Oratio")
        if (o.contains("N.") && w.v("Name").isNotEmpty()) o = replaceNdot(o, w.v("Name"))
        if (o.isEmpty() && w.v("Rule").has("Oratio Dominica")) {
            wday = wday.replaceFirst(Regex("-[0-9]"), "-0").replaceFirst(Regex("Epi1-0"), "Epi1-0a")
            val w1 = officestring(LATIN, wday, false)
            o = w1["OratioW"] ?: w1.v("Oratio")
        }
        if (o.isEmpty()) o = w.v("Oratio $ind").ifEmpty { w.v("Oratio ${4 - ind}").ifEmpty { c.v("Oratio") } }
        var popeclass = ""
        val pr = papalRule(w.v("Rule"))
        if (pr != null) {
            popeclass = pr.second
            o = papalPrayer(pr.first, pr.second, pr.third)
        } else if (o.contains("N.")) {
            val name = w.v("Name")
            if (name.isNotEmpty()) o = replaceNdot(o, name)
        }
        if (o.isEmpty()) return ""
        if (!Regex("^[$&/!{#]").containsMatchIn(o)) o = Regex("^(?:v. )?").replaceFirst(o, "v. ")

        var a = w.v("Ant $ind")
        if (a.isEmpty() || (winner.hasCs("Epi1\\-0a|01-12t") && hora == "Vespera" && vespera == 3)) {
            a = if (!wday.hasCs("Epi[2-6]-0")) w.v("Ant ${4 - ind}") else setupstring(LATIN, "Psalterium/Special/Major Special.txt").v("Feria Ant 3")
        }
        if (a.isEmpty()) a = c.v("Ant $ind")
        a = replaceNdot(a, w.v("Name"))
        if (popeclass.has("C") && ind == 3) a = papalAntiphonDumEsset()
        if (wday.has("tempora")) {
            if (month == 12 && ((hora == "Vespera" && day in 17..23) || (hora == "Laudes" && (day == 21 || day == 23)))) {
                val v = setupstring(LATIN, "Psalterium/Special/Major Special.txt")
                a = if (hora == "Vespera") v.v("Adv Ant $day") else v.v("Adv Ant ${day}L")
            }
        }
        if (a.isEmpty()) return ""
        a = postprocessAnt(a)
        var v = w.v("Versum $ind")
        if (winner.hasCs("Epi1\\-0a|01\\-12t")) v = if (vespera == 1 && day == 10) c.v("Versum 2") else c.v("Versum Tertia")
        if (v.isEmpty()) {
            v = w.v("Versum ${4 - ind}").ifEmpty { c.v("Versum $ind").ifEmpty { c.v("Versum ${4 - ind}").ifEmpty { getfrompsalterium("Versum", ind).ifEmpty { "versus missing" } } } }
        }
        v = postprocessVr(v)
        a = Regex("\\s*\\*\\s*").replaceFirst(a, " ")
        return "!" + translate("Commemoratio") + " ${rk.getOrElse(0) { "" }}\nAnt. $a\n_\n$v\n_\n\$Oremus\n$o\n"
    }

    private fun vigiliaCommemoratio(fnameIn: String): String {
        val dt = month.toString().padStart(2, '0') + "-" + day.toString().padStart(2, '0')
        if (!Regex("(08\\-14|06\\-23|06\\-28|08\\-09)").containsMatchIn(dt)) return ""
        var fname = fnameIn
        if (!fname.endsWith(".txt")) fname += ".txt"
        if (!fname.has("(Tempora|Sancti)")) fname = "Sancti/$fname"
        val w = setupstring(LATIN, fname)
        val wrank = perlSplit(w["Rank"], ";;")
        val vigilString = translate("Vigil")
        var o = ""
        if (rx(vigilString).containsMatchIn(w.v("Rank"))) {
            o = w.v("Oratio")
            if (o.isEmpty() && w.v("Rank").has("(?:ex|vide) C1v")) {
                o = setupstring(LATIN, subdirname("Commune") + "C1v.txt").v("Oratio")
                o = replaceNdot(o, w.v("Name"))
            }
        } else if (w.containsKey("Oratio Vigilia")) {
            o = w.v("Oratio Vigilia")
        }
        if (o.isEmpty()) return ""
        var c = "!" + translate("Commemoratio") + ": " + translate("Vigilia") + "\n"
        if (rx(vigilString).containsMatchIn(w.v("Rank"))) c = Regex(":.*").replaceFirst(c, Regex.escapeReplacement(": ${wrank.getOrElse(0) { "" }}"))
        Regex("(!.*?\\n)(.*)", RegexOption.DOT_MATCHES_ALL).find(o)?.let { c = it.groupValues[1]; o = it.groupValues[2] }
        val p = setupstring(LATIN, "Psalterium/Special/Major Special.txt")
        val a = Regex("\\s*\\*\\s*").replaceFirst(p.v("Feria Ant 2"), " ")
        val v = p.v("Feria Versum 2")
        return c + "Ant. $a" + "_\n$v" + "_\n\$Oremus\nv. $o"
    }

    private fun getrefs(wIn: String, ind: Int, ruleArg: String): String {
        var w = wIn
        val r = Regex("(.*?)@([a-z0-9/\\-]+?):([a-z0-9 ]*)(?::(.*))?(.*)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        var guard = 0
        while (guard++ < 50) {
            val m = r.find(w) ?: break
            var before = m.groupValues[1]
            var file = m.groupValues[2]
            var item = m.groupValues[3].replace(Regex("\\s*$"), "")
            var after = m.groupValues[5]
            val substitutions = m.groups[4]?.value ?: ""
            if (dayname[0].has("Pasc")) file = file.replace(Regex("(C[23])"), "$1p")
            val sm = setupstring(LATIN, "$file.txt")
            val itm = rx("(commemoratio|Octava)").find(item)
            if (itm != null) {
                val ita = itm.groupValues[1]
                var a = sm.v(ita)
                if (a.isEmpty()) a = sm.v("$ita $ind")
                if (a.isEmpty()) a = sm.v("$ita ${if (ind == 2) 1 else 2}")
                if (a.isEmpty()) a = "$file $item $ind missing\n"
                var flag = true
                rx("!.*?(octava|commemoratio)(.*?)\\n").find(a)?.let { om ->
                    val oct = om.groupValues[2]
                    if (runCatching { Regex(oct).containsMatchIn(octavam) }.getOrDefault(false)) flag = false else octavam += oct
                }
                a = if (flag) inclusionSubstitutions(a, substitutions) + "_\n" else ""
                w = "$before$a$after"
                continue
            }
            if (item.has("oratio")) {
                var c: MutableMap<String, String> = mutableMapOf()
                val rm = rx(";;(ex|vide)\\s+(.*)\\s*$").find(sm.v("Rank"))
                if (rm != null) {
                    var f = rm.groupValues[2]
                    if (Regex("^C[1-3]a?$").containsMatchIn(f) && dayname[0].has("Pasc")) f += "p"
                    f = "$f.txt"
                    if (f.startsWith("C")) f = subdirname("Commune") + f
                    c = setupstring(LATIN, f).toMutableMap()
                    val rm2 = rx(";;(ex|vide)\\s+(.*)\\s*$").find(c.v("Rank"))
                    if (rm2 != null) {
                        var f2 = rm2.groupValues[2]
                        if (Regex("^C[1-3]a?$").containsMatchIn(f2) && dayname[0].has("Pasc")) f2 += "p"
                        f2 = "$f2.txt"
                        if (f2.startsWith("C")) f2 = subdirname("Commune") + f2
                        val c2 = setupstring(LATIN, f2)
                        if (c.v("Oratio").isEmpty()) c["Oratio"] = c2.v("Oratio")
                        for (i in 1..3) {
                            if (c.v("Ant $i").isEmpty()) c["Ant $i"] = c2.v("Ant $i")
                            if (c.v("Versum $i").isEmpty()) c["Versum $i"] = c2.v("Versum $i")
                        }
                    }
                }
                var a = chompd(sm["Ant $ind"]).ifEmpty { chompd(c["Ant $ind"]) }
                if (a.isEmpty()) {
                    if (file.has("tempora")) a = getfrompsalterium("Ant", ind)
                    if (a.isEmpty()) a = "$file Ant $ind missing\n"
                }
                a = postprocessAnt(a)
                var v = chompd(sm["Versum $ind"]).ifEmpty { chompd(c["Versum $ind"]) }
                if (v.isEmpty()) {
                    if (file.has("tempora")) v = getfrompsalterium("Versum", ind)
                    if (v.isEmpty()) v = "$file Versus $ind missing\n"
                }
                v = postprocessVr(v)
                var o = ""
                if (!item.contains("proper")) {
                    val i = item.replace(rx("\\sgregem.*"), "")
                    o = sm.v(i).ifEmpty { c.v(i) }
                    if (o.isEmpty()) o = "$file:$item missing\n" else if (!o.has("\\\$Oremus")) o = "\$Oremus\n$o"
                }
                val pcr = papalRule(ruleArg, commemoration = true)
                if (pcr != null && pcr.third.isNotEmpty()) {
                    if (item.has("Gregem")) {
                        o = papalPrayer(pcr.first, pcr.second, pcr.third)
                        after = Regex("(!Commem.*)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(after)?.groupValues?.get(1) ?: ""
                        o = "\$Oremus\n$o"
                    } else if (o.contains("N.")) {
                        o = replaceNdot(o, pcr.third)
                    }
                } else if (o.contains("N.") && sm.v("Name").isNotEmpty()) {
                    o = replaceNdot(o, sm.v("Name"))
                }
                a = inclusionSubstitutions(a, substitutions)
                v = inclusionSubstitutions(v, substitutions)
                o = inclusionSubstitutions(o, substitutions)
                a = Regex("\\s*\\*\\s*").replaceFirst(a, " ")
                if (before.isEmpty()) before = "!" + translate("Commemoratio") + " ${sm.v("Officium")}"
                w = before + "\nAnt. $a\n" + "_\n$v" + "_\n$o" + "_\n$after"
                continue
            }
            var a = sm.v(item)
            if (after.isNotEmpty() && !Regex("^\\s*$").matches(after)) after = "_\n$after"
            if (before.isNotEmpty() && !Regex("^\\s*$").matches(before)) before += "_\n"
            if (a.isEmpty()) a = "$file $item missing\n"
            a = inclusionSubstitutions(a, substitutions)
            w = before + a + after
        }
        return w.replace("_\n_", "_")
    }

    // ---- Hours not yet ported ------------------------------------------------------------------------------

    // ---- Matins (specmatins.pl) ---------------------------------------------------------------------------

    /** $ltype1960 of lectio(), read by contract_scripture(). */
    private var ltype1960 = LT1960_DEFAULT

    private fun MutableList<String>.setAt(i: Int, v: String) {
        while (size <= i) add("")
        this[i] = v
    }

    private fun invitatorium() {
        val invit = setupstring(LATIN, "Psalterium/Special/Matutinum Special.txt")
        var name = gettempora("Invitatorium")
        var comment: Int
        if (name.isNotEmpty()) {
            name = "Invit $name"
            comment = 1
        } else {
            name = "Invit"
            comment = 0
        }
        var i = if (rx("^Invit$").containsMatchIn(name) || name.has("Invit Trid")) dayofweek else 0
        if (i == 0 && rx("^Invit$").containsMatchIn(name) && (month < 4 || (monthday.isNotEmpty() && Regex("^1[0-9][0-9]-").containsMatchIn(monthday)))) i = 7
        var ant = chompd(perlSplit(invit[name], "\n").getOrElse(i) { "" })
        val (w, c) = getproprium("Invit", true)
        if (w.isNotEmpty()) {
            ant = chompd(w)
            comment = c
        }
        setcomment(label, "Source", comment, translate("Antiphona"))
        ant = Regex("^.*?=\\s*").replaceFirst(ant, "")
        ant = chompd(ant)
        ant = postprocessAnt("Ant. $ant")
        val ant2 = "Ant. " + perlSplit(ant, "*").getOrElse(1) { "" }

        val lines = rawLines(LATIN, "Psalterium/Invitatorium")
        if (lines.isEmpty()) return
        var t = lines.joinToString("\n")
        val ucFirst = { m: MatchResult -> m.groupValues[1] + " " + m.groupValues[2].uppercase() }
        if (rule.has("Invit2")) {
            t = subFirst(Regex(" \\*.*?(\\(::\\)\\})?$", RegexOption.MULTILINE), t) { " " + it.groupValues[1] }
        } else if (dayname[0].has("Quad[56]") && winner.has("tempora") && !rule.has("Gloria responsory|Invit6")) {
            t = t.replaceFirst("&Gloria", "&Gloria2")
            t = subFirst(Regex("^(v\\.|\\{\\([cf][1-4]b?\\))\\s*.* \\^ (.)", RegexOption.MULTILINE), t, ucFirst)
            t = Regex("\\\$ant2\\s*(?=\\\$)").replaceFirst(t, "")
        } else if (w.isEmpty() && dayofweek == 1 && !(wmap.v("Invit").isNotEmpty() || communeMap.v("Invit").isNotEmpty()) &&
            dayname[0].has("(Epi|Pent|Quadp)")
        ) {
            t = subFirst(Regex("^(v\\.|\\{\\([cf][1-4]b?\\))\\s*.* \\+ (.)", RegexOption.MULTILINE), t, ucFirst)
        } else if (rule.has("Invit5")) {
            t = subFirst(Regex("^(v\\.|\\{\\([cf][1-4]b?\\))\\s*.* = (.)", RegexOption.MULTILINE), t, ucFirst)
        } else if (rule.has("Invit6")) {
            t = t.replaceFirst("&Gloria", "&Gloria2")
            t = Regex("\\\$ant\\s*(?=&)").replaceFirst(t, "")
            t = Regex("\\\$ant2\\s*(?=\\\$)").replaceFirst(t, "")
            t = subFirst(Regex("_(.*)(.) _ .*", RegexOption.MULTILINE), t) { it.groupValues[1] + ".\nAnt. " + it.groupValues[1] }
        }
        t = t.replace(Regex("[+*^=_] "), "")
        t = t.replace("\$ant2", ant2)
        t = t.replace("\$ant", ant)
        s += t
    }

    private fun hymnusmatutinum(): Pair<String, String> {
        var hymn = ""
        var name = "Hymnus"
        val comment: Int
        if (!wmap.containsKey("Hymnus Matutinum")) name += checkmtv()
        var (h, c) = getproprium("$name Matutinum", true)
        if (h.isNotEmpty()) {
            if (hymnshift(2) || hymnshift(3)) {
                h = getproprium("$name Vespera", true).first
            } else if (hymnshift(1)) {
                var h1 = getproprium("$name Vespera", true).first
                h = h.replaceFirst(Regex("^(v. )"), "")
                h1 = Regex("_(?!.*_).*", RegexOption.DOT_MATCHES_ALL).replaceFirst(h1, Regex.escapeReplacement("_\n$h"))
                h = h1
            }
            hymn = h
            comment = c
        } else {
            name = gettempora("Hymnus matutinum")
            name = if (name.isNotEmpty()) "Hymnus $name" else "Day$dayofweek Hymnus"
            comment = 1
            if (rx("^Day0 Hymnus$").containsMatchIn(name) &&
                (month < 4 || (monthday.isNotEmpty() && Regex("^1[0-9][0-9]-").containsMatchIn(monthday)))
            ) name += "1"
        }
        setcomment(label, "Source", comment)
        return hymn to name
    }

    private fun nocturn(num: Int, psalmi: List<String>, select: List<String>) {
        s += if (num > 0) "!" + translate("Nocturn") + " " + "I".repeat(num) else "!" + translate("Ad Nocturnum")
        val psalmiN = (0..select.size - 3).map { psalmi.getOrElse(select[it].toInt()) { "" } }
        antetpsalm(psalmiN, true)
        val last = select.last()
        val prev = select[select.size - 2]
        val vs = if (Regex("^\\d+\\n?$").matches(last)) {
            mutableListOf(psalmi.getOrElse(prev.toInt()) { "" }, psalmi.getOrElse(last.trim().toInt()) { "" })
        } else {
            mutableListOf(prev, last)
        }
        if (alleluiaRequired()) {
            vs[0] = ensureSingleAlleluia(vs[0])
            vs[1] = ensureSingleAlleluia(vs[1])
        }
        s += "\n"
        s += vs
        s += "\n"
    }

    private fun psalmiMatutinum() {
        val psalmiF = setupstring(LATIN, "Psalterium/Psalmi/Psalmi matutinum.txt")
        var psalmi = perlSplit(psalmiF["Day$dayofweek"], "\n").toMutableList()
        var comment = 1
        var prefix = translate("Antiphonae")

        if (dayofweek == 0 && dayname[0].has("Adv")) psalmi = perlSplit(psalmiF["Adv 0 Ant Matutinum"], "\n").toMutableList()
        if (laudes == 2 && dayofweek == 3 && !winner.has("12-24")) psalmi = perlSplit(psalmiF["Day31"], "\n").toMutableList()

        fun versum(key: String, a: Int, b: Int) {
            val p = psalmiF.v(key).let { if (it.isEmpty()) emptyList() else it.split("\n", limit = 2) }
            psalmi.setAt(a, p.getOrElse(0) { "" })
            psalmi.setAt(b, p.getOrElse(1) { "" })
        }

        val name = gettempora("Psalmi Matutinum")
        if (name.isNotEmpty() && (winner.has("tempora") || name == "Nat" || name == "Epi")) {
            if (dayofweek == 0) {
                for (i in 1..3) versum("$name $i Versum", (i - 1) * 5 + 3, (i - 1) * 5 + 4)
                val p3 = psalmi.getOrElse(3) { "" }
                val p4 = psalmi.getOrElse(4) { "" }
                psalmi.setAt(13, p3)
                psalmi.setAt(14, p4)
            } else {
                var i = dayofweek
                if (i > 3) i -= 3
                versum("$name $i Versum", 13, 14)
            }
        }

        val (w, c) = getantmatutinum()
        if (w.isNotEmpty()) {
            psalmi = perlSplit(w, "\n").toMutableList()
            comment = c
            prefix += " " + translate("et Psalmi")
        }
        if (dayname[0].has("Pasc[1-6]") && !votive.has("C9|C12")) psalmi = antMatutinumPaschal(psalmi, w.length)

        rx("Ant Matutinum ([0-9]+) special").find(rule)?.let { m ->
            val ind = m.groupValues[1].toInt()
            val wa = wmap.v("Ant Matutinum $ind").replace(Regex("\\s*$"), "")
            if (wa.isNotEmpty()) {
                val idx = if (ind == 12 && dayname[0].has("Pasc")) 10 else ind
                psalmi.setAt(idx, Regex("^.*?;;").replaceFirst(psalmi.getOrElse(idx) { "" }, Regex.escapeReplacement("$wa;;")))
            }
        }
        setcomment(label, "Source", comment, prefix)

        if (rule.has("9 lectio") && gettype1960() == LT1960_DEFAULT && rank >= 2) {
            if (!wmap.containsKey("Ant Matutinum")) {
                if ((name == "Pasch" || name == "Asc") && rank < 5 && !wmap.v("Rank").has("(?:in|post).*octava.*Ascensio")) {
                    val dname = if (wmap.v("Rank").has("Dominica")) "Dominica" else "Feria"
                    val spec = perlSplit(psalmiF["Pasch Ant $dname"], "\n")
                    for (i in listOf(3, 4, 8, 9, 13, 14)) psalmi.setAt(i, spec.getOrElse(i) { "" })
                } else if (winner.has("tempora") && rx("^(?:Adv|Quad|Pasch)$").containsMatchIn(name)) {
                    for (i in 1..3) versum("$name $i Versum", (i - 1) * 5 + 3, (i - 1) * 5 + 4)
                }
            }
            for (n in 1..3) {
                nocturn(n, psalmi, ((n - 1) * 5..n * 5 - 1).map { it.toString() })
                lectiones(n)
            }
            s += "\n"
            return
        }

        var vers = ""
        val vn = dayofweek2i()
        if (dayname[0].has("Pasc[1-6]") && !votive.has("C9|C12")) {
            vers = if (name == "Asc") setupstring(LATIN, "Tempora/Pasc5-4.txt").v("Nocturn $vn Versum") else psalmiF.v("Pasch $vn Versum")
        }
        var indices = mutableListOf("0", "1", "2")
        if (vers.isEmpty()) {
            vers = psalmi.getOrElse(13) { "" } + "\n" + psalmi.getOrElse(14) { "" }
        }
        if (psalmi.size > 9) indices.addAll(listOf("5", "6", "7", "10", "11", "12"))
        if (month == 12 && day == 24) vers = psalmiF.v("Nat24 Versum")
        if (dayname[0].has("Pasc[07]")) vers = psalmi.getOrElse(3) { "" } + "\n" + psalmi.getOrElse(4) { "" }
        if (rule.has("votive nocturn")) {
            val i = (dayofweek2i() - 1) * 5
            indices = (i..i + 2).map { it.toString() }.toMutableList()
        }
        indices.addAll(perlSplit(vers, "\n"))
        nocturn(0, psalmi, indices)
        lectiones(0)
    }

    private fun dayofweek2i(): Int {
        var i = if (dayofweek == 0) 1 else dayofweek
        if (i > 3) i -= 3
        return i
    }

    private fun cujusQ(text: String): Int {
        if (rule.hasCs("Quorum Festum")) return 1
        if (commune.hasCs("C11|08-15|09-08|12-08")) return 4
        if (text.has("basilic")) return -2
        if (text.hasCs("S. P. N. Benedicti Abbatis")) return 5
        var j = 0
        if (text.has("(virgin|vidu[aæ]|poenitentis|pœnitentis|C6|C7)")) {
            if (!text.hasCs("C[2-5]")) j += 2
        }
        if (text.has("(?:ss\\.|bb\\.|sanctorum|sociorum)")) j++
        return j
    }

    private fun getAbsolutioEtBenedictiones(num: Int): List<String> {
        val ben = setupstring(LATIN, "Psalterium/Benedictions.txt")
        val abs = perlSplit(ben["Absolutiones"], "\n")
        val eva = perlSplit(ben["Evangelica"], "\n")
        fun abs(i: Int) = if (i < 0) abs.getOrElse(abs.size + i) { "" } else abs.getOrElse(i) { "" }
        val b: MutableList<String>
        if (num != 0 && (rule.has("9 lectiones") || rule.hasCs("12 lectiones"))) {
            val rpn = if (rule.hasCs("12 lectio")) 3 else 2
            var l = perlSplit(ben["Nocturn $num"], "\n").toMutableList()
            if (num == 3 && winner.hasCs("Sancti|Quad5-5")) {
                if (winner.hasCs("12-25")) {
                    l = perlSplit(ben["Nocturn 3 12-25"], "\n").toMutableList()
                } else if (wmap.v("Rank").has("(?:(?<![\\p{L}\\p{M}\\p{N}_])ss?\\.|(?<![\\p{L}\\p{M}\\p{N}_])bb?\\.|sanctorum)") || commune.hasCs("C11|08-15|09-08|12-08")) {
                    l.setAt(1, l.getOrElse(3 + cujusQ(wmap.v("Rank"))) { "" })
                }
            }
            if (num == 3 && !winner.hasCs("12-25")) l.setAt(0, eva.getOrElse(0) { "" })
            if (num == 3 && !winner.hasCs("12-25")) {
                val w = lectio(9, "none")
                if (w.hasCs("!(?:Matt|Marc|Luc|Joannes)")) l.setAt(rpn, perlSplit(ben["Evangelica9"], "\n").getOrElse(0) { "" })
            }
            l.add(0, abs(num - 1))
            b = l
        } else if (winner.hasCs("(C1[02])")) {
            val m = rxCs("(C1[02])").find(winner)!!.groupValues[1]
            b = perlSplit(setupstring(LATIN, subdirname("Commune") + "$m.txt")["Benedictio"], "\n").toMutableList()
        } else if (winner.hasCs("00-V[BE]")) {
            val l = perlSplit(wmap["Benedictio"], "\n").toMutableList()
            l.setAt(3, ben.v("Rubrica brevis") + " Benedictio. " + l.getOrElse(1) { "" })
            l.add(0, abs(num - 1))
            b = l
        } else {
            var l = perlSplit(ben["Nocturn 3"], "\n").toMutableList()
            if (wmap.v("Rank").has("vigil|quatt|ciner") || winner.hasCs("Quad[1-5]-[^0]|Quad6-1|Pasc5-1|Pasc[07]")) {
                l.setAt(0, eva.getOrElse(0) { "" })
            } else if (wmap.v("Rank").has("dominica")) {
                l.setAt(2, perlSplit(ben["Evangelica9"], "\n").getOrElse(0) { "" })
            } else if ((winner.hasCs("Sancti") && wmap.v("Rank").has("(?<![\\p{L}\\p{M}\\p{N}_])ss?\\.|b\\.")) || commune.hasCs("C11")) {
                l.setAt(1, l.getOrElse(3 + cujusQ(wmap.v("Rank"))) { "" })
            } else {
                l = perlSplit(ben["Nocturn ${dayofweek2i()}"], "\n").toMutableList()
            }
            l.add(0, abs(dayofweek2i() - 1))
            b = l
        }
        return b
    }

    private fun lectiones(numIn: Int) {
        val a = getAbsolutioEtBenedictiones(numIn)
        if (!rule.has("Limit.*?Benedictio")) {
            if (!rule.has("sine absolutio")) {
                s += "\$rubrica Pater secreto"
                s += "\$Pater noster Et"
                s += "Absolutio. " + a.getOrElse(0) { "" }
                s += "\$Amen"
            }
        } else {
            s += "\$Pater totum secreto"
        }
        s += "\n"
        val rpn = if (numIn != 0 && rule.hasCs("12 lectio")) 4 else if (!rule.has("Lectio brevis")) 3 else 1
        val num = if (numIn == 0) 1 else numIn
        for (i0 in 1..rpn) {
            val l = (num - 1) * rpn + i0
            val i = if (rule.has("Lectio brevis sine absolutio")) 0 else i0
            if (!rule.has("Limit.*?Benedictio")) {
                s += prayer("Jube domne")
                s += "Benedictio. " + a.getOrElse(i) { "" }
                s += "\$Amen"
            }
            s += "&lectio($l)"
            s += "\n"
        }
    }

    private fun matinsLectioResponsoryAlleluia(rIn: String): String {
        val r = rIn.replace(Regex("\\s*~\\s*"), " ")
        val resp = perlSplit(r, "\n").toMutableList()
        while (resp.size < 4) resp += ""
        resp[1] = ensureSingleAlleluia(resp[1])
        resp[3] = ensureSingleAlleluia(resp[3])
        resp[resp.size - 1] = ensureSingleAlleluia(resp.last())
        return resp.joinToString("\n")
    }

    private fun getC10readingname(): String = "Lectio M" + month.toString().padStart(2, '0')

    private fun temporaLessonLast(homilyflag: Int, j0: Int): Boolean =
        ((commemoratio.has("tempora") && !commemoratio.has("Nat(29|30|31)")) || commemoratio.hasCs("01-05\\.")) &&
            (homilyflag == 1 || cmap.containsKey("Lectio$j0")) &&
            comrank > 1 &&
            (rank > 4 || homilyflag == 1 || (votive.isNotEmpty() && votive != "Hodie"))

    /** Perl's numeric value of a string: its leading number, else 0. */
    private fun perlNum(s: String): Double = Regex("^\\s*([+-]?(?:\\d+\\.?\\d*|\\.\\d+))").find(s)?.groupValues?.get(1)?.toDouble() ?: 0.0

    private fun lectio(numIn: Int, buildflag: String): String {
        var num = numIn
        ltype1960 = gettype1960()
        if (winner.has("C12")) ltype1960 = LT1960_DEFAULT

        if (ltype1960 == LT1960_SUNDAY && num == 3) {
            num = 7
        } else if (num == 3 && ltype1960 == LT1960_SANCTORAL && !votive.has("(C9|Defunctorum)")) {
            num = 4
        }
        val per = if (rule.has("12 lectiones")) 4 else 3
        val nocturn = (num - 1) / per + 1

        var homilyflag = if (cmap.containsKey("Lectio1") &&
            cmap.v("Lectio1").has("\\!(Matt|Mark|Marc|Luke|Luc|Joannes|John)\\s+[0-9]+:[0-9]+-[0-9]+")
        ) 1 else 0
        if (homilyflag != 0 && cmap.v("Rank").has("vigilia")) homilyflag = 9

        var w: MutableMap<String, String> = wmap.toMutableMap()
        var lect = ""

        if (winner.has("C12")) {
            if (num == 4) {
                num = 3
            } else {
                num %= 3
                if (num == 0) num = 3
            }
        }

        if (nocturn == 1) {
            if (rule.has("Lectio1 (Oct|Temp)Nat")) {
                w = resolveTempNat(w, num)
            } else if (rule.has("Lectio1 tempora") && smap.containsKey("Lectio1")) {
                w["Lectio$num"] = smap.v("Lectio$num")
                w["Responsory$num"] = smap.v("Responsory$num")
            } else if (num < 3 && rule.has("scriptura1960") && smap.containsKey("Lectio$num")) {
                w["Lectio$num"] = smap.v("Lectio$num")
                if (num == 2 && !votive.has("(C9|Defunctorum)") && (!dayname[1].has("feria") || commemoratio.isNotEmpty())) {
                    Regex("(.*?)_", RegexOption.DOT_MATCHES_ALL).find(w.v("Lectio2"))?.let { w["Lectio2"] = it.groupValues[1] }
                    w["Lectio2"] = w.v("Lectio2") + smap.v("Lectio3")
                }
            }

            if (!winner.hasCs("C12")) {
                val file = initiarule()
                if (file.isNotEmpty()) w = resolveitable(w, file)
            }

            rx("StJamesRule=((?:1 )?[a-z,\\|á]+)\\s").find(rule)?.let { w = stJamesRule(w, num, it.groupValues[1]) }

            if ((rule.has("Lectio1 Quad") && !dayname[0].has("Quad(\\d|p3-[3456])")) ||
                (rule.has("Lectio1 QT") && !cmap.v("Rank").has("Quattuor"))
            ) {
                w["Lectio1"] = ""
                w["Lectio2"] = ""
                w["Lectio3"] = ""
                rule = rx("in 1 Nocturno L.*loco").replaceFirst(rule, "")
            }
        }

        if (w.v("Lectio$num").isNotEmpty() &&
            !(rule.has("12 lectiones") && !rule.has("Lectio1 (Oct|Temp)(Nat|ora)") &&
                ((num == 4 && !w.containsKey("Lectio1")) || (num == 9 && !w.containsKey("Lectio10"))))
        ) {
            lect = w.v("Lectio$num")
        } else if ((communetype.has("^ex") && commune.has("Tempora") && rank >= 3.1) ||
            (nocturn == 1 && homilyflag == 1 && communeMap.containsKey("Lectio$num") && !rule.has("in 1 Nocturno"))
        ) {
            w = communeMap.toMutableMap()
            lect = w.v("Lectio$num")
        } else if (winner.has("sancti") && commune.hasCs("^C") &&
            ((communetype.has("^ex") && (rank >= 3.1 || rank == 1.5)) || rule.has("in $nocturn Nocturno Lectiones ex"))
        ) {
            var com: Map<String, String> = communeMap
            var lecnum = "Lectio$num"
            val m = rx("in $nocturn Nocturno Lectiones ex (Commun[ei]|C\\d+[a-z]*) in (\\d+) loco").find(rule)
            if (m != null) {
                val loco = m.groupValues[2].toInt()
                if (!rx("^Commun[ei]$").containsMatchIn(m.groupValues[1])) com = setupstring(LATIN, subdirname("Commune") + "${m.groupValues[1]}.txt")
                if (loco > 1) lecnum += " in $loco loco"
                lect = com.v(lecnum)
            } else if (com.containsKey(lecnum)) {
                lect = com.v(lecnum)
            }
            if (lect.isNotEmpty() && contractScripture(num)) {
                lecnum = lecnum.replaceFirst("Lectio2", "Lectio3")
                lect += com.v(lecnum)
            }
        } else if ((num < 4 && smap.containsKey("Lectio$num")) || (num == 4 && rule.has("12 lect") && smap.containsKey("Lectio3"))) {
            var scrip = smap.toMutableMap()
            if (!winner.hasCs("C12")) {
                val infile = initiarule()
                if (infile.isNotEmpty()) scrip = resolveitable(scrip, infile)
            }
            lect = scrip.v("Lectio$num")
            w = scrip
        } else if (num == 4 && cmap.containsKey("Lectio$num")) {
            w = cmap.toMutableMap()
            lect = w.v("Lectio$num")
        }

        if (contractScripture(num)) {
            lect = Regex("_.*", RegexOption.DOT_MATCHES_ALL).replaceFirst(lect, " ")
            lect += w.v("Lectio3")
        }

        if (lect.isEmpty() && communeMap.containsKey("Lectio$num")) {
            val c = communeMap
            lect = c.v("Lectio$num")
            if (contractScripture(num)) lect += c.v("Lectio3")
        }

        if (communeMap.v("Rule").hasCs("Special Lectio $num")) {
            lect = setupstring(LATIN, subdirname("Commune") + "C10.txt").v(getC10readingname())
        }

        // Lectio ultima (under 1960 only when the last lesson has been diverged to Lectio 4)
        if ((ltype1960 == LT1960_SANCTORAL || rank < 2) && winner.has("Sancti") && num == 4) {
            val lectOctave = lect
            w = wmap.toMutableMap()
            var l9winnerflag = false
            if (w.v("Rank").has("Simplex") && w.containsKey("Lectio94")) {
                lect = w.v("Lectio94")
                l9winnerflag = true
            } else if (w.containsKey("Lectio93")) {
                lect = w.v("Lectio93")
                l9winnerflag = true
            }
            var j0 = if (homilyflag != 0) 1 else if (num == 12) 9 else 7
            if (temporaLessonLast(homilyflag, j0)) {
                w = cmap.toMutableMap()
                var lectCommem = w.v("Lectio$j0")
                if (w.containsKey("Responsory12C")) {
                    wmap["Responsory$num"] = w.v("Responsory12C").ifEmpty { w.v("Responsory$j0") }
                } else if (lectCommem.isEmpty()) {
                    j0 = 1
                    lectCommem = w.v("Lectio1")
                }
                if (lectCommem.isNotEmpty()) {
                    val comm = perlSplit(comments["Lectio"], "\n")
                    val cm = if (cmap.v("Rank").hasCs("Feria")) comm.getOrElse(0) { "" }
                    else if (commemoratio.hasCs("01-05\\.")) comm.getOrElse(3) { "" } else comm.getOrElse(1) { "" }
                    lect = setfont("red", cm) + "\n$lectCommem"
                    l9winnerflag = true
                }
            }

            if (transfervigil.isNotEmpty()) {
                var tv = transfervigil
                if (!latinFileExists(tv)) tv = tv.replaceFirst("v.txt", ".txt")
                val tro = setupstring(LATIN, tv)
                if (tro.containsKey("Lectio Vigilia")) lect = tro.v("Lectio Vigilia")
            } else if (homilyflag == 9) {
                if (cmap.containsKey("Lectio1")) {
                    val trorank = cmap.v("Rank").replaceFirst(Regex(";;.*"), "")
                    lect = "!" + translate("Commemoratio") + ": $trorank\n" + cmap.v("Lectio1")
                }
            }

            if (!l9winnerflag &&
                ((commemoratio.has("sancti") && cmap.v("Rank").has("[SB]\\. ")) || cmap.v("Rank").has("infra octavam") ||
                    commemoentries.getOrElse(1) { "" }.has("sancti")) &&
                (!winner.has("tempora") || perlNum(wmap.v("Rank")) < 5)
            ) {
                w = cmap.toMutableMap()
                var lectCommem = w.v("Lectio94")
                if (lectCommem.isEmpty() && !cmap.v("Rank").has("infra octav")) {
                    lectCommem = ""
                    var ji = 4
                    while (ji < 7) {
                        val w1 = w.v("Lectio$ji")
                        if (w1.isEmpty() || (ji > 4 && w1.contains("!"))) break
                        Regex("(.*?)_", RegexOption.DOT_MATCHES_ALL).find(lectCommem)?.let { lectCommem = it.groupValues[1] }
                        lectCommem += w1
                        ji++
                    }
                }
                if (lectCommem.isEmpty()) lectCommem = w.v("Lectio93")
                if (lectCommem.isEmpty() && (cmap.v("Rank").has("infra octav") || commemoratio.has("tempora"))) {
                    val commemo1 = commemoentries.getOrElse(1) { "" }
                    if (commemo1.isNotEmpty()) {
                        w = setupstring(LATIN, "$commemo1.txt").toMutableMap()
                        lectCommem = w.v("Lectio94").ifEmpty { (w.v("Lectio4") + w.v("Lectio5") + w.v("Lectio6")).ifEmpty { w.v("Lectio93") } }
                    }
                }
                if (lectCommem.isNotEmpty()) {
                    lect = if (!lectCommem.startsWith("!")) {
                        if (w.containsKey("Rank")) {
                            "!" + translate("Commemoratio") + ": " + w.v("Rank").split(";;")[0] + "\n" + lectCommem
                        } else {
                            setfont("red", perlSplit(comments["Lectio"], "\n").getOrElse(2) { "" }) + "\n$lectCommem"
                        }
                    } else {
                        lectCommem
                    }
                }
            }
            if (wmap.v("Rank").has("Octav.*(Epiphan|Corp)") && !lect.has("!.*Vigil")) lect = lectOctave
            if (w.containsKey("Lectio Vigilia")) lect = w.v("Lectio Vigilia")
        }

        if (ltype1960 == LT1960_SANCTORAL && num == 4) {
            if (wmap.containsKey("Lectio94")) {
                w = wmap.toMutableMap()
                lect = w.v("Lectio94")
            } else {
                // Contracted legend for the commemoration
                var i = 5
                while (i < 7) {
                    val w1 = w.v("Lectio$i")
                    if (w1.isEmpty() || w1.startsWith("!")) break
                    lect += w1
                    i++
                }
            }
        }
        if ((ltype1960 != LT1960_DEFAULT || (winner.has("Sancti") && rank < 2)) && num > 2) num = 3

        lect = lect.replaceFirst("¶", "")
        lect = lect.replace(Regex("&teDeum\\n*"), "")
        if (!(rule.has("Limit.*?Benedictio") || wmap.containsKey("In Finem Lectio"))) {
            lect = Regex("~?\\s*$").replaceFirst(lect, Regex.escapeReplacement("\n\$Tu autem"))
        }

        var resp = ""
        if (!tedeumRequired(num)) {
            var na = num
            if (winner.has("tempora") && dayofweek == 0 && dayname[0].has("(Adv|Quad)") && na == 3) na = 9
            if (contractScripture(num, true)) na = 3
            if (w.containsKey("Responsory$na 1960")) {
                resp = w.v("Responsory$na 1960")
            } else if (rule.has("Responsory Feria") || (rule.has("scriptura1960") && !wmap.containsKey("Responsory$na"))) {
                if (smap.containsKey("Responsory$na")) {
                    resp = smap.v("Responsory$na")
                } else {
                    val m = Regex("\\n_(.*?)", RegexOption.DOT_MATCHES_ALL).find(smap.v("Lectio$na"))
                    resp = if (m != null) "_" + m.groupValues[1] else ""
                }
                if (resp.isEmpty() && smap.containsKey("Responsory$na 1960")) resp = smap.v("Responsory$na 1960")
            } else if (!wmap.containsKey("Responsory$na") || !winner.has("Sancti|Commune")) {
                if (w.containsKey("Responsory$na")) {
                    resp = w.v("Responsory$na")
                } else if (communeMap.containsKey("Responsory$na")) {
                    resp = communeMap.v("Responsory$na")
                }
            }
            if (resp.isEmpty()) {
                if (winner.hasCs("C9") && na == 9) na = 91
                if (wmap.containsKey("Responsory$na")) {
                    w = wmap.toMutableMap()
                    resp = w.v("Responsory$na")
                } else if (communeMap.containsKey("Responsory$na")) {
                    w = communeMap.toMutableMap()
                    resp = w.v("Responsory$na")
                }
            }
            if (alleluiaRequired()) resp = matinsLectioResponsoryAlleluia(resp)
            resp = responsoryGloria(resp, num)
        }
        return formatLectio(num, lect, resp)
    }

    private fun formatLectio(num: Int, wIn: String, r: String): String {
        var w = wIn
        if (r.isNotEmpty()) w = Regex("\\s*$").replaceFirst(w, Regex.escapeReplacement("\n_\n$r"))
        w = w.replaceFirst(Regex("^_"), "")
        if (!Regex("^!", RegexOption.MULTILINE).containsMatchIn(w)) {
            w = Regex("^(?=\\p{L})").replaceFirst(w, "v. ")
        } else if (!Regex("^\\d", RegexOption.MULTILINE).containsMatchIn(w)) {
            w = Regex("^!.*?\\n(?=\\p{L})", RegexOption.MULTILINE).replace(w) { Regex.escapeReplacement(it.value + "v. ") }
        }
        var item = translate("Lectio")
        if (!item.contains("%s")) item += " %s"
        if (!rule.has("Lectio brevis sine absolutio")) {
            w = (if (!rule.has("Limit.*?Benedictio")) "_\n" else "") + setfont("large", item.replace("%s", num.toString())) + "\n$w"
        }
        val sb = StringBuilder()
        for (p in perlSplitRegex(w, Regex("\n+"))) {
            val m = Regex("^([0-9]+)\\s+(.*)", RegexOption.DOT_MATCHES_ALL).find(p)
            if (m != null) {
                var rest = m.groupValues[2]
                if (rest.isNotEmpty() && rest[0] != '\n') rest = rest.substring(0, firstCodePointLength(rest)).uppercase() + rest.substring(firstCodePointLength(rest))
                sb.append("\n").append(setfont("small", m.groupValues[1])).append(" ").append(rest)
            } else {
                sb.append("\n").append(p)
            }
        }
        w = replaceNdot(sb.toString())
        if (tedeumRequired(num)) w += "\n_\n&teDeum\n"
        return w
    }

    private fun tedeumRequired(num: Int): Boolean =
        ((num == 9 && rule.has("9 lectiones")) ||
            (num == 3 && (!rule.has("9 lectiones") || duplex == 1 || gettype1960() != LT1960_DEFAULT))) &&
            !rule.hasCs("no Te Deum") &&
            !commune.hasCs("C9") &&
            !winner.hasCs("^Tempora.*(?:Adv|Quad)") &&
            ((dayofweek == 0 && !dayname[1].hasCs("(Vigilia)")) ||
                (winner.has("Sancti|Commune") && !dayname[1].hasCs("(Vigilia)")) ||
                rule.has("Feria Te Deum") ||
                winner.hasCs("Pasc|Nat|C10") ||
                (winner.hasCs("^Tempora") && rank > 5 && dayofweek != 0))

    private fun gettype1960(): Int {
        var type = LT1960_DEFAULT
        if (!votive.has("(C9|Defunctorum)")) {
            type = when {
                dayname[1].has("post Nativitatem") -> LT1960_OCTAVEII
                rank < 2 || dayname[1].has("(feria|vigilia|die)") -> LT1960_FERIAL
                dayname[1].has("dominica.*?semiduplex") || winner.has("Pasc1-0") -> LT1960_SUNDAY
                rank < 5 -> LT1960_SANCTORAL
                else -> LT1960_DEFAULT
            }
        }
        if (rule.has("9 lectiones 1960|12 lectiones")) type = LT1960_DEFAULT
        return type
    }

    private fun responsoryGloria(wIn: String, num: Int): String {
        var w = wIn.replace(Regex("&Gloria1?"), "&Gloria1")
        if ((num == 1 && winner.has("(?:Adv1|Pasc0)-0")) || rule.has("requiem Gloria")) return w
        val rpn = if (rule.hasCs("12 lectio")) 4 else 3
        if (num % rpn == 0 || (num % rpn == rpn - 1 && tedeumRequired(num + 1))) {
            if (!w.has("&Gloria")) {
                w = w.replace(Regex("[\\s_]*$"), "")
                w = subFirst(Regex("(R\\..*?)$"), w) { it.groupValues[1] + "\n&Gloria1\n" + it.groupValues[1] }
            }
        } else {
            w = Regex(".&Gloria.*", RegexOption.DOT_MATCHES_ALL).replaceFirst(w, "")
        }
        return w
    }

    private fun antMatutinumPaschal(psalmiIn: List<String>, proper: Int): MutableList<String> {
        var psalmi = psalmiIn.toMutableList()
        if (dayofweek != 0 || dayname[0].has("Pasc6")) {
            if (proper == 0 || winner.hasCs("/C10")) {
                psalmi = psalmi.map { Regex(".*?(?=;;)").replaceFirst(it, "") }.toMutableList()
                psalmi.setAt(0, alleluiaAnt() + psalmi.getOrElse(0) { "" })
                if (dayofweek != 0 && rule.has("9 lectio") && rank > 3 && rank >= 2) {
                    psalmi.setAt(5, alleluiaAnt() + psalmi.getOrElse(5) { "" })
                    psalmi.setAt(10, alleluiaAnt() + psalmi.getOrElse(10) { "" })
                }
            } else if (!winner.has("tempora")) {
                for (i in 0..3) {
                    for (k in listOf(i * 5 + 1, i * 5 + 2)) {
                        if (k < psalmi.size) psalmi[k] = Regex(".*;;").replaceFirst(psalmi[k], ";;")
                    }
                }
            }
        } else if (dayname[0].has("Pasc[1-5]") && dayname[1].hasCs("Dominica")) {
            val a = perlSplit(setupstring(LATIN, "Psalterium/Psalmi/Psalmi matutinum.txt")["Pasch0"], "\n")
            for (i in psalmi.indices) psalmi[i] = Regex(".*;;").replaceFirst(psalmi[i], Regex.escapeReplacement(a.getOrElse(i) { "" }))
            for (i in 1 until psalmi.size) psalmi[i] = Regex(".*;;").replaceFirst(psalmi[i], ";;")
        }
        return psalmi
    }

    private fun resolveTempNat(wIn: MutableMap<String, String>, num: Int): MutableMap<String, String> {
        val w = wIn.toMutableMap()
        val temp: MutableMap<String, String>
        if (month == 12 && day < 29) {
            temp = officestring(LATIN, subdirname("Sancti") + "12-25.txt").toMutableMap()
        } else {
            var tfile = subdirname("Tempora") + "Nat" + day.toString().padStart(2, '0') + ".txt"
            val t = directorium.get("tempora", version, tfile)
            if (t.isNotEmpty()) tfile = t
            temp = officestring(LATIN, tfile).toMutableMap()
        }
        if (contractScripture(2)) temp["Lectio2"] = temp.v("Lectio2") + temp.v("Lectio3")
        w["Lectio$num"] = temp.v("Lectio$num")
        w["Responsory$num"] = temp.v("Responsory$num")
        return w
    }

    private fun initiarule(): String {
        val key = month.toString().padStart(2, '0') + "-" + day.toString().padStart(2, '0')
        return directorium.get("stransfer", version, key, year).replaceFirst(Regex("(XX-XX)?;;.*$"), "")
    }

    private fun resolveitable(wIn: MutableMap<String, String>, fileIn: String): MutableMap<String, String> {
        var w = wIn.toMutableMap()
        var file = fileIn
        val wRule = if (winner.hasCs("Tempora")) tempora.v("Rule") else saint.v("Rule")
        if (file.endsWith("~H")) {
            file = file.removeSuffix("~H")
            val files = perlSplit(file, "~")
            val winit = setupstring(LATIN, subdirname("Tempora") + "${files.getOrElse(0) { "" }}.txt")
            for (i in 1..3) w["Responsory$i"] = winit.v("Responsory$i")
            return w
        }
        file = file.replaceFirst(Regex("~[ABR]$"), "")
        val files = perlSplit(file, "~").toMutableList()
        val lim = when {
            wRule.hasCs("12 lect") -> 4
            wRule.hasCs("9 lect") || winner.has("tempora") -> 3
            !wRule.hasCs("1 et 2 lect") -> 2
            else -> 1
        }
        var start = 1
        var i = 1
        var winit: Map<String, String> = emptyMap()
        while (files.isNotEmpty() && i <= lim) {
            winit = setupstring(LATIN, subdirname("Tempora") + "${files.removeAt(0)}.txt")
            w = tferifile(w, winit, start, 1)
            i++
            start++
        }
        i = 2
        while (start <= lim) {
            w = tferifile(w, winit, start, i)
            i++
            start++
        }
        return w
    }

    private fun tferifile(wIn: MutableMap<String, String>, winit: Map<String, String>, start: Int, i: Int): MutableMap<String, String> {
        val w = wIn.toMutableMap()
        w["Lectio$start"] = winit.v("Lectio$i")
        if (winit.containsKey("Responsory$i") &&
            (winit.v("Rule").has("Initia cum Responsory") || winit.v("Scriptura Rule").has("Initia cum Responsory") ||
                winit.v("Rank").has("^Dominica") || winit.v("Scriptura").has("^Dominica"))
        ) {
            w["Responsory$start"] = winit.v("Responsory$i")
        } else if (!w.containsKey("Responsory$start")) {
            w["Responsory$start"] = smap.v("Responsory$i")
        }
        return w
    }

    private fun stJamesRule(wIn: MutableMap<String, String>, num: Int, sIn: String): MutableMap<String, String> {
        val w = wIn.toMutableMap()
        var w1: Map<String, String> = emptyMap()
        if (wmap.v("Rank").has("Dominica") && prevdayl1(sIn)) {
            w1 = setupstring(LATIN, subdirname("Tempora") + "${dayname[0]}-1.txt")
        }
        if (wmap.v("Rank").hasCs("Jacobi|Joannis") && smap.v("Lectio1").has("!.*?($sIn) ")) {
            w1 = smap
        }
        if (!w1.containsKey("Lectio$num")) return w
        w["Lectio$num"] = w1.v("Lectio$num")
        return w
    }

    private fun prevdayl1(sIn: String): Boolean {
        val monthtab = intArrayOf(31, if (DoDate.leapYear(year)) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        val s0 = perlSplit(sIn, ",").getOrElse(0) { "" }
        var d = day - 1
        var m = month
        if (d == 0) {
            m--
            d = monthtab[(m - 1).mod(12)]
        }
        val kd = m.toString().padStart(2, '0') + "-" + d.toString().padStart(2, '0')
        val l = setupstring(LATIN, subdirname("Sancti") + "$kd.txt").v("Lectio1")
        return rx("!.*?$s0 1:").containsMatchIn(l)
    }

    private fun contractScripture(num: Int, respFlag: Boolean = false): Boolean {
        if (num != 2 || votive.has("(C9|Defunctorum)")) return false
        if (commune.has("C10")) return true
        return (ltype1960 == LT1960_SANCTORAL || ltype1960 == LT1960_SUNDAY) &&
            (!rule.has("scriptura1960") || respFlag) &&
            (!dayname[1].has("feria") || commemoratio.isNotEmpty())
    }

    private fun getantmatutinum(): Pair<String, Int> {
        val (wprop, cprop) = getproprium("Ant Matutinum", false)
        if (wprop.isEmpty()) return "" to 0
        var w = wprop
        val wp = perlSplit(wprop, "\n").toMutableList()
        if (wp.size < 15) {
            var ppN = 3
            val out = mutableListOf<String>()
            for (noc in 1..3) {
                if (wp.size < ppN) ppN = wp.size
                repeat(ppN) { out += wp.removeAt(0) }
                out += perlSplit(getproprium("Nocturn $noc Versum", true).first, "\n")
            }
            w = out.joinToString("\n")
        }
        return w to cprop
    }
    private fun regula(): String = ""

    // ---- Prime (specials/specprima.pl) -------------------------------------------------------------------

    private fun lectioBrevisPrima(): Pair<String, Int> {
        val brevisFile = setupstring(LATIN, "Psalterium/Special/Prima Special.txt")
        val name = gettempora("Lectio brevis Prima")
        var brevis = brevisFile.v(name)
        val comment = if (name.has("per annum")) 5 else 1
        brevis = "\$benedictio Prima\n$brevis"
        brevis += "\n\$Tu autem"
        return brevis to comment
    }

    private fun capitulumPrima(withresponsory: Boolean): String {
        val brevis = setupstring(LATIN, "Psalterium/Special/Prima Special.txt")
        val key = "Dominica"
        val capit = brevis.v(key) + "\n\$Deo gratias\n_\n"
        setcomment(label, "Source", 0)
        val resp = mutableListOf<String>()
        if (withresponsory) {
            resp += perlSplit(brevis["Responsory"], "\n")
            var primaresponsory = getPrimaResponsory()
            if (wmap.containsKey("Versum Prima")) primaresponsory = wmap.v("Versum Prima")
            if (primaresponsory.isNotEmpty()) {
                while (resp.size < 3) resp += ""
                resp[2] = "V. $primaresponsory"
            }
            resp += "_"
        }
        resp += perlSplit(brevis["Versum"], "\n")
        return capit + postprocessShortResp(resp).joinToString("\n")
    }

    private fun getPrimaResponsory(): String {
        var key = gettempora("Prima responsory")
        val m = rx("Doxology=(Nat|Epi|Pasch|Asc|Corp|Heart)").find(rule) ?: rx("Doxology=(Nat|Epi|Pasch|Asc|Corp|Heart)").find(cmap.v("Rule"))
        if (m != null) key = m.groupValues[1]
        if (month == 12 && day > 8 && day < 16 && day != 12) key = "Adv"
        if (key.has("Corp|Heart") || (key.has("Nat") && wmap.v("Rank").has("Dominica.*Post Pente"))) key = ""
        if (key.isEmpty()) return ""
        return setupstring(LATIN, "Psalterium/Special/Prima Special.txt").v("Responsory $key")
    }

    private fun martyrologium(): String {
        var a = DoDate.week(day, month, year, tomorrow = true) + "-" + ((dayofweek + 1) % 7)
        if (month == 10 && dayofweek == 6 && day > 23 && day < 31) a = "10-DU"
        if (wmap.v("Rank").has("ex C9")) a = "Defuncti"
        val mobile = setupstring(LATIN, "Martyrologium/Mobile.txt").v(a)

        val (m, d) = DoDate.nextSday(month, day, year).split("-").map { it.toInt() }
        val mmdd = m.toString().padStart(2, '0') + "-" + d.toString().padStart(2, '0')
        val lines = martyrologiumElogia(mmdd).toMutableList()
        var output = ""
        if (lines.isNotEmpty()) {
            var ld = d
            if (m == 2 && d >= 24 && DoDate.leapYear(year)) ld = if (d == 29) 24 else d + 1
            val luna = luna(m, ld, if (m == 1 && d == 1) year + 1 else year)
            lines[0] = lines[0] + " $luna"
            output = lines.joinToString("\n") { if (it.length > 4 && !it.startsWith("/:")) "r. $it" else it } + "\n"
            output = output.replaceFirst(Regex("^r"), "v")
            if (Regex("\\S").containsMatchIn(mobile)) {
                val i = output.indexOf('_')
                if (i >= 0) output = output.substring(0, i) + "r. $mobile" + output.substring(i + 1)
            }
            output = output.replace("_\n", "")
        }
        return output + prayer("Conclmart")
    }

    /** martyrologium_elogia, for Latin: the title of the day and its elogia. */
    private fun martyrologiumElogia(mmdd: String): List<String> {
        val sm = setupstring(LATIN, "Martyrologium/$mmdd.txt", Resolve.NONE)
        if (!sm.containsKey("Martyrologium")) return emptyList()
        val index = sm.v("Martyrologium").split("\n").filter { Regex("\\S").containsMatchIn(it) }.toMutableList()
        val lines = elogiaHeading(sm, mmdd, index)
        val entries = mutableListOf<String>()
        for (line in index) {
            if (!line.startsWith("@")) {
                entries += elogiaLines(line)
                continue
            }
            val text = elogiaEntry(sm, mmdd, line, false)
            if (text != null && Regex("^\\s*@\\S+\\s*$").matches(text)) continue
            entries += elogiaLines(text)
        }
        if (entries.isEmpty()) return lines
        if (lines.isEmpty()) return entries
        val sep = if (sm.containsKey("Separatio")) sm.v("Separatio").replace(Regex("\n+$"), "") else "_"
        return lines + (if (sep.isNotEmpty()) listOf(sep) else emptyList()) + entries
    }

    private fun elogiaHeading(sm: Map<String, String>, mmdd: String, index: MutableList<String>): List<String> {
        val title = perlSplit(sm["Titulus"], "\n")
        val out = mutableListOf<String>()
        var at = 0
        fun said(i: Int): List<String> {
            val l = index[i]
            return if (l.startsWith("@")) elogiaLines(elogiaEntry(sm, mmdd, l, false)) else elogiaLines(l)
        }
        for (line in title) {
            if (!line.startsWith("@")) {
                out += elogiaLines(line)
                continue
            }
            val want = line.replace(Regex("\\s+$"), "")
            val where = (at until index.size).firstOrNull { index[it].replace(Regex("\\s+$"), "") == want } ?: continue
            if ((at until where).any { said(it).isNotEmpty() }) break
            out += said(where)
            at = where + 1
        }
        repeat(at) { index.removeAt(0) }
        return out
    }

    private fun elogiaEntry(sm: Map<String, String>, mmdd: String, line: String, seen: Boolean): String? {
        val day: String
        val text: String?
        val m1 = Regex("^@(Martyrologium/(\\d\\d-\\d\\d)):(.+)$").find(line)
        val m2 = Regex("^@:(.+)$").find(line)
        if (m1 != null) {
            val other = setupstring(LATIN, m1.groupValues[1] + ".txt", Resolve.NONE)
            day = m1.groupValues[2]
            text = other[m1.groupValues[3]]
        } else if (m2 != null) {
            day = mmdd
            text = sm[m2.groupValues[1]]
        } else {
            return null
        }
        if (text != null && !seen) {
            Regex("^\\s*(@Martyrologium/(\\d\\d-\\d\\d):\\S+)\\s*$").find(text)?.let { m ->
                if (m.groupValues[2] != day) return elogiaEntry(sm, mmdd, m.groupValues[1], true)
            }
        }
        return text
    }

    private fun elogiaLines(text: String?): List<String> {
        if (text == null || !Regex("\\S").containsMatchIn(text)) return emptyList()
        return text.replace(Regex("\n+$"), "").split("\n").map { it.removePrefix("=") }
    }

    private fun lunaTable(yday: Int, letter: Char): Int {
        val letters = "abcdefghiklmnpqrstuABCDERFGHMNP"
        val pos = letters.indexOf(letter) + 1
        val m = if (yday < 36) 30 else if ((((yday - 35) % 59).takeIf { it != 0 } ?: 59) < 29) 29 else 30
        var i = if (yday % 59 < 36) pos else pos - 1
        if (yday % 59 < 36) {
            if (pos > 25) i -= 1
            if (pos == 25 && yday % 59 == 35) i += 1
        } else {
            if (pos > 25) i -= 2
        }
        if (yday > 58) {
            if (pos > 25 && yday % 59 < 5) i -= 1
            if (pos == 26 && yday % 59 == 5) i -= 1
        }
        return (i - 1 + (yday % 59)).mod(m) + 1
    }

    private fun lunaDay(month: Int, day: Int, year: Int): Int {
        val letters4aurea = when {
            year < 1700 -> "amDdqGgtNkBbnEerHhu"
            year < 1900 -> "PlCcpFfsMiAamDdqGgt"
            year < 2200 -> "NkBbnEerHhuPlCcpRfs"
            year < 2300 -> "MiAamDdqGgtNkBbnEer"
            else -> (1..19).map { epactLetter(year, it) }.joinToString("")
        }
        val aurNum = year % 19 + 1
        val letter = letters4aurea[aurNum - 1]
        var yday = DoDate.dateToYdays(day, month, year)
        if (DoDate.leapYear(year) && (month > 2 || (month == 2 && day > 24))) yday -= 1
        var luna = lunaTable(yday, letter)
        if (aurNum == 1 && month == 1 && letter != 'P' && day + lunaTable(1, letter) < 32) luna -= 1
        return luna
    }

    private fun epactLetter(year: Int, g: Int): Char {
        val c = year / 100 + 1
        val epact = (11 * (g - 1) - (3 * c / 4) + ((8 * c + 5) / 25) + 8).mod(30)
        if (epact == 25 && g > 11) return 'R'
        return ("Pabcdefghiklmnpqrstu" + "ABCDEFGHMN")[epact]
    }

    private fun luna(month: Int, day: Int, year: Int): String {
        val lday = lunaDay(month, day, year)
        val ordinals = listOf(
            "prima", "secúnda", "tértia", "quarta", "quinta", "sexta", "séptima", "octáva", "nona", "décima",
            "undécima", "duodécima", "tértia décima", "quarta décima", "quinta décima", "sexta décima", "décima séptima",
            "duodevicésima", "undevicésima", "vicésima", "vicésima prima", "vicésima secúnda", "vicésima tértia",
            "vicésima quarta", "vicésima quinta", "vicésima sexta", "vicésima séptima", "vicésima octáva", "vicésima nona",
            "tricésima",
        )
        return "Luna ${ordinals.getOrElse(lday - 1) { "" }}. Anno Dómini $year\n"
    }

    // ---- Printing (webdia.pl print_content, setcell; horas.pl resolve_refs) -----------------------------

    private fun setfont(style: String, text: String): String = "<font class='$style'>$text</font>"

    private fun printContent(script: List<String>): List<String> {
        val cells = mutableListOf<String>()
        var ind = 0
        while (ind < script.size) {
            val sb = StringBuilder()
            while (ind < script.size) {
                val line = chompd(script[ind])
                ind++
                if (line.isNotEmpty() && !Regex("^\\s+$").matches(line)) {
                    sb.append(line).append("\n")
                    continue
                }
                if (sb.isEmpty()) continue
                break
            }
            val text = sb.toString()
            setcell(text)?.let { cells += it }
        }
        return cells
    }

    private fun setcell(textIn: String): String? {
        if (textIn.isEmpty() || Regex("^[_\\s]+$").matches(textIn)) return null
        var text = resolveRefs(textIn)
        if (text.isEmpty()) return null
        val topnext = perlSplit(text, "<br/>").size > 2
        val paschal = dayname[0].has("Pasc")
        text = if (paschal) Regex("\\(($alleluiaRegexp.*?)\\)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).replace(text, " $1 ")
        else Regex("\\($alleluiaRegexp.*?\\)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).replace(text, "")
        if (dayname[0].has("Quadp|Quad[1-5]|Quad6-[0-5]") && !septuagesimaVesp()) {
            text = Regex("[,.]?\\s*$alleluiaRegexp", RegexOption.IGNORE_CASE).replace(text, "")
        }
        text = Regex("<br/>\\s*<br/>", RegexOption.IGNORE_CASE).replace(text, "<br/>")
        text = spellVar(text)
        text = Regex("wait[0-9]+", RegexOption.IGNORE_CASE).replace(text, "")
        text = text.replace("_", " ")
        text = Regex("\\{:.*?:\\}", RegexOption.DOT_MATCHES_ALL).replace(text, "")
        text = text.replace("`", "")
        text = Regex("\\s([»!?;:])").replace(text, " $1")
        text = Regex("«\\s").replace(text, "« ")
        text = text.replace("§", "†")
        // activate_links (webdia.pl): %Laudes% links to another hour; the app shows only the link's text.
        if (hora.has("Matutinum|Vespera|Laudes")) text = Regex("%(.*?)%").replaceFirst(text, "$1")
        return if (topnext) "\n$text" else text
    }

    private fun spellVar(t: String): String {
        val parts = Regex("(<[^<>]*>)").split(t)
        val tags = Regex("(<[^<>]*>)").findAll(t).map { it.value }.toList()
        val sb = StringBuilder()
        for ((i, p0) in parts.withIndex()) {
            var p = p0.replace('J', 'I').replace('j', 'i')
            p = p.replace("H-Iesu", "H-Jesu").replace("er eúmdem", "er eúndem")
            sb.append(p)
            if (i < tags.size) sb.append(tags[i])
        }
        return sb.toString()
    }

    private fun resolveRefs(tIn: String): String {
        val t = perlSplit(tIn, "\n").toMutableList()
        if (t.isEmpty()) return ""
        if (omitRegexp.containsMatchIn(t[0])) {
            t[0] = Regex("^\\s*#").replaceFirst(t[0], "!!!")
        } else {
            val m = Regex("^\\s*(#.*)(\\{.*\\})?\\s*$").find(t[0])
            if (m != null) t[0] = "!!" + translate(m.groupValues[1]).substring(1) + m.groupValues[2]
        }
        val resolved = mutableListOf<String>()
        var merged = ""
        for (it in t.indices) {
            var line = adjustRefs(t[it])
            line = line.replace(Regex("\\s+$"), "").replace(Regex("^\\s+"), "")
            val mergeWithNext = line.endsWith("~")
            if (mergeWithNext) line = line.dropLast(1)

            if (Regex("^[#$&]").containsMatchIn(line)) {
                line = line.replace(".", "")
                if (line.contains("psalm") && it > 0 && Regex("^\\s*Ant\\. ", RegexOption.IGNORE_CASE).containsMatchIn(t[it - 1])) {
                    line = expand(line, t[it - 1])
                    if (line.contains('‡') && resolved.isNotEmpty()) resolved[resolved.size - 1] = resolved.last() + " " + setfont("small", "‡")
                } else {
                    line = expand(line, null)
                }
                line = resolveRefs(line)
            }
            if (line.startsWith("Ant.")) line = Regex("([\\p{L}\\p{M}\\p{N}_])$").replaceFirst(line, "$1.")
            Regex("^(R\\.br\\.|R\\.|V\\.|Ant\\.|Benedictio\\.|Absolutio\\.|Responsorium\\.)(.*)", RegexOption.DOT_MATCHES_ALL).find(line)?.let { m ->
                var h = setvrbar(m.groupValues[1])
                h = Regex("(Benedictio|Absolutio)").replace(h) { translate(it.value) }
                line = setfont("red", h) + m.groupValues[2]
            }
            line = setcross(line)
            if (line.startsWith("!!!")) {
                line = setfont("smallblack", line.substring(3))
            } else if (line.startsWith("!!")) {
                var l = line.substring(2)
                var suffix = ""
                Regex("(\\{[^:].*?\\})").find(l)?.let { m -> suffix = setfont("smallblack", m.value); l = l.removeRange(m.range) }
                line = setfont("large", l) + " $suffix\n"
            } else if (line.startsWith("!")) {
                var l = line.substring(1)
                var suffix = ""
                Regex("(\\s*\\{[^:].*?\\})").find(l)?.let { m -> suffix = setfont("smallblack", m.value); l = l.removeRange(m.range) }
                Regex("(\\s*\\[[^:].*?\\])").find(l)?.let { m -> suffix = setfont("smallblack", m.value); l = l.removeRange(m.range) }
                line = setfont("red", l) + suffix
            } else {
                val r = Regex("^r\\.\\s*(.\\.?)(.*)", RegexOption.DOT_MATCHES_ALL).find(line)
                if (r != null) {
                    line = setfont("large", r.groupValues[1]) + r.groupValues[2]
                } else {
                    val v = Regex("^v\\.\\s*(.*)", RegexOption.DOT_MATCHES_ALL).find(line) ?: Regex("\\{:.*?:\\}\\s*v\\.\\s*(.*)", RegexOption.DOT_MATCHES_ALL).find(line)
                    if (v != null) {
                        val l = v.groupValues[1]
                        line = if (l.isEmpty()) setfont("initiale", "") else setfont("initiale", l.substring(0, firstCodePointLength(l))) + l.substring(firstCodePointLength(l))
                    }
                }
            }
            if (Regex("/:.*«.*».*:/").containsMatchIn(line)) line = Regex("«\\s?(.*?)\\s?»").replace(line) { "<span class='nigra'>${it.groupValues[1]}</span>" }
            line = Regex("/:(.*?):/").replace(line) { setfont("small", it.groupValues[1]) }
            line = Regex("\\[([æaeiou]m?)\\]").replace(line) { setfont("italic", it.groupValues[1]) }
            if (mergeWithNext) {
                merged += "$line "
            } else {
                resolved += merged + line
                merged = ""
            }
        }
        resolved += ""
        var block = resolved.joinToString("<br/>\n")
        block = Regex("<br/>\\s*<br/>", RegexOption.IGNORE_CASE).replace(block, "<br/>")
        block = Regex("</P>\\s*<br/>", RegexOption.IGNORE_CASE).replace(block, "</P>")
        return block
    }

    private fun setvrbar(l: String): String = l.replaceFirst(Regex("^V\\."), "℣.").replaceFirst(Regex("^R\\."), "℟.")

    private fun setcross(l: String): String = Regex(" (\\+{1,3}) ").replace(l) { m ->
        " " + setfont("cross", when (m.groupValues[1]) { "+++" -> "✙︎"; "++" -> "+"; else -> "✠" }) + " "
    }

    private fun adjustRefs(name: String): String {
        if (name.contains("&Gloria") && rule.has("Requiem gloria")) return "\$Requiem"
        if ((name.has("&Gloria$") && triduumGloriaOmitted()) ||
            (name.has("&Gloria[12]") && dayname[0].has("(Quad[56])")) && !winner.has("Sancti") && !rule.has("Gloria responsory")
        ) return setfont("small", translate("Gloria omittitur"))
        if ((name.has("&Dominus_vobiscum1") && preces("Dominicales et Feriales")) || name.has("&Dominus_vobiscum2")) {
            return perlSplit(prayer("Dominus"), "\n").getOrElse(4) { "" }
        }
        return name
    }

    private fun parseScriptArguments(list: String?): List<String> {
        if (list == null) return emptyList()
        val parts = Regex(",(?=(?:[^']|'[^']*')*$)").split(list)
        var last1: String? = null
        var last2: String? = null
        return parts.map { p ->
            val m = Regex("'(.*)'|(-?\\d+)").find(p)
            if (m != null) { last1 = m.groups[1]?.value; last2 = m.groups[2]?.value }
            val one = last1
            if (!one.isNullOrEmpty() && one != "0") one else (last2 ?: "")
        }
    }

    private fun expand(lineIn: String, antlineIn: String?): String {
        var line = lineIn.trim()
        val sm = Regex("^([&$](?:rubrica |Preces )?)").find(line) ?: return line
        val sigil = sm.value
        line = line.substring(sigil.length)
        return when (sigil) {
            "&" -> {
                val fm = Regex("(.*?)(?:[(](.*)[)])?$").find(line)!!
                val fn = fm.groupValues[1]
                val args = parseScriptArguments(fm.groups[2]?.value).toMutableList()
                var antline = antlineIn
                if (antline != null) antline = Regex("^\\s*Ant\\. ", RegexOption.IGNORE_CASE).replaceFirst(antline, "")
                scriptFunction(fn, args, antline)
            }
            "\$rubrica " -> rubric(line)
            "\$Preces " -> prex("Preces $line")
            else -> prayer(line)
        }
    }

    // ---- Script functions (horasscripts.pl) ---------------------------------------------------------------

    private fun scriptFunction(fn: String, args: List<String>, antline: String?): String = when (fn) {
        "teDeum" -> "\n!Te Deum\n" + prayer("Te Deum")
        "Deus_in_adjutorium" -> prayer("Deus in adjutorium")
        "Alleluia" -> perlSplit(prayer("Alleluia"), "\n").let { if (dayname[0].has("Quad") && !septuagesimaVesp()) it.getOrElse(1) { "" } else it.getOrElse(0) { "" } }
        "Gloria" -> if (triduumGloriaOmitted()) "" else if (rule.has("Requiem gloria")) prayer("Requiem") else prayer("Gloria")
        "Gloria1" -> if (dayname[0].has("(Quad5|Quad6)") && !winner.has("Sancti") && !rule.has("Gloria responsory")) "" else prayer("Gloria1")
        "Gloria2" -> if (dayname[0].has("(Quad[56])")) "" else if (rule.has("Requiem gloria")) prayer("Requiem") else prayer("Gloria")
        "Dominus_vobiscum" -> dominusVobiscum()
        "Dominus_vobiscum1" -> {
            if (preces("Dominicales et Feriales") || litaniaflag) precesferialesScript = true
            dominusVobiscum()
        }
        "Dominus_vobiscum2" -> {
            precesferialesScript = true
            dominusVobiscum()
        }
        "mLitany" -> if (preces("Dominicales")) "" else "\$Kyrie\n\$pater secreto"
        "versiculum_ante_laudes" -> getantvers("Versum", 0)
        "Benedicamus_Domino" -> {
            val text = prayer("Benedicamus Domino")
            if (hora.has("(Laudes|Vespera)") && (dayname[0].has("Pasc0") || septuagesimaVesp())) {
                Regex("\\.\\s*\\n").replace(text) { ", " + prayer("Alleluia Duplex").lowercase() + "\n" }
            } else text
        }
        "psalm" -> psalm(args, antline)
        "lectio" -> lectio(args.getOrElse(0) { "0" }.toIntOrNull() ?: 0, args.getOrElse(2) { "" })
        "Divinum_auxilium" -> {
            val text = perlSplit(prayer("Divinum auxilium"), "\n").toMutableList()
            if (text.size >= 2) {
                text[text.size - 2] = "V. " + text[text.size - 2]
                text[text.size - 1] = "R. " + Regex(".*\\. ").replaceFirst(text[text.size - 1], "")
            }
            text.joinToString("\n")
        }
        "Domine_labia" -> prayer("Domine labia")
        "special" -> {
            val name = args.getOrElse(0) { "" }
            when {
                wmap.containsKey(name) -> chompd(wmap[name]) + "\n"
                name.startsWith("#") -> {
                    val saved = s.toList()
                    val r = specials(listOf(name), true).joinToString("\n")
                    s.clear(); s.addAll(saved)
                    r
                }
                else -> "$name is missing"
            }
        }
        else -> "Invalid script function $fn"
    }

    private fun dominusVobiscum(): String {
        val text = perlSplit(prayer("Dominus"), "\n")
        val r = if (!precesferialesScript) text.getOrElse(2) { "" } + "\n" + text.getOrElse(3) { "" } else text.getOrElse(4) { "" }
        precesferialesScript = false
        return r
    }

    private fun depunct(itemIn: String): String {
        var item = itemIn.replace(Regex("[.,:?!\"';*()]"), "")
        item = item.replace(Regex("[áÁ]"), "a").replace(Regex("[éÉ]"), "e").replace(Regex("[íí]"), "i")
        item = item.replace('J', 'I').replace('j', 'i')
        item = item.replace(Regex("[óöõÓÖÔ]"), "o").replace(Regex("[úüûÚÜÛ]"), "u").replace("æ", "ae").replace("œ", "oe")
        return item
    }

    private fun getantcross(psalmlineIn: String, antlineIn: String): String {
        val antline = depunct(antlineIn)
        val psalmline = psalmlineIn.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val antWords = antline.split(Regex("\\s+")).filter { it.isNotEmpty() }
        var pind = 0
        var aind = 0
        var out = ""
        while (aind < antWords.size && pind < psalmline.size) {
            var item1 = psalmline[pind]
            pind++
            item1 = depunct(item1)
            if (item1.isEmpty()) {
                out += " ${psalmline[pind - 1]}"
                continue
            }
            val item2 = antWords[aind]
            aind++
            if (item2.isEmpty()) { pind--; continue }
            if (!runCatching { rx(item2).containsMatchIn(item1) }.getOrDefault(false)) return psalmlineIn
            out += " ${psalmline[pind - 1]}"
        }
        if (aind < antWords.size && pind == psalmline.size) return psalmlineIn
        while (pind < psalmline.size && depunct(psalmline[pind]).isEmpty()) out += " " + psalmline[pind++]
        out += " /:‡:/"
        while (pind < psalmline.size) out += " " + psalmline[pind++]
        return out
    }

    private fun psalm(argsIn: List<String>, antline: String?): String {
        var psnum = argsIn.getOrElse(0) { "" }
        val rest = argsIn.drop(1)
        var v1 = 0
        var v2 = 1000
        var c1 = ""
        var c2 = ""
        var nogloria = false
        if (rest.size + 1 < 3) {
            if (rest.getOrNull(0) == "1") nogloria = true
        } else {
            Regex("^(\\d+)([a-z])?").find(rest[0])?.let { v1 = it.groupValues[1].toInt(); c1 = it.groupValues[2] }
            Regex("^(\\d+)([a-z])?").find(rest[1])?.let { v2 = it.groupValues[1].toInt(); c2 = it.groupValues[2] }
        }
        psnum = psnum.removePrefix("-")
        var lines = rawLines(LATIN, "Psalterium/Psalmorum/Psalm$psnum").toMutableList()
        if (lines.isEmpty()) return "Psalm$psnum not found"
        var title = translate("Psalmus") + " $psnum"
        if (v1 != 0) title += "($v1$c1-$v2$c2)"
        var source = ""
        val pn = psnum.toIntOrNull() ?: 0
        if (pn in 151..299) {
            val first = lines.removeAt(0)
            Regex("\\(?(?<title>.*?) \\* (?<source>.*?)\\)?\\s*$").find(first)?.let {
                title = it.groups["title"]!!.value
                source = it.groups["source"]!!.value
            }
            if (v1 != 0) source = Regex(":.*").replaceFirst(source, ":$v1-$v2")
        }
        if (v1 != 0) {
            lines = lines.filter { l ->
                val m = Regex("^(?:\\d+:)?(\\d+)([a-z])?").find(l) ?: return@filter false
                val v = m.groupValues[1].toInt()
                val c = m.groupValues[2]
                (v == v1 && (c1.isEmpty() || c >= c1)) || (v == v2 && (c2.isEmpty() || c <= c2)) || (v > v1 && v < v2)
            }.toMutableList()
        }
        if (!antline.isNullOrEmpty() && pn != 232 && lines.isNotEmpty()) {
            Regex("^(\\d+:\\d+[a-z]? )(.*)").find(lines[0])?.let { m ->
                lines[0] = m.groupValues[1] + getantcross(m.groupValues[2], antline)
            }
            if (lines[0].endsWith("/:‡:/")) {
                lines[0] = lines[0].removeSuffix("/:‡:/")
                if (lines.size > 1) lines[1] = Regex("^(\\d+:\\d+[a-z]? )").replaceFirst(lines[1], "$1/:‡:/ ")
            }
        }
        lines = lines.map { l0 ->
            var l = l0
            l = Regex("(\\d)[a-z]").replaceFirst(l, "$1")
            l = Regex("\\(\\d+[a-z]?\\)").replaceFirst(l, "")
            l = subFirst(Regex("^(?:\\d+:)?\\d+[a-z]?"), l) { "/:${it.value}:/" }
            l = subFirst(Regex("\\(\\d+[a-z]?\\)"), l) { "/:${it.value}:/" }
            l = Regex("(\\(.*?\\))").replace(l) { "/:${it.value}:/" }
            l = Regex("‡\\s+(.*?)\\*\\s*").replace(l) { "* " + it.groupValues[1] }
            l = Regex("†\\s*").replace(l, "")
            l
        }.toMutableList()
        if (pn == 234 && lines.isNotEmpty()) lines[0] = Regex("^(?=\\p{L})").replaceFirst(lines[0], "v. ")
        var output = "!$title"
        if (!(pn in 231..233)) output += " [" + (++psalmnum1) + "]"
        if (source.isNotEmpty()) output += "\n!$source"
        output += "\n" + lines.joinToString("\n") + "\n"
        if (pn != 210 && !nogloria) output += "&Gloria\n"
        if (pn == 94) output = output.replace("\$ant", "Ant. $antline")
        return output
    }
}
