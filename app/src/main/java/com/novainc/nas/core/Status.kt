package com.novainc.nas.core

import com.novainc.nas.store.RegistryApp

/** Per-app status model (spec §10.1). Pure logic, unit tested. */
enum class AppStatus {
    NOT_INSTALLED,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    AHEAD_OF_STORE,
    REVOKED,
    /** The owner picked the other track, but that build carries a lower
     *  version code than the installed build. Android refuses downgrades,
     *  so the switch can only happen after an uninstall. Surfaced plainly
     *  instead of offering an install that would fail. */
    DOWNGRADE_BLOCKED,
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
    /** The store build on the selected track, or null when that track is
     *  not published for this app. Every install and update acts on this
     *  build, never on a build from the other track. */
    val build: com.novainc.nas.store.RegistryAppLatest?,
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
     * than the owner's selection, it is not offered as an update at all,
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
        // Both tracks live in the store at once (registry v12 onward);
        // everything is judged against the build on the owner's selected
        // track, and the other track's build is never offered in its place.
        val build = app.buildFor(selectedTrack)
        val status = when {
            build?.revoked == true -> AppStatus.REVOKED
            installedVersionCode == null -> AppStatus.NOT_INSTALLED
            build == null -> AppStatus.UP_TO_DATE // selected track not published: nothing to offer
            installedBuildType != null && installedBuildType != selectedTrack ->
                // Explicit track switch (the selection IS the action). A
                // switch to a lower version code is one Android refuses,
                // so it gets its own honest state instead of a dead offer.
                if (build.versionCode >= installedVersionCode) AppStatus.UPDATE_AVAILABLE
                else AppStatus.DOWNGRADE_BLOCKED
            installedVersionCode < build.versionCode -> AppStatus.UPDATE_AVAILABLE
            installedVersionCode > build.versionCode -> AppStatus.AHEAD_OF_STORE
            else -> AppStatus.UP_TO_DATE
        }
        return AppStateView(app, status, installedVersionCode, managedByNas, installedBuildType, selectedTrack, build)
    }

    fun pendingUpdateCount(views: List<AppStateView>): Int =
        views.count { it.status == AppStatus.UPDATE_AVAILABLE }
}
