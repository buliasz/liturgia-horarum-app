package io.github.buliasz.liturgiahorarum.shared

/**
 * The form that the texts of a celebration have in Eastertide (General Instruction of the Liturgy of the Hours, 120-124).
 * A text that already has an alleluia, or is not built as expected, stays as it is.
 *
 * [label] is the word in the language of the texts (without it nothing is changed). [capitalWords] are the words that keep
 * their capital letter when the two halves of a short responsory become one sentence; null: every word keeps it.
 */
internal class EastertideTexts(label: String?, capitalWords: String?) {
    private val word = label?.trim()?.trimEnd('.', '!')?.lowercase().orEmpty()
    private val capitalised = word.replaceFirstChar { it.uppercase() }
    private val capitals = capitalWords?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()

    /** The text of a [field] of the celebration. */
    fun of(field: String, text: String): String = when {
        word.isEmpty() -> text
        field.endsWith("antiphon") -> eachVariant(text, ::antiphon)
        field == "verset" -> eachVariant(text, ::versicle)
        field == "responsory" -> eachVariant(text, ::shortResponsory)
        field.startsWith("big_reading") && field.endsWith("__responsory") -> eachVariant(text, ::responsory)
        else -> text
    }

    private fun eachVariant(text: String, change: (String) -> String?): String = text.split("|").joinToString("|") { part ->
        if (part.isBlank() || hasAlleluia(part)) part else change(part) ?: part
    }

    fun hasAlleluia(text: String): Boolean =
        (word.isNotEmpty() && text.contains(word, ignoreCase = true)) || text.contains("allelu", ignoreCase = true)

    private fun antiphon(text: String): String? = ENDING.matchEntire(text)?.let { m ->
        val (body, stop, tail) = m.destructured
        "$body, $word${stop.ifEmpty { "." }.let { if (it == "," || it == ";" || it == ":") "." else it }}$tail"
    }

    /** An alleluia after the verse and after the response. */
    private fun versicle(text: String): String? = changed(text) { _, _ -> " $capitalised." }

    /** An alleluia after the part that is repeated, both times. */
    private fun responsory(text: String): String? = changed(text) { voice, first ->
        " $SLASH $capitalised.".takeIf { voice.mark == first.mark || STAR in voice.body }
    }

    /** The whole first verse is said at once, and the response is the double alleluia. */
    private fun shortResponsory(text: String): String? {
        val voices = voicesOf(text)
        if (voices.size != 6) return null
        val halves = voices[0].body.split(STAR)
        if (halves.size != 2) return null
        val verse = join(halves[0].trim(), halves[1].trim())
        val response = "$capitalised, $word."
        val bodies = mapOf(0 to "$verse $STAR $response", 1 to "$verse $SLASH $response", 3 to response, 5 to "$verse $SLASH $response")
        return text.substring(0, voices[0].start) + voices.withIndex().joinToString("") { (i, voice) -> voice.head + (bodies[i] ?: voice.body) + voice.tail }
    }

    private fun join(first: String, second: String): String {
        val keeps = capitals == null || first.lastOrNull() in SENTENCE_ENDS || second.takeWhile { it.isLetter() } in capitals
        val sentence = first + " " + if (keeps) second else second.replaceFirstChar { it.lowercase() }
        return if (sentence.last() in SENTENCE_ENDS) sentence else sentence.trimEnd(',', ';', ':') + "."
    }

    /** The [text] with an [addition] after the words of its voices; null when it has no voices. */
    private fun changed(text: String, addition: (Voice, first: Voice) -> String?): String? {
        val voices = voicesOf(text).ifEmpty { return null }
        return text.substring(0, voices[0].start) + voices.joinToString("") { voice ->
            val added = addition(voice, voices[0])
            val body = if (added == null || voice.body.last() in SENTENCE_ENDS) voice.body else voice.body.trimEnd(',', ';', ':') + "."
            voice.head + body + added.orEmpty() + voice.tail
        }
    }

    /** What one voice says: the red [mark] with the spaces after it ([head]), the words, and the tags that close them ([tail]). */
    private class Voice(val start: Int, val mark: String, val head: String, val body: String, val tail: String)

    private fun voicesOf(text: String): List<Voice> {
        val marks = MARK.findAll(text).toList()
        return marks.mapIndexed { i, mark ->
            val end = marks.getOrNull(i + 1)?.range?.first ?: text.length
            val words = text.substring(mark.range.last + 1, end)
            val tail = TAIL.find(words)?.value.orEmpty()
            Voice(mark.range.first, mark.groupValues[1], mark.value, words.dropLast(tail.length), tail)
        }.also { voices -> if (voices.any { it.body.isBlank() }) return emptyList() }
    }

    private companion object {
        const val STAR = "<span class=\"red\">*</span>"
        const val SLASH = "<span class=\"red\">/</span>"
        val SENTENCE_ENDS = setOf('.', '!', '?')
        val ENDING = Regex("^(.*?)([.!?;:,]?)((?:\\s|<[^>]*>|†)*)$", RegexOption.DOT_MATCHES_ALL)
        /** "V." or "R." in red, in the letters of the language. */
        val MARK = Regex("<span class=\"red\">[\\s\u00A0]*(\\p{L}{1,2}\\.)[\\s\u00A0]*</span>[\\s\u00A0]*")
        val TAIL = Regex("(?:[\\s\u00A0]|<[^>]*>)*$")
    }
}
