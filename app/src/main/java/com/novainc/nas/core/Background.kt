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
    override suspend fun doWork(): Result =
        if (CheckEngine.runOnce(applicationContext)) Result.success() else Result.retry()
}

/** One full update check: fetch the signed registry, compute the
 *  views, auto install what is allowed, notify about the rest.
 *  Shared by the WorkManager floor and the guardian service so
 *  the two paths can never drift. Returns true on success. */
object CheckEngine {
    suspend fun runOnce(context: Context): Boolean {
        val store = Store(context)
        val client = RegistryClient(store)
        return try {
            when (val fetch = client.fetchAndCache()) {
                is RegistryClient.FetchResult.Failed -> {
                    store.log("check", null, "Background check failed: ${fetch.reason}")
                    false
                }
                is RegistryClient.FetchResult.Ok -> {
                    val updater = Updater(context, store)
                    val views = updater.computeViews(fetch.registry)
                    var notified = false
                    for (view in views) {
                        if (!view.updateAvailable) continue
                        val auto = view.managedByNas && store.autoUpdateFor(view.app.packageName)
                        if (auto) {
                            val r = updater.updateApp(view, userInitiated = false)
                            if (r.outcome == Updater.FlowOutcome.INSTALLED) {
                                Notifier.notify(context, "Updated automatically",
                                    "${view.app.displayName} updated to ${(view.build ?: view.app.latest).versionName}")
                            }
                        } else if (!notified) {
                            Notifier.notify(context, "Update available",
                                "${view.app.displayName} ${(view.build ?: view.app.latest).versionName} is ready in NAS")
                            notified = true
                        }
                    }
                    store.log("check", null, "Background check complete: ${views.count { it.updateAvailable }} update(s) pending")
                    true
                }
            }
        } catch (e: Exception) {
            store.log("check", null, "Background check error: ${e.message}")
            false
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
        // Any wake path also revives the guardian: a push that lands
        // while the guardian is dead should bring the resident
        // checker back, not just run one check.
        GuardianService.start(context)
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
            GuardianService.start(context)
            Store(context).log("info", null, "Boot completed, update checks re-registered")
        }
    }
}
