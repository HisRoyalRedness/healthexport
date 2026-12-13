package nz.home.healthexport

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import nz.home.healthexport.core.nextOccurrence
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

class ExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val trigger = Trigger.valueOf(inputData.getString(KEY_TRIGGER) ?: Trigger.SCHEDULED.name)
        val prefs = Prefs(applicationContext)
        val exporter = Exporter(applicationContext)
        val result = try {
            val message = exporter.run(trigger)
            record(prefs, trigger, "ok", message)
            Result.success()
        } catch (e: NeedsSignInException) {
            record(prefs, trigger, "failed", e.message!!)
            notifyFailure(applicationContext, e.message!!)
            Result.failure()
        } catch (e: Exception) {
            val message = e.message ?: e.toString()
            if (runAttemptCount < MAX_RETRIES) {
                record(prefs, trigger, "retrying", message)
                return Result.retry()
            }
            record(prefs, trigger, "failed", message)
            exporter.logFailure(trigger, e)
            notifyFailure(applicationContext, message)
            Result.failure()
        }
        if (trigger == Trigger.SCHEDULED) {
            // Book tomorrow's run, chained after this one. A failed chain link would fail its
            // child too, so a handled failure (already logged and notified) reports success.
            scheduleNext(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
            return Result.success()
        }
        return result
    }

    private fun record(prefs: Prefs, trigger: Trigger, result: String, message: String) {
        prefs.lastRunTime = ZonedDateTime.now().withNano(0).toString()
        prefs.lastRunTrigger = trigger.label
        prefs.lastRunResult = result
        prefs.lastRunMessage = message
    }

    companion object {
        const val KEY_TRIGGER = "trigger"
        /** One-time work, re-booked by each run for the next occurrence of the chosen local time. */
        const val DAILY = "daily-export-at-time"
        private const val OLD_PERIODIC = "daily-export" // v0.1.0's 24-hour periodic work
        const val NOW = "export-now"
        private const val MAX_RETRIES = 3
        private const val CHANNEL = "export"

        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** The next occurrence of the chosen time, local wall-clock time (so daylight saving doesn't shift it). */
        fun nextRunTime(context: Context, now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime {
            val prefs = Prefs(context)
            return nextOccurrence(now, LocalTime.of(prefs.exportHour, prefs.exportMinute))
        }

        /** On app start: keep an existing booking, or make one. */
        fun scheduleDaily(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(OLD_PERIODIC)
            scheduleNext(context, ExistingWorkPolicy.KEEP)
        }

        /** After the export time is changed: replace the booking. */
        fun reschedule(context: Context) = scheduleNext(context, ExistingWorkPolicy.REPLACE)

        private fun scheduleNext(context: Context, policy: ExistingWorkPolicy) {
            val now = ZonedDateTime.now()
            val delay = Duration.between(now, nextRunTime(context, now))
            val request = OneTimeWorkRequestBuilder<ExportWorker>()
                .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
                .setConstraints(network)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .setInputData(workDataOf(KEY_TRIGGER to Trigger.SCHEDULED.name))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(DAILY, policy, request)
        }

        /** Export now (MANUAL, last 7 days) or a full re-export (FULL). */
        fun runNow(context: Context, trigger: Trigger) {
            val request = OneTimeWorkRequestBuilder<ExportWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(network)
                .setInputData(workDataOf(KEY_TRIGGER to trigger.name))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
        }

        fun notifyFailure(context: Context, message: String) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Export problems", NotificationManager.IMPORTANCE_DEFAULT),
            )
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("Health export failed")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(1, n)
        }
    }
}
