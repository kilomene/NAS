package com.novainc.nas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.novainc.nas.core.AppStateView
import com.novainc.nas.core.AppStatus
import com.novainc.nas.core.DigestBuilder
import com.novainc.nas.featurehost.SpecBlock
import com.novainc.nas.featurehost.SpecFloor
import com.novainc.nas.featurehost.StorefrontSpec
import com.novainc.nas.theme.NasColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Navigation the shell lends to spec rendered screens. The spec names
 *  actions; the shell performs them. */
data class NavActions(
    val onOpenAppPage: (String) -> Unit,
    val onGoTab: (String) -> Unit,
    val onPush: (String) -> Unit,
    val onBack: () -> Unit,
)

/** Everything a block renderer needs: the spec being rendered, the
 *  engine state, the view model (engine operations), navigation, and,
 *  on routed app screens, the app the screen is about. */
class RenderCtx(
    val spec: StorefrontSpec,
    val state: NasViewModel.UiState,
    val vm: NasViewModel,
    val nav: NavActions,
    val appView: AppStateView? = null,
    val query: String = "",
    val shotViewer: Int? = null,
    val onShotViewer: (Int?) -> Unit = {},
) {
    /** The build the app page presents: the one on the owner's selected
     *  track, falling back to the catalogue default. */
    val build get() = appView?.let { it.build ?: it.app.latest }

    fun exec(action: String?, block: SpecBlock) {
        when (action) {
            "openSettings" -> nav.onPush("settings")
            "openLog" -> nav.onPush("log")
            "back" -> nav.onBack()
            "goUpdates" -> nav.onGoTab("updates")
            "goTab" -> nav.onGoTab(block.str("tab", "today"))
            "checkNow" -> vm.checkNow()
            "updateAll" -> vm.updateAll()
            "openHistory" -> appView?.let { nav.onPush("history:${it.app.packageName}") }
        }
    }

    /** A block's display title: a literal "title" prop wins, then a
     *  "titleBind" naming a spec level content field. */
    fun titleOf(block: SpecBlock, fallback: String): String {
        val literal = block.str("title")
        if (literal.isNotEmpty()) return literal
        return when (block.str("titleBind")) {
            "appsSectionTitle" -> spec.appsSectionTitle
            "appsMyAppsTitle" -> spec.appsMyAppsTitle
            "whatsNewTitle" -> spec.whatsNewTitle
            "previewTitle" -> spec.previewTitle
            "aboutTitle" -> spec.aboutTitle
            else -> fallback
        }
    }
}

@Composable
fun SpecTabScreen(screenId: String, spec: StorefrontSpec, state: NasViewModel.UiState, vm: NasViewModel, nav: NavActions) {
    val listState = rememberLazyListState()
    val query by vm.searchQuery.collectAsState()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState) {
        renderBlocks(spec.screen(screenId), RenderCtx(spec, state, vm, nav, query = query))
    }
}

@Composable
fun SpecRouteScreen(screenId: String, spec: StorefrontSpec, state: NasViewModel.UiState, vm: NasViewModel, nav: NavActions, appView: AppStateView?) {
    if (screenId == "history" && appView != null) {
        HistoryScreenFromSpec(spec.screen(screenId), RenderCtx(spec, state, vm, nav, appView))
        return
    }
    var shotViewer by rememberSaveable { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState) {
            renderBlocks(spec.screen(screenId), RenderCtx(spec, state, vm, nav, appView, shotViewer = shotViewer) { shotViewer = it })
        }
        val openShot = shotViewer
        if (openShot != null && appView != null && appView.app.screenshotUrls.isNotEmpty()) {
            ScreenshotViewer(urls = appView.app.screenshotUrls, startIndex = openShot,
                onClose = { shotViewer = null })
        }
    }
}

fun LazyListScope.renderBlocks(blocks: List<SpecBlock>, ctx: RenderCtx) {
    for (block in blocks) {
        when (block.type) {
            // ---------- frame and text ----------
            "largeTitle" -> item {
                val subtitle = if (block.str("subtitleBind") == "date")
                    SimpleDateFormat("EEEE, MMMM d", Locale.US).format(Date()) else null
                val avatarAction = block.strOrNull("avatarAction")
                LargeTitle(
                    ctx.titleOf(block, ""),
                    subtitle = subtitle,
                    onAvatar = avatarAction?.let { a -> { ctx.exec(a, block) } },
                )
            }
            "screenTitle" -> item {
                Text(ctx.titleOf(block, ""), fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(block.int("gapAfter", 12).dp))
            }
            "backLink" -> item {
                Text("‹  ${block.str("label")}", color = NasColors.Blue, fontSize = 17.sp,
                    modifier = Modifier.clickable { ctx.exec(block.strOrNull("action") ?: "back", block) }
                        .padding(vertical = 10.dp))
            }
            "groupLabel" -> item { GroupLabel(block.str("text")) }
            "sectionHeader" -> item { SectionHeader(block.str("text")) }
            "noteText" -> item {
                val text = if (block.str("bind") == "autoUpdateNote")
                    "Automatic updates are ${if (ctx.state.settings.autoUpdateGlobal) "on" else "off"}. NAS checks in the background and the moment a new build is published, silent updates apply only to apps NAS manages, and every one is logged."
                else block.str("text")
                Text(text, color = NasColors.Secondary, fontSize = 13.sp, lineHeight = 18.sp,
                    modifier = Modifier.padding(top = block.int("topPad", 16).dp, bottom = block.int("bottomPad", 26).dp))
            }
            "footerText" -> {
                val text = if (block.str("bind") == "todayFooter") ctx.spec.todayFooter else block.str("text")
                if (text.isNotBlank()) {
                    item {
                        Text(text, color = NasColors.Secondary, fontSize = 13.sp, lineHeight = 18.sp,
                            modifier = Modifier.padding(top = 8.dp, bottom = 26.dp))
                    }
                }
            }
            "emptyNote" -> if (block.str("bind") == "views" && ctx.state.views.isEmpty()) {
                item { EmptyCard(block.str("text")) }
            }
            // ---------- Today ----------
            "todayCards" -> items(ctx.spec.todayCards, key = { it.id }) { card ->
                val view = card.packageName?.let { pkg -> ctx.state.views.firstOrNull { it.app.packageName == pkg } }
                val (c1, c2) = card.gradient.getOrNull(0)?.let { hex ->
                    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.DarkGray) to
                        runCatching { Color(android.graphics.Color.parseColor(card.gradient.getOrNull(1) ?: hex)) }.getOrDefault(Color.Black)
                } ?: (Color.DarkGray to Color.Black)
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 18.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable(enabled = view != null) { view?.let { ctx.nav.onOpenAppPage(it.app.packageName) } },
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(290.dp)
                            .background(Brush.verticalGradient(listOf(c1, c2))),
                    ) {
                        if (view != null) {
                            Box(Modifier.align(Alignment.BottomEnd).padding(end = 6.dp)) {
                                Box(Modifier.size(170.dp).clip(RoundedCornerShape(38.dp))) {
                                    AppIcon(view.app.packageName, view.app.displayName, 170)
                                }
                            }
                        }
                        Column(Modifier.padding(20.dp)) {
                            Text(card.eyebrow.uppercase(), color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(5.dp))
                            Text(card.title, color = Color.White, fontSize = 27.sp,
                                fontWeight = FontWeight.ExtraBold, lineHeight = 32.sp)
                        }
                    }
                    if (view != null) {
                        AppRow(
                            view = view,
                            downloading = ctx.state.downloads.containsKey(view.app.packageName),
                            progress = ctx.state.downloads[view.app.packageName],
                            onPill = { v ->
                                if (v.status == AppStatus.UPDATE_AVAILABLE) ctx.nav.onGoTab("updates") else ctx.vm.onPill(v)
                            },
                            onOpen = { ctx.nav.onOpenAppPage(it.app.packageName) },
                        )
                    }
                }
            }
            "pendingUpdates" -> {
                val pending = ctx.state.views.filter { it.updateAvailable }
                if (pending.isNotEmpty()) {
                    item {
                        IosGroup {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(block.str("title", "Updates Available"), fontSize = 17.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f))
                                Box(
                                    Modifier.size(21.dp).background(NasColors.Red, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(pending.size.toString(), color = Color.White,
                                        fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                            pending.take(block.int("limit", 3)).forEach { view ->
                                Hairline(88.dp)
                                AppRow(view, ctx.state.downloads.containsKey(view.app.packageName),
                                    ctx.state.downloads[view.app.packageName], ctx.vm::onPill) { ctx.nav.onOpenAppPage(it.app.packageName) }
                            }
                            Hairline(16.dp)
                            Text(block.str("seeAllLabel", "See All Updates"), color = NasColors.Blue, fontSize = 16.sp,
                                modifier = Modifier.clickable { ctx.exec(block.strOrNull("seeAllAction") ?: "goUpdates", block) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp))
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
            "digestCard" -> {
                val entries = DigestBuilder.build(ctx.vm.loadLog(), ctx.state.registry,
                    System.currentTimeMillis(), block.int("limit", 5))
                item { SectionHeader(block.str("title", "Updated This Week")) }
                item {
                    IosGroup {
                        if (entries.isEmpty()) {
                            Text("Nothing has updated in the last seven days yet. When an update lands, it shows here with what changed.",
                                color = NasColors.Secondary, fontSize = 14.5.sp, lineHeight = 19.sp,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                        } else {
                            entries.forEachIndexed { i, e ->
                                if (i > 0) Hairline(72.dp)
                                Column(Modifier.fillMaxWidth()
                                    .clickable { ctx.nav.onOpenAppPage(e.packageName) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp)) {
                                    Row(Modifier.fillMaxWidth(),
                                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
                                        Text(e.displayName, fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
                                        Text(SimpleDateFormat("EEE HH:mm", Locale.US).format(Date(e.at)),
                                            color = NasColors.Secondary, fontSize = 13.sp)
                                    }
                                    Text("Updated to version ${e.versionName}",
                                        color = NasColors.Secondary, fontSize = 13.5.sp)
                                    if (e.changelogLine.isNotBlank()) {
                                        Text(e.changelogLine, fontSize = 13.5.sp, lineHeight = 17.sp,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            "collectionRow" -> {
                val pkgs = block.strList("packages")
                val category = block.strOrNull("category")
                val views = ctx.state.views.filter { v ->
                    (pkgs.isNotEmpty() && v.app.packageName in pkgs) ||
                        (category != null && v.app.category == category)
                }.sortedBy { if (pkgs.isNotEmpty()) pkgs.indexOf(it.app.packageName) else 0 }
                if (views.isNotEmpty()) {
                    item { SectionHeader(block.str("title", "Collection")) }
                    item {
                        LazyRow(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(18.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            items(views, key = { it.app.packageName }) { v ->
                                Column(
                                    Modifier.width(84.dp).clickable { ctx.nav.onOpenAppPage(v.app.packageName) },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    AppIcon(v.app.packageName, v.app.displayName, 60)
                                    Spacer(Modifier.height(6.dp))
                                    Text(v.app.displayName, fontSize = 12.5.sp, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(5.dp))
                                    NasPill(pillActionFor(v, ctx.state.downloads.containsKey(v.app.packageName)),
                                        ctx.state.downloads[v.app.packageName]) { ctx.vm.onPill(v) }
                                }
                            }
                        }
                    }
                }
            }
            "queueList" -> {
                val active = ctx.state.downloads
                val waiting = ctx.state.views.filter { it.updateAvailable && !active.containsKey(it.app.packageName) }
                if (active.isNotEmpty() || waiting.isNotEmpty()) {
                    item { SectionHeader(block.str("title", "Update Queue")) }
                    item {
                        IosGroup {
                            var first = true
                            for ((pkg, frac) in active) {
                                if (!first) Hairline(72.dp); first = false
                                val v = ctx.state.views.firstOrNull { it.app.packageName == pkg }
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
                                    Text(v?.app?.displayName ?: pkg, fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
                                    Text("${(frac * 100).toInt()}%", color = NasColors.Blue,
                                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                }
                            }
                            for (v in waiting) {
                                if (!first) Hairline(72.dp); first = false
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
                                    Text(v.app.displayName, fontSize = 15.5.sp)
                                    Text("Waiting", color = NasColors.Secondary, fontSize = 14.5.sp)
                                }
                            }
                        }
                    }
                }
            }
            // ---------- Apps ----------
            "installedGroup" -> {
                val installed = ctx.state.views.filter { it.installedVersionCode != null }
                if (installed.isNotEmpty()) {
                    item { SectionHeader(ctx.titleOf(block, "My Apps")) }
                    item {
                        IosGroup {
                            installed.forEachIndexed { i, view ->
                                if (i > 0) Hairline(88.dp)
                                AppRow(view, ctx.state.downloads.containsKey(view.app.packageName),
                                    ctx.state.downloads[view.app.packageName], ctx.vm::onPill) { ctx.nav.onOpenAppPage(it.app.packageName) }
                            }
                        }
                    }
                }
            }
            "categoryGroups" -> {
                val byCategory = ctx.state.views.groupBy { it.app.category }
                val ordered = byCategory.entries.sortedBy { (category, _) ->
                    val idx = ctx.spec.categoryOrder.indexOf(category)
                    if (idx < 0) Int.MAX_VALUE else idx
                }
                for ((category, views) in ordered) {
                    item { GroupLabel(category) }
                    item {
                        IosGroup {
                            views.forEachIndexed { i, view ->
                                if (i > 0) Hairline(88.dp)
                                AppRow(view, ctx.state.downloads.containsKey(view.app.packageName),
                                    ctx.state.downloads[view.app.packageName], ctx.vm::onPill) { ctx.nav.onOpenAppPage(it.app.packageName) }
                            }
                        }
                    }
                }
            }
            else -> renderScreenBlocks(block, ctx)
        }
    }
}

fun LazyListScope.renderScreenBlocks(block: SpecBlock, ctx: RenderCtx) {
    val view = ctx.appView
    val build = ctx.build
    when (block.type) {
        // ---------- App page ----------
        "appHero" -> if (view != null && build != null) {
            item {
                val app = view.app
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    AppIcon(app.packageName, app.displayName, 118)
                    Spacer(Modifier.height(12.dp))
                    Text(app.displayName, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center)
                    Text(app.description.ifBlank { app.category }, color = NasColors.Secondary,
                        fontSize = 15.sp, textAlign = TextAlign.Center, maxLines = 2,
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp))
                    Text(app.developer, color = NasColors.Blue, fontSize = 15.sp,
                        modifier = Modifier.padding(top = 2.dp))
                    Spacer(Modifier.height(12.dp))
                    NasPill(
                        pillActionFor(view, ctx.state.downloads.containsKey(app.packageName)),
                        ctx.state.downloads[app.packageName],
                    ) { ctx.vm.onPill(view) }
                }
                Spacer(Modifier.height(18.dp))
                Box(Modifier.fillMaxWidth().height(0.6.dp)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)))
            }
        }
        "statsStrip" -> if (view != null && build != null) {
            item {
                val fields = block.strList("fields").ifEmpty { listOf("version", "size", "updated", "track") }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    fields.forEachIndexed { i, f ->
                        if (i > 0) StatDivider()
                        when (f) {
                            "version" -> Stat(build.versionName, "Version")
                            "size" -> Stat(formatSize(build.sizeBytes), "Size")
                            "updated" -> Stat(shortDate(build.publishedAt), "Updated")
                            "track" -> Stat(build.buildType.replaceFirstChar { it.uppercase() }, "Track")
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(0.6.dp)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)))
            }
        }
        "statusBanner" -> if (view != null) {
            val kind = block.str("kind")
            val show = when (kind) {
                "notManaged" -> !view.managedByNas && view.installedVersionCode != null && view.status == AppStatus.UPDATE_AVAILABLE
                "revoked" -> view.status == AppStatus.REVOKED
                "downgradeBlocked" -> view.status == AppStatus.DOWNGRADE_BLOCKED
                else -> false
            }
            if (show) {
                item {
                    when (kind) {
                        "notManaged" -> Box(Modifier.fillMaxWidth().padding(top = 14.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Color(0xFFFFF4E5)).padding(14.dp)) {
                            Text("Installed outside NAS. Install this update via NAS once to enable automatic updates.",
                                color = Color(0xFF7A4A00), fontSize = 14.sp, lineHeight = 19.sp)
                        }
                        "revoked" -> Box(Modifier.fillMaxWidth().padding(top = 14.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Color(0xFFFDECEA)).padding(14.dp)) {
                            Text("This version was revoked by the publisher and will not be installed.",
                                color = Color(0xFF8B1A12), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                        "downgradeBlocked" -> Box(Modifier.fillMaxWidth().padding(top = 14.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Color(0xFFFFF4E5)).padding(14.dp)) {
                            Text("The ${view.selectedTrack} build in the store carries a lower version number than the build on this phone, and Android cannot install a lower number over a higher one. To switch to the ${view.selectedTrack} track, uninstall the app first, then install it here.",
                                color = Color(0xFF7A4A00), fontSize = 14.sp, lineHeight = 19.sp)
                        }
                    }
                }
            }
        }
        "whatsNew" -> if (view != null && build != null) {
            item {
                val app = view.app
                val hasHistory = app.history.isNotEmpty()
                Row(
                    Modifier.fillMaxWidth()
                        .then(if (hasHistory) Modifier.clickable { ctx.exec("openHistory", block) } else Modifier)
                        .padding(top = 20.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(ctx.titleOf(block, "What's New"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    if (hasHistory) {
                        Text(" ›", fontSize = 22.sp, fontWeight = FontWeight.Bold,
                            color = NasColors.Secondary)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
                    Text("Version ${build.versionName}", fontSize = 15.sp, color = NasColors.Secondary)
                    Text(relativeTime(build.publishedAt), color = NasColors.Secondary, fontSize = 15.sp)
                }
                Text(build.changelog.ifBlank { "No notes for this version." },
                    fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 5.dp))
            }
        }
        "preview" -> if (view != null && view.app.screenshotUrls.isNotEmpty()) {
            item {
                SectionHeader(ctx.titleOf(block, "Preview"))
                LazyRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                    items(view.app.screenshotUrls.size) { i ->
                        AsyncImage(
                            model = view.app.screenshotUrls[i],
                            contentDescription = "${view.app.displayName} screenshot ${i + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 138.dp, height = 245.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .border(0.6.dp,
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                                    RoundedCornerShape(16.dp))
                                .clickable { ctx.onShotViewer(i) },
                        )
                    }
                }
            }
        }
        "about" -> if (view != null && view.app.description.isNotBlank()) {
            item {
                SectionHeader(ctx.titleOf(block, "About"))
                Text(view.app.description, fontSize = 15.sp, lineHeight = 21.sp)
            }
        }
        "information" -> if (view != null && build != null) {
            item {
                val app = view.app
                val rows = block.strList("rows").ifEmpty {
                    listOf("seller", "size", "category", "compatibility", "signature", "channel")
                }
                SectionHeader(block.str("title", "Information"))
                IosGroup {
                    rows.forEachIndexed { i, row ->
                        if (i > 0) Hairline()
                        when (row) {
                            "seller" -> InfoRow("Seller", app.developer)
                            "size" -> InfoRow("Size", formatSize(build.sizeBytes))
                            "category" -> InfoRow("Category", app.category)
                            "compatibility" -> InfoRow("Compatibility", "Android ${when (build.minSdk) { 26 -> "8.0" else -> "API ${build.minSdk}" }} or later")
                            "signature" -> InfoRow("Signature", "Verified · Nova Inc", NasColors.Green)
                            "channel" -> InfoRow("Channel", app.channel.replaceFirstChar { it.uppercase() })
                        }
                    }
                }
            }
        }
        "updateTrack" -> if (view != null) {
            item {
                val app = view.app
                GroupLabel(block.str("label", "Update track"))
                IosGroup {
                    Column(Modifier.padding(16.dp)) {
                        IosSegmented(
                            options = listOf("Release", "Debug"),
                            selectedIndex = if (view.selectedTrack == "debug") 1 else 0,
                            onSelect = { idx -> ctx.vm.setTrack(app.packageName, if (idx == 1) "debug" else "release") },
                        )
                        val inStore = app.availableTracks.joinToString(" and ") { t ->
                            "${t.replaceFirstChar { it.uppercase() }} ${app.buildFor(t)?.versionName ?: ""}".trim()
                        }
                        Text(
                            if (view.build == null)
                                "The ${view.selectedTrack} track is not published for this app yet. In the store: $inStore."
                            else
                                "In the store: $inStore. Updates follow the track you pick here, and the two tracks never overwrite each other on their own.",
                            color = NasColors.Secondary, fontSize = 12.5.sp, lineHeight = 17.sp,
                            modifier = Modifier.padding(top = 10.dp))
                    }
                }
            }
        }
        // ---------- Updates ----------
        "checkingRow" -> if (ctx.state.checking) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = NasColors.Blue)
                    Spacer(Modifier.width(9.dp))
                    Text("Checking for updates…", color = NasColors.Secondary, fontSize = 14.sp)
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        "upToDateHero" -> if (ctx.state.views.none { it.updateAvailable }) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(top = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CheckCircle(66)
                    Spacer(Modifier.height(14.dp))
                    Text("You're up to date", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text("Every NAS app on this phone is at the latest verified version.",
                        color = NasColors.Secondary, fontSize = 14.5.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(start = 30.dp, end = 30.dp, top = 5.dp))
                    if (ctx.state.settings.lastCheckedAt > 0) {
                        Text("Last checked ${SimpleDateFormat("HH:mm", Locale.US).format(Date(ctx.state.settings.lastCheckedAt))}",
                            color = NasColors.Secondary, fontSize = 12.5.sp,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        "pendingGroup" -> {
            val pending = ctx.state.views.filter { it.updateAvailable }
            if (pending.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(block.str("title", "Pending Updates"), fontSize = 22.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        Text(block.str("actionLabel", "Update All"), color = NasColors.Blue, fontSize = 16.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { ctx.exec(block.strOrNull("action") ?: "updateAll", block) }.padding(6.dp))
                    }
                }
                item {
                    IosGroup {
                        pending.forEachIndexed { i, v ->
                            if (i > 0) Hairline(88.dp)
                            Column {
                                AppRow(v, ctx.state.downloads.containsKey(v.app.packageName),
                                    ctx.state.downloads[v.app.packageName], ctx.vm::onPill) { ctx.nav.onOpenAppPage(it.app.packageName) }
                                Text((v.build ?: v.app.latest).changelog.ifBlank { "Improvements and fixes." },
                                    color = NasColors.Secondary, fontSize = 13.5.sp, lineHeight = 18.sp,
                                    maxLines = 3,
                                    modifier = Modifier.padding(start = 88.dp, end = 16.dp, bottom = 11.dp))
                            }
                        }
                    }
                }
            }
        }
        "recentUpdates" -> {
            val recent = ctx.vm.loadLog().filter { it.type == "install" || it.type == "self-update" }.take(block.int("limit", 8))
            if (recent.isNotEmpty()) {
                item { SectionHeader(block.str("title", "Updated Recently")) }
                item {
                    IosGroup {
                        recent.forEachIndexed { i, e ->
                            if (i > 0) Hairline(74.dp)
                            val v = e.packageName?.let { pkg -> ctx.state.views.firstOrNull { it.app.packageName == pkg } }
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (v != null) AppIcon(v.app.packageName, v.app.displayName, 46)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(v?.app?.displayName ?: (e.packageName ?: "NAS"),
                                        fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
                                    Text("${e.detail} · ${SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(e.at))}",
                                        color = NasColors.Secondary, fontSize = 12.5.sp, maxLines = 2)
                                }
                                if (v != null) NasPill(PillAction.OPEN, null) { ctx.vm.openApp(v.app.packageName) }
                            }
                        }
                    }
                }
            }
        }
        // ---------- Search ----------
        "searchField" -> item {
            IosSearchField(ctx.query, { ctx.vm.searchQuery.value = it }, block.str("placeholder", "Apps from Nova Inc"))
        }
        "resultsGroup" -> {
            val query = ctx.query
            val results = if (query.isBlank()) ctx.state.views else ctx.state.views.filter {
                it.app.displayName.contains(query, ignoreCase = true) ||
                    it.app.packageName.contains(query, ignoreCase = true) ||
                    it.app.category.contains(query, ignoreCase = true)
            }
            item {
                GroupLabel(if (query.isBlank()) block.str("suggestedLabel", "Suggested")
                    else "${results.size} result${if (results.size == 1) "" else "s"}")
            }
            if (results.isEmpty()) {
                item { EmptyCard("No apps match “$query”.") }
            } else {
                item {
                    IosGroup {
                        results.forEachIndexed { i, v ->
                            if (i > 0) Hairline(88.dp)
                            AppRow(v, ctx.state.downloads.containsKey(v.app.packageName),
                                ctx.state.downloads[v.app.packageName], ctx.vm::onPill) { ctx.nav.onOpenAppPage(it.app.packageName) }
                        }
                    }
                }
            }
        }
        // ---------- Settings ----------
        "profileGroup" -> item {
            IosGroup {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(58.dp).clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFF48484A), Color(0xFF1C1C1E)))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Z", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Spacer(Modifier.width(13.dp))
                    Column {
                        Text("Zenas Ayansipe", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("Nova Inc · Store owner", color = NasColors.Secondary, fontSize = 13.5.sp)
                    }
                }
            }
        }
        "appearanceGroup" -> item {
            val settings = ctx.state.settings
            IosGroup {
                Column(Modifier.padding(16.dp)) {
                    IosSegmented(
                        options = listOf("Light", "System", "Dark"),
                        selectedIndex = when (settings.theme) { "light" -> 0; "dark" -> 2; else -> 1 },
                        onSelect = { ctx.vm.setTheme(listOf("light", "system", "dark")[it]) },
                    )
                    Text("System follows your phone, light by day, dark by night, switching by itself.",
                        color = NasColors.Secondary, fontSize = 12.5.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
        "switchesGroup" -> item {
            val settings = ctx.state.settings
            val switches = block.objList("switches")
            IosGroup {
                switches.forEachIndexed { i, sw ->
                    if (i > 0) Hairline()
                    val bind = sw.get("bind")?.asString ?: ""
                    val title = sw.get("title")?.asString ?: ""
                    val subtitle = sw.get("subtitle")?.asString ?: ""
                    when (bind) {
                        "autoUpdateGlobal" -> SettingSwitch(title, subtitle, settings.autoUpdateGlobal) { ctx.vm.setAutoUpdateGlobal(it) }
                        "wifiOnly" -> SettingSwitch(title, subtitle, settings.wifiOnly) { ctx.vm.setWifiOnly(it) }
                    }
                }
            }
        }
        "perAppSwitches" -> if (ctx.state.views.isNotEmpty()) {
            item { GroupLabel(block.str("label", "Per-app auto-update")) }
            item {
                val settings = ctx.state.settings
                IosGroup {
                    ctx.state.views.forEachIndexed { i, v ->
                        if (i > 0) Hairline()
                        SettingSwitch(
                            v.app.displayName,
                            if (v.managedByNas) "Managed by NAS" else "Install via NAS once to manage",
                            ctx.vm.storeSettings().perAppAutoUpdate[v.app.packageName] ?: settings.autoUpdateGlobal,
                        ) { ctx.vm.setAutoUpdateFor(v.app.packageName, it) }
                    }
                }
            }
        }
        "backgroundGroup" -> item {
            val settings = ctx.state.settings
            val appCtx = androidx.compose.ui.platform.LocalContext.current
            IosGroup {
                SettingSwitch(
                    "Keep NAS Running",
                    "Guardian service checks for updates while the phone sleeps",
                    settings.guardianEnabled,
                ) { ctx.vm.setGuardianEnabled(it) }
                Hairline()
                InfoRow("Guardian", ctx.vm.guardianStatusText(),
                    if (ctx.vm.guardianStatusText() == "Running") NasColors.Green else NasColors.Secondary)
                if (android.os.Build.MANUFACTURER.contains("xiaomi", ignoreCase = true)) {
                    Hairline()
                    Text("Autostart and Battery (MIUI)", color = NasColors.Blue, fontSize = 16.sp,
                        modifier = Modifier.fillMaxWidth().clickable {
                            val miui = android.content.Intent().setComponent(
                                android.content.ComponentName(
                                    "com.miui.securitycenter",
                                    "com.miui.permcenter.autostart.AutoStartManagementActivity",
                                )
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            try { appCtx.startActivity(miui) } catch (e: Exception) {
                                try {
                                    appCtx.startActivity(
                                        android.content.Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.parse("package:${appCtx.packageName}"),
                                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (e2: Exception) { }
                            }
                        }.padding(horizontal = 16.dp, vertical = 12.dp))
                }
                Hairline()
                Text("Open App System Page", color = NasColors.Blue, fontSize = 16.sp,
                    modifier = Modifier.fillMaxWidth().clickable {
                        try {
                            appCtx.startActivity(
                                android.content.Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.parse("package:${appCtx.packageName}"),
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (e: Exception) { }
                    }.padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
        "storeGroup" -> item {
            val settings = ctx.state.settings
            IosGroup {
                InfoRow("Registry", "v${settings.lastRegistryVersion}")
                Hairline()
                InfoRow("Last checked", if (settings.lastCheckedAt == 0L) "Never" else SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(settings.lastCheckedAt)))
                Hairline()
                InfoRow("Decryption key", if (ctx.vm.hasAgeIdentity()) "Built in" else "Not configured",
                    if (ctx.vm.hasAgeIdentity()) NasColors.Green else NasColors.Red)
                Hairline()
                Text("Check for Updates", color = NasColors.Blue, fontSize = 16.sp,
                    modifier = Modifier.fillMaxWidth().clickable { ctx.vm.checkNow() }
                        .padding(horizontal = 16.dp, vertical = 12.dp))
                Hairline()
                val appCtx = androidx.compose.ui.platform.LocalContext.current
                val pm = appCtx.getSystemService(android.os.PowerManager::class.java)
                val exempt = pm?.isIgnoringBatteryOptimizations(appCtx.packageName) == true
                Row(
                    Modifier.fillMaxWidth()
                        .then(if (exempt) Modifier else Modifier.clickable {
                            try {
                                appCtx.startActivity(
                                    android.content.Intent(
                                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        android.net.Uri.parse("package:${appCtx.packageName}"),
                                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (e: Exception) { }
                        })
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Background updates", color = NasColors.Secondary, fontSize = 15.sp)
                    Text(if (exempt) "Allowed" else "Restricted, tap to allow",
                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                        color = if (exempt) NasColors.Green else NasColors.Blue)
                }
                Hairline()
                val dlBytes = ctx.vm.downloadsBytes()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Downloaded files", color = NasColors.Secondary, fontSize = 15.sp)
                    Text(formatSize(dlBytes), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
                if (dlBytes > 0) {
                    Hairline()
                    Text("Clear Downloaded Files", color = NasColors.Red, fontSize = 16.sp,
                        modifier = Modifier.fillMaxWidth().clickable { ctx.vm.clearDownloads() }
                            .padding(horizontal = 16.dp, vertical = 12.dp))
                }
                Hairline()
                Text("Export Backup", color = NasColors.Blue, fontSize = 16.sp,
                    modifier = Modifier.fillMaxWidth().clickable { ctx.vm.exportBackup() }
                        .padding(horizontal = 16.dp, vertical = 12.dp))
                Hairline()
                Text("Import Backup", color = NasColors.Blue, fontSize = 16.sp,
                    modifier = Modifier.fillMaxWidth().clickable { ctx.vm.importBackup() }
                        .padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
        "aboutGroup" -> item {
            IosGroup {
                Row(
                    Modifier.fillMaxWidth().clickable { ctx.exec(block.strOrNull("action") ?: "openLog", block) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(block.str("logLabel", "Update Log"), fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("›", color = NasColors.Secondary, fontSize = 20.sp)
                }
                Hairline()
                ctx.vm.diagnostics().forEachIndexed { i, (k, v) ->
                    if (i > 0) Hairline()
                    InfoRow(k, v)
                }
            }
        }
        // ---------- Log ----------
        "logList" -> {
            val events = ctx.vm.loadLog()
            if (events.isEmpty()) {
                item { EmptyCard(block.str("emptyText")) }
            } else {
                item {
                    IosGroup {
                        events.forEachIndexed { i, e ->
                            if (i > 0) Hairline()
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 11.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
                                    Text(e.type.uppercase(), fontWeight = FontWeight.Bold, fontSize = 11.5.sp,
                                        color = if (e.type == "security") NasColors.Red else NasColors.Blue)
                                    Text(SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date(e.at)),
                                        color = NasColors.Secondary, fontSize = 12.sp)
                                }
                                Text(e.detail, fontSize = 14.sp, lineHeight = 19.sp,
                                    modifier = Modifier.padding(top = 2.dp))
                                if (e.packageName != null) {
                                    Text(e.packageName, color = NasColors.Secondary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Version History (Amendment B) rendered from its spec block: large
 *  title, circular back button, plain list, newest first. */
@Composable
fun HistoryScreenFromSpec(blocks: List<SpecBlock>, ctx: RenderCtx) {
    val view = ctx.appView ?: return
    val app = view.app
    val block = blocks.firstOrNull { it.type == "historyList" }
    data class HRow(val versionName: String, val publishedAt: String, val changelog: String,
                    val code: Long, val build: com.novainc.nas.store.RegistryAppLatest?)
    val entries = listOf(
        HRow(app.latest.versionName, app.latest.publishedAt, app.latest.changelog, app.latest.versionCode, app.latest),
    ) + app.history.map { HRow(it.versionName, it.publishedAt, it.changelog, it.versionCode, it.build) }
    val installedCode = view.installedVersionCode
    val appCtx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.size(36.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(0.6.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), CircleShape)
                .clickable { ctx.nav.onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Text("‹", fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 3.dp))
        }
        Text(block?.str("title") ?: "Version History", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(entries.size) { i ->
                val e = entries[i]
                if (i > 0) {
                    Box(Modifier.fillMaxWidth().height(0.6.dp)
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)))
                }
                HistoryEntry(e.versionName, e.publishedAt, e.changelog)
                // Rollback and direct build installs (owner's order
                // 2026-12-01): any row whose full build the store
                // carries can be installed from here. Going back to an
                // older build starts with the system removal screen,
                // because Android will not install a lower version code
                // over a higher one.
                if (e.build != null) {
                    when {
                        installedCode == null ->
                            HistoryAction("Install this build") { ctx.vm.installBuild(app.packageName, e.code) }
                        e.code == installedCode ->
                            Text("Installed now", color = NasColors.Secondary, fontSize = 14.5.sp,
                                modifier = Modifier.padding(bottom = 12.dp))
                        e.code > installedCode ->
                            HistoryAction("Update to this build") { ctx.vm.installBuild(app.packageName, e.code) }
                        else ->
                            HistoryAction("Go back to this build") {
                                ctx.vm.startRollback(app.packageName, e.code)
                                try {
                                    appCtx.startActivity(
                                        android.content.Intent(android.content.Intent.ACTION_DELETE,
                                            android.net.Uri.parse("package:${app.packageName}"))
                                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (ex: Exception) { }
                            }
                    }
                }
            }
            item { Spacer(Modifier.height(30.dp)) }
        }
    }
}

@Composable
private fun HistoryAction(label: String, onClick: () -> Unit) {
    Text(label, color = NasColors.Blue, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clickable { onClick() }.padding(bottom = 12.dp, top = 2.dp))
}
