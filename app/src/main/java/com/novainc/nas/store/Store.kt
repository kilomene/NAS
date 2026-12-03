package com.novainc.nas.store

import android.content.Context
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/** On-device persistence (spec §16). JSON files in the app's private dir,
 *  every write atomic (tmp + rename), every read tolerant of a missing or
 *  torn file (returns defaults, a torn state file must never crash the
 *  store; the update ENGINE's trust data is re-verified from source). */
class Store(context: Context) {
    private val dir = File(context.filesDir, "nas").apply { mkdirs() }
    private val gson = Gson()
    private val lock = Any()

    // ---------- settings (§14.7) ----------
    data class Settings(
        var theme: String = "system",           // light | dark | system
        var autoUpdateGlobal: Boolean = true,
        var wifiOnly: Boolean = true,
        var guardianEnabled: Boolean = true,
        var perAppAutoUpdate: MutableMap<String, Boolean> = mutableMapOf(),
        var perAppTrack: MutableMap<String, String> = mutableMapOf(),
        var lastRegistryVersion: Long = 0,
        var lastSpecVersion: Long = 0,
        var lastCheckedAt: Long = 0,
        var registrySource: String = "",
        // A rollback the owner started: the app is being removed so the
        // chosen older build can be installed in its place.
        var pendingRollbackPackage: String? = null,
        var pendingRollbackCode: Long = 0,
    )

    fun loadSettings(): Settings = synchronized(lock) {
        readJson(File(dir, "settings.json"), Settings::class.java) ?: Settings()
    }

    fun saveSettings(s: Settings) = synchronized(lock) {
        writeJson(File(dir, "settings.json"), s)
    }

    fun autoUpdateFor(packageName: String): Boolean {
        val s = loadSettings()
        return s.perAppAutoUpdate[packageName] ?: s.autoUpdateGlobal
    }

    fun trackFor(packageName: String, defaultTrack: String): String =
        loadSettings().perAppTrack[packageName] ?: defaultTrack

    // ---------- registry + spec cache ----------
    fun saveRegistryCache(json: String) = synchronized(lock) {
        writeText(File(dir, "registry-cache.json"), json)
    }
    fun loadRegistryCache(): String? = synchronized(lock) {
        File(dir, "registry-cache.json").takeIf { it.exists() }?.readText()
    }
    fun saveSpecCache(json: String) = synchronized(lock) {
        writeText(File(dir, "spec-cache.json"), json)
    }
    fun loadSpecCache(): String? = synchronized(lock) {
        File(dir, "spec-cache.json").takeIf { it.exists() }?.readText()
    }

    // ---------- signer pins (§11) ----------
    fun loadPins(): MutableMap<String, String> = synchronized(lock) {
        val f = File(dir, "signer-pins.json")
        if (!f.exists()) return mutableMapOf()
        try {
            val type = object : TypeToken<MutableMap<String, String>>() {}.type
            gson.fromJson(f.readText(), type) ?: mutableMapOf()
        } catch (e: Exception) { mutableMapOf() }
    }

    fun savePin(packageName: String, signerSha256: String) = synchronized(lock) {
        val pins = loadPins()
        pins[packageName] = signerSha256
        writeJson(File(dir, "signer-pins.json"), pins)
    }

    // ---------- managed-by-NAS flags ----------
    fun loadManaged(): MutableSet<String> = synchronized(lock) {
        val f = File(dir, "managed.json")
        if (!f.exists()) return mutableSetOf()
        try {
            val type = object : TypeToken<MutableSet<String>>() {}.type
            gson.fromJson(f.readText(), type) ?: mutableSetOf()
        } catch (e: Exception) { mutableSetOf() }
    }

    fun saveManaged(packageName: String) = synchronized(lock) {
        val m = loadManaged(); m += packageName
        writeJson(File(dir, "managed.json"), m)
    }

    fun replaceManaged(m: Set<String>) = synchronized(lock) {
        writeJson(File(dir, "managed.json"), m.toMutableSet())
    }

    fun replacePins(p: Map<String, String>) = synchronized(lock) {
        writeJson(File(dir, "signer-pins.json"), p.toMutableMap())
    }

    /** Bytes held by downloaded artefacts (the storage view in Settings). */
    fun downloadsBytes(): Long = synchronized(lock) {
        downloadDir().walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun clearDownloads() = synchronized(lock) {
        downloadDir().listFiles()?.forEach { it.deleteRecursively() }
    }

    // ---------- update log (§16: cap 200, security events never pruned) ----------
    data class LogEvent(
        val at: Long,
        val type: String,          // check|download|verify|install|self-update|security|spec|info
        val packageName: String?,
        val detail: String,
        val fromVersion: Long? = null,
        val toVersion: Long? = null,
    )

    fun log(type: String, packageName: String?, detail: String, fromVersion: Long? = null, toVersion: Long? = null) {
        synchronized(lock) {
            val events = loadLog().toMutableList()
            events += LogEvent(System.currentTimeMillis(), type, packageName, detail, fromVersion, toVersion)
            val security = events.filter { it.type == "security" }
            val rest = events.filter { it.type != "security" }.takeLast(200 - minOf(security.size, 50))
            writeJson(File(dir, "update-log.json"), (rest + security).sortedBy { it.at })
        }
    }

    fun loadLog(): List<LogEvent> = synchronized(lock) {
        val f = File(dir, "update-log.json")
        if (!f.exists()) return emptyList()
        try {
            val type = object : TypeToken<List<LogEvent>>() {}.type
            gson.fromJson(f.readText(), type) ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }

    // ---------- self-update proof (§13) ----------
    fun savePendingSelfUpdate(targetVersionCode: Long) = synchronized(lock) {
        writeText(File(dir, "pending-self-update.txt"), targetVersionCode.toString())
    }
    fun loadPendingSelfUpdate(): Long? = synchronized(lock) {
        File(dir, "pending-self-update.txt").takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()
    }
    fun clearPendingSelfUpdate() = synchronized(lock) {
        File(dir, "pending-self-update.txt").delete()
    }

    // ---------- age identity, Keystore-wrapped (§12.1) ----------
    fun saveAgeIdentity(identity: String) {
        val key = keystoreKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ct = cipher.doFinal(identity.toByteArray(Charsets.UTF_8))
        val blob = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ct, Base64.NO_WRAP)
        synchronized(lock) { writeText(File(dir, "age-identity.enc"), blob) }
    }

    fun loadAgeIdentity(): String? {
        val blob = synchronized(lock) {
            File(dir, "age-identity.enc").takeIf { it.exists() }?.readText()
        } ?: return null
        return try {
            val (ivB64, ctB64) = blob.split(":")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keystoreKey(),
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) { null }
    }

    fun hasAgeIdentity(): Boolean =
        File(dir, "age-identity.enc").exists()

    /** Provisions the build-time baked identity (BuildConfig
     *  .NAS_AGE_IDENTITY, from the NAS_AGE_IDENTITY GitHub secret) into
     *  Keystore-wrapped storage on first run. Owner's order 2026-11-28:
     *  the key arrives with the app; there is no paste step. A manually
     *  saved identity, if one ever exists, is never overwritten. */
    fun provisionBakedIdentity() {
        if (hasAgeIdentity()) return
        val baked = com.novainc.nas.BuildConfig.NAS_AGE_IDENTITY.trim()
        if (baked.isEmpty()) return
        try {
            com.novainc.nas.core.AgeDecrypt.decodeIdentity(baked)
            saveAgeIdentity(baked)
        } catch (e: Exception) {
            // A malformed baked value must never crash startup; encrypted
            // entries simply stay fail-closed until a valid key exists.
        }
    }

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry("nas-age-key", null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                "nas-age-key",
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    // ---------- io helpers ----------
    private fun <T> readJson(f: File, cls: Class<T>): T? {
        if (!f.exists()) return null
        return try { gson.fromJson(f.readText(), cls) } catch (e: Exception) { null }
    }
    private fun writeJson(f: File, value: Any) = writeText(f, gson.toJson(value))
    private fun writeText(f: File, text: String) {
        val tmp = File(f.parent, f.name + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(f)
    }

    fun downloadDir(): File = File(dir, "downloads").apply { mkdirs() }
}
