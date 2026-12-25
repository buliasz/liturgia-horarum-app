package io.github.buliasz.liturgiahorarum.shared

/** The texts one source of an hour has (a celebration, a season, the psalter), by column; null where it has none. */
internal typealias TextSource = (field: String) -> String?

/**
 * Where an hour takes a text from: the first source that has it. A text that belongs to another one (the reference of a verse,
 * the title of a reading) is never taken from a source below the one that text comes from: there it is about something else.
 */
internal object TextInheritance {
    private val psalmAntiphons = (1..3).flatMap { listOf("psalm_${it}__opening_antiphon", "psalm_${it}__closing_antiphon") }

    /** The text of [field] from the first of [sources] that has it; null when none has it or a source leaves it out on purpose. */
    fun find(field: String, sources: List<TextSource>): String? {
        for (source in sources) {
            source(field)?.let { return it }
            if (isLeftOut(field, source)) return null
        }
        return null
    }

    /** Whether [source], which has no text of [field], has the text it belongs to, so that nothing may be inherited in its place. */
    private fun isLeftOut(field: String, source: TextSource): Boolean {
        if (field in psalmAntiphons) return isInsideAntiphon(field, source)
        val group = field.substringBefore("__", "")
        val column = field.substringAfter("__")
        fun has(other: String) = source(if (group.isEmpty()) other else "${group}__$other") != null
        return when {
            group.startsWith("psalm_") -> when (column) {
                "summary", "verset" -> has("psalm_name")
                "verset_address" -> has("psalm_name") || has("verset")
                else -> false
            }
            group.startsWith("big_reading_") -> when (column) {
                "title", "address", "summary" -> has("text")
                "responsory_address" -> has("responsory")
                else -> false
            }
            else -> column == "reading_address" && has("reading")
        }
    }

    /** One antiphon said for several psalms: [source] has it before the first and after the last of them, and nothing in between. */
    private fun isInsideAntiphon(field: String, source: TextSource): Boolean {
        val index = psalmAntiphons.indexOf(field)
        val before = psalmAntiphons.take(index).lastOrNull { source(it) != null }
        val after = psalmAntiphons.drop(index + 1).firstOrNull { source(it) != null }
        return before != null && after != null && before.endsWith("opening_antiphon") && after.endsWith("closing_antiphon")
    }
}
