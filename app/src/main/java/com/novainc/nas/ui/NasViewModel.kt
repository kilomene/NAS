package com.novainc.nas.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.novainc.nas.core.ApkInfo
import com.novainc.nas.core.AppStateView
import com.novainc.nas.core.AppStatus
import com.novainc.nas.core.Background
import com.novainc.nas.core.Updater
import com.novainc.nas.store.Registry
import com.novainc.nas.store.RegistryClient
import com.novainc.nas.store.Store
import com.novainc.nas.featurehost.SpecFloor
import com.novainc.nas.featurehost.StorefrontSpec
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class NasViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val client = RegistryClient(store)
    private val updater = Updater(app, store)

    data class UiState(
        val loading: Boolean = true,
        val checking: Boolean = false,
        val error: String? = null,
        val registry: Registry? = null,
        val views: List<AppStateView> = emptyList(),
        val spec: StorefrontSpec = SpecFloor.defaultSpec(),
        val settings: Store.Settings = Store.Settings(),
        val downloads: Map<String, Float> = emptyMap(),
        val lastOutcome: String? = null,
    )

    private val stateLock = Any()
    private val _state = MutableStateFlow(UiState(settings = store.loadSettings()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    // Per-tab preserved UI state (spec §14.1: switching never resets).
    val searchQuery = MutableStateFlow("")

    init {
        // §13 self-update proof + §10.6 reconciliation, then first check.
        val cached = client.loadCached()
        if (cached != null) {
            updater.reconcileOnStart(cached)
            _state.value = _state.value.copy(
                registry = cached,
                views = updater.computeViews(cached),
                loading = false,
            )
        }
        loadSpec()
        checkNow()
    }

    private fun loadSpec() {
        val cachedSpec = store.loadSpecCache()
        val settings = store.loadSettings()
        if (cachedSpec != null) {
            when (val r = SpecFloor.validateAndParse(cachedSpec, com.novainc.nas.BuildConfig.REGISTRY_PUBKEY_B64, -1)) {
                is SpecFloor.Check.Ok -> _state.value = _state.value.copy(spec = r.spec)
                is SpecFloor.Check.Rejected -> store.log("spec", null, "Cached spec rejected: ${r.reason}")
            }
        }
        // Remote spec fetch is best-effort and never blocks the store.
        viewModelScope.launch {
            try {
                val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    okhttp3.OkHttpClient().newCall(
                        okhttp3.Request.Builder().url(com.novainc.nas.BuildConfig.SPEC_URL).build()
                    ).execute().use { if (it.isSuccessful) it.body?.string() else null }
                }
                if (json != null) {
                    when (val r = SpecFloor.validateAndParse(json, com.novainc.nas.BuildConfig.REGISTRY_PUBKEY_B64, settings.lastSpecVersion)) {
                        is SpecFloor.Check.Ok -> {
                            store.saveSpecCache(json)
                            val s = store.loadSettings(); s.lastSpecVersion = r.spec.specVersion; store.saveSettings(s)
                            _state.value = _state.value.copy(spec = r.spec, settings = store.loadSettings())
                            store.log("spec", null, "Storefront spec v${r.spec.specVersion} applied")
                        }
                        is SpecFloor.Check.Rejected -> store.log("spec", null, "Remote spec rejected: ${r.reason}")
                    }
                }
            } catch (e: Exception) {
                // Spec outage never blanks the store (§15.3): last-good stands.
            }
        }
    }

    fun checkNow() {
        viewModelScope.launch {
            _state.value = _state.value.copy(checking = true, error = null, lastOutcome = null)
            when (val result = client.fetchAndCache()) {
                is RegistryClient.FetchResult.Ok -> {
                    val views = updater.computeViews(result.registry)
                    _state.value = _state.value.copy(
                        loading = false, checking = false,
                        registry = result.registry, views = views,
                        settings = store.loadSettings(),
                    )
                    store.log("check", null, "Checked for updates: ${views.count { it.updateAvailable }} pending")
                    // Automatic updates for managed apps (§18).
                    for (view in views) {
                        if (view.updateAvailable && view.managedByNas && store.autoUpdateFor(view.app.packageName)) {
                            runUpdate(view, userInitiated = false)
                        }
                    }
                }
                is RegistryClient.FetchResult.Failed -> {
                    _state.value = _state.value.copy(
                        loading = false, checking = false,
                        error = result.reason,
                        settings = store.loadSettings(),
                    )
                }
            }
        }
    }

    fun onPill(view: AppStateView) {
        when (pillActionFor(view, downloading = false)) {
            PillAction.OPEN -> openApp(view.app.packageName)
            PillAction.GET, PillAction.UPDATE ->
                viewModelScope.launch { runUpdate(view, userInitiated = true) }
            else -> {}
        }
    }

    fun updateAll() {
        viewModelScope.launch {
            val pending = _state.value.views.filter { it.updateAvailable }
            val selfPkg = getApplication<Application>().packageName
            val others = pending.filter { it.app.packageName != selfPkg }
            val self = pending.filter { it.app.packageName == selfPkg }
            // Two at a time, the Play Store batch shape; NAS itself
            // goes last and alone because its install restarts it.
            kotlinx.coroutines.coroutineScope {
                val gate = Semaphore(2)
                val jobs = others.map { view ->
                    async { gate.withPermit { runUpdate(view, userInitiated = true) } }
                }
                jobs.forEach { it.await() }
            }
            for (view in self) runUpdate(view, userInitiated = true)
        }
    }

    private suspend fun runUpdate(view: AppStateView, userInitiated: Boolean) {
        val pkg = view.app.packageName
        synchronized(stateLock) {
            _state.value = _state.value.copy(downloads = _state.value.downloads + (pkg to 0f))
        }
        val result = updater.updateApp(view, userInitiated) { downloaded, total ->
            if (total > 0) {
                val f = downloaded.toFloat() / total.toFloat()
                synchronized(stateLock) {
                    _state.value = _state.value.copy(downloads = _state.value.downloads + (pkg to f))
                }
            }
        }
        synchronized(stateLock) {
            _state.value = _state.value.copy(
                downloads = _state.value.downloads - pkg,
                lastOutcome = result.message,
            )
        }
        // Refresh installed state after a short beat for the OS to settle.
        kotlinx.coroutines.delay(1200)
        _state.value.registry?.let { reg ->
            synchronized(stateLock) {
                _state.value = _state.value.copy(views = updater.computeViews(reg))
            }
        }
    }

    fun openApp(packageName: String) {
        val ctx = getApplication<Application>()
        val intent = ctx.packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun refreshViews() {
        _state.value.registry?.let { reg ->
            _state.value = _state.value.copy(views = updater.computeViews(reg), settings = store.loadSettings())
        }
        // Rollback reconciliation: the owner removed the app, or the
        // chosen older build is now the installed one.
        val s = store.loadSettings()
        val pendingPkg = s.pendingRollbackPackage
        if (pendingPkg != null) {
            val view = _state.value.views.firstOrNull { it.app.packageName == pendingPkg }
            when {
                view?.installedVersionCode != null && view.installedVersionCode == s.pendingRollbackCode -> {
                    val doneCode = s.pendingRollbackCode
                    s.pendingRollbackPackage = null; s.pendingRollbackCode = 0
                    store.saveSettings(s)
                    store.log("install", pendingPkg, "Rollback complete, now on versionCode $doneCode")
                    _state.value = _state.value.copy(settings = s,
                        lastOutcome = "${view.app.displayName} is back on the build you picked.")
                }
                view?.installedVersionCode == null && view != null -> {
                    _state.value = _state.value.copy(
                        lastOutcome = "${view.app.displayName} was removed. Open its Version History and tap Install on the build you picked to finish going back.")
                }
            }
        }
    }

    /** Installs one specific build of an app: a track build or a full
     *  history build (rollback). The whole verify gate applies exactly
     *  as for an update; the target being old weakens nothing. */
    fun installBuild(packageName: String, versionCode: Long) {
        val registry = _state.value.registry ?: return
        val appEntry = registry.apps.firstOrNull { it.packageName == packageName } ?: return
        val build = appEntry.findBuild(versionCode) ?: return
        val current = _state.value.views.firstOrNull { it.app.packageName == packageName }
        val view = AppStateView(
            app = appEntry,
            status = current?.status ?: AppStatus.NOT_INSTALLED,
            installedVersionCode = current?.installedVersionCode,
            managedByNas = true,
            installedBuildType = current?.installedBuildType,
            selectedTrack = build.buildType,
            build = build,
        )
        viewModelScope.launch { runUpdate(view, userInitiated = true) }
    }

    /** Starts a rollback to an older build. Android refuses to install
     *  a lower version code over a higher one, so the honest path is:
     *  remember the target, remove the app (the system screen does
     *  that part, fired by the history screen right after this call),
     *  then install the chosen build into the empty place. */
    fun startRollback(packageName: String, versionCode: Long) {
        val s = store.loadSettings()
        s.pendingRollbackPackage = packageName
        s.pendingRollbackCode = versionCode
        store.saveSettings(s)
        _state.value = _state.value.copy(settings = s,
            lastOutcome = "Going back starts with removing the app, and its data goes with it. After the removal, open Version History and tap Install on the build you picked.")
    }

    // ---------- storage (Settings) ----------

    fun downloadsBytes(): Long = store.downloadsBytes()

    fun clearDownloads() {
        if (_state.value.downloads.isNotEmpty()) return
        store.clearDownloads()
        refreshViews()
        _state.value = _state.value.copy(lastOutcome = "Downloaded files cleared.")
    }

    // ---------- backup and restore (Settings) ----------
    // The pickers live in MainActivity (activity results belong to the
    // activity); the store screens call exportBackup and importBackup.

    var backupExportLauncher: (() -> Unit)? = null
    var backupImportLauncher: (() -> Unit)? = null

    fun exportBackup() { backupExportLauncher?.invoke() }
    fun importBackup() { backupImportLauncher?.invoke() }

    fun exportBackupTo(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val text = com.novainc.nas.core.BackupCodec.encode(
                store.loadSettings(), store.loadManaged(), store.loadPins(), System.currentTimeMillis())
            val ok = try {
                getApplication<Application>().contentResolver.openOutputStream(uri)
                    ?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                true
            } catch (e: Exception) { false }
            _state.value = _state.value.copy(lastOutcome = if (ok)
                "Backup saved. It holds your settings, track choices and app list."
            else "The backup could not be written there.")
        }
    }

    fun importBackupFrom(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val backup = try {
                val text = getApplication<Application>().contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.readText()
                text?.let { com.novainc.nas.core.BackupCodec.decode(it) }
            } catch (e: Exception) { null }
            if (backup == null) {
                _state.value = _state.value.copy(lastOutcome = "That file is not a NAS backup.")
                return@launch
            }
            store.saveSettings(backup.settings)
            store.replaceManaged(backup.managed)
            store.replacePins(backup.pins)
            _state.value = _state.value.copy(settings = backup.settings,
                lastOutcome = "Backup restored. Your settings, track choices and app list are back.")
            checkNow()
        }
    }

    // ---------- settings ----------
    fun setTheme(mode: String) {
        val s = store.loadSettings(); s.theme = mode; store.saveSettings(s)
        _state.value = _state.value.copy(settings = store.loadSettings())
    }

    fun setAutoUpdateGlobal(on: Boolean) {
        val s = store.loadSettings(); s.autoUpdateGlobal = on; store.saveSettings(s)
        _state.value = _state.value.copy(settings = store.loadSettings())
    }

    fun setAutoUpdateFor(packageName: String, on: Boolean) {
        val s = store.loadSettings(); s.perAppAutoUpdate[packageName] = on; store.saveSettings(s)
        _state.value = _state.value.copy(settings = store.loadSettings())
    }

    fun setWifiOnly(on: Boolean) {
        val s = store.loadSettings(); s.wifiOnly = on; store.saveSettings(s)
        _state.value = _state.value.copy(settings = store.loadSettings())
    }

    fun setGuardianEnabled(on: Boolean) {
        val s = store.loadSettings(); s.guardianEnabled = on; store.saveSettings(s)
        val ctx = getApplication<Application>()
        if (on) com.novainc.nas.core.GuardianService.start(ctx)
        else com.novainc.nas.core.GuardianService.stop(ctx)
        _state.value = _state.value.copy(settings = store.loadSettings())
    }

    fun guardianStatusText(): String {
        val s = store.loadSettings()
        return when {
            !s.guardianEnabled -> "Off"
            com.novainc.nas.core.GuardianService.running -> "Running"
            else -> "Starting"
        }
    }

    fun setTrack(packageName: String, track: String) {
        val s = store.loadSettings(); s.perAppTrack[packageName] = track; store.saveSettings(s)
        refreshViews()
    }

    fun importAgeIdentity(identity: String): Boolean {
        val trimmed = identity.trim()
        return try {
            // Validate the bech32 scalar before storing anything.
            com.novainc.nas.core.AgeDecrypt.decodeIdentity(trimmed)
            store.saveAgeIdentity(trimmed)
            store.log("info", null, "Decryption key set up on this device")
            _state.value = _state.value.copy(settings = store.loadSettings())
            true
        } catch (e: Exception) {
            false
        }
    }

    fun hasAgeIdentity(): Boolean = store.hasAgeIdentity()
    fun loadLog(): List<Store.LogEvent> = store.loadLog().reversed()
    fun storeSettings(): Store.Settings = store.loadSettings()

    fun requestInstallPermissionIntent(): Intent {
        val ctx = getApplication<Application>()
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${ctx.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun canInstallPackages(): Boolean =
        getApplication<Application>().packageManager.canRequestPackageInstalls()

    fun diagnostics(): List<Pair<String, String>> {
        val ctx = getApplication<Application>()
        val myInfo = ApkInfo.installed(ctx, ctx.packageName)
        return listOf(
            "Android" to "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
            "Device" to "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            "NAS version" to (myInfo?.versionName ?: "?") + " (${myInfo?.versionCode ?: "?"})",
            "NAS package" to ctx.packageName,
            "Can install apps" to if (canInstallPackages()) "Yes" else "Not yet granted",
        )
    }

    fun scheduleBackground() {
        Background.schedulePeriodic(getApplication())
    }
}
