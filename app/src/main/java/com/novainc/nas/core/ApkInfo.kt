package com.novainc.nas.core

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/** Reads package facts from installed apps and from downloaded APK files.
 *  Signer certificate SHA-256 is THE identity NAS trusts (§11). */
object ApkInfo {

    data class Info(
        val packageName: String,
        val versionCode: Long,
        val versionName: String?,
        val signerCertSha256: String?,
    )

    fun installed(context: Context, packageName: String): Info? {
        return try {
            val pm = context.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val pi = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION") pm.getPackageInfo(packageName, flags)
            }
            pi.toInfo()
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    fun fromFile(context: Context, apk: File): Info? {
        return try {
            val pm = context.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val pi = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION") pm.getPackageArchiveInfo(apk.absolutePath, flags)
            } ?: return null
            // getPackageArchiveInfo does not fill applicationInfo.sourceDir;
            // signer + version are what the gate needs.
            pi.toInfo()
        } catch (e: Exception) {
            null
        }
    }

    fun isInstalled(context: Context, packageName: String): Boolean =
        installed(context, packageName) != null

    /** The installer of record for a package, where the OS reports it. */
    fun installerOfRecord(context: Context, packageName: String): String? {
        return try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= 30) {
                pm.getInstallSourceInfo(packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION") pm.getInstallerPackageName(packageName)
            }
        } catch (e: Exception) { null }
    }

    private fun PackageInfo.toInfo(): Info {
        val signer = try {
            val signing = signingInfo
            val certs = if (signing?.hasMultipleSigners() == true) signing.apkContentsSigners
            else signing?.signingCertificateHistory
            certs?.firstOrNull()?.let { cert ->
                MessageDigest.getInstance("SHA-256").digest(cert.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }
        } catch (e: Exception) { null }
        @Suppress("DEPRECATION")
        val vc = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
        return Info(packageName, vc, versionName, signer)
    }
}
