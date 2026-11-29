package com.novainc.nas.core

import com.novainc.nas.store.RegistryApp

/** Per-app status model (spec §10.1). Pure logic — unit tested. */
enum class AppStatus {
    NOT_INSTALLED,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    AHEAD_OF_STORE,
    REVOKED,
}

data class AppStateView(
    val app: RegistryApp,
    val status: AppStatus,
    val installedVersionCode: Long?,
    val managedByNas: Boolean,
    /** The track the installed build belongs to: "release" | "debug" | null. */
    val installedBuildType: String?,
    /** Owner-selected track for this app (spec §7.5). */
    val selectedTrack: String,
) {
    val updateAvailable: Boolean get() = status == AppStatus.UPDATE_AVAILABLE
}

object StatusEngine {
    /**
     * @param installedVersionCode null when the package is not installed.
     * @param installedBuildType   build type of the installed build, if known.
     * @param selectedTrack        owner's selected track for this app.
     *
     * Track rule (§7.5): when the registry's latest is of a different track
     * than the owner's selection, it is not offered as an update at all —
     * tracks never silently overwrite each other. When the installed build
     * is of a different track than the selected one, switching is an
     * explicit owner action, surfaced as UPDATE_AVAILABLE only after the
     * owner selects that track (the selection IS the explicit action).
     */
    fun compute(
        app: RegistryApp,
        installedVersionCode: Long?,
        installedBuildType: String?,
        selectedTrack: String,
        managedByNas: Boolean,
    ): AppStateView {
        val latest = app.latest
        val status = when {
            latest.revoked -> AppStatus.REVOKED
            installedVersionCode == null -> AppStatus.NOT_INSTALLED
            latest.buildType != selectedTrack -> {
                // Registry is currently publishing the other track; the
                // owner's selected track has no newer offer.
                if (installedBuildType != null && installedBuildType != selectedTrack)
                    AppStatus.UPDATE_AVAILABLE // owner picked a new track: offer the switch
                else AppStatus.UP_TO_DATE
            }
            installedBuildType != null && installedBuildType != selectedTrack ->
                AppStatus.UPDATE_AVAILABLE // explicit track switch
            installedVersionCode < latest.versionCode -> AppStatus.UPDATE_AVAILABLE
            installedVersionCode > latest.versionCode -> AppStatus.AHEAD_OF_STORE
            else -> AppStatus.UP_TO_DATE
        }
        return AppStateView(app, status, installedVersionCode, managedByNas, installedBuildType, selectedTrack)
    }

    fun pendingUpdateCount(views: List<AppStateView>): Int =
        views.count { it.status == AppStatus.UPDATE_AVAILABLE }
}
