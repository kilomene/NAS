package com.novainc.nas.featurehost

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.novainc.nas.store.RegistryVerifier

/** FeatureHost storefront spec (spec §15, grown in v1.3 by the owner's
 *  order that NAS is a spec driven shell, not a compiled app).
 *
 *  The spec carries the storefront COMPOSITION: the Today cards, the
 *  section order on the Today page and on the app page, the section
 *  labels, the Apps grouping order, and the storefront texts. The shell
 *  renders that composition with the designed native components, so a
 *  spec can rearrange and relabel the store but can never thin its
 *  design: the order lists are normalised so a section the spec omits
 *  returns in its default place instead of vanishing.
 *  The SAFETY FLOOR, Updates tab and badge, update engine and settings
 *  and log, verify gate and security UI, stays native and permanent,
 *  and the app page Information block renders from native data wherever
 *  the order places it. A spec that attempts to set a floor key is
 *  rejected IN FULL. */
data class TodayCard(
    val id: String,
    val eyebrow: String,
    val title: String,
    val packageName: String?,
    val gradient: List<String>,
)

data class StorefrontSpec(
    val specVersion: Long,
    val todayCards: List<TodayCard>,
    val appsSectionTitle: String,
    val todaySectionOrder: List<String>,
    val todayFooter: String = "",
    val appPageSections: List<String> = SpecFloor.APP_PAGE_SECTIONS,
    val appsMyAppsTitle: String = "My Apps",
    val categoryOrder: List<String> = emptyList(),
    val whatsNewTitle: String = "What's New",
    val previewTitle: String = "Preview",
    val aboutTitle: String = "About",
    val rawJson: String,
)

object SpecFloor {
    /** Section ids the Today page is composed of, in default order. */
    val TODAY_SECTIONS = listOf("cards", "updates", "footer")

    /** Section ids the app page is composed of, in default order. The
     *  information slot renders the native Information block; the spec
     *  only chooses where it sits. */
    val APP_PAGE_SECTIONS = listOf("whatsNew", "preview", "about", "information", "updateTrack")

    const val DEFAULT_TODAY_FOOTER =
        "Every app here is built by Nova Inc and delivered from GitHub. If it is in NAS, it is signed by Nova and verified before it installs."

    /** A spec may reorder the storefront, never remove from it: known
     *  ids keep the order the spec gave, and any the spec omitted come
     *  back in their default order after them. */
    fun normalizeOrder(given: List<String>, allowed: List<String>): List<String> {
        val kept = given.filter { it in allowed }.distinct()
        return kept + allowed.filter { it !in kept }
    }

    /** Keys a spec may never set, anywhere, at any depth. */
    private val FORBIDDEN_KEYS = setOf(
        "tabs", "tabBar", "bottomNavigation", "updatesTab", "badge",
        "updateEngine", "autoUpdate", "verifyGate", "signerPin",
        "securityUi", "updateLog", "informationBlock", "settings",
    )

    sealed class Check {
        data class Ok(val spec: StorefrontSpec) : Check()
        data class Rejected(val reason: String) : Check()
    }

    fun validateAndParse(json: String, publicKeyB64: String, lastAppliedVersion: Long): Check {
        // Signature first, an unsigned or badly signed spec never parses.
        if (!RegistryVerifier.verify(json, publicKeyB64)) {
            return Check.Rejected("spec signature invalid")
        }
        val root = try {
            JsonParser.parseString(json).asJsonObject
        } catch (e: Exception) {
            return Check.Rejected("spec is not valid JSON")
        }
        // Floor scan: any forbidden key at any depth rejects the WHOLE spec.
        findForbidden(root)?.let {
            return Check.Rejected("spec attempts to control a safety-floor element: $it")
        }
        val version = root.get("specVersion")?.takeIf { it.isJsonPrimitive }?.asLong
            ?: return Check.Rejected("spec missing specVersion")
        if (version <= lastAppliedVersion) {
            return Check.Rejected("spec version $version is not newer than applied $lastAppliedVersion")
        }
        val cards = mutableListOf<TodayCard>()
        val arr = root.getAsJsonArray("todayCards")
        if (arr != null) {
            for (el in arr) {
                val c = el.asJsonObject
                cards += TodayCard(
                    id = c.get("id")?.asString ?: continue,
                    eyebrow = c.get("eyebrow")?.asString ?: "",
                    title = c.get("title")?.asString ?: "",
                    packageName = c.get("packageName")?.takeIf { !it.isJsonNull }?.asString,
                    gradient = (c.getAsJsonArray("gradient") ?: com.google.gson.JsonArray())
                        .map { it.asString },
                )
            }
        }
        val order = normalizeOrder(
            (root.getAsJsonArray("todaySectionOrder") ?: com.google.gson.JsonArray())
                .map { it.asString },
            TODAY_SECTIONS,
        )
        val appSections = normalizeOrder(
            (root.getAsJsonArray("appPageSections") ?: com.google.gson.JsonArray())
                .map { it.asString },
            APP_PAGE_SECTIONS,
        )
        return Check.Ok(
            StorefrontSpec(
                specVersion = version,
                todayCards = cards,
                appsSectionTitle = root.get("appsSectionTitle")?.asString ?: "Apps",
                todaySectionOrder = order,
                todayFooter = root.get("todayFooter")?.asString ?: DEFAULT_TODAY_FOOTER,
                appPageSections = appSections,
                appsMyAppsTitle = root.get("appsMyAppsTitle")?.asString ?: "My Apps",
                categoryOrder = (root.getAsJsonArray("categoryOrder") ?: com.google.gson.JsonArray())
                    .map { it.asString },
                whatsNewTitle = root.get("whatsNewTitle")?.asString ?: "What's New",
                previewTitle = root.get("previewTitle")?.asString ?: "Preview",
                aboutTitle = root.get("aboutTitle")?.asString ?: "About",
                rawJson = json,
            )
        )
    }

    private fun findForbidden(el: com.google.gson.JsonElement): String? {
        when {
            el.isJsonObject -> {
                for ((k, v) in el.asJsonObject.entrySet()) {
                    if (k in FORBIDDEN_KEYS) return k
                    findForbidden(v)?.let { return it }
                }
            }
            el.isJsonArray -> {
                for (item in el.asJsonArray) findForbidden(item)?.let { return it }
            }
        }
        return null
    }

    /** The built-in default spec: the v1 storefront exactly as the UI kit
     *  shows it. Used until a signed remote spec is applied, and as the
     *  floor if a remote spec is ever unavailable. */
    fun defaultSpec(): StorefrontSpec = StorefrontSpec(
        specVersion = 0,
        todayCards = listOf(
            TodayCard("agt-latest", "Now available", "AGT, the newest build, straight from GitHub", "com.novainc.agt", listOf("#232326", "#000000")),
            TodayCard("nova-latest", "New from Nova Inc", "Nova, social & commerce, always current", "com.nova.app", listOf("#7d2ae8", "#ff2d92")),
            TodayCard("nas-about", "The store itself", "NAS keeps every Nova app current, automatically", "com.novainc.nas", listOf("#0a84ff", "#0040dd")),
        ),
        appsSectionTitle = "Apps",
        todaySectionOrder = TODAY_SECTIONS,
        todayFooter = DEFAULT_TODAY_FOOTER,
        appPageSections = APP_PAGE_SECTIONS,
        appsMyAppsTitle = "My Apps",
        categoryOrder = emptyList(),
        whatsNewTitle = "What's New",
        previewTitle = "Preview",
        aboutTitle = "About",
        rawJson = "",
    )
}
