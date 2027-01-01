package app.jarvis.automation

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.jarvis.JarvisApp
import app.jarvis.assistant.JarvisService
import java.util.concurrent.TimeUnit

/** Deux fois par jour : efface l'historique trop ancien, vérifie les alarmes et l'écoute. */
class MaintenanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as JarvisApp
        val s = app.settings.value
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        if (s.historyDays > 0) {
            app.db.conversations().purge(now - s.historyDays * day)
            app.db.actions().purge(now - s.historyDays * day)
        }
        app.db.schedules().purge(now - 7 * day)
        app.scheduler.rearmAll()
        if (s.wakeEnabled && !JarvisService.running) JarvisService.startOrInvite(app)
        return Result.success()
    }

    companion object {
        /** Vérifie régulièrement que l'écoute tourne toujours, au cas où le système l'aurait fermée. */
        private fun watch(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "veille", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<WakeWorker>(15, TimeUnit.MINUTES).build(),
            )
        }

        fun schedule(context: Context) {
            watch(context)
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "maintenance", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<MaintenanceWorker>(12, TimeUnit.HOURS).build(),
            )
        }
    }
}

class WakeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as JarvisApp
        if (app.settings.value.wakeEnabled) JarvisService.startOrInvite(app)
        return Result.success()
    }
}
