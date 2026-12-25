package app.meshmap.atlas

import app.meshmap.engine.Place
import kotlin.math.abs

private val PART = Regex(
    """([NSEWСЮВЗ])?\s*([+-]?\d+(?:[.,]\d+)?)\s*(?:°|\s(?=\s*\d+(?:[.,]\d+)?\s*['′]))?\s*(?:(\d+(?:[.,]\d+)?)\s*['′])?\s*(?:(\d+(?:[.,]\d+)?)\s*(?:"|″|''))?\s*([NSEWСЮВЗ])?""",
    RegexOption.IGNORE_CASE,
)

/**
 * Разбирает координаты так, как их обычно копируют: `60.123, 30.456`, `60,123 30,456`,
 * `60°07′12″ с. ш. 30°15′00″ в. д.`, `N60.123 E30.456`. `null`, если это не координаты.
 */
internal fun parseCoordinates(text: String): Place? {
    val clean = text.trim().replace(Regex("""\s*(ш|д)\.""", RegexOption.IGNORE_CASE), "").replace(Regex("""(?<=[СЮВЗсювз])\."""), "")
    val halves = split(clean) ?: return null
    val (first, second) = halves.map { PART.matchEntire(it.trim()) ?: return null }
    val a = first.degrees() ?: return null
    val b = second.degrees() ?: return null
    // Сторона света важнее порядка: сначала могли написать долготу.
    val swapped = first.side() in "EWВЗ" || second.side() in "NSСЮ"
    val place = if (swapped) Place(lat = b, lon = a) else Place(lat = a, lon = b)
    return place.takeIf { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
}

/** Делит строку на широту и долготу. Запятая бывает и между ними, и внутри числа. */
private fun split(text: String): List<String>? {
    val separators = listOf(Regex(""";"""), Regex(""",\s+"""), Regex("""(?<=[NSEWСЮВЗ])\s*,?\s*(?=\d)""", RegexOption.IGNORE_CASE), Regex("""\s+(?=[NSEWСЮВЗ]\s*\d)""", RegexOption.IGNORE_CASE), Regex("""\s+"""), Regex(""",(?=\s*[+-]?\d+\.)"""))
    return separators.firstNotNullOfOrNull { separator ->
        text.split(separator).filter(String::isNotBlank).takeIf { parts -> parts.size == 2 && parts.all { PART.matches(it.trim()) } }
    }
}

private fun MatchResult.side(): String = (groupValues[1] + groupValues[5]).uppercase().ifEmpty { "?" }

private fun MatchResult.degrees(): Double? {
    fun number(index: Int) = groupValues[index].replace(',', '.').ifEmpty { "0" }.toDouble()
    val degrees = number(2)
    val minutes = number(3)
    val seconds = number(4)
    if (minutes >= 60 || seconds >= 60) return null
    val value = abs(degrees) + minutes / 60 + seconds / 3_600
    return if (degrees < 0 || side() in "SWЮЗ") -value else value
}
