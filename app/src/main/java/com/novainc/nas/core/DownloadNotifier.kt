package com.novainc.nas.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.novainc.nas.MainActivity
import com.novainc.nas.R
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Pure progress maths for download notifications, unit tested. */
object ProgressText {
    fun percent(downloaded: Long, total: Long): Int =
        if (total <= 0) 0 else ((downloaded * 100) / total).toInt().coerceIn(0, 100)

    fun etaSeconds(downloaded: Long, total: Long, bytesPerSecond: Double): Long? {
        if (bytesPerSecond <= 0.0 || total <= 0 || downloaded >= total) return null
        return ((total - downloaded) / bytesPerSecond).toLong()
    }

    fun etaLabel(seconds: Long): String = when {
        seconds < 8 -> "almost done"
        seconds < 60 -> "about $seconds sec left"
        seconds < 3600 -> "about ${(seconds + 59) / 60} min left"
        else -> "about ${(seconds + 3599) / 3600} hr left"
    }

    fun sizeLabel(bytes: Long): String = when {
        bytes < 1000 -> "$bytes B"
        bytes < 1000 * 1000 -> "${bytes / 1000} KB"
        bytes < 1000 * 1000 * 1000 -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
        else -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    }
}

/** Cancellation flags for in flight downloads, keyed by package.
 *  The notification cancel action and any future in app cancel
 *  button set the flag; the downloader checks it as bytes land. */
object DownloadControl {
    private val flags = ConcurrentHashMap<String, Boolean>()
    fun clear(pkg: String) { flags.remove(pkg) }
    fun cancel(pkg: String) { flags[pkg] = true }
    fun isCancelled(pkg: String): Boolean = flags[pkg] == true
}

/** Receives the cancel action from a download notification. */
class DownloadControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pkg = intent?.getStringExtra(DownloadNotifier.EXTRA_PACKAGE) ?: return
        DownloadControl.cancel(pkg)
    }
}

/**
 * Play Store style download notifications (owner's order
 * 2026-12-02): a live progress notification in the shade and on
 * the lock screen for every download NAS runs, foreground or
 * background, carrying the bar, the percent, the bytes landed of
 * the total, and the estimated time left computed from the real
 * running speed. A cancel action rides on the notification. When
 * several downloads run at once they group under one summary.
 * The phases after the download (verifying, installing) reuse
 * the same notification so the owner watches one thread from
 * start to finish.
 */
object DownloadNotifier {
    const val EXTRA_PACKAGE = "pkg"
    private const val CHANNEL = "nas-downloads"
    private const val GROUP = "nas-downloads-group"
    private const val SUMMARY_ID = 10999

    private class Track(var lastBytes: Long, var lastAt: Long, var speed: Double, var lastPostAt: Long)
    private val tracks = HashMap<String, Track>()

    private fun idFor(pkg: String) = 11_000 + (pkg.hashCode() and 0x3FF)

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) == null) {
                val ch = NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
                ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                nm.createNotificationChannel(ch)
            }
        }
    }

    @Synchronized
    fun begin(context: Context, pkg: String, name: String) {
        tracks[pkg] = Track(0L, System.currentTimeMillis(), 0.0, 0L)
        post(context, pkg, name, "Starting download", null)
    }

    @Synchronized
    fun progress(context: Context, pkg: String, name: String, downloaded: Long, total: Long) {
        val now = System.currentTimeMillis()
        val t = tracks.getOrPut(pkg) { Track(downloaded, now, 0.0, 0L) }
        val dt = (now - t.lastAt) / 1000.0
        if (dt > 0.2) {
            val inst = (downloaded - t.lastBytes) / dt
            if (inst >= 0) t.speed = if (t.speed == 0.0) inst else t.speed * 0.65 + inst * 0.35
            t.lastBytes = downloaded
            t.lastAt = now
        }
        val pct = ProgressText.percent(downloaded, total)
        if (now - t.lastPostAt < 450 && pct < 100) return
        t.lastPostAt = now
        val eta = if (total > 0 && downloaded > total / 20)
            ProgressText.etaSeconds(downloaded, total, t.speed) else null
        val text = StringBuilder()
            .append(ProgressText.sizeLabel(downloaded))
            .append(" of ")
            .append(ProgressText.sizeLabel(total))
            .append(", ")
            .append(pct).append("%")
        if (eta != null) text.append(", ").append(ProgressText.etaLabel(eta))
        post(context, pkg, name, text.toString(), pct)
    }

    @Synchronized
    fun phase(context: Context, pkg: String, name: String, label: String) {
        post(context, pkg, name, label, null)
    }

    @Synchronized
    fun finish(context: Context, pkg: String) {
        tracks.remove(pkg)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        try { nm.cancel(idFor(pkg)) } catch (e: Exception) { }
        refreshSummary(context)
    }

    @Synchronized
    fun failed(context: Context, pkg: String, name: String, reason: String) {
        finish(context, pkg)
        Notifier.notify(context, "Update failed", "$name: $reason")
    }

    private fun refreshSummary(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (tracks.size < 2) {
            try { nm.cancel(SUMMARY_ID) } catch (e: Exception) { }
            return
        }
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("NAS downloads")
            .setContentText("${tracks.size} downloads in progress")
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        try { nm.notify(SUMMARY_ID, n) } catch (e: SecurityException) { }
    }

    private fun post(context: Context, pkg: String, name: String, text: String, pct: Int?) {
        ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, "updates")
        }
        val openPending = PendingIntent.getActivity(
            context, idFor(pkg), openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = Intent(context, DownloadControlReceiver::class.java).apply {
            putExtra(EXTRA_PACKAGE, pkg)
        }
        val cancelPending = PendingIntent.getBroadcast(
            context, idFor(pkg) + 500_000, cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Downloading $name")
            .setContentText(text)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setGroup(GROUP)
        if (pct != null) {
            b.setProgress(100, pct, false)
            b.addAction(0, "Cancel", cancelPending)
        } else {
            b.setProgress(0, 0, true)
        }
        try { nm.notify(idFor(pkg), b.build()) } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted; the in app queue still shows it.
        }
        refreshSummary(context)
    }
}
