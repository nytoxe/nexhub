package app.jarvis.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager

object Channels {
    const val SERVICE = "service"
    const val RESULTS = "results"
    const val TIMER_RUNNING = "timer_running"
    const val TIMER_DONE = "timer_done"
    const val REMINDERS = "reminders"

    fun create(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: String, importance: Int, setup: NotificationChannel.() -> Unit = {}) =
            NotificationChannel(id, name, importance).apply(setup)
        nm.createNotificationChannels(listOf(
            channel(SERVICE, "Écoute en arrière-plan", NotificationManager.IMPORTANCE_LOW) { setShowBadge(false) },
            channel(RESULTS, "Résultats et alertes", NotificationManager.IMPORTANCE_HIGH),
            channel(TIMER_RUNNING, "Minuteurs en cours", NotificationManager.IMPORTANCE_LOW) { setShowBadge(false) },
            channel(TIMER_DONE, "Fin de minuteur", NotificationManager.IMPORTANCE_HIGH) {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                enableVibration(true)
            },
            channel(REMINDERS, "Rappels", NotificationManager.IMPORTANCE_HIGH) { enableVibration(true) },
        ))
    }
}
