package com.novainc.nas.core

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File

/** All installs go through PackageInstaller sessions (spec §5.5).
 *  Silent mode (no user action) is requested only when Android permits it:
 *  API 31+ AND NAS is updating a package it manages (§5.3). First installs
 *  and track switches always show the system confirmation. */
object Installer {
    const val ACTION_INSTALL_RESULT = "com.novainc.nas.INSTALL_RESULT"

    fun canRequestSilent(context: Context, packageName: String, managedByNas: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        if (!managedByNas) return false
        // The OS additionally requires NAS to be the installer of record;
        // PackageInstaller enforces it, if the session cannot go silent,
        // it falls back to a user prompt rather than failing.
        return true
    }

    fun install(context: Context, apk: File, packageName: String, silent: Boolean): Boolean {
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(
                if (silent) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                else PackageInstaller.SessionParams.USER_ACTION_REQUIRED
            )
        }
        val sessionId = pi.createSession(params)
        val session = pi.openSession(sessionId)
        return try {
            session.openWrite("nas.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { input -> input.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(ACTION_INSTALL_RESULT).setPackage(context.packageName)
            intent.putExtra("packageName", packageName)
            val pending = PendingIntent.getBroadcast(
                context, sessionId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
            true
        } catch (e: Exception) {
            try { session.abandon() } catch (_: Exception) {}
            false
        } finally {
            session.close()
        }
    }

    /** Plain-language mapping of PackageInstaller status codes (§10.5). */
    fun describeStatus(status: Int, message: String?): String = when (status) {
        PackageInstaller.STATUS_SUCCESS -> "Installed"
        PackageInstaller.STATUS_FAILURE_ABORTED -> "Installation cancelled"
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Installation blocked by the system"
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Installation conflict, the new build clashes with the installed app"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This build is not compatible with this phone"
        PackageInstaller.STATUS_FAILURE_INVALID -> "The downloaded file is not a valid app package"
        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage space"
        else -> "Installation failed${message?.let { ": $it" } ?: ""}"
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
        val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
            ?: intent.getStringExtra("packageName")
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val store = com.novainc.nas.store.Store(context)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Hand the system's confirmation activity to the user. In
                // the foreground the activity opens directly. In the
                // background that start is not reliable on many phones,
                // so the guaranteed path is an action notification whose
                // tap opens the same confirmation. A session left waiting
                // here with no visible path is an update that never lands.
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    val procInfo = android.app.ActivityManager.RunningAppProcessInfo()
                    android.app.ActivityManager.getMyMemoryState(procInfo)
                    val foreground = procInfo.importance ==
                        android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                    if (foreground) {
                        try {
                            context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (e: Exception) {
                            Notifier.notifyAction(context, "Finish updating",
                                "Tap to confirm the install", confirm, (pkg ?: "nas").hashCode())
                        }
                    } else {
                        Notifier.notifyAction(context, "Finish updating",
                            "${pkg ?: "An app"} is ready to install, tap to confirm",
                            confirm, (pkg ?: "nas").hashCode())
                        store.log("install", pkg, "Update is waiting for your confirmation, tap the notification to finish it")
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                if (pkg != null) {
                    store.saveManaged(pkg)
                    store.log("install", pkg, "Installed successfully")
                    Notifier.notify(context, "Updated", "$pkg was installed by NAS")
                }
            }
            else -> {
                if (status != -999) {
                    val desc = Installer.describeStatus(status, msg)
                    store.log("install", pkg, desc)
                    if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                        Notifier.notify(context, "Update failed", desc)
                    }
                }
            }
        }
    }
}
