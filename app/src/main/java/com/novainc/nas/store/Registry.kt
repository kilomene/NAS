package com.novainc.nas.store

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.util.Base64

/** Registry data model (spec §7.3). Parsing is strict: a registry that is
 *  missing required fields is rejected whole, fail-closed (§7.4). */
data class RegistryAppLatest(
    val versionCode: Long,
    val versionName: String,
    val buildType: String,
    val apkUrl: String,
    val encrypted: Boolean,
    val encryption: String?,
    val sizeBytes: Long,
    val sha256: String,
    val artifactSha256: String?,
    val signerCertSha256: String,
    val minSdk: Int,
    val publishedAt: String,
    val sourceCommit: String?,
    val changelog: String,
    val forceUpdate: Boolean,
    val revoked: Boolean,
)

data class RegistryHistoryEntry(
    val versionCode: Long,
    val versionName: String,
    val publishedAt: String,
    val changelog: String,
    /** The full build record, present when the publisher recorded the
     *  whole build into history (rollback needs the artefact, its hash
     *  and its signer, not just a name and a date). Null for the older
     *  metadata only entries. */
    val build: RegistryAppLatest? = null,
)

data class RegistryApp(
    val packageName: String,
    val displayName: String,
    val developer: String,
    val description: String,
    val iconUrl: String?,
    val screenshotUrls: List<String>,
    val category: String,
    val channel: String,
    val latest: RegistryAppLatest,
    val history: List<RegistryHistoryEntry>,
    /** One current build per track ("release", "debug"), published side
     *  by side since registry v12 (owner's order 2026-12-01: both builds
     *  in the store at once, the user picks). Empty for registries from
     *  before tracks existed; [buildFor] then synthesizes the single
     *  track from [latest]. */
    val tracks: Map<String, RegistryAppLatest> = emptyMap(),
) {
    /** The current build published on [track], or null when that track
     *  is not in the store for this app. */
    fun buildFor(track: String): RegistryAppLatest? =
        (if (tracks.isNotEmpty()) tracks else mapOf(latest.buildType to latest))[track]

    /** Tracks the store actually carries for this app, release first. */
    val availableTracks: List<String>
        get() = listOf("release", "debug").filter { buildFor(it) != null }

    /** Any installable build of this app at [versionCode]: the latest,
     *  a track build, or a full history build (rollback). */
    fun findBuild(versionCode: Long): RegistryAppLatest? {
        if (latest.versionCode == versionCode) return latest
        for (b in tracks.values) if (b.versionCode == versionCode) return b
        for (h in history) {
            val b = h.build
            if (b != null && b.versionCode == versionCode) return b
        }
        return null
    }
}

data class Registry(
    val registryVersion: Long,
    val generatedAt: String,
    val publisher: String,
    val apps: List<RegistryApp>,
    val rawJson: String,
)

object RegistryParser {
    private fun parseBuild(l: JsonObject): RegistryAppLatest {
        val build = RegistryAppLatest(
            versionCode = l.reqLong("versionCode"),
            versionName = l.reqString("versionName"),
            buildType = l.optString("buildType") ?: "release",
            apkUrl = l.reqString("apkUrl"),
            encrypted = l.optBool("encrypted") ?: false,
            encryption = l.optString("encryption"),
            sizeBytes = l.reqLong("sizeBytes"),
            sha256 = l.reqString("sha256"),
            artifactSha256 = l.optString("artifactSha256"),
            signerCertSha256 = l.reqString("signerCertSha256"),
            minSdk = l.optInt("minSdk") ?: 26,
            publishedAt = l.optString("publishedAt") ?: "",
            sourceCommit = l.optString("sourceCommit"),
            changelog = l.optString("changelog") ?: "",
            forceUpdate = l.optBool("forceUpdate") ?: false,
            revoked = l.optBool("revoked") ?: false,
        )
        if (build.buildType != "release" && build.buildType != "debug") {
            throw IllegalArgumentException("unknown buildType ${build.buildType}")
        }
        return build
    }

    fun parse(json: String): Registry {
        val root = JsonParser.parseString(json).asJsonObject
        val version = root.reqLong("registryVersion")
        val apps = mutableListOf<RegistryApp>()
        val arr: JsonArray = root.getAsJsonArray("apps") ?: JsonArray()
        for (el in arr) {
            val a = el.asJsonObject
            val l = a.getAsJsonObject("latest")
                ?: throw IllegalArgumentException("app entry missing latest")
            val latest = parseBuild(l)
            val tracks = mutableMapOf<String, RegistryAppLatest>()
            val tObj = a.getAsJsonObject("tracks")
            if (tObj != null) {
                for (name in listOf("release", "debug")) {
                    val tb = tObj.getAsJsonObject(name)
                    if (tb != null) tracks[name] = parseBuild(tb)
                }
            }
            val history = mutableListOf<RegistryHistoryEntry>()
            val hArr = a.getAsJsonArray("history") ?: JsonArray()
            for (hEl in hArr) {
                val h = hEl.asJsonObject
                history += RegistryHistoryEntry(
                    versionCode = h.reqLong("versionCode"),
                    versionName = h.reqString("versionName"),
                    publishedAt = h.optString("publishedAt") ?: "",
                    changelog = h.optString("changelog") ?: "",
                    build = if (h.has("apkUrl")) try { parseBuild(h) } catch (e: Exception) { null } else null,
                )
            }
            apps += RegistryApp(
                packageName = a.reqString("packageName"),
                displayName = a.reqString("displayName"),
                developer = a.optString("developer") ?: "Nova Inc",
                description = a.optString("description") ?: "",
                iconUrl = a.optString("iconUrl"),
                screenshotUrls = (a.getAsJsonArray("screenshotUrls") ?: JsonArray()).map { it.asString },
                category = a.optString("category") ?: "Apps",
                channel = a.optString("channel") ?: "stable",
                latest = latest,
                history = history,
                tracks = tracks,
            )
        }
        return Registry(
            registryVersion = version,
            generatedAt = root.optString("generatedAt") ?: "",
            publisher = root.optString("publisher") ?: "",
            apps = apps,
            rawJson = json,
        )
    }
}

/** Canonical JSON for signature verification, MUST match the Publisher's
 *  reference implementation (nas_registry.py): object keys sorted at every
 *  level, compact separators, the "signature" field excluded. */
object CanonicalJson {
    fun canonicalize(root: JsonObject, excludeTopKey: String = "signature"): String {
        val sb = StringBuilder()
        writeElement(sb, root, excludeTopKey, topLevel = true)
        return sb.toString()
    }

    private fun writeElement(sb: StringBuilder, el: JsonElement, exclude: String?, topLevel: Boolean) {
        when {
            el.isJsonObject -> {
                val obj = el.asJsonObject
                val keys = obj.keySet().filter { !(topLevel && it == exclude) }.sorted()
                sb.append('{')
                keys.forEachIndexed { i, k ->
                    if (i > 0) sb.append(',')
                    sb.append('"').append(escape(k)).append("\":")
                    writeElement(sb, obj.get(k), null, topLevel = false)
                }
                sb.append('}')
            }
            el.isJsonArray -> {
                sb.append('[')
                el.asJsonArray.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    writeElement(sb, item, null, topLevel = false)
                }
                sb.append(']')
            }
            el.isJsonPrimitive -> {
                val p = el.asJsonPrimitive
                when {
                    p.isString -> sb.append('"').append(escape(p.asString)).append('"')
                    p.isBoolean -> sb.append(if (p.asBoolean) "true" else "false")
                    p.isNumber -> sb.append(normalizeNumber(p.asNumber.toString()))
                    else -> sb.append("null")
                }
            }
            else -> sb.append("null")
        }
    }

    /** Python's json.dumps writes integral floats as e.g. 1.0; our registry
     *  only carries integers, which gson preserves verbatim. Keep integers
     *  untouched; strip a trailing .0 so 42.0 -> 42 like Python ints. */
    private fun normalizeNumber(s: String): String =
        if (s.endsWith(".0")) s.dropLast(2) else s

    private fun escape(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }
}

object RegistryVerifier {
    /** Verify the Ed25519 signature over the canonical registry body.
     *  Returns false on ANY problem, malformed, wrong alg, bad signature. */
    fun verify(registryJson: String, publicKeyB64: String): Boolean {
        return try {
            if (publicKeyB64.isBlank()) return false
            val root = JsonParser.parseString(registryJson).asJsonObject
            val sigObj = root.getAsJsonObject("signature") ?: return false
            if ((sigObj.get("alg")?.asString) != "Ed25519") return false
            val sig = Base64.getDecoder().decode(sigObj.get("value").asString)
            val pubRaw = Base64.getDecoder().decode(publicKeyB64)
            if (pubRaw.size != 32 || sig.size != 64) return false
            val canonical = CanonicalJson.canonicalize(root).toByteArray(Charsets.UTF_8)
            val signer = Ed25519Signer()
            signer.init(false, Ed25519PublicKeyParameters(pubRaw, 0))
            signer.update(canonical, 0, canonical.size)
            signer.verifySignature(sig)
        } catch (e: Exception) {
            false
        }
    }
}

// --- small JsonObject helpers (strict where the spec is strict) ---
fun JsonObject.reqString(name: String): String =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        ?: throw IllegalArgumentException("missing/invalid string field: $name")

fun JsonObject.reqLong(name: String): Long =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong
        ?: throw IllegalArgumentException("missing/invalid number field: $name")

fun JsonObject.optString(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

fun JsonObject.optInt(name: String): Int? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

fun JsonObject.optBool(name: String): Boolean? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
