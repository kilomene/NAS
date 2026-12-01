package com.novainc.nas.core

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.novainc.nas.store.Store

/** Backup and restore for the store itself (owner's order 2026-12-01):
 *  settings, track choices, per app switches, the managed set and the
 *  signer pins, in one portable JSON document the owner carries to a
 *  new phone. Secrets never travel in it: the decryption identity is
 *  baked into the build and stays out of the file. Registry and spec
 *  watermarks are zeroed, so a restored phone checks fresh. */
object BackupCodec {
    data class Backup(
        val settings: Store.Settings,
        val managed: Set<String>,
        val pins: Map<String, String>,
    )

    fun encode(settings: Store.Settings, managed: Set<String>, pins: Map<String, String>, exportedAt: Long): String {
        val gson = Gson()
        val carried = Store.Settings(
            theme = settings.theme,
            autoUpdateGlobal = settings.autoUpdateGlobal,
            wifiOnly = settings.wifiOnly,
            perAppAutoUpdate = settings.perAppAutoUpdate,
            perAppTrack = settings.perAppTrack,
        )
        val root = JsonObject()
        root.addProperty("kind", "nas-backup")
        root.addProperty("version", 1)
        root.addProperty("exportedAt", exportedAt)
        root.add("settings", gson.toJsonTree(carried))
        root.add("managed", gson.toJsonTree(managed))
        root.add("pins", gson.toJsonTree(pins))
        return root.toString()
    }

    fun decode(json: String): Backup? = try {
        val root = JsonParser.parseString(json).asJsonObject
        if (root.get("kind")?.asString != "nas-backup") null else {
            val gson = Gson()
            val settings = root.getAsJsonObject("settings")?.let {
                gson.fromJson(it, Store.Settings::class.java)
            } ?: Store.Settings()
            val managed = root.getAsJsonArray("managed")?.map { it.asString }?.toSet() ?: emptySet()
            val pins = mutableMapOf<String, String>()
            root.getAsJsonObject("pins")?.entrySet()?.forEach { (k, v) -> pins[k] = v.asString }
            Backup(settings, managed, pins)
        }
    } catch (e: Exception) { null }
}
