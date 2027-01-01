package app.jarvis.ai

import app.jarvis.core.FrenchNumbers
import app.jarvis.core.normalized
import app.jarvis.core.similarity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Raccourcis pour les ordres simples et sans ambiguïté (minuteur, lampe, volume,
 * ouvrir une application…) : exécution immédiate, sans Internet ni clé API. Tout
 * le reste est confié à l'IA.
 */
class LocalCommands(private val appLabels: () -> List<String>) {
    sealed interface Result
    class Run(val tool: String, val args: JsonObject, val reply: String) : Result
    class Say(val text: String) : Result
    data object SilenceTimer : Result
    data object Conversation : Result
    data object Present : Result
    data object End : Result

    private val politeness = Regex("^(?:s il te plait|s il vous plait|stp|est ce que|tu peux|peux tu|pourrais tu|pouvez vous|vous pouvez|allez|vas y|et|alors) | (?:s il te plait|s il vous plait|stp|maintenant|merci)$")
    private val timer = Regex("^(?:(?:re)?(?:met|mets|mettre|mettez|lance|lancer|demarre|demarrer|cree|creer|fais|programme|programmer|declenche) )?(?:moi )?(?:un |le )?(?:minuteur|timer|compte a rebours)(?: de| pour| dans| a)? (.+)$")
    private val stopTimer = Regex("^(?:arrete|arreter|stoppe|stop|coupe|eteins)(?: le| la| l| les| mon)? (?:minuteur|timer|alarme|sonnerie)$")
    private val torchOn = Regex("^(?:allume|allumer|active|mets)(?: moi)?(?: la| le)? (?:lampe(?: torche)?|torche|flash|lumiere du telephone)$")
    private val torchOff = Regex("^(?:eteins|eteindre|eteint|desactive|coupe)(?: la| le)? (?:lampe(?: torche)?|torche|flash|lumiere du telephone)$")
    private val volumeSet = Regex("^(?:met|mets|regle|monte|baisse)(?: moi)? (?:le )?(?:son|volume) a (.+?)(?: pour cent)?$")
    private val volumeUp = Regex("^(?:monte|augmente)(?: un peu)? (?:le )?(?:son|volume)(?: un peu)?$|^plus fort$")
    private val volumeDown = Regex("^(?:baisse|diminue)(?: un peu)? (?:le )?(?:son|volume)(?: un peu)?$|^moins fort$")
    private val mute = Regex("^coupe (?:le )?(?:son|volume)$")
    private val pause = Regex("^(?:met|mets)?(?: la musique| la video)?(?: en| sur)? ?pause$")
    private val resume = Regex("^(?:reprends|relance|remets)(?: la)? (?:lecture|musique|video)$")
    private val next = Regex("^(?:(?:met|mets|passe)(?: a)? )?(?:la )?(?:musique|chanson|piste|video|titre|morceau)? ?(?:suivante?|d apres)$")
    private val open = Regex("^(?:ouvre|ouvrir|lance|lancer|demarre|va sur)(?: moi)?(?: l application| l appli| le jeu)? (.+)$")
    private val time = Regex("^(?:quelle heure est il|il est quelle heure|quelle heure il est|donne moi l heure|l heure)$")
    private val day = Regex("^(?:quel jour (?:sommes nous|on est|est on)|on est quel jour|quelle est la date(?: d aujourd hui)?)$")
    private val conversation = Regex("^(?:lance|commence|demarre|ouvre)(?: moi)? une conversation(?: avec moi)?$|^(?:on discute|discutons|parlons|parle avec moi|discute avec moi)$")
    private val present = Regex("^(?:reveille toi|reveil toi|tu es la|es tu la|t es la|debout|coucou|tu m entends)$")
    private val end = Regex("^(?:stop|arrete|arrete toi|tais toi|silence|merci|merci beaucoup|merci c est tout|c est tout|ce sera tout|au revoir|a plus tard|bonne nuit|laisse tomber|rien|non rien|non merci|fin de la conversation|annule)$")

    fun parse(text: String): Result? {
        var t = text.normalized()
        if (t.isEmpty()) return null
        if (end.matches(t)) return End
        repeat(3) { t = t.replace(politeness, "").trim() }
        fun args(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject(block)

        timer.matchEntire(t)?.let { m ->
            FrenchNumbers.duration(m.groupValues[1])?.let { s ->
                return Run("create_timer", args { put("seconds", s) }, "C'est parti pour ${app.jarvis.core.formatDuration(s)}.")
            }
        }
        if (stopTimer.matches(t)) return SilenceTimer
        if (torchOn.matches(t)) return Run("set_flashlight", args { put("on", true) }, "Lampe allumée.")
        if (torchOff.matches(t)) return Run("set_flashlight", args { put("on", false) }, "Lampe éteinte.")
        volumeSet.matchEntire(t)?.let { m ->
            val v = when (val g = m.groupValues[1]) { "fond", "maximum", "max" -> 100; "moitie", "la moitie" -> 50; else -> FrenchNumbers.parse(g) }
            if (v != null && v in 0..100) return Run("set_volume", args { put("level", v) }, "Volume à $v pour cent.")
        }
        if (volumeUp.matches(t)) return Run("set_volume", args { put("change", 15) }, "Plus fort.")
        if (volumeDown.matches(t)) return Run("set_volume", args { put("change", -15) }, "Moins fort.")
        if (mute.matches(t)) return Run("set_volume", args { put("level", 0) }, "Son coupé.")
        if (pause.matches(t)) return Run("media_control", args { put("action", "pause") }, "Pause demandée.")
        if (resume.matches(t)) return Run("media_control", args { put("action", "lecture") }, "Reprise demandée.")
        if (next.matches(t)) return Run("media_control", args { put("action", "suivant") }, "Suivant.")
        if (time.matches(t)) return Say("Il est ${java.time.LocalTime.now().let { "${it.hour} heures" + if (it.minute == 0) "" else " ${it.minute}" }}.")
        if (day.matches(t)) return Say("Nous sommes le ${java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", java.util.Locale.FRENCH))}.")
        if (conversation.matches(t)) return Conversation
        if (present.matches(t)) return Present
        open.matchEntire(t)?.let { m ->
            val wanted = m.groupValues[1]
            if (wanted.split(' ').size <= 3) {
                val app = appLabels().map { it to similarity(wanted, it) }.maxByOrNull { it.second }
                if (app != null && app.second >= 0.9) return Run("open_app", args { put("name", app.first) }, "J'ouvre ${app.first}.")
            }
        }
        return null
    }
}
