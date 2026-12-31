package app.jarvis.core

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DIACRITICS = Regex("\\p{Mn}+")
private val NOT_WORD = Regex("[^a-z0-9]+")

/** Minuscules, sans accents ni ponctuation : « Général ! » → « general ». */
fun String.normalized(): String =
    Normalizer.normalize(lowercase(Locale.FRENCH), Normalizer.Form.NFD)
        .replace(DIACRITICS, "").replace("œ", "oe").replace("æ", "ae")
        .replace(NOT_WORD, " ").trim()

fun levenshtein(a: String, b: String): Int {
    if (a == b) return 0
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val cur = IntArray(b.length + 1)
        cur[0] = i
        for (j in 1..b.length) {
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        prev = cur
    }
    return prev[b.length]
}

/** Score de ressemblance entre 0 et 1, tolérant aux fautes de la reconnaissance vocale. */
fun similarity(query: String, candidate: String): Double {
    val q = query.normalized().replace(" ", "")
    val c = candidate.normalized().replace(" ", "")
    if (q.isEmpty() || c.isEmpty()) return 0.0
    if (q == c) return 1.0
    val words = candidate.normalized().split(' ')
    if (query.normalized() in words) return 0.92
    if (q.length >= 3 && c.startsWith(q)) return 0.9
    if (q.length >= 4 && c.contains(q)) return 0.82
    if (c.length >= 4 && q.contains(c)) return 0.75
    return 1.0 - levenshtein(q, c).toDouble() / maxOf(q.length, c.length)
}

/** Meilleur candidat, ou null si rien ne ressemble assez. */
fun <T> List<T>.bestMatch(query: String, min: Double = 0.68, name: (T) -> String): T? =
    map { it to similarity(query, name(it)) }.filter { it.second >= min }.maxByOrNull { it.second }?.first

private val zone: ZoneId get() = ZoneId.systemDefault()

fun Long.formatDateTime(): String {
    val t = LocalDateTime.ofInstant(Instant.ofEpochMilli(this), zone)
    val hour = t.format(DateTimeFormatter.ofPattern("HH:mm"))
    val today = LocalDate.now()
    return when (t.toLocalDate()) {
        today -> "aujourd'hui à $hour"
        today.plusDays(1) -> "demain à $hour"
        today.minusDays(1) -> "hier à $hour"
        else -> t.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)) + " à $hour"
    }
}

fun nowForPrompt(): String =
    LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.FRENCH)) + " (${zone.id})"

/** Accepte 2026-05-04T18:30, 2026-05-04 18:30, avec ou sans secondes / fuseau. */
fun parseLocalDateTime(text: String): Long? {
    val t = text.trim().replace(' ', 'T')
    runCatching { return java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli() }
    runCatching { return LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli() }
    runCatching { return LocalDate.parse(t).atStartOfDay(zone).toInstant().toEpochMilli() }
    return null
}

fun formatDuration(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = totalSeconds % 3600 / 60
    val s = totalSeconds % 60
    fun unit(n: Long, word: String) = if (n == 0L) null else "$n $word" + if (n > 1) "s" else ""
    return listOfNotNull(unit(h, "heure"), unit(m, "minute"), unit(s, "seconde")).joinToString(" ").ifEmpty { "0 seconde" }
}

/** Retire la mise en forme et ce qui se lit mal à voix haute. */
fun String.forSpeech(): String = this
    .replace(Regex("```[\\s\\S]*?```"), " (extrait de code affiché à l'écran) ")
    .replace(Regex("\\[([^\\]]+)\\]\\([^)]*\\)"), "$1")
    .replace(Regex("https?://\\S+"), "")
    .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
    .replace(Regex("(?m)^\\s*[-*•]\\s+"), "")
    .replace(Regex("[*_`~|>]"), "")
    .replace(Regex("\\b(\\d{1,2})[:h](\\d{2})\\b")) { m ->
        val minutes = m.groupValues[2].toInt()
        "${m.groupValues[1].toInt()} heures" + if (minutes == 0) "" else " $minutes"
    }
    .replace(Regex("(?<=\\d)\\s?°\\s?C?"), " degrés")
    .replace(Regex("(?<=\\d)\\s?%"), " pour cent")
    .replace(Regex("(?<=\\d)\\s?€"), " euros")
    .replace(Regex("(?<=\\d)\\s?km/h"), " kilomètres heure")
    .replace(Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}\\x{200D}]"), "")
    .replace(Regex("[ \\t]+"), " ")
    .trim()
