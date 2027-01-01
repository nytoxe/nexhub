package app.jarvis.core

/** Lit les nombres français écrits en lettres ou en chiffres (0 à 9999). */
object FrenchNumbers {
    private val units = mapOf(
        "zero" to 0, "un" to 1, "une" to 1, "deux" to 2, "trois" to 3, "quatre" to 4, "cinq" to 5, "six" to 6,
        "sept" to 7, "huit" to 8, "neuf" to 9, "dix" to 10, "onze" to 11, "douze" to 12, "treize" to 13,
        "quatorze" to 14, "quinze" to 15, "seize" to 16, "vingt" to 20, "vingts" to 20, "trente" to 30,
        "quarante" to 40, "cinquante" to 50, "soixante" to 60, "septante" to 70, "huitante" to 80, "nonante" to 90,
    )

    /** [text] doit déjà être normalisé. Renvoie null si ce n'est pas entièrement un nombre. */
    fun parse(text: String): Int? {
        val words = text.split(' ', '-').filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        if (words.size == 1) words[0].toIntOrNull()?.let { return it }
        var total = 0
        var current = 0
        var seen = false
        for (w in words) {
            when {
                w == "et" -> if (!seen) return null
                w == "cent" || w == "cents" -> { current = maxOf(1, current) * 100; seen = true }
                w == "mille" -> { total += maxOf(1, current) * 1000; current = 0; seen = true }
                else -> {
                    val v = units[w] ?: w.toIntOrNull() ?: return null
                    // quatre-vingt(s) : multiplication et non addition
                    current = if (v == 20 && current % 100 == 4) current - 4 + 80 else current + v
                    seen = true
                }
            }
        }
        return if (seen) total + current else null
    }

    private const val NUM = "((?:\\d+|[a-z]+)(?: (?:\\d+|[a-z]+)){0,4}?)"
    private val DURATION = Regex("^(?:$NUM (?:heures?|h))?(?: ?(?:et )?$NUM (?:minutes?|min|mn))?(?: ?(?:et )?$NUM (?:secondes?|sec|s))?$")

    /** Durée en secondes à partir d'un texte normalisé : « une heure et quart », « 5 minutes 30 », « 2 min 10 sec ». */
    fun duration(raw: String): Long? {
        val text = raw.trim().replace(Regex("(\\d)(h|min|mn|s|sec)\\b"), "$1 $2")
        when (text) {
            "une demi heure", "demi heure", "une demie heure" -> return 1800
            "un quart d heure", "quart d heure" -> return 900
            "trois quarts d heure" -> return 2700
            "une minute et demie", "une minute et demi" -> return 90
            "une heure et demie", "une heure et demi" -> return 5400
            "une heure et quart" -> return 4500
        }
        Regex("^$NUM (heures?|minutes?) et demie?$").matchEntire(text)?.let { m ->
            val n = parse(m.groupValues[1]) ?: return null
            return if (m.groupValues[2].startsWith("h")) n * 3600L + 1800 else n * 60L + 30
        }
        Regex("^$NUM (heures?|h|minutes?|min) $NUM$").matchEntire(text)?.let { m ->
            val a = parse(m.groupValues[1])
            val b = parse(m.groupValues[3])
            if (a != null && b != null && b < 60) return if (m.groupValues[2].startsWith("h")) a * 3600L + b * 60 else a * 60L + b
        }
        val m = DURATION.matchEntire(text) ?: return null
        var total = 0L
        for ((i, factor) in listOf(1 to 3600L, 2 to 60L, 3 to 1L)) {
            val g = m.groupValues[i]
            if (g.isNotBlank()) total += (parse(g) ?: return null) * factor
        }
        return total.takeIf { it > 0 }
    }
}
