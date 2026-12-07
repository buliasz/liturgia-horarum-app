// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.tool

import kotlin.system.exitProcess

private const val USAGE = """content-tool — text packages of the Liturgia Horarum app

  validate <sources-dir>
      Compiles the Markdown/YAML sources (or, with package.engine: rubrics-1962, the data files of
      Divinum Officium: docs/BREVIARY_1962.md) and lists the problems (exit code 1 when there are any).
  build <sources-dir> <package.zip> [--version <version>]
      Builds a compiled package (manifest.json + content.db) for a GitHub release or a .zip import.
  coverage <sources-dir> [--from <yyyy-mm-dd>] [--to <yyyy-mm-dd>] [--list all]
      Checks that every hour of every day (2026-01-01 to 2030-12-31 by default) is complete: no part
      shown as missing (the label text.missing) and no day without texts (exit code 1 when there are gaps).
      The gaps are grouped; --list all prints every one of them, one per line.
  link <owner>/<repository> [--token <token>]
      Prints the link that adds the repository as a text source.
  qr <link> <image.png> [--size <pixels>]
      Writes the link as a QR code; with "-" in place of the link it reads the link from the standard
      input (so that an access code does not appear in the list of processes).
"""

fun main(args: Array<String>) {
    val code = try {
        run(args.toList())
    } catch (e: UsageException) {
        System.err.println(e.message)
        System.err.println()
        System.err.println(USAGE)
        2
    }
    exitProcess(code)
}

class UsageException(message: String) : Exception(message)

/** @return the process exit code */
fun run(args: List<String>): Int {
    val command = args.firstOrNull() ?: throw UsageException("Missing command.")
    val (positional, options) = parseArguments(args.drop(1))
    fun arg(i: Int, name: String) = positional.getOrNull(i) ?: throw UsageException("Missing $name.")
    return when (command) {
        "validate" -> PackageTool.validate(java.io.File(arg(0, "sources directory")))
        "build" -> PackageTool.build(
            java.io.File(arg(0, "sources directory")),
            java.io.File(arg(1, "output .zip file")),
            options["version"],
        )
        "coverage" -> PackageTool.coverage(
            java.io.File(arg(0, "sources directory")),
            kotlinx.datetime.LocalDate.parse(options["from"] ?: "2026-01-01"),
            kotlinx.datetime.LocalDate.parse(options["to"] ?: "2030-12-31"),
            listAll = options["list"] == "all",
        )
        "link" -> {
            println(PackageTool.link(arg(0, "repository"), options["token"]))
            0
        }
        "qr" -> {
            val link = arg(0, "link").let { if (it == "-") readlnOrNull()?.trim().orEmpty() else it }
            if (link.isEmpty()) throw UsageException("Missing link.")
            QrCode.write(link, java.io.File(arg(1, "output .png file")), options["size"]?.toIntOrNull() ?: 600)
            0
        }
        "help", "--help", "-h" -> {
            println(USAGE)
            0
        }
        else -> throw UsageException("Unknown command '$command'.")
    }
}

private fun parseArguments(args: List<String>): Pair<List<String>, Map<String, String>> {
    val positional = mutableListOf<String>()
    val options = mutableMapOf<String, String>()
    var i = 0
    while (i < args.size) {
        val a = args[i]
        if (a.startsWith("--")) {
            options[a.removePrefix("--")] = args.getOrNull(i + 1) ?: throw UsageException("Missing value of $a.")
            i += 2
        } else {
            positional += a
            i++
        }
    }
    return positional to options
}
