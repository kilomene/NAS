package com.novainc.nas.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.novainc.nas.store.Registry
import com.novainc.nas.store.RegistryApp
import com.novainc.nas.store.Store
import java.io.File

/** The update orchestrator (spec §10): check → compare → (auto) download →
 *  decrypt → VERIFY GATE → install → post-install proof. Every step logs.
 *  Nothing installs without the gate. Nothing. */
class Updater(private val context: Context, private val store: Store) {

    private val downloader = Downloader()

    enum class FlowOutcome { INSTALLED, NEEDS_USER, FAILED, SKIPPED }

    data class FlowResult(val outcome: FlowOutcome, val message: String)

    fun computeViews(registry: Registry): List<AppStateView> {
        val pins = store.loadPins()
        val managed = store.loadManaged()
        return registry.apps.map { app ->
            val installed = ApkInfo.installed(context, app.packageName)
            // Track of the installed build: recorded in app state when NAS
            // installed it; otherwise inferred as the registry track only
            // when signer matches the registry (a Nova build), else null.
            val installedTrack = installedTrackOf(app, installed)
            val selected = store.trackFor(app.packageName, defaultTrackFor(app, installedTrack))
            val isManaged = managed.contains(app.packageName) ||
                ApkInfo.installerOfRecord(context, app.packageName) == context.packageName
            StatusEngine.compute(app, installed?.versionCode, installedTrack, selected, isManaged)
        }
    }

    private fun defaultTrackFor(app: RegistryApp, installedTrack: String?): String =
        // Release is the standing default when the store carries it
        // (owner's order 2026-12-01); an installed build keeps its own
        // track until the owner picks the other one.
        installedTrack ?: if (app.buildFor("release") != null) "release" else app.latest.buildType

    private fun installedTrackOf(app: RegistryApp, installed: ApkInfo.Info?): String? {
        // NAS records the track whenever it installs; for builds installed
        // outside NAS we only know the version. Returning the registry's
        // track when the signer matches keeps AGT (debug track) honest
        // without ever blocking a release install.
        if (installed == null) return null
        val recorded = store.loadSettings().perAppTrack[app.packageName]
        if (recorded != null) return recorded
        return if (installed.signerCertSha256 != null &&
            installed.signerCertSha256.equals(app.latest.signerCertSha256, ignoreCase = true)
        ) app.latest.buildType else null
    }

    fun isOnWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /** Runs the full flow for one app. If [userInitiated] is false this is
     *  an automatic update: it only proceeds for NAS-managed apps whose
     *  auto-update is on, and requests silent mode where permitted. */
    suspend fun updateApp(
        view: AppStateView,
        userInitiated: Boolean,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): FlowResult {
        val app = view.app
        // The flow acts on the build from the owner's selected track,
        // never on the other track's build (owner's order 2026-12-01).
        val latest = view.build
            ?: return FlowResult(FlowOutcome.FAILED, "The ${view.selectedTrack} track is not published for this app")
        val pkg = app.packageName
        if (latest.revoked) {
            store.log("security", pkg, "Update blocked: this version has been revoked by the publisher")
            return FlowResult(FlowOutcome.SKIPPED, "This version has been revoked")
        }
        if (!userInitiated) {
            if (!view.managedByNas) return FlowResult(FlowOutcome.SKIPPED, "Not NAS-managed yet")
            if (!store.autoUpdateFor(pkg)) return FlowResult(FlowOutcome.SKIPPED, "Auto-update off for this app")
            val settings = store.loadSettings()
            if (settings.wifiOnly && !isOnWifi() && latest.sizeBytes > 0) {
                store.log("info", pkg, "Auto-update deferred: Wi-Fi only is on and this is mobile data")
                return FlowResult(FlowOutcome.SKIPPED, "Waiting for Wi-Fi")
            }
        }
        store.log("check", pkg, "Update flow started for ${latest.versionName} (${latest.versionCode}), ${latest.buildType} track",
            view.installedVersionCode, latest.versionCode)

        // ---- download the artefact as served ----
        val dlDir = store.downloadDir()
        val artifactName = "$pkg-${latest.versionCode}-${latest.buildType}.bin"
        DownloadControl.clear(pkg)
        DownloadNotifier.begin(context, pkg, app.displayName)
        val dl = downloader.download(
            latest.apkUrl, dlDir, artifactName, latest.sizeBytes,
            { d, t ->
                onProgress(d, t)
                DownloadNotifier.progress(context, pkg, app.displayName, d, t)
            },
            { DownloadControl.isCancelled(pkg) },
        )
        val artifact = when (dl) {
            is Downloader.Result.Cancelled -> {
                DownloadNotifier.finish(context, pkg)
                store.log("download", pkg, "Download cancelled by the owner; the partial file is kept for resume")
                return FlowResult(FlowOutcome.SKIPPED, "Download cancelled")
            }
            is Downloader.Result.Failed -> {
                DownloadNotifier.failed(context, pkg, app.displayName, dl.reason)
                store.log("download", pkg, dl.reason)
                return FlowResult(FlowOutcome.FAILED, dl.reason)
            }
            is Downloader.Result.Done -> dl.file
        }
        store.log("download", pkg, "Downloaded ${latest.sizeBytes} bytes")
        DownloadNotifier.phase(context, pkg, app.displayName, "Verifying")

        // ---- artefact hash (the bytes as served) ----
        val servedHash = VerifyGate.sha256Hex(artifact)
        val expectedServed = latest.artifactSha256 ?: latest.sha256
        if (latest.encrypted) {
            if (!servedHash.equals(expectedServed, ignoreCase = true)) {
                artifact.delete()
                DownloadNotifier.failed(context, pkg, app.displayName, "Download did not match the publisher record")
                store.log("verify", pkg, "Artefact hash mismatch, download deleted, install stopped")
                return FlowResult(FlowOutcome.FAILED, "Download didn't match the publisher's record. Update stopped.")
            }
        }

        // ---- decrypt if needed ----
        var apkFile = artifact
        if (latest.encrypted) {
            val identity = store.loadAgeIdentity()
            if (identity == null) {
                artifact.delete()
                DownloadNotifier.failed(context, pkg, app.displayName, "Decryption key not set up on this device")
                store.log("verify", pkg, "Encrypted build but no decryption key is set up on this device")
                return FlowResult(FlowOutcome.FAILED, "Decryption key not set up on this device")
            }
            apkFile = try {
                // Streamed to disk (NAS 2.5): builds run to hundreds
                // of megabytes and the heap does not. Throwable is
                // caught, not just Exception, so even an
                // OutOfMemoryError anywhere in here fails the flow
                // cleanly instead of killing the store.
                val out = File(dlDir, "$pkg-${latest.versionCode}-${latest.buildType}.apk")
                AgeDecrypt.decryptToFile(artifact, identity, out)
                artifact.delete()
                out
            } catch (e: Throwable) {
                artifact.delete()
                DownloadNotifier.failed(context, pkg, app.displayName, "Could not decrypt this build")
                store.log("verify", pkg, "Decryption failed: ${e.message}")
                return FlowResult(FlowOutcome.FAILED, "Could not decrypt this build. Update stopped.")
            }
        }

        // ---- THE GATE (§10.4): every check, no exceptions ----
        val apkInfo = ApkInfo.fromFile(context, apkFile)
        val installed = ApkInfo.installed(context, pkg)
        val pins = store.loadPins()
        val gate = VerifyGate.evaluate(
            VerifyGate.Facts(
                registryPackageName = pkg,
                apkPackageName = apkInfo?.packageName,
                registryVersionCode = latest.versionCode,
                apkVersionCode = apkInfo?.versionCode,
                installedVersionCode = installed?.versionCode,
                expectedApkSha256 = latest.sha256,
                actualApkSha256 = VerifyGate.sha256Hex(apkFile),
                registrySignerCertSha256 = latest.signerCertSha256,
                storedSignerPin = pins[pkg],
                apkSignerCertSha256 = apkInfo?.signerCertSha256,
                installedSignerCertSha256 = installed?.signerCertSha256,
            )
        )
        when (gate) {
            is VerifyGate.Result.Fail -> {
                apkFile.delete()
                DownloadNotifier.failed(context, pkg, app.displayName, "Verification failed: ${gate.detail}")
                val isSecurity = gate.check.startsWith("signer")
                store.log(if (isSecurity) "security" else "verify", pkg,
                    "Verification failed [${gate.check}]: ${gate.detail}")
                return FlowResult(FlowOutcome.FAILED,
                    if (isSecurity) "Update blocked, this build was not signed as expected. It was deleted and not installed."
                    else "Verification failed: ${gate.detail}")
            }
            VerifyGate.Result.Pass -> {
                store.log("verify", pkg, "All verification checks passed")
                // First verified sight pins the signer (§7.4).
                if (pins[pkg] == null && apkInfo?.signerCertSha256 != null) {
                    store.savePin(pkg, apkInfo.signerCertSha256)
                }
            }
        }

        // ---- install ----
        val isSelf = pkg == context.packageName
        if (isSelf) store.savePendingSelfUpdate(latest.versionCode)
        val silent = Installer.canRequestSilent(context, pkg, view.managedByNas) && !userInitiated ||
            (isSelf && Installer.canRequestSilent(context, pkg, true) && !userInitiated)
        DownloadNotifier.phase(context, pkg, app.displayName, "Installing")
        val ok = Installer.install(context, apkFile, pkg, silent)
        if (!ok) {
            if (isSelf) store.clearPendingSelfUpdate()
            apkFile.delete()
            DownloadNotifier.failed(context, pkg, app.displayName, "Could not start installation")
            store.log("install", pkg, "Could not start the install session")
            return FlowResult(FlowOutcome.FAILED, "Could not start installation")
        }
        // NAS is the installer of its own updates from this moment, so it
        // counts as NAS-managed even if the result receiver never runs
        // (a self update kills this process before the receiver fires).
        if (isSelf) store.saveManaged(pkg)
        store.log(if (isSelf) "self-update" else "install", pkg,
            "Install session committed for ${latest.versionName}" + if (silent) " (silent)" else "",
            view.installedVersionCode, latest.versionCode)
        // The artefact is consumed by the session copy; delete our file.
        apkFile.delete()
        DownloadNotifier.finish(context, pkg)
        return FlowResult(
            if (silent) FlowOutcome.INSTALLED else FlowOutcome.NEEDS_USER,
            if (silent) "Updating in the background" else "Confirm the installation to finish",
        )
    }

    /** §10.6 post-install reconciliation + §13 self-update proof. Called on
     *  app start: resolves any state left by process death mid-install. */
    fun reconcileOnStart(registry: Registry?) {
        val pendingSelf = store.loadPendingSelfUpdate()
        if (pendingSelf != null) {
            val myVersion = try {
                ApkInfo.installed(context, context.packageName)?.versionCode
            } catch (e: Exception) { null }
            if (myVersion != null && myVersion >= pendingSelf) {
                store.saveManaged(context.packageName)
                store.log("self-update", context.packageName,
                    "Self-update succeeded, NAS is now at versionCode $myVersion", null, myVersion)
                Notifier.notify(context, "NAS updated", "NAS updated itself to the latest version")
            } else {
                store.log("self-update", context.packageName,
                    "Self-update to $pendingSelf did not complete (running $myVersion)")
            }
            store.clearPendingSelfUpdate()
        }
    }
}
