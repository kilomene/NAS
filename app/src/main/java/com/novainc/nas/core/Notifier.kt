package com.novainc.nas.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.novainc.nas.MainActivity
import com.novainc.nas.R

/** Notifications (spec §18.7): update available (tap required), updated
 *  automatically, update failed. No marketing notifications, ever. */
object Notifier {
    private const val CHANNEL = "nas-updates"

    fun notify(context: Context, title: String, text: String, openUpdatesTab: Boolean = true) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (openUpdatesTab) putExtra(MainActivity.EXTRA_OPEN_TAB, "updates")
        }
        val pending = PendingIntent.getActivity(
            context, title.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try { nm.notify(title.hashCode(), n) } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted, the in-app log still records it.
        }
    }

    /** An action notification: tapping it runs [actionIntent]. This is the
     *  guaranteed path for finishing an install that needs the owner's
     *  confirmation while NAS is in the background, where starting the
     *  system's confirmation activity directly is not reliable. */
    fun notifyAction(context: Context, title: String, text: String, actionIntent: Intent, id: Int) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("nas-updates-action", "Finish an update", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val pending = PendingIntent.getActivity(
            context, id, actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, "nas-updates-action")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try { nm.notify(id, n) } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted, the in-app log still records it.
        }
    }
}
