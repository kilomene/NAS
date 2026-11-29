package com.novainc.nas.store

import com.novainc.nas.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Fetches, verifies and caches the registry (spec §7.2, §10.2).
 *  Primary (Cloudflare) first, mirror (raw GitHub) second; the copy with
 *  the highest registryVersion that VERIFIES wins. A registry that fails
 *  signature verification is never used and never cached. A registry older
 *  than the last verified one is rejected (anti-rollback, §7.4). */
class RegistryClient(private val store: Store) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    sealed class FetchResult {
        data class Ok(val registry: Registry, val source: String, val fresh: Boolean) : FetchResult()
        data class Failed(val reason: String) : FetchResult()
    }

    suspend fun fetchAndCache(): FetchResult = withContext(Dispatchers.IO) {
        val settings = store.loadSettings()
        val candidates = mutableListOf<Pair<String, String>>()
        for (url in listOf(BuildConfig.REGISTRY_URL, BuildConfig.REGISTRY_MIRROR_URL)) {
            try {
                val req = Request.Builder().url(url)
                    .header("Accept", "application/json").build()
                http.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        resp.body?.string()?.let { candidates += url to it }
                    }
                }
            } catch (e: Exception) {
                // one source failing is not fatal; the other may answer
            }
        }
        var best: Registry? = null
        var bestSource = ""
        for ((url, json) in candidates) {
            if (!RegistryVerifier.verify(json, BuildConfig.REGISTRY_PUBKEY_B64)) {
                store.log("security", null, "Registry from $url failed signature verification and was rejected")
                continue
            }
            val parsed = try { RegistryParser.parse(json) } catch (e: Exception) {
                store.log("security", null, "Registry from $url failed schema validation: ${e.message}")
                continue
            }
            if (parsed.registryVersion < settings.lastRegistryVersion) {
                store.log("security", null, "Registry version ${parsed.registryVersion} is older than last verified ${settings.lastRegistryVersion}; rejected (anti-rollback)")
                continue
            }
            if (best == null || parsed.registryVersion > best.registryVersion) {
                best = parsed; bestSource = url
            }
        }
        val chosen = best
        if (chosen != null) {
            val fresh = chosen.registryVersion > settings.lastRegistryVersion ||
                store.loadRegistryCache() == null
            store.saveRegistryCache(chosen.rawJson)
            val s = store.loadSettings()
            s.lastRegistryVersion = maxOf(s.lastRegistryVersion, chosen.registryVersion)
            s.lastCheckedAt = System.currentTimeMillis()
            s.registrySource = bestSource
            store.saveSettings(s)
            return@withContext FetchResult.Ok(chosen, bestSource, fresh)
        }
        // Fall back to the last verified cache — offline is a normal state.
        val cached = loadCached()
        if (cached != null) {
            val s = store.loadSettings(); s.lastCheckedAt = System.currentTimeMillis(); store.saveSettings(s)
            return@withContext FetchResult.Ok(cached, "cache", fresh = false)
        }
        FetchResult.Failed("Couldn't check for updates — no registry source answered and no verified cache exists")
    }

    fun loadCached(): Registry? {
        val json = store.loadRegistryCache() ?: return null
        if (!RegistryVerifier.verify(json, BuildConfig.REGISTRY_PUBKEY_B64)) return null
        return try { RegistryParser.parse(json) } catch (e: Exception) { null }
    }
}
