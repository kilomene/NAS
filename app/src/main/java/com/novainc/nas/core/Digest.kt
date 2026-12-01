package com.novainc.nas.core

import com.novainc.nas.store.Registry
import com.novainc.nas.store.Store

/** One line of the Today digest: an app that updated, when it landed,
 *  and what the new build changed. Built purely from the update log
 *  and the signed registry, so it cannot invent entries: a success is
 *  paired with the update flow that started it, which recorded the
 *  exact build that flow installed. */
data class DigestEntry(
    val packageName: String,
    val displayName: String,
    val versionName: String,
    val at: Long,
    val changelogLine: String,
)

object DigestBuilder {
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

    fun build(events: List<Store.LogEvent>, registry: Registry?, nowMs: Long, limit: Int = 5): List<DigestEntry> {
        if (registry == null) return emptyList()
        val apps = registry.apps.associateBy { it.packageName }
        // Oldest first, so each success pairs with the flow that ran
        // immediately before it for the same app.
        val flowBuild = mutableMapOf<String, Long>()
        val out = mutableListOf<DigestEntry>()
        for (e in events.sortedBy { it.at }) {
            val pkg = e.packageName ?: continue
            if (e.type == "check" && e.detail.startsWith("Update flow started") && e.toVersion != null) {
                flowBuild[pkg] = e.toVersion
                continue
            }
            val ok = (e.type == "install" && e.detail.startsWith("Installed successfully")) ||
                (e.type == "self-update" && e.detail.startsWith("Self-update succeeded"))
            if (!ok) continue
            if (nowMs - e.at > WEEK_MS) continue
            val app = apps[pkg] ?: continue
            val to = e.toVersion ?: flowBuild[pkg] ?: continue
            val build = app.findBuild(to) ?: continue
            out += DigestEntry(
                pkg, app.displayName, build.versionName, e.at,
                build.changelog.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "",
            )
        }
        return out.sortedByDescending { it.at }.take(limit)
    }
}
