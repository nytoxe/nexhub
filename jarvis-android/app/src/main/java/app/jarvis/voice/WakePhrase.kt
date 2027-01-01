package app.jarvis.voice

import app.jarvis.core.normalized

/**
 * Traduit un mot d'activation français en phonèmes compris par le modèle de
 * détection (notation ARPAbet). « Jarvis » a des variantes dédiées, car il se
 * prononce aussi bien à la française (« jarvisse ») qu'à l'anglaise (« djarvis »).
 */
object WakePhrase {
    private val jarvis = listOf(
        "ZH AA1 R V IY1 S", "ZH AA1 R V IY0 S", "ZH AA1 R V IH1 S", "ZH AA1 R V IH0 S",
        "JH AA1 R V IY1 S", "JH AA1 R V IY0 S", "JH AA1 R V IH0 S", "JH AA1 R V AH0 S",
        "ZH AE1 R V IY1 S", "JH AE1 R V IY0 S",
    )

    /** Règles d'orthographe, de la plus longue à la plus courte. */
    private val rules = listOf(
        "eau" to "OW1", "ille" to "IY1 Y", "tion" to "S Y OW1 N", "ch" to "SH", "ph" to "F", "th" to "T", "gn" to "N Y",
        "qu" to "K", "ck" to "K", "ou" to "UW1", "oi" to "W AA1", "au" to "OW1", "ai" to "EH1", "ei" to "EH1", "eu" to "ER1",
        "an" to "AA1 N", "en" to "AA1 N", "on" to "OW1 N", "in" to "AE1 N", "un" to "AH1 N", "ay" to "EY1", "ey" to "EY1",
        "ge" to "ZH EH1", "gi" to "ZH IY1", "ce" to "S EH1", "ci" to "S IY1",
        "ss" to "S", "ll" to "L", "mm" to "M", "nn" to "N", "tt" to "T", "rr" to "R", "pp" to "P", "ff" to "F",
        "a" to "AA1", "e" to "EH1", "i" to "IY1", "o" to "OW1", "u" to "UW1", "y" to "IY1",
        "b" to "B", "c" to "K", "d" to "D", "f" to "F", "g" to "G", "h" to "", "j" to "ZH", "k" to "K", "l" to "L", "m" to "M",
        "n" to "N", "p" to "P", "q" to "K", "r" to "R", "s" to "S", "t" to "T", "v" to "V", "w" to "W", "x" to "K S", "z" to "Z",
    )

    private fun word(w: String): String {
        val out = mutableListOf<String>()
        var rest = if (w.length > 3 && w.endsWith("e")) w.dropLast(1) else w
        while (rest.isNotEmpty()) {
            val rule = rules.firstOrNull { rest.startsWith(it.first) }
            if (rule == null) { rest = rest.drop(1); continue }
            if (rule.second.isNotEmpty()) out += rule.second
            rest = rest.drop(rule.first.length)
        }
        return out.joinToString(" ")
    }

    fun isValid(phrase: String): Boolean = phrase.normalized().let { p -> p.length in 4..30 && p.none { it.isDigit() } }

    /** Contenu du fichier de mots-clés de sherpa-onnx. */
    fun keywords(phrase: String): String {
        val words = phrase.normalized().split(' ').filter { it.isNotBlank() }
        var variants = listOf("")
        for (w in words) {
            val options = if (w == "jarvis") jarvis else listOf(word(w))
            variants = variants.flatMap { v -> options.map { "$v $it".trim() } }
        }
        val loose = variants.flatMap { listOf(it, it.replace("ZH ", "JH ")) }.distinct()
        return loose.filter { it.isNotBlank() }.joinToString("\n") { "$it @WAKE" } + "\n"
    }

    private val leftovers = setOf("vis", "vise", "visse", "is", "s", "rvis", "arvis", "ce")

    /** Sans détection préalable : n'enlève que le mot d'activation prononcé clairement en tête. */
    fun stripIfPresent(text: String, phrase: String): String {
        val first = text.trim().substringBefore(' ').normalized().replace(" ", "")
        val wake = phrase.normalized().substringBefore(' ')
        return if (first.length >= 4 && app.jarvis.core.levenshtein(first, wake) <= 1) strip(text, phrase) else text
    }

    /** Enlève le mot d'activation (ou sa fin) du début de la phrase transcrite. */
    fun strip(text: String, phrase: String): String {
        val wake = phrase.normalized().split(' ')
        var words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        var removed = 0
        while (words.isNotEmpty() && removed < wake.size + 1) {
            val w = words.first().normalized().replace(" ", "")
            val close = wake.any { t ->
                app.jarvis.core.levenshtein(w, t) <= if (t.length >= 6) 2 else 1
            }
            if (w.isEmpty() || close || (removed == 0 && w in leftovers)) { words = words.drop(1); removed++ } else break
        }
        return words.joinToString(" ").trimStart(',', '.', '!', '?', ' ').replaceFirstChar { it.uppercase() }
    }
}
