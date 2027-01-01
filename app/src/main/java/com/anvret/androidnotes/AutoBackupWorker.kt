package com.anvret.androidnotes

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.anvret.androidnotes.data.backup.AutoBackupScheduler
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val WORK_NAME = "autoBackup"

private const val TAG = "AutoBackupWorker"

/**
 * Runs the automatic backup in the background (ADR 0006). What it does, and whether it does
 * anything, is decided by `AutoBackup`: this only gives it the time to run.
 */
class AutoBackupWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as AndroidNotesApp).container
        try {
            val outcome = container.autoBackup.run()
            Log.i(TAG, "Automatic backup: $outcome")
        } catch (e: IOException) {
            // The settings could not be read: the next day tries again.
            Log.w(TAG, "Automatic backup not run", e)
        }
        // A failure is shown in the settings. Retrying now would not help a missing folder.
        return Result.success()
    }
}

/** Once a day; the run itself makes sure that it is at most once a day. */
internal class WorkManagerAutoBackupScheduler(private val context: Context) : AutoBackupScheduler {
    override fun schedule() {
        val request =
            PeriodicWorkRequestBuilder<AutoBackupWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}
