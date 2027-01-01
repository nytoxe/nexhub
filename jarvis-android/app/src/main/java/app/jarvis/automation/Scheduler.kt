package app.jarvis.automation

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.jarvis.JarvisApp
import app.jarvis.MainActivity
import app.jarvis.R
import app.jarvis.assistant.JarvisService
import app.jarvis.core.Channels
import app.jarvis.core.formatDateTime
import app.jarvis.data.JarvisDb
import app.jarvis.data.Schedule
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/** Minuteurs et rappels : alarmes Android exactes, conservées après un redémarrage. */
class Scheduler(private val context: Context, private val db: JarvisDb) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    suspend fun add(s: Schedule): Schedule {
        if (!notifications.areNotificationsEnabled()) fail("Les notifications de JARVIS sont bloquées : rien ne pourrait sonner. Autorisez-les dans la mise en route.")
        val saved = s.copy(id = db.schedules().insert(s))
        arm(saved)
        return saved
    }

    suspend fun cancel(id: Long): Schedule? {
        val s = db.schedules().get(id)?.takeIf { it.active } ?: return null
        db.schedules().update(s.copy(active = false))
        alarms.cancel(fireIntent(id))
        notifications.cancel(TAG, id.toInt())
        return s
    }

    /** Replace toutes les alarmes (démarrage du téléphone, mise à jour, changement d'heure). */
    suspend fun rearmAll() = db.schedules().listActive().forEach { arm(it) }

    private fun arm(s: Schedule) {
        val show = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        when {
            !alarms.canSchedule() -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.triggerAt, fireIntent(s.id))
            // setAlarmClock est le mode le plus fiable face aux économies d'énergie.
            s.kind == TIMER -> alarms.setAlarmClock(AlarmManager.AlarmClockInfo(s.triggerAt, show), fireIntent(s.id))
            else -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.triggerAt, fireIntent(s.id))
        }
        if (s.kind == TIMER && s.triggerAt > System.currentTimeMillis()) {
            notifications.notify(TAG, s.id.toInt(), Notification.Builder(context, Channels.TIMER_RUNNING)
                .setSmallIcon(R.drawable.ic_timer).setContentTitle(s.label).setWhen(s.triggerAt).setShowWhen(true)
                .setUsesChronometer(true).setChronometerCountDown(true).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(show)
                .addAction(Notification.Action.Builder(null, "Annuler", stopIntent(s.id)).build())
                .setTimeoutAfter(s.triggerAt - System.currentTimeMillis() + 60_000).build())
        }
    }

    private fun AlarmManager.canSchedule() = android.os.Build.VERSION.SDK_INT < 31 || canScheduleExactAlarms()

    private fun fireIntent(id: Long) = PendingIntent.getBroadcast(context, id.toInt(),
        Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.FIRE).putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun stopIntent(id: Long) = PendingIntent.getBroadcast(context, id.toInt(),
        Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.STOP).putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    suspend fun fire(id: Long): Schedule? {
        val s = db.schedules().get(id)?.takeIf { it.active } ?: return null
        val show = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val timer = s.kind == TIMER
        val n = Notification.Builder(context, if (timer) Channels.TIMER_DONE else Channels.REMINDERS)
            .setSmallIcon(if (timer) R.drawable.ic_timer else R.drawable.ic_alarm)
            .setContentTitle(if (timer) "Minuteur terminé" else "Rappel").setContentText(s.label)
            .setStyle(Notification.BigTextStyle().bigText(s.label))
            .setCategory(if (timer) Notification.CATEGORY_ALARM else Notification.CATEGORY_REMINDER)
            .setContentIntent(show).setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, if (timer) "Arrêter" else "Fait", stopIntent(id)).build())
            .setDeleteIntent(stopIntent(id))
            .build()
        if (timer) n.flags = n.flags or Notification.FLAG_INSISTENT
        notifications.notify(TAG, id.toInt(), n)
        val next = nextOccurrence(s)
        if (next == null) db.schedules().update(s.copy(active = false))
        else s.copy(triggerAt = next).let { db.schedules().update(it); arm(it) }
        return s
    }

    fun dismiss(id: Long) = notifications.cancel(TAG, id.toInt())

    /** Fait taire tout minuteur en train de sonner. */
    fun silence(): Boolean {
        val ringing = notifications.activeNotifications.filter { it.tag == TAG && it.notification.channelId == Channels.TIMER_DONE }
        ringing.forEach { notifications.cancel(TAG, it.id) }
        return ringing.isNotEmpty()
    }

    private fun nextOccurrence(s: Schedule): Long? {
        val zone = ZoneId.systemDefault()
        var t = Instant.ofEpochMilli(s.triggerAt).atZone(zone)
        do {
            t = when (s.repeat) {
                "DAILY", "WEEKDAYS" -> t.plusDays(1)
                "WEEKLY" -> t.plusWeeks(1)
                else -> return null
            }
        } while (t.toInstant().toEpochMilli() <= System.currentTimeMillis() || (s.repeat == "WEEKDAYS" && t.dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)))
        return t.toInstant().toEpochMilli()
    }

    companion object {
        const val TIMER = "TIMER"
        const val REMINDER = "REMINDER"
        private const val TAG = "schedule"

        fun describe(s: Schedule): String {
            val left = (s.triggerAt - System.currentTimeMillis()) / 1000
            return if (s.kind == TIMER) "${s.label}, encore ${app.jarvis.core.formatDuration(maxOf(0, left))}"
            else "${s.label}, ${s.triggerAt.formatDateTime()}" + when (s.repeat) {
                "DAILY" -> ", chaque jour"; "WEEKDAYS" -> ", du lundi au vendredi"; "WEEKLY" -> ", chaque semaine"; else -> ""
            }
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        val app = context.applicationContext as JarvisApp
        val pending = goAsync()
        app.scope.launch {
            try {
                when (intent.action) {
                    FIRE -> app.scheduler.fire(id)?.let { app.engine.announce(it) }
                    STOP -> { app.scheduler.dismiss(id); app.db.schedules().get(id)?.takeIf { it.active && it.kind == Scheduler.TIMER }?.let { app.scheduler.cancel(id) } }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val FIRE = "app.jarvis.FIRE"
        const val STOP = "app.jarvis.STOP"
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as JarvisApp
        val pending = goAsync()
        app.scope.launch {
            try {
                app.scheduler.rearmAll()
                if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    // Assistant par défaut : JarvisInteractionService relance déjà l'écoute.
                    if (app.settings.value.wakeEnabled && !app.launcher.isDefaultAssistant()) JarvisService.startOrInvite(app)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
