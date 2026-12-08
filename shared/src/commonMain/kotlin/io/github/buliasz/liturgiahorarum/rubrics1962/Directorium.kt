// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.rubrics1962

/**
 * The calendar tables of Divinum Officium (DivinumOfficium/Directorium.pm): the kalendarium of a version and of
 * the versions it is based on, the transfers of a year (by its Sunday letter and its Easter date) and the permanent
 * transfers of the temporal cycle (Tabulae/Tempora). Only the general calendar (no diocese) is supported.
 */
internal class Directorium(private val data: DoData) {
    private class Version(val kalendar: String, val transfer: String, val stransfer: String, val base: String?, val tbase: String?)

    private val versions: Map<String, Version> by lazy {
        lines(data.table("data") ?: error("Tabulae/data.txt is missing")).drop(1).mapNotNull { line ->
            val f = line.split(',')
            if (f.size < 3) null
            else f[0] to Version(f[1], f[2], f.getOrNull(3)?.trim() ?: "", f.getOrNull(4)?.trim()?.ifEmpty { null }, f.getOrNull(5)?.trim()?.ifEmpty { null })
        }.toMap()
    }
    private val cache = mutableMapOf<String, Map<String, String>>()

    private fun version(name: String) = versions[name] ?: error("unknown version $name")

    private fun lines(text: String): List<String> =
        text.removePrefix("﻿").split(Regex("\r?\n")).dropLastWhile { it.isEmpty() }

    private fun transferFile(name: String, filter: Int, type: String): List<String> {
        val lines = data.table("$type/$name")?.let { lines(it) } ?: return emptyList()
        val january = Regex("^(?:Hy|seant)?(?:01|02-[01]|02-2[01239]|dirge1)")
        val notJanuary = Regex("^(?:Hy|seant)?(?:01|02-[01]|02-2[01239]|.*=(01|02-[01]|02-2[0123])|dirge1)")
        return when (filter) {
            1 -> lines.filter { !notJanuary.containsMatchIn(it) }
            2 -> lines.filter { january.containsMatchIn(it) }
            else -> lines
        }
    }

    private fun kalendar(version: String): Map<String, String> = cache.getOrPut("kalendar:$version") {
        val text = data.table("Kalendaria/${version(version).kalendar}") ?: error("no kalendar for $version")
        lines(text).filter { '=' in it }.associate { line ->
            val parts = line.split('=')
            parts[0] to parts.getOrElse(1) { "" }
        }
    }

    private fun tempora(version: String): Map<String, String> = cache.getOrPut("tempora:$version") {
        val pattern = Regex(version(version).transfer)
        buildMap {
            for (l in transferFile("Generale", 0, "Tempora")) {
                val (line, ver) = l.split(Regex("\\s*;;\\s*")).let { it[0] to it.getOrNull(1) }
                if (ver.isNullOrEmpty() || pattern.containsMatchIn(ver)) {
                    val kv = line.split('=', limit = 2)
                    put(kv[0], kv.getOrElse(1) { "" })
                }
            }
        }
    }

    private fun transfers(version: String, year: Int, type: String = "Transfer"): Map<String, String> = cache.getOrPut("$type:$version:$year") {
        val leap = DoDate.leapYear(year)
        val (ed, em) = DoDate.easter(year)
        var easter = em * 100 + ed
        val letter = (easter - 319 + if (em == 4) 1 else 0).mod(7)
        val letters = "abcdefg"
        val lines = mutableListOf<String>()
        lines += transferFile(letters[letter].toString(), if (leap) 1 else 0, type)
        lines += transferFile(easter.toString(), if (leap) 1 else 0, type)
        if (leap) {
            lines += transferFile("${easter}bis", 0, type)
            easter++
            if (easter == 332) easter = 401
            lines += transferFile(letters[(letter - 6).mod(7)].toString(), 2, type)
            lines += transferFile(easter.toString(), 2, type)
        }
        val v = version(version)
        val pattern = Regex("\\b${Regex.escape(if (type == "Stransfer") v.stransfer else v.transfer)}\\b")
        buildMap {
            for (l in lines) {
                val (line, ver) = l.split(Regex("\\s*;;\\s*")).let { it[0] to it.getOrNull(1) }
                if (line.isEmpty()) continue
                if (ver.isNullOrEmpty() || pattern.containsMatchIn(ver)) {
                    val kv = line.split('=', limit = 2)
                    put(kv[0], kv.getOrElse(1) { "" })
                }
            }
        }
    }

    /** get_from_directorium: [subject] is kalendar, transfer, stransfer or tempora. */
    fun get(subject: String, version: String, key: String, year: Int = 0): String {
        val table = when (subject) {
            "kalendar" -> kalendar(version)
            "transfer" -> transfers(version, year)
            "stransfer" -> transfers(version, year, "Stransfer")
            "tempora" -> tempora(version)
            else -> error(subject)
        }
        table[key]?.takeIf { it.isNotEmpty() }?.let { return it }
        val base = if (subject == "kalendar") version(version).base else version(version).tbase
        return if (base != null && base in versions) get(subject, base, key, year) else ""
    }

    /** transfered: the day to which the office [office] (a Sancti or Tempora path) is transferred this year, or "". */
    fun transferred(office: String, year: Int, version: String): String {
        val str = office.replace(Regex("Sancti(M|Cist|OP)?/"), "")
        if (str.isEmpty()) return ""
        val strFolder = Regex("^(.*?/)").find(str)?.groupValues?.get(1) ?: ""
        val transfer = transfers(version, year)
        for ((key, value) in transfer) {
            if (value.isEmpty()) continue
            if (Regex("(dirge|Hy)", RegexOption.IGNORE_CASE).containsMatchIn(key)) continue
            if (Regex("Tempora", RegexOption.IGNORE_CASE).containsMatchIn(value) && !Regex("Epi1\\-0", RegexOption.IGNORE_CASE).containsMatchIn(value)) continue
            val startsWithKey = runCatching { Regex("^$key").containsMatchIn(value) }.getOrDefault(false)
            val strMatches = runCatching { Regex(value, RegexOption.IGNORE_CASE).containsMatchIn(str) }.getOrDefault(false)
            val valueMatches = runCatching { Regex(str, RegexOption.IGNORE_CASE).containsMatchIn(value) }.getOrDefault(false)
            if (!startsWithKey && ((strMatches && value.startsWith(strFolder)) || valueMatches) &&
                !Regex("v\\s*$", RegexOption.IGNORE_CASE).containsMatchIn(transfer[key] ?: "")
            ) return key
        }
        val tbase = version(version).tbase
        return if (tbase != null && tbase in versions) transferred(office, year, tbase) else ""
    }
}
