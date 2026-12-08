// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.rubrics1962

/**
 * Reading of the data files of Divinum Officium for one day and hour (DivinumOfficium/SetupString.pl):
 * conditional sections and lines (`(sed rubrica 1960)`, `(deinde dicitur)`, …), `@file:section:substitutions`
 * inclusions and the whole-file inclusions of the preamble. The conditions depend on the state of the office
 * being said (date, hour, winner, …), which this class holds like the globals of the Perl code; a new instance
 * is made for every day, as one page of Divinum Officium is.
 *
 * The port follows the Perl code closely, to keep the results identical to those of Divinum Officium.
 */
internal open class SetupString(protected val data: DoData) {
    var version = VERSION_1960
    var day = 0
    var month = 0
    var year = 0
    var dayofweek = 0
    var hora = ""
    var missa = false
    var votive = "Hodie"
    var dioecesis = "Generale"
    var commune = ""
    var winner = ""
    var commemoratio = ""
    val dayname = mutableListOf("", "", "", "")
    /** The sections of the winner (%winner of the Perl code). */
    var winnerSections: Map<String, String> = emptyMap()
    var monthday = ""
    var error = ""

    private val parsed = mutableMapOf<String, Map<String, String>>()

    companion object {
        const val VERSION_1960 = "Rubrics 1960 - 1960"
        const val LATIN = "Latin"
        private const val PREAMBLE = "__preamble"

        private val regexCache = mutableMapOf<String, Regex>()

        /** A case-insensitive regex, as `=~ /…/i` in Perl. */
        fun rx(pattern: String): Regex = regexCache.getOrPut("i:$pattern") { Regex(pattern, RegexOption.IGNORE_CASE) }

        fun rxCs(pattern: String): Regex = regexCache.getOrPut("c:$pattern") { Regex(pattern) }

        private val stopwordWeights = mapOf("sed" to 1, "vero" to 1, "atque" to 2, "attamen" to 3, "si" to 0, "deinde" to 1)
        private val backscopedStopwords = setOf("sed", "vero", "atque", "attamen")
        private const val STOPWORDS = "sed|vero|atque|attamen|si|deinde"
        private const val SCOPE = "(?:\\bloco\\s+(?:hu[ij]us\\s+versus|horum\\s+versuum)\\b)?\\s*" +
            "(?:\\b(?:(?:dicitur|dicuntur)(?:\\s+semper)?|(?:hic\\s+versus\\s+)?omittitur|(?:hoc\\s+versus\\s+)?omittitur|" +
            "(?:hæc\\s+versus\\s+)?omittuntur|(?:hi\\s+versus\\s+)?omittuntur|(?:haec\\s+versus\\s+)?omittuntur)\\b)?"
        private const val CONDITIONAL = "\\(\\s*((?:$STOPWORDS)\\b)*(.*?)($SCOPE)?\\s*\\)"
        private val conditionalRegex = Regex(CONDITIONAL, RegexOption.IGNORE_CASE)
        private val conditionalLine = Regex("^\\s*$CONDITIONAL\\s*(.*)$", RegexOption.IGNORE_CASE)
        val inclusionRegex = Regex("^\\s*@([^\\n:]+)?(?::([^\\n:]+?))?[^\\S\\n\\r]*(?::(.*))?$\\n?", RegexOption.MULTILINE)
        private val blankLine = Regex("^\\s*_?\\s*$")

        private const val SCOPE_NULL = 0
        private const val SCOPE_LINE = 1
        private const val SCOPE_CHUNK = 2
        private const val SCOPE_NEST = 3

        /** A number of a rank line (`;;Duplex;;3`), 0 when missing, as Perl reads it. */
        fun num(s: String?): Double = s?.trim()?.let { Regex("^[+-]?(\\d+\\.?\\d*|\\.\\d+)").find(it)?.value?.toDoubleOrNull() } ?: 0.0

        /** Perl `split(/sep/, s)`: trailing empty fields are dropped. */
        fun perlSplit(s: String?, sep: String): List<String> {
            if (s.isNullOrEmpty()) return emptyList()
            return s.split(sep).dropLastWhile { it.isEmpty() }
        }
    }

    // ---- Conditions --------------------------------------------------------------------------------

    private fun subject(name: String): String? = when (name) {
        "rubricis", "rubrica", "communi" -> version
        "tempore" -> tempusId()
        "missa" -> "0"
        "die" -> daynameForCondition()
        "feria" -> (dayofweek + 1).toString()
        "commune" -> commune
        "votiva" -> votive
        "officio" -> dayname[1]
        "ad" -> if (missa) "missam" else hora
        "mense" -> month.toString()
        "anno" -> if (DoDate.leapYear(year)) "bissextili" else "communi"
        "dioecesis" -> dioecesis
        "tonus", "toni" -> ""
        else -> null
    }

    private val subjectNames = setOf("rubricis", "rubrica", "tempore", "missa", "communi", "die", "feria", "commune", "votiva", "officio", "ad", "mense", "anno", "dioecesis", "tonus", "toni")

    private fun predicate(name: String, value: String): Boolean = when (name.lowercase()) {
        "tridentina" -> rxCs("Trident").containsMatchIn(value)
        "monastica" -> rxCs("Monastic").containsMatchIn(value)
        "innovata", "innovatis" -> rx("2020 USA|NewCal").containsMatchIn(value)
        "paschali" -> rx("Paschæ|Ascensionis|Octava Pentecostes").containsMatchIn(value)
        "post septuagesimam" -> rx("Septua|Quadra|Passio").containsMatchIn(value)
        "prima", "longior" -> value == "1"
        "secunda", "brevior" -> value == "2"
        "tertia" -> value == "3"
        "summorum pontificum" -> rxCs("194[2-9]]|195[45]|196").containsMatchIn(value)
        "feriali" -> rx("feria|vigilia").containsMatchIn(value)
        "in solemnitatibus" -> rx("solemnis|resurrectionis").containsMatchIn(value)
        "in hieme" -> rx("hieme|Adventus|Nativitatis|Epiphani|gesimæ|Passionis").containsMatchIn(value)
        "in æstate" -> !rx("hieme|Adventus|Nativitatis|Epiphani|gesimæ|Passionis").containsMatchIn(value)
        else -> runCatching { rx(name).containsMatchIn(value) }.getOrDefault(false)
    }

    /** vero: evaluates a condition (`rubrica 1960 aut rubrica 1955`, `nisi tempore paschali`, …). */
    fun vero(conditionText: String): Boolean {
        val condition = conditionText.trim()
        if (condition.isEmpty()) return true
        alternatives@ for (alternative in condition.split(Regex("\\baut\\b")).dropLastWhile { it.isEmpty() }) {
            var negation = false
            for (part in splitKeepingSeparators(alternative, Regex("\\b(et|nisi)\\b"))) {
                if (Regex("nisi").containsMatchIn(part)) negation = true
                if (Regex("et|nisi").containsMatchIn(part)) continue
                val term = part.trim().replace(Regex("\\s+"), " ")
                var (subj, pred) = term.split(" ", limit = 2).let { it[0] to it.getOrNull(1) }
                if (pred.isNullOrEmpty()) {
                    pred = subj
                    subj = ""
                }
                if (subj.isNotEmpty() && subj.lowercase() !in subjectNames) {
                    pred = "$subj $pred"
                    subj = ""
                }
                if (subj.isEmpty()) subj = "tempore"
                val value = subject(subj.lowercase()) ?: continue@alternatives
                if (predicate(pred, value) == negation) continue@alternatives
            }
            return true
        }
        return false
    }

    /** Perl `split /(sep)/`: the fields and the captured separators, without trailing empty fields. */
    private fun splitKeepingSeparators(s: String, sep: Regex): List<String> {
        val out = mutableListOf<String>()
        var last = 0
        for (m in sep.findAll(s)) {
            out += s.substring(last, m.range.first)
            out += m.groupValues[1]
            last = m.range.last + 1
        }
        out += s.substring(last)
        while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
        return out
    }

    private class Parsed(val strength: Int, val result: Boolean, val backscope: Int, val forwardscope: Int)

    private fun parseConditional(stopwords: String, condition: String, scope: String): Parsed {
        val words = stopwords.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val strength = words.sumOf { stopwordWeights[it] ?: 0 }
        val result = vero(condition)
        val implicitBackscope = words.any { it in backscopedStopwords }
        val backscope = when {
            rx("versuum|omittuntur").containsMatchIn(scope) -> SCOPE_NEST
            rx("versus|omittitur").containsMatchIn(scope) -> SCOPE_CHUNK
            !rx("semper").containsMatchIn(scope) && implicitBackscope -> SCOPE_LINE
            else -> SCOPE_NULL
        }
        val forwardscope = when {
            rx("omittitur|omittuntur").containsMatchIn(scope) -> SCOPE_NULL
            rx("dicuntur").containsMatchIn(scope) -> if (backscope == SCOPE_CHUNK) SCOPE_CHUNK else SCOPE_NEST
            else -> if (backscope == SCOPE_CHUNK || backscope == SCOPE_NEST) SCOPE_CHUNK else SCOPE_LINE
        }
        return Parsed(strength, result, backscope, forwardscope)
    }

    /** process_conditional_lines */
    protected fun processConditionalLines(lines: List<String>): List<String> {
        val affirmative = 1
        val notYet = 0
        val dummy = 2
        val output = mutableListOf<String>()
        val stack = mutableListOf(intArrayOf(affirmative, SCOPE_NEST))
        val offsets = mutableListOf(-1)
        fun lastOffsetIndex() = offsets.size - 1
        fun lastStackIndex() = stack.size - 1

        for (original in lines) {
            var line = original
            val m = conditionalLine.find(line)
            if (m != null) {
                val p = parseConditional(m.groups[1]?.value ?: "", m.groupValues[2], m.groups[3]?.value ?: "")
                var result = p.result
                var forwardscope = p.forwardscope
                val strength = p.strength
                line = m.groupValues[4]

                if (stack.last()[0] == affirmative || strength >= lastOffsetIndex()) {
                    if (strength >= lastOffsetIndex()) {
                        stack.clear()
                    } else if (strength >= lastOffsetIndex() - lastStackIndex()) {
                        val newLast = lastOffsetIndex() - strength - 1
                        while (stack.size > newLast + 1) stack.removeAt(stack.lastIndex)
                    }
                    if (result) {
                        val fence = if (lastOffsetIndex() >= strength) offsets[strength] else -1
                        when (p.backscope) {
                            SCOPE_LINE -> if (output.size - 1 > fence) output.removeAt(output.lastIndex)
                            SCOPE_CHUNK -> {
                                while (output.size - 1 > fence && !blankLine.containsMatchIn(output.last())) output.removeAt(output.lastIndex)
                                while (output.size - 1 > fence && blankLine.containsMatchIn(output.last())) output.removeAt(output.lastIndex)
                            }
                            SCOPE_NEST -> while (output.size - 1 > fence) output.removeAt(output.lastIndex)
                        }
                    }
                    if (forwardscope == SCOPE_NULL) {
                        forwardscope = SCOPE_NEST
                        result = true
                    }
                    if (result) {
                        for (i in 0..strength) {
                            if (i < offsets.size) offsets[i] = output.size - 1
                            else {
                                while (offsets.size < i) offsets += -1
                                offsets += output.size - 1
                            }
                        }
                    }
                    while (strength < lastOffsetIndex() - lastStackIndex() - 1) stack += intArrayOf(dummy, forwardscope)
                    stack += intArrayOf(if (result) affirmative else notYet, forwardscope)
                }
                if (line.isEmpty()) continue
            }
            line = line.removePrefix("~")
            if (stack.last()[0] == affirmative) output += line
            while (stack.last()[1] == SCOPE_LINE || (stack.last()[1] == SCOPE_CHUNK && blankLine.containsMatchIn(line))) {
                do {
                    stack.removeAt(stack.lastIndex)
                } while (stack.isNotEmpty() && stack.last()[0] == dummy)
                if (stack.isEmpty()) stack += intArrayOf(affirmative, SCOPE_NEST)
            }
        }
        return output
    }

    // ---- Files -------------------------------------------------------------------------------------

    private fun stem(fname: String) = fname.removeSuffix(".txt")

    /** Whether the Latin file exists (checklatinfile, for the Roman folders). */
    fun latinFileExists(fname: String): Boolean = data.sections(LATIN, stem(fname)) != null

    /** setupstring_parse_file: the sections whose header condition holds, with their conditional lines resolved. */
    private fun parseFile(lang: String, fname: String): Map<String, String> {
        val raw = data.sections(lang, fname) ?: return emptyMap()
        val sections = LinkedHashMap<String, MutableList<String>>()
        var key = PREAMBLE
        var use = true
        for (s in raw) {
            if (s.name != PREAMBLE) {
                val condition = s.condition?.let { conditionalRegex.find("($it)")?.groupValues?.get(2) }
                if (condition.isNullOrEmpty() || vero(condition)) {
                    use = true
                    key = s.name
                    sections[key] = mutableListOf()
                } else {
                    use = false
                }
            }
            if (!use) continue
            val lines = sections.getOrPut(key) { mutableListOf() }
            if (s.body.isEmpty()) continue
            for (l in s.body.removeSuffix("\n").split('\n')) {
                var line = l
                if (line.startsWith("@") && key != PREAMBLE) {
                    line = inclusionRegex.replace(line) { m ->
                        "@" + (m.groups[1]?.value ?: fname) + ":" + (m.groups[2]?.value ?: key) +
                            (m.groups[3]?.value?.let { ":$it" } ?: "")
                    }
                }
                lines += line
            }
        }
        return sections.mapValues { (_, lines) -> (processConditionalLines(lines) + "").joinToString("\n") }
    }

    enum class Resolve { NONE, WHOLEFILE, ALL }

    /** setupstring: the sections of a file (`path.txt`), its inclusions resolved as [resolve] says. */
    fun setupstring(lang: String, fname: String, resolve: Resolve = Resolve.ALL): Map<String, String> {
        // Divinum Officium opens "$lang/$fname" as given: a name without .txt is no file (Tempora/Nat29 in occurrence()).
        if (!fname.endsWith(".txt")) return emptyMap()
        val name = stem(fname)
        val base = parsed.getOrPut("$lang/$name") { parseFile(lang, name) }
        if (base.isEmpty()) return emptyMap()
        val sections = LinkedHashMap(base)

        if (resolve != Resolve.NONE) {
            val preamble = sections[PREAMBLE] ?: ""
            if ('@' in preamble) {
                for (m in inclusionRegex.findAll(preamble)) {
                    val inclName = (m.groups[1]?.value ?: "")
                    if (inclName == name) {
                        error += "Cyclic dependency in whole-file inclusion: $name"
                        break
                    }
                    val included = setupstring(lang, "$inclName.txt", Resolve.WHOLEFILE)
                    for ((k, v) in included) if (sections[k].isNullOrEmpty()) sections[k] = v
                }
            }
            sections.remove(PREAMBLE)
        }

        if (resolve == Resolve.ALL) {
            val keys = (if ("Rule" in sections) listOf("Rule") else emptyList()) + sections.keys.toList()
            for (key in keys) {
                val value = sections[key] ?: continue
                if ((!key.contains("Commemoratio") && ((!key.contains("LectioE") && !key.contains("Evangelium")) || value.contains("Commune"))) || missa) {
                    var count = 0
                    val original = value
                    while (sections[key]!!.contains('@')) {
                        var replaced = false
                        sections[key] = inclusionRegex.replace(sections[key]!!) { m ->
                            replaced = true
                            loadtimeInclusion(sections, lang, m.groups[1]?.value ?: "", m.groups[2]?.value ?: key, m.groups[3]?.value, name)
                        }
                        if (!replaced) break
                        if (count++ > 6) {
                            error += "Error in resolving $name : $key :: $lang ::: $original"
                            sections[key] = "Cannot resolve too deeply nested Hashes"
                            break
                        }
                    }
                }
            }
        }

        sections["Officium"]?.let { officium ->
            val trimmed = officium.trimEnd()
            sections["Officium"] = trimmed
            sections["Rank"]?.let { sections["Rank"] = it.replaceFirst(Regex("^.*?;;"), Regex.escapeReplacement(trimmed) + ";;") }
        }
        return sections
    }

    /** get_loadtime_inclusion */
    private fun loadtimeInclusion(sections: Map<String, String>, lang: String, ftitleIn: String, section: String, substitutions: String?, callerName: String): String {
        var ftitle = ftitleIn
        if (dayname[0].contains("Pasc") && !missa && !Regex("C[123]").containsMatchIn(callerName) &&
            !rx("Hymnus|Oratio|Lectio|Secreta|Postcommunio|Versum").containsMatchIn(section)
        ) {
            ftitle = Regex("(C[123][abcd]*)(?![p\\d])").replace(ftitle) { it.groupValues[1] + "p" }
        }
        val file = if (ftitle.isNotEmpty()) setupstring(lang, "$ftitle.txt", Resolve.WHOLEFILE) else sections
        val text = file[section]?.replace(Regex("\\n+$"), "\n")
        if (!text.isNullOrEmpty() && text != "0") return inclusionSubstitutions(text, substitutions ?: "")
        return "$ftitle:$section is missing!"
    }

    /** do_inclusion_substitutions: `s/a/b/flags` replacements and line selections (`3`, `2-4`, `!1`). */
    /** The replacement part of a Perl s/// (a double-quoted string): \\n, \\t, \\u, \\l, $1, ${1} and $&. */
    private fun perlReplacement(template: String, m: MatchResult): String {
        val out = StringBuilder()
        var caseNext = ' '
        fun put(str: String) {
            if (str.isEmpty()) return
            when (caseNext) {
                'u' -> out.append(str.substring(0, 1).uppercase()).append(str.substring(1))
                'l' -> out.append(str.substring(0, 1).lowercase()).append(str.substring(1))
                else -> out.append(str)
            }
            caseNext = ' '
        }
        var i = 0
        while (i < template.length) {
            val c = template[i]
            if (c == '\\' && i + 1 < template.length) {
                when (val n = template[i + 1]) {
                    'n' -> put("\n")
                    't' -> put("\t")
                    'u', 'l' -> caseNext = n
                    else -> put(n.toString())
                }
                i += 2
            } else if (c == '$' && i + 1 < template.length) {
                val g = Regex("^(?:\\{(\\d+)\\}|(\\d+)|(&))").find(template.substring(i + 1))
                if (g != null) {
                    val idx = g.groupValues[1].ifEmpty { g.groupValues[2] }
                    put(if (g.groupValues[3].isNotEmpty()) m.value else m.groups[idx.toInt()]?.value ?: "")
                    i += 1 + g.value.length
                } else {
                    put("$"); i++
                }
            } else {
                put(c.toString()); i++
            }
        }
        return out.toString()
    }

    protected fun inclusionSubstitutions(input: String, subs: String): String {
        var text = input
        val directive = Regex("(?:s/([^/]*)/([^/]*)/([gism]*))|(?:(!?)(\\d+)(-(\\d+))?)")
        for (m in directive.findAll(subs)) {
            val b = m.groups[5]?.value
            if (!b.isNullOrEmpty()) {
                val s = b.toInt() - 1
                val e = m.groups[7]?.value?.toIntOrNull()
                val l = if (e != null) e - s else 1
                val lines = perlSplit(text, "\n").toMutableList()
                val from = s.coerceIn(0, lines.size)
                val to = (from + l).coerceIn(from, lines.size)
                val taken = lines.subList(from, to).toList()
                val rest = lines.filterIndexed { i, _ -> i !in from until to }
                text = (if (m.groupValues[4] == "!") rest else taken).joinToString("\n") + "\n"
            } else {
                val flags = m.groupValues[3]
                val options = buildSet {
                    if ('i' in flags) add(RegexOption.IGNORE_CASE)
                    if ('s' in flags) add(RegexOption.DOT_MATCHES_ALL)
                    if ('m' in flags) add(RegexOption.MULTILINE)
                }
                val regex = runCatching { Regex(m.groupValues[1], options) }.getOrNull() ?: continue
                val template = m.groupValues[2]
                text = if ('g' in flags) regex.replace(text) { perlReplacement(template, it) }
                else regex.find(text)?.let { r -> text.replaceRange(r.range, perlReplacement(template, r)) } ?: text
            }
        }
        return text
    }

    /** officestring: [setupstring], with the scripture of the weeks of August to November and Advent ranks of 1960. */
    fun officestring(lang: String, fname: String, tomorrow: Boolean = false): Map<String, String> {
        if (!Regex("^Tempora[^/]*/(?:Pent|Epi)").containsMatchIn(fname) || Regex("^Tempora[^/]*/Pent0[1-5]").containsMatchIn(fname)) {
            val s = setupstring(lang, fname).toMutableMap()
            if (version.contains("196") && rx("Feria.*?(III|IV) Adv").containsMatchIn(s["Rank"] ?: "") && day > 16) {
                s["Rank"] = s["Rank"]!!.replaceFirst(";;2.1", ";;4.9")
            }
            return s
        }
        monthday = DoDate.monthday(day, month, year, version.contains("196"), tomorrow)
        if (monthday.isEmpty()) return setupstring(lang, fname)
        val s = setupstring(lang, fname).toMutableMap()
        if (s.isEmpty()) return emptyMap()
        val rank = (s["Rank"] ?: "").split(";;").toMutableList()
        var m = ""
        var w = ""
        Regex("([0-9][0-9])([0-9])-[0-9]").find(monthday)?.let { m = it.groupValues[1]; w = it.groupValues[2] }
        val comment = setupstring(lang, "Psalterium/Comment.txt")
        if (m.isNotEmpty()) m = perlSplit(comment["Menses"], "\n").getOrElse(m.toInt() - 8) { "" }
        if (w.isNotEmpty()) w = perlSplit(comment["Hebdomadae"], "\n").getOrElse(w.toInt() - 1) { "" }
        rank[0] = rank[0] + " $w $m"
        s["Rank"] = rank.joinToString(";;")
        s.putAll(setupstring(lang, "Tempora/$monthday.txt"))
        return s
    }

    // ---- Subjects of the conditions ----------------------------------------------------------------

    /** get_tempus_id */
    private fun tempusId(): String {
        val vespOrComp = rx("Vespera").containsMatchIn(hora) || rx("Completorium").containsMatchIn(hora)
        val octOrNov = Regex("^(10|11)\\d-").containsMatchIn(monthday)
        val d = dayname[0]
        fun m(p: String) = Regex(p).find(d)
        return when {
            d.startsWith("Adv") -> "Adventus"
            d.startsWith("Nat") -> if (month == 1 && (day >= 6 || (day == 5 && vespOrComp))) "Epiphaniæ" else "Nativitatis"
            d.startsWith("Epi") -> when {
                month == 1 && day <= 13 -> "Epiphaniæ"
                month == 1 || (month == 2 && (day == 1 || (day == 2 && !vespOrComp))) -> "post Epiphaniam post partum"
                month == 2 -> "post Epiphaniam"
                else -> "post Pentecosten in hieme"
            }
            m("^Quadp(\\d)")?.let { it.groupValues[1].toInt() < 3 || dayofweek < 3 } == true ->
                if (month == 1 || (month == 2 && (day == 1 || (day == 2 && !vespOrComp)))) "Septuagesimæ post partum" else "Septuagesimæ"
            m("^Quad(\\d)")?.let { it.groupValues[1].toInt() < 5 } == true -> "Quadragesimæ"
            d.startsWith("Quad") -> "Passionis"
            d.startsWith("Pasc0") && vespOrComp && dayofweek == 6 -> "Vigilia Paschalis"
            d.startsWith("Pasc0") -> "Octava Paschæ"
            m("^Pasc(\\d)")?.let { val n = it.groupValues[1].toInt(); n < 5 || (n == 5 && (dayofweek < 3 || (!vespOrComp && dayofweek == 3))) } == true -> "post Octavam Paschæ"
            Regex("^Pasc6-(5|6)").containsMatchIn(d) -> "post Octavam Ascensionis"
            m("^Pasc(\\d)")?.let { it.groupValues[1].toInt() < 7 } == true -> "Octava Ascensionis"
            d.startsWith("Pasc") -> "Octava Pentecostes"
            d.startsWith("Pent01") && dayofweek == 4 -> "Corpus Christi post Pentecosten"
            m("^Pent0(\\d)")?.let { val n = it.groupValues[1].toInt(); (n == 1 && dayofweek > 4 && !(dayofweek == 6 && vespOrComp)) || (n == 2 && (dayofweek < 5 || (dayofweek == 6 && vespOrComp))) } == true &&
                !Regex("19(?:55|6)").containsMatchIn(version) -> "Octava Corpus Christi post Pentecosten"
            d.startsWith("Pent02") && dayofweek == 5 && !version.contains("1570") -> "SSmi Cordis post Pentecosten"
            m("^Pent0(\\d)")?.let { val n = it.groupValues[1].toInt(); (n == 2 && dayofweek > 5 && !(dayofweek == 6 && vespOrComp)) || (n == 3 && (dayofweek < 6 || (dayofweek == 6 && vespOrComp))) } == true &&
                rx("Divino").containsMatchIn(version) -> "Octava SSmi Cordis post Pentecosten"
            d.startsWith("Pent") && !octOrNov -> "post Pentecosten"
            else -> "post Pentecosten in hieme"
        }
    }

    /** get_dayname_for_condition */
    private fun daynameForCondition(): String {
        val vespOrComp = rx("Vespera").containsMatchIn(hora) || rx("Completorium").containsMatchIn(hora)
        return when {
            month == 1 && (day == 6 || (day == 5 && vespOrComp)) -> "Epiphaniæ"
            month == 1 && (day == 13 || (day == 12 && vespOrComp)) -> "Baptismatis Domini"
            Regex("Quad6-4").containsMatchIn(winner) -> "Tridui Sacri in Cœna Domini"
            Regex("Quad6-5").containsMatchIn(winner) -> "Tridui Sacri in Parasceve"
            Regex("Quad6-6").containsMatchIn(winner) -> "Tridui Sacri Sabbato Sancto"
            Regex("Pasc0-0").containsMatchIn(winner) && vespOrComp && dayofweek == 6 -> "Vigilia Paschalis"
            Regex("10-DU").containsMatchIn(winner) || Regex("10-DU").containsMatchIn(commemoratio) -> "regis DNJC"
            month == 11 && (day == 2 || (day == 3 && dayofweek == 1) || (day == 1 && DoDate.dayOfWeek(1, 11, year) != 6 && vespOrComp)) -> "Omnium Defunctorum"
            month == 11 && day == 3 -> "Malachiae"
            month == 11 && day == 4 -> "Caroli"
            month == 12 && day == 6 -> "Nicolai"
            month == 12 && day == 28 -> "Nat28"
            month == 12 && day == 29 -> "Nat29"
            rx("Doctor").containsMatchIn(dayname[1]) || rx("Doctor").containsMatchIn(dayname[2]) -> "doctorum"
            month == 8 && (day == 6 || (day == 5 && vespOrComp)) -> "transfigurationis"
            Regex("09-15$|09-DT|Quad5-5$").containsMatchIn(winner) -> "septem doloris"
            Regex("12-25").containsMatchIn(winner) -> "Nativitatis"
            Regex("Epi1-[1-6]").containsMatchIn(dayname[0]) -> "post Dominicam infra Octavam Epiphaniæ"
            Regex("08-20|00-VB").containsMatchIn(winner) -> "Bernardi"
            rx("3 lectio").containsMatchIn(winnerSections["Rule"] ?: "") -> "3 lectionum"
            else -> ""
        }
    }
}
