package com.novainc.nas.featurehost

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.novainc.nas.store.RegistryVerifier

/** FeatureHost spec, grammar v2 (Amendment C, owner's order 2026-12-01:
 *  no compiled native screens, they all become spec, the AGT model).
 *
 *  NAS is a shell. Every screen arrives by signed spec and is rendered
 *  by the shell: the tab bar, Today, Apps, the app page, Updates,
 *  Search, Settings, the update log, Version History. A screen is an
 *  ordered list of BLOCKS drawn from a closed vocabulary of designed
 *  components, bound to engine data and engine actions. The spec owns
 *  composition, order, labels, visibility and arrangement. New
 *  functionality arrives as new arrangements and bindings of the
 *  vocabulary, by spec push, with no app build.
 *
 *  What stays compiled is the engine only, and it is not a screen:
 *  signature verification for the spec and the registry, the update
 *  engine and its verify gate, decryption, download and install,
 *  background checks. A spec is data the shell obeys; it can never
 *  rewrite the checks that make it safe to obey. Validation is fail
 *  closed: an unknown block, action, binding, tab or icon rejects the
 *  WHOLE spec, and the shell keeps the last good one. Screens a spec
 *  does not redefine fall back to the built in default spec, which is
 *  itself a spec in this same grammar carrying the shipped design, so
 *  no spec can ever blank the store. */
data class TodayCard(
    val id: String,
    val eyebrow: String,
    val title: String,
    val packageName: String?,
    val gradient: List<String>,
)

/** One tab in the bottom bar, carried by the spec: its label, its icon
 *  kind, the screen it opens, and an optional badge binding. */
data class SpecTab(
    val id: String,
    val label: String,
    val icon: String,
    val screen: String,
    val badge: String?,
)

/** One designed block on a screen. [node] is the block's own JSON
 *  object; the typed getters below are how renderers read it, always
 *  with the shipped design as the default when a prop is absent. */
data class SpecBlock(
    val type: String,
    val node: JsonObject,
) {
    fun str(key: String, default: String = ""): String =
        node.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: default

    fun strOrNull(key: String): String? =
        node.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    fun int(key: String, default: Int): Int =
        node.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: default

    fun strList(key: String): List<String> =
        (node.getAsJsonArray(key) ?: JsonArray()).map { it.asString }

    fun objList(key: String): List<JsonObject> =
        (node.getAsJsonArray(key) ?: JsonArray()).map { it.asJsonObject }
}

data class StorefrontSpec(
    val specVersion: Long,
    val tabs: List<SpecTab>,
    val screens: Map<String, List<SpecBlock>>,
    val todayCards: List<TodayCard>,
    val todayFooter: String = "",
    val categoryOrder: List<String> = emptyList(),
    val appsSectionTitle: String = "Apps",
    val appsMyAppsTitle: String = "My Apps",
    val whatsNewTitle: String = "What's New",
    val previewTitle: String = "Preview",
    val aboutTitle: String = "About",
    val rawJson: String,
) {
    fun screen(id: String): List<SpecBlock> = screens[id] ?: emptyList()
}

object SpecGrammar {
    /** Engine tab ids. A spec may label, order and badge them freely,
     *  and point each at any screen it defines. */
    val TAB_IDS = setOf("today", "apps", "updates", "search")
    val ICON_KINDS = setOf("today", "apps", "updates", "search")
    val BADGE_BINDINGS = setOf("pendingUpdates")

    /** The closed block vocabulary. Every block is a designed component
     *  the shell knows how to draw at full quality. */
    val BLOCK_TYPES = setOf(
        // frame and text
        "largeTitle", "screenTitle", "backLink", "groupLabel", "sectionHeader",
        "noteText", "footerText", "emptyNote",
        // Today
        "todayCards", "pendingUpdates", "digestCard", "collectionRow",
        // Apps
        "installedGroup", "categoryGroups",
        // App page
        "appHero", "statsStrip", "statusBanner", "whatsNew", "preview",
        "about", "information", "updateTrack",
        // Updates
        "checkingRow", "upToDateHero", "pendingGroup", "recentUpdates", "queueList",
        // Search
        "searchField", "resultsGroup",
        // Settings
        "profileGroup", "appearanceGroup", "switchesGroup", "perAppSwitches",
        "storeGroup", "aboutGroup",
        // Log and history
        "logList", "historyList",
    )

    /** The closed action vocabulary. Actions are engine operations; a
     *  spec arranges them, it cannot invent new ones. */
    val ACTIONS = setOf(
        "openSettings", "openLog", "back", "goUpdates", "goTab",
        "checkNow", "updateAll", "openHistory",
    )

    /** Setting bindings a switch or segmented control may drive. */
    val SWITCH_BINDINGS = setOf("autoUpdateGlobal", "wifiOnly", "perAppAutoUpdate")
    val INFO_ROWS = setOf("seller", "size", "category", "compatibility", "signature", "channel")
    val STAT_FIELDS = setOf("version", "size", "updated", "track")
    val BANNER_KINDS = setOf("notManaged", "revoked", "downgradeBlocked")
}

object SpecFloor {
    const val DEFAULT_TODAY_FOOTER =
        "Every app here is built by Nova Inc and delivered from GitHub. If it is in NAS, it is signed by Nova and verified before it installs."

    /** Kept from grammar v1: a spec may reorder a known list, and ids it
     *  omits return in their default order. Still used for category
     *  order inside the Apps screen. */
    fun normalizeOrder(given: List<String>, allowed: List<String>): List<String> {
        val kept = given.filter { it in allowed }.distinct()
        return kept + allowed.filter { it !in kept }
    }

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
        val version = root.get("specVersion")?.takeIf { it.isJsonPrimitive }?.asLong
            ?: return Check.Rejected("spec missing specVersion")
        if (version <= lastAppliedVersion) {
            return Check.Rejected("spec version $version is not newer than applied $lastAppliedVersion")
        }
        return parseSpec(root, version, json, defaultSpec())
    }

    /** Parse without a signature check, with the same fallback merge
     *  [validateAndParse] applies: screens and tabs the document does
     *  not redefine come from the built in default spec. Used for the
     *  built in default itself and in tests; remote specs always go
     *  through [validateAndParse]. */
    fun parseUnchecked(json: String): StorefrontSpec {
        val defaults = rawParse(DEFAULT_SPEC_JSON, null)
        return rawParse(json, defaults)
    }

    private fun rawParse(json: String, defaults: StorefrontSpec?): StorefrontSpec {
        val root = JsonParser.parseString(json).asJsonObject
        val version = root.get("specVersion")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0
        return when (val r = parseSpec(root, version, json, defaults)) {
            is Check.Ok -> r.spec
            is Check.Rejected -> throw IllegalStateException("spec invalid: ${r.reason}")
        }
    }

    private fun parseSpec(root: JsonObject, version: Long, rawJson: String, defaults: StorefrontSpec?): Check {
        val baseTabs = defaults?.tabs ?: emptyList()
        val baseTodayCards = defaults?.todayCards ?: emptyList()
        // ---- tabs ----
        val tabs = mutableListOf<SpecTab>()
        val tabsArr = root.getAsJsonArray("tabs")
        if (tabsArr != null) {
            for (el in tabsArr) {
                val t = el.asJsonObject
                val id = t.get("id")?.asString ?: return Check.Rejected("tab missing id")
                if (id !in SpecGrammar.TAB_IDS) return Check.Rejected("unknown tab id: $id")
                val icon = t.get("icon")?.asString ?: id
                if (icon !in SpecGrammar.ICON_KINDS) return Check.Rejected("unknown tab icon: $icon")
                val badge = t.get("badge")?.takeIf { !it.isJsonNull }?.asString
                if (badge != null && badge !in SpecGrammar.BADGE_BINDINGS) {
                    return Check.Rejected("unknown badge binding: $badge")
                }
                tabs += SpecTab(
                    id = id,
                    label = t.get("label")?.asString ?: id.replaceFirstChar { it.uppercase() },
                    icon = icon,
                    screen = t.get("screen")?.asString ?: id,
                    badge = badge,
                )
            }
        }
        // ---- screens ----
        val screens = (defaults?.screens ?: emptyMap()).toMutableMap()
        val screensObj = root.getAsJsonObject("screens")
        if (screensObj != null) {
            for ((screenId, el) in screensObj.entrySet()) {
                val blocks = mutableListOf<SpecBlock>()
                for (bEl in el.asJsonArray) {
                    val b = bEl.asJsonObject
                    val type = b.get("type")?.asString
                        ?: return Check.Rejected("block missing type on screen $screenId")
                    if (type !in SpecGrammar.BLOCK_TYPES) {
                        return Check.Rejected("unknown block type: $type")
                    }
                    validateBlock(type, b)?.let { return Check.Rejected(it) }
                    blocks += SpecBlock(type, b)
                }
                screens[screenId] = blocks
            }
        }
        for (tab in tabs) {
            if (tab.screen !in screens) {
                return Check.Rejected("tab ${tab.id} points at missing screen ${tab.screen}")
            }
        }
        // ---- storefront content (grammar v1 fields, still the data the
        // Today and Apps blocks bind to) ----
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
                    gradient = (c.getAsJsonArray("gradient") ?: JsonArray()).map { it.asString },
                )
            }
        }
        return Check.Ok(
            StorefrontSpec(
                specVersion = version,
                tabs = if (tabs.isNotEmpty()) tabs else baseTabs,
                screens = screens,
                todayCards = if (arr != null) cards else baseTodayCards,
                todayFooter = root.get("todayFooter")?.asString ?: DEFAULT_TODAY_FOOTER,
                categoryOrder = (root.getAsJsonArray("categoryOrder") ?: JsonArray()).map { it.asString },
                appsSectionTitle = root.get("appsSectionTitle")?.asString ?: "Apps",
                appsMyAppsTitle = root.get("appsMyAppsTitle")?.asString ?: "My Apps",
                whatsNewTitle = root.get("whatsNewTitle")?.asString ?: "What's New",
                previewTitle = root.get("previewTitle")?.asString ?: "Preview",
                aboutTitle = root.get("aboutTitle")?.asString ?: "About",
                rawJson = rawJson,
            )
        )
    }

    /** Per block validation of the props that carry vocabulary: actions,
     *  bindings, row and field selections. Anything unknown rejects. */
    private fun validateBlock(type: String, b: JsonObject): String? {
        fun actionOf(key: String): String? {
            val a = b.get(key)?.takeIf { !it.isJsonNull }?.asString ?: return null
            return if (a in SpecGrammar.ACTIONS) null else "unknown action: $a"
        }
        for (key in listOf("action", "avatarAction", "seeAllAction")) {
            actionOf(key)?.let { return it }
        }
        when (type) {
            "statusBanner" -> {
                val kind = b.get("kind")?.asString ?: return "statusBanner missing kind"
                if (kind !in SpecGrammar.BANNER_KINDS) return "unknown statusBanner kind: $kind"
            }
            "information" -> {
                for (row in (b.getAsJsonArray("rows") ?: JsonArray()).map { it.asString }) {
                    if (row !in SpecGrammar.INFO_ROWS) return "unknown information row: $row"
                }
            }
            "statsStrip" -> {
                for (f in (b.getAsJsonArray("fields") ?: JsonArray()).map { it.asString }) {
                    if (f !in SpecGrammar.STAT_FIELDS) return "unknown stats field: $f"
                }
            }
            "switchesGroup" -> {
                for (sw in (b.getAsJsonArray("switches") ?: JsonArray()).map { it.asJsonObject }) {
                    val bind = sw.get("bind")?.asString ?: return "switch missing bind"
                    if (bind !in SpecGrammar.SWITCH_BINDINGS || bind == "perAppAutoUpdate") {
                        return "unknown switch binding: $bind"
                    }
                }
            }
        }
        return null
    }

    /** The built in default spec: the shipped store, screen for screen,
     *  in this same grammar. Used until a signed remote spec is applied,
     *  and as the per screen fallback for any screen a remote spec does
     *  not redefine. */
    fun defaultSpec(): StorefrontSpec = parseUnchecked(DEFAULT_SPEC_JSON)

    const val DEFAULT_SPEC_JSON = """
{
  "specVersion": 0,
  "tabs": [
    {"id": "today", "label": "Today", "icon": "today", "screen": "today"},
    {"id": "apps", "label": "Apps", "icon": "apps", "screen": "apps"},
    {"id": "updates", "label": "Updates", "icon": "updates", "screen": "updates", "badge": "pendingUpdates"},
    {"id": "search", "label": "Search", "icon": "search", "screen": "search"}
  ],
  "screens": {
    "today": [
      {"type": "largeTitle", "title": "Today", "subtitleBind": "date", "avatarAction": "openSettings"},
      {"type": "emptyNote", "bind": "views", "text": "No apps in the catalogue yet. When a build is published, it appears here."},
      {"type": "digestCard", "title": "Updated This Week", "limit": 5},
      {"type": "todayCards"},
      {"type": "collectionRow", "title": "The Nova Collection", "packages": ["com.novainc.nas", "com.novainc.agt", "com.nova.app", "com.phonepilot"]},
      {"type": "pendingUpdates", "title": "Updates Available", "limit": 3, "seeAllLabel": "See All Updates", "seeAllAction": "goUpdates"},
      {"type": "footerText", "bind": "todayFooter"}
    ],
    "apps": [
      {"type": "largeTitle", "titleBind": "appsSectionTitle", "avatarAction": "openSettings"},
      {"type": "emptyNote", "bind": "views", "text": "The catalogue is empty right now."},
      {"type": "collectionRow", "title": "Featured", "packages": ["com.novainc.nas", "com.novainc.agt", "com.nova.app", "com.phonepilot"]},
      {"type": "installedGroup", "titleBind": "appsMyAppsTitle"},
      {"type": "categoryGroups"}
    ],
    "appPage": [
      {"type": "backLink", "label": "Apps", "action": "back"},
      {"type": "appHero"},
      {"type": "statsStrip", "fields": ["version", "size", "updated", "track"]},
      {"type": "statusBanner", "kind": "notManaged"},
      {"type": "statusBanner", "kind": "revoked"},
      {"type": "statusBanner", "kind": "downgradeBlocked"},
      {"type": "whatsNew", "titleBind": "whatsNewTitle"},
      {"type": "preview", "titleBind": "previewTitle"},
      {"type": "about", "titleBind": "aboutTitle"},
      {"type": "information", "title": "Information", "rows": ["seller", "size", "category", "compatibility", "signature", "channel"]},
      {"type": "updateTrack", "label": "Update track"}
    ],
    "updates": [
      {"type": "largeTitle", "title": "Updates", "avatarAction": "openSettings"},
      {"type": "checkingRow"},
      {"type": "queueList", "title": "Update Queue"},
      {"type": "upToDateHero"},
      {"type": "pendingGroup", "title": "Pending Updates", "actionLabel": "Update All", "action": "updateAll"},
      {"type": "recentUpdates", "title": "Updated Recently", "limit": 8},
      {"type": "noteText", "bind": "autoUpdateNote"}
    ],
    "search": [
      {"type": "largeTitle", "title": "Search"},
      {"type": "searchField", "placeholder": "Apps from Nova Inc"},
      {"type": "resultsGroup", "suggestedLabel": "Suggested"},
      {"type": "noteText", "text": "Search is instant and offline, it searches the catalogue already on your phone."}
    ],
    "settings": [
      {"type": "backLink", "label": "Back", "action": "back"},
      {"type": "screenTitle", "title": "Settings"},
      {"type": "profileGroup"},
      {"type": "groupLabel", "text": "Appearance"},
      {"type": "appearanceGroup"},
      {"type": "groupLabel", "text": "Updates"},
      {"type": "switchesGroup", "switches": [
        {"bind": "autoUpdateGlobal", "title": "Automatic Updates", "subtitle": "For all NAS-managed apps"},
        {"bind": "wifiOnly", "title": "Wi-Fi Only Downloads", "subtitle": "Protect your data bundle"}
      ]},
      {"type": "perAppSwitches", "label": "Per-app auto-update"},
      {"type": "groupLabel", "text": "Store"},
      {"type": "storeGroup"},
      {"type": "groupLabel", "text": "About"},
      {"type": "aboutGroup", "logLabel": "Update Log", "action": "openLog"},
      {"type": "noteText", "text": "NAS is a private store for Nova Inc apps. No account, no analytics, nothing about this phone leaves it. Encrypted builds decrypt on this device with the key baked into NAS at build time; it never leaves the phone."}
    ],
    "log": [
      {"type": "backLink", "label": "Settings", "action": "back"},
      {"type": "screenTitle", "title": "Update Log"},
      {"type": "logList", "emptyText": "Nothing yet. Checks, downloads, verifications and installs will be recorded here."}
    ],
    "history": [
      {"type": "historyList", "title": "Version History"}
    ]
  },
  "todayCards": [
    {"id": "agt-latest", "eyebrow": "Now available", "title": "AGT, the newest build, straight from GitHub", "packageName": "com.novainc.agt", "gradient": ["#232326", "#000000"]},
    {"id": "nova-latest", "eyebrow": "New from Nova Inc", "title": "Nova, social & commerce, always current", "packageName": "com.nova.app", "gradient": ["#7d2ae8", "#ff2d92"]},
    {"id": "nas-about", "eyebrow": "The store itself", "title": "NAS keeps every Nova app current, automatically", "packageName": "com.novainc.nas", "gradient": ["#0a84ff", "#0040dd"]}
  ],
  "todayFooter": "Every app here is built by Nova Inc and delivered from GitHub. If it is in NAS, it is signed by Nova and verified before it installs.",
  "appsSectionTitle": "Apps",
  "appsMyAppsTitle": "My Apps",
  "whatsNewTitle": "What's New",
  "previewTitle": "Preview",
  "aboutTitle": "About"
}
"""
}
