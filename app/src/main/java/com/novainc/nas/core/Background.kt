package com.novainc.nas.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.novainc.nas.store.RegistryClient
import com.novainc.nas.store.Store
import java.util.concurrent.TimeUnit

/** Background update checks (spec §18): WorkManager periodic (~6h) as the
 *  floor, boot re-registration, and immediate checks on app open and on
 *  push triggers (the trigger path calls [UpdateCheckWorker] one-off work
 *  via [Background.scheduleImmediateCheck]). */
class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = Store(applicationContext)
        val client = RegistryClient(store)
        return try {
            when (val fetch = client.fetchAndCache()) {
                is RegistryClient.FetchResult.Failed -> {
                    store.log("check", null, "Background check failed: ${fetch.reason}")
                    Result.retry()
                }
                is RegistryClient.FetchResult.Ok -> {
                    val updater = Updater(applicationContext, store)
                    val views = updater.computeViews(fetch.registry)
                    var notified = false
                    for (view in views) {
                        if (!view.updateAvailable) continue
                        val auto = view.managedByNas && store.autoUpdateFor(view.app.packageName)
                        if (auto) {
                            val r = updater.updateApp(view, userInitiated = false)
                            if (r.outcome == Updater.FlowOutcome.INSTALLED) {
                                Notifier.notify(applicationContext, "Updated automatically",
                                    "${view.app.displayName} updated to ${(view.build ?: view.app.latest).versionName}")
                            }
                        } else if (!notified) {
                            Notifier.notify(applicationContext, "Update available",
                                "${view.app.displayName} ${(view.build ?: view.app.latest).versionName} is ready in NAS")
                            notified = true
                        }
                    }
                    store.log("check", null, "Background check complete: ${views.count { it.updateAvailable }} update(s) pending")
                    Result.success()
                }
            }
        } catch (e: Exception) {
            store.log("check", null, "Background check error: ${e.message}")
            Result.retry()
        }
    }
}

object Background {
    private const val PERIODIC = "nas-periodic-check"

    fun schedulePeriodic(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun scheduleImmediateCheck(context: Context) {
        val request = androidx.work.OneTimeWorkRequestBuilder<UpdateCheckWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("nas-immediate-check", androidx.work.ExistingWorkPolicy.REPLACE, request)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            Background.schedulePeriodic(context)
            Background.scheduleImmediateCheck(context)
            Store(context).log("info", null, "Boot completed, update checks re-registered")
        }
    }
}
