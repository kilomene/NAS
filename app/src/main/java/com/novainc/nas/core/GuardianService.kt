package com.novainc.nas.core

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.novainc.nas.MainActivity
import com.novainc.nas.store.Store
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pure scheduling decisions for the guardian, unit tested. */
object GuardianPlan {
    const val CHECK_INTERVAL_MS = 45L * 60L * 1000L
    const val RESTART_DELAY_MS = 60_000L
    fun shouldRun(enabled: Boolean): Boolean = enabled
    fun shouldRestart(enabled: Boolean, stopRequested: Boolean): Boolean =
        enabled && !stopRequested
}

/**
 * The guardian: a foreground service that keeps NAS resident so
 * update checks keep running while the phone sleeps. NAS used to
 * ride WorkManager alone, and on the owner's Xiaomi the system
 * freezes the app the moment the screen goes off, so the schedule
 * never fired. A foreground service is the mechanism PhonePilot
 * and AGT already use to stay alive on that phone. The guardian
 * runs the shared CheckEngine itself every 45 minutes, refreshes
 * its notification with the last check time, re-registers the
 * WorkManager floor each cycle, and schedules its own restart
 * whenever it is destroyed or the task is swiped away, unless the
 * owner turned it off in Settings.
 */
class GuardianService : Service() {

    companion object {
        private const val CHANNEL = "nas-guardian"
        private const val NOTIF_ID = 4201

        @Volatile var running: Boolean = false
            private set
        @Volatile var runningSince: Long = 0L
            private set
        @Volatile private var stopRequested = false

        fun start(context: Context) {
            val store = Store(context)
            if (!GuardianPlan.shouldRun(store.loadSettings().guardianEnabled)) return
            stopRequested = false
            try {
                val intent = Intent(context, GuardianService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) { }
        }

        fun stop(context: Context) {
            stopRequested = true
            try { context.stopService(Intent(context, GuardianService::class.java)) } catch (e: Exception) { }
            running = false
            runningSince = 0L
        }

        /** Book a restart through the alarm manager. Exact alarms
         *  when the system allows them, the while idle alarm
         *  otherwise; either way the guardian comes back about a
         *  minute after it dies. */
        fun scheduleRestart(context: Context) {
            val store = Store(context)
            if (!GuardianPlan.shouldRestart(store.loadSettings().guardianEnabled, stopRequested)) return
            try {
                val intent = Intent(context, GuardianRestartReceiver::class.java)
                val pi = PendingIntent.getBroadcast(
                    context, 77, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val am = context.getSystemService(AlarmManager::class.java) ?: return
                val at = SystemClock.elapsedRealtime() + GuardianPlan.RESTART_DELAY_MS
                if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
                }
            } catch (e: Exception) { }
        }
    }

    @Volatile private var loopStop = false
    private var loopThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, "NAS guardian", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val store = Store(this)
        if (!store.loadSettings().guardianEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (runningSince == 0L) runningSince = System.currentTimeMillis()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, buildNotification(store), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, buildNotification(store))
        }
        if (loopThread?.isAlive != true) {
            loopStop = false
            loopThread = Thread { loop() }.apply { isDaemon = true; start() }
        }
        return START_STICKY
    }

    private fun buildNotification(store: Store): Notification {
        val last = store.loadSettings().lastCheckedAt
        val text = if (last == 0L) "Watching for updates"
            else "Watching for updates, last check " +
                SimpleDateFormat("HH:mm", Locale.US).format(Date(last))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("NAS is running")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
    }

    private fun loop() {
        val store = Store(this)
        while (!loopStop) {
            try {
                runBlocking { CheckEngine.runOnce(applicationContext) }
            } catch (e: Exception) { }
            try {
                Background.schedulePeriodic(applicationContext)
                getSystemService(NotificationManager::class.java)
                    ?.notify(NOTIF_ID, buildNotification(store))
            } catch (e: Exception) { }
            var waited = 0L
            while (!loopStop && waited < GuardianPlan.CHECK_INTERVAL_MS) {
                try { Thread.sleep(5_000L) } catch (e: InterruptedException) { return }
                waited += 5_000L
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        scheduleRestart(this)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        loopStop = true
        loopThread?.interrupt()
        running = false
        runningSince = 0L
        scheduleRestart(this)
        super.onDestroy()
    }
}

/** Alarm entry point that brings the guardian back. */
class GuardianRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        GuardianService.start(context)
    }
}
