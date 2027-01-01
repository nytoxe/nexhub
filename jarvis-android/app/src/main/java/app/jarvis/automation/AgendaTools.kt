package app.jarvis.automation

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import app.jarvis.core.formatDateTime
import app.jarvis.core.formatDuration
import app.jarvis.core.parseLocalDateTime
import app.jarvis.data.JarvisDb
import app.jarvis.data.Memory
import app.jarvis.data.Schedule
import app.jarvis.data.Task
import app.jarvis.core.normalized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.TimeZone

/** Minuteurs, rappels, tâches, agenda Android et mémoire personnelle. */
class AgendaTools(private val context: Context, private val db: JarvisDb, private val scheduler: Scheduler) {

    private fun date(text: String) = parseLocalDateTime(text) ?: fail("Date illisible : $text. Format attendu : 2026-05-04T18:30")

    val tools = listOf(
        tool("create_timer", Group.AGENDA, "Lance un minuteur qui sonne à la fin, sans quitter l'application en cours.", { "Minuteur de ${formatDuration(it.long("seconds"))}" },
            params = { num("seconds", "Durée totale en secondes"); str("label", "Nom du minuteur", required = false) }) { a ->
            val seconds = a.long("seconds")
            if (seconds !in 1..86_400) fail("La durée doit être comprise entre 1 seconde et 24 heures.")
            val s = scheduler.add(Schedule(kind = Scheduler.TIMER, label = a.opt("label") ?: "Minuteur de ${formatDuration(seconds)}", triggerAt = System.currentTimeMillis() + seconds * 1000))
            "Minuteur lancé (identifiant ${s.id}) : fin ${s.triggerAt.formatDateTime()}."
        },

        tool("create_reminder", Group.AGENDA, "Programme un rappel à une date et une heure.", { "Rappel : ${it.str("text")}" },
            params = {
                str("text", "Ce qu'il faut rappeler"); str("when", "Date et heure locales, format 2026-05-04T18:30")
                choice("repeat", "Répétition", "NONE", "DAILY", "WEEKDAYS", "WEEKLY", required = false)
            }) { a ->
            val at = date(a.str("when"))
            if (at < System.currentTimeMillis() - 30_000) fail("Cette date est déjà passée (${at.formatDateTime()}).")
            confirmIfTainted("Créer le rappel « ${a.str("text")} », ${at.formatDateTime()}")
            val s = scheduler.add(Schedule(kind = Scheduler.REMINDER, label = a.str("text"), triggerAt = at, repeat = a.opt("repeat") ?: "NONE"))
            "Rappel programmé (identifiant ${s.id}) : ${Scheduler.describe(s)}."
        },

        tool("list_timers_and_reminders", Group.AGENDA, "Liste les minuteurs en cours et les rappels à venir.", { "Minuteurs et rappels" }) {
            db.schedules().listActive().joinToString("\n") { "[${it.id}] ${if (it.kind == Scheduler.TIMER) "Minuteur" else "Rappel"} : ${Scheduler.describe(it)}" }.ifEmpty { "Aucun minuteur ni rappel en cours." }
        },

        tool("cancel_timer_or_reminder", Group.AGENDA, "Annule un minuteur ou un rappel. Obtenir l'identifiant avec list_timers_and_reminders.", { "Annuler le minuteur ou rappel ${it.long("id")}" },
            params = { num("id", "Identifiant") }) { a ->
            val s = scheduler.cancel(a.long("id")) ?: fail("Aucun minuteur ni rappel actif avec cet identifiant.")
            "Annulé : ${s.label}."
        },

        tool("add_task", Group.AGENDA, "Ajoute une tâche à la liste de tâches de JARVIS.", { "Ajouter la tâche « ${it.str("title")} »" },
            params = { str("title", "Intitulé"); str("due", "Échéance, format 2026-05-04T18:30 ou 2026-05-04", required = false) }) { a ->
            confirmIfTainted("Ajouter la tâche « ${a.str("title")} »")
            val id = db.tasks().insert(Task(title = a.str("title"), dueAt = a.opt("due")?.let(::date)))
            "Tâche ajoutée (identifiant $id)."
        },

        tool("list_tasks", Group.AGENDA, "Liste les tâches.", { "Consulter les tâches" }, params = { bool("include_done", "Inclure les tâches terminées", required = false) }) { a ->
            db.tasks().list().filter { a.boolOpt("include_done") == true || !it.done }
                .joinToString("\n") { "[${it.id}] ${if (it.done) "(terminée) " else ""}${it.title}${it.dueAt?.let { d -> ", pour ${d.formatDateTime()}" } ?: ""}" }.ifEmpty { "Aucune tâche." }
        },

        tool("update_task", Group.AGENDA, "Modifie, termine ou supprime une tâche. Obtenir l'identifiant avec list_tasks.", { a -> when { a.boolOpt("delete") == true -> "Supprimer une tâche"; a.boolOpt("done") == true -> "Terminer une tâche"; else -> "Modifier une tâche" } },
            params = {
                num("id", "Identifiant"); str("title", "Nouvel intitulé", required = false); str("due", "Nouvelle échéance, format 2026-05-04T18:30", required = false)
                bool("done", "true si terminée", required = false); bool("delete", "true pour supprimer", required = false)
            }) { a ->
            val t = db.tasks().get(a.long("id")) ?: fail("Aucune tâche avec cet identifiant.")
            confirmIfTainted("Modifier la tâche « ${t.title} »")
            if (a.boolOpt("delete") == true) { db.tasks().delete(t); "Tâche supprimée : ${t.title}." }
            else {
                val n = t.copy(title = a.opt("title") ?: t.title, dueAt = a.opt("due")?.let(::date) ?: t.dueAt, done = a.boolOpt("done") ?: t.done)
                db.tasks().update(n)
                "Tâche mise à jour : ${n.title}${if (n.done) " (terminée)" else ""}."
            }
        },

        // --- Agenda Android ---
        tool("list_calendar_events", Group.CALENDAR, "Lit les évènements de l'agenda du téléphone sur une période.", { "Consulter l'agenda" }, untrusted = true,
            params = { str("from", "Début, format 2026-05-04T00:00"); str("to", "Fin, format 2026-05-05T00:00") }) { a -> events(date(a.str("from")), date(a.str("to"))) },

        tool("create_calendar_event", Group.CALENDAR, "Ajoute un évènement à l'agenda du téléphone.", { "Évènement « ${it.str("title")} »" },
            params = { str("title", "Titre"); str("start", "Début, format 2026-05-04T18:30"); str("end", "Fin ; une heure après le début si absent", required = false); str("location", "Lieu", required = false) }) { a ->
            val start = date(a.str("start"))
            val end = a.opt("end")?.let(::date) ?: (start + 3_600_000)
            if (end < start) fail("La fin est avant le début.")
            permission(Manifest.permission.WRITE_CALENDAR)
            requireConfirmation("Ajouter à l'agenda : « ${a.str("title")} », ${start.formatDateTime()}")
            createEvent(a.str("title"), start, end, a.opt("location"))
        },

        // --- Mémoire ---
        tool("save_memory", Group.MEMORY, "Enregistre durablement une information utile sur l'utilisateur.", { "Mémoriser une information" },
            params = {
                choice("category", "Type d'information", "PREFERENCE", "INFO", "PROJET", "CONTACT", "PERSO")
                str("content", "Information, en une phrase autonome")
            }) { a ->
            confirmIfTainted("Mémoriser : « ${a.str("content")} »")
            val id = db.memories().insert(Memory(category = a.str("category"), content = a.str("content")))
            "Mémorisé (identifiant $id)."
        },
        tool("update_memory", Group.MEMORY, "Corrige ou supprime un souvenir existant.", { if (it.boolOpt("delete") == true) "Oublier une information" else "Corriger un souvenir" },
            params = { num("id", "Identifiant du souvenir"); str("content", "Nouveau contenu", required = false); bool("delete", "true pour l'effacer", required = false) }) { a ->
            val m = db.memories().get(a.long("id")) ?: fail("Aucun souvenir avec cet identifiant.")
            confirmIfTainted("Modifier le souvenir « ${m.content} »")
            if (a.boolOpt("delete") == true) { db.memories().delete(m); "Oublié : ${m.content}" }
            else { db.memories().update(m.copy(content = a.str("content"), updatedAt = System.currentTimeMillis())); "Souvenir mis à jour." }
        },
        tool("search_memory", Group.MEMORY, "Cherche dans tous les souvenirs et dans les conversations passées.", { "Chercher « ${it.str("query")} » en mémoire" }, untrusted = true,
            params = { str("query", "Un ou deux mots-clés") }) { a ->
            val words = a.str("query").normalized().split(' ').filter { it.length > 2 }
            val mem = db.memories().list().filter { m -> words.any { it in m.content.normalized() } }.take(20).map { "Souvenir [${it.id}] ${it.category} : ${it.content}" }
            val past = db.conversations().search(a.str("query")).take(8).map { "${it.createdAt.formatDateTime()}, ${if (it.role == "user") "l'utilisateur" else "JARVIS"} : ${it.text.take(240)}" }
            (mem + past).joinToString("\n").ifEmpty { "Rien trouvé à ce sujet." }
        },
    )

    private fun permission(name: String) {
        if (context.checkSelfPermission(name) != PackageManager.PERMISSION_GRANTED) fail("L'accès à l'agenda n'est pas autorisé (écran Services de JARVIS).")
    }

    private suspend fun events(from: Long, to: Long): String = withContext(Dispatchers.IO) {
        permission(Manifest.permission.READ_CALENDAR)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().let { ContentUris.appendId(it, from); ContentUris.appendId(it, to); it.build() }
        val out = mutableListOf<String>()
        context.contentResolver.query(uri, arrayOf(
            CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION), null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
            while (c.moveToNext() && out.size < 60) {
                val place = c.getString(4)?.takeIf { it.isNotBlank() }?.let { ", lieu : $it" }.orEmpty()
                val begin = c.getLong(1)
                val time = if (c.getInt(3) == 1) begin.formatDateTime().substringBeforeLast(" à ") + ", toute la journée"
                else "${begin.formatDateTime()} (durée ${formatDuration((c.getLong(2) - begin) / 1000)})"
                out += "${c.getString(0) ?: "Sans titre"} : $time$place"
            }
        }
        out.joinToString("\n").ifEmpty { "Aucun évènement sur cette période." }
    }

    private suspend fun createEvent(title: String, start: Long, end: Long, location: String?): String = withContext(Dispatchers.IO) {
        permission(Manifest.permission.READ_CALENDAR)
        val calendar = context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME),
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}", null, "${CalendarContract.Calendars.IS_PRIMARY} DESC")
            ?.use { c -> if (c.moveToFirst()) c.getLong(0) to c.getString(1) else null } ?: fail("Aucun agenda modifiable sur ce téléphone.")
        val inserted = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendar.first); put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DTSTART, start); put(CalendarContract.Events.DTEND, end)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id); location?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
        }) ?: fail("L'agenda a refusé l'évènement.")
        "Évènement ajouté à l'agenda « ${calendar.second} » (${inserted.lastPathSegment}) : $title, ${start.formatDateTime()}."
    }
}
