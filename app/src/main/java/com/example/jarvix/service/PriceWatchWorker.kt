package com.example.jarvix.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.jarvix.MainActivity
import com.example.jarvix.R
import com.example.jarvix.data.database.MemoryDatabase
import java.util.concurrent.TimeUnit

/**
 * WorkManager reminder worker for Price Watches.
 * Android prohibits covert background AccessibilityService screen scraping while locked,
 * so this posts a 1-tap notification that launches JarviX directly into the live comparison check.
 */
class PriceWatchWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val dao = MemoryDatabase.getDatabase(applicationContext).priceHistoryDao()
        val watches = dao.getActiveWatches()
        if (watches.isEmpty()) return Result.success()

        ensureChannel(applicationContext)
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return Result.success()

        watches.take(3).forEach { watch ->
            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(JarvixTileService.EXTRA_INITIAL_COMMAND, watch.goal)
            }
            val pi = PendingIntent.getActivity(
                applicationContext,
                watch.id + 4000,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val prevText = watch.lastBestPriceInr?.let { "Last best: ₹$it" } ?: "Tap to compare live prices"
            val targetText = watch.targetPriceInr?.let { " • Target: ≤ ₹$it" }.orEmpty()
            val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Price Watch: ${watch.goal.take(48)}")
                .setContentText("$prevText$targetText")
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(watch.id + 4000, notif)
        }
        return Result.success()
    }

    companion object {
        private const val CHANNEL_ID = "jarvix_price_watches"
        private const val UNIQUE_WORK_NAME = "jarvix_price_watch_periodic"

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Price Watch Reminders",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "1-tap reminders to re-check tracked grocery or flight prices"
                }
                nm.createNotificationChannel(channel)
            }
        }

        fun schedule(context: Context, intervalHours: Long = 24L) {
            val safeHours = intervalHours.coerceAtLeast(1L)
            val req = PeriodicWorkRequestBuilder<PriceWatchWorker>(safeHours, TimeUnit.HOURS).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }
    }
}
