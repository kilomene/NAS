package com.novainc.nas.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.novainc.nas.core.ApkInfo
import com.novainc.nas.core.AppStateView
import com.novainc.nas.core.Background
import com.novainc.nas.core.Updater
import com.novainc.nas.store.Registry
import com.novainc.nas.store.RegistryClient
import com.novainc.nas.store.Store
import com.novainc.nas.featurehost.SpecFloor
import com.novainc.nas.featurehost.StorefrontSpec
import kotlinx.coroutines.flow.MutableStateFlow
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
            for (view in _state.value.views) {
                if (view.updateAvailable) runUpdate(view, userInitiated = true)
            }
        }
    }

    private suspend fun runUpdate(view: AppStateView, userInitiated: Boolean) {
        val pkg = view.app.packageName
        _state.value = _state.value.copy(downloads = _state.value.downloads + (pkg to 0f))
        val result = updater.updateApp(view, userInitiated) { downloaded, total ->
            if (total > 0) {
                val f = downloaded.toFloat() / total.toFloat()
                _state.value = _state.value.copy(downloads = _state.value.downloads + (pkg to f))
            }
        }
        _state.value = _state.value.copy(
            downloads = _state.value.downloads - pkg,
            lastOutcome = result.message,
        )
        // Refresh installed state after a short beat for the OS to settle.
        kotlinx.coroutines.delay(1200)
        _state.value.registry?.let { reg ->
            _state.value = _state.value.copy(views = updater.computeViews(reg))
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
