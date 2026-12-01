package com.novainc.nas.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.novainc.nas.core.AppStateView
import com.novainc.nas.core.AppStatus
import com.novainc.nas.core.StatusEngine
import com.novainc.nas.featurehost.StorefrontSpec
import com.novainc.nas.theme.NasColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class NasTab(val label: String, val icon: TabIconKind) {
    TODAY("Today", TabIconKind.TODAY),
    APPS("Apps", TabIconKind.APPS),
    UPDATES("Updates", TabIconKind.UPDATES),
    SEARCH("Search", TabIconKind.SEARCH),
}

@Composable
fun NasApp(vm: NasViewModel, initialTab: String?) {
    val state by vm.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(NasTab.TODAY) }
    var selectedPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var showLog by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(initialTab) {
        if (initialTab == "updates") tab = NasTab.UPDATES
    }
    LaunchedEffect(Unit) { vm.scheduleBackground() }

    val pending = StatusEngine.pendingUpdateCount(state.views)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NasTabBar(
                current = tab,
                pendingUpdates = pending,
                onSelect = { picked ->
                    if (picked == tab) {
                        vm.checkNow()
                    } else {
                        tab = picked
                    }
                    selectedPackage = null
                    showLog = false
                    showSettings = false
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading && state.registry == null -> LoadingSkeleton()
                showLog -> LogScreen(vm, onBack = { showLog = false })
                showSettings -> SettingsScreen(
                    vm,
                    onBack = { showSettings = false },
                    onShowLog = { showLog = true },
                )
                selectedPackage != null -> {
                    val view = state.views.firstOrNull { it.app.packageName == selectedPackage }
                    if (view == null) {
                        selectedPackage = null
                    } else {
                        AppPageScreen(
                            view = view,
                            downloading = state.downloads.containsKey(view.app.packageName),
                            progress = state.downloads[view.app.packageName],
                            vm = vm,
                            spec = state.spec,
                            onBack = { selectedPackage = null },
                        )
                    }
                }
                else -> when (tab) {
                    NasTab.TODAY -> TodayScreen(state, vm,
                        onOpenApp = { selectedPackage = it },
                        onGoUpdates = { tab = NasTab.UPDATES },
                        onOpenSettings = { showSettings = true })
                    NasTab.APPS -> AppsScreen(state, vm,
                        onOpenApp = { selectedPackage = it },
                        onOpenSettings = { showSettings = true })
                    NasTab.UPDATES -> UpdatesScreen(state, vm,
                        onOpenApp = { selectedPackage = it },
                        onOpenSettings = { showSettings = true })
                    NasTab.SEARCH -> SearchScreen(state, vm,
                        onOpenApp = { selectedPackage = it })
                }
            }
            state.error?.let { err ->
                if (state.registry != null) {
                    Box(
                        Modifier.fillMaxWidth().padding(16.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFFFF4E5))
                            .padding(13.dp),
                    ) {
                        Text("$err, showing the catalogue from the last check.",
                            color = Color(0xFF7A4A00), fontSize = 13.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun NasTabBar(current: NasTab, pendingUpdates: Int, onSelect: (NasTab) -> Unit) {
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.fillMaxWidth().height(0.6.dp)
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)))
        Row(
            Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 16.dp),
        ) {
            for (t in NasTab.entries) {
                val selected = t == current
                val color = if (selected) NasColors.Blue else Color(0xFFA1A1A6)
                var pressed by remember { mutableStateOf(false) }
                val scale by animateFloatAsState(if (pressed) 0.88f else 1f, label = "tabPress")
                Column(
                    modifier = Modifier.weight(1f)
                        .scale(scale)
                        .clickable {
                            pressed = true
                            onSelect(t)
                            pressed = false
                        }
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        TabIcon(t.icon, selected, color)
                        if (t == NasTab.UPDATES && pendingUpdates > 0) {
                            // The badge has to be unmissable, the owner's word:
                            // big, bright, ringed in the bar colour, riding
                            // on the icon corner, widening into a pill when
                            // the count grows.
                            Box(
                                Modifier.align(Alignment.TopEnd)
                                    .offset(x = 10.dp, y = (-5).dp)
                                    .defaultMinSize(minWidth = 24.dp, minHeight = 24.dp)
                                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                    .background(NasColors.Red, CircleShape)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (pendingUpdates > 99) "99+" else pendingUpdates.toString(),
                                    color = Color.White,
                                    fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(t.label, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** iOS large-title header: eyebrow line, 34sp title, owner avatar. */
@Composable
private fun LargeTitle(title: String, subtitle: String? = null, onAvatar: (() -> Unit)? = null) {
    Column(Modifier.padding(top = 12.dp)) {
        if (subtitle != null) {
            Text(subtitle.uppercase(), color = NasColors.Secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            if (onAvatar != null) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(0xFF48484A), Color(0xFF1C1C1E))))
                        .clickable { onAvatar() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Z", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

/** Major section header (22sp bold), App Store style. */
@Composable
private fun SectionHeader(text: String) {
    Text(text, fontSize = 22.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
}

/** Small grey label above a grouped card. */
@Composable
private fun GroupLabel(text: String) {
    Text(text, color = NasColors.Secondary, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 18.dp, top = 18.dp, bottom = 6.dp))
}

@Composable
private fun LoadingSkeleton() {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Box(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.surface))
        Spacer(Modifier.height(16.dp))
        repeat(3) {
            Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface))
            Spacer(Modifier.height(14.dp))
        }
        Text("Loading your store…", color = NasColors.Secondary)
    }
}

@Composable
private fun EmptyCard(text: String) {
    IosGroup {
        Text(text, color = NasColors.Secondary, fontSize = 14.5.sp,
            modifier = Modifier.padding(20.dp))
    }
}

// ---------------------------------------------------------------- Today
@Composable
private fun TodayScreen(state: NasViewModel.UiState, vm: NasViewModel, onOpenApp: (String) -> Unit, onGoUpdates: () -> Unit, onOpenSettings: () -> Unit) {
    val listState = rememberLazyListState()
    val pending = state.views.filter { it.updateAvailable }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState) {
        item {
            val date = SimpleDateFormat("EEEE, MMMM d", Locale.US).format(Date())
            LargeTitle("Today", subtitle = date, onAvatar = onOpenSettings)
        }
        if (state.views.isEmpty()) {
            item { EmptyCard("No apps in the catalogue yet. When a build is published, it appears here.") }
        }
        for (section in state.spec.todaySectionOrder) {
        when (section) {
        "cards" -> items(state.spec.todayCards, key = { it.id }) { card ->
            val view = card.packageName?.let { pkg -> state.views.firstOrNull { it.app.packageName == pkg } }
            val (c1, c2) = card.gradient.getOrNull(0)?.let { hex ->
                runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.DarkGray) to
                    runCatching { Color(android.graphics.Color.parseColor(card.gradient.getOrNull(1) ?: hex)) }.getOrDefault(Color.Black)
            } ?: (Color.DarkGray to Color.Black)
            Column(
                Modifier.fillMaxWidth().padding(bottom = 18.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable(enabled = view != null) { view?.let { onOpenApp(it.app.packageName) } },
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
                        downloading = state.downloads.containsKey(view.app.packageName),
                        progress = state.downloads[view.app.packageName],
                        onPill = { v ->
                            if (v.status == AppStatus.UPDATE_AVAILABLE) onGoUpdates() else vm.onPill(v)
                        },
                        onOpen = { onOpenApp(it.app.packageName) },
                    )
                }
            }
        }
        "updates" -> if (pending.isNotEmpty()) {
            item {
                IosGroup {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Updates Available", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        Box(
                            Modifier.size(21.dp).background(NasColors.Red, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(pending.size.toString(), color = Color.White,
                                fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    pending.take(3).forEachIndexed { _, view ->
                        Hairline(88.dp)
                        AppRow(view, state.downloads.containsKey(view.app.packageName),
                            state.downloads[view.app.packageName], vm::onPill) { onOpenApp(it.app.packageName) }
                    }
                    Hairline(16.dp)
                    Text("See All Updates", color = NasColors.Blue, fontSize = 16.sp,
                        modifier = Modifier.clickable { onGoUpdates() }
                            .padding(horizontal = 16.dp, vertical = 12.dp))
                }
                Spacer(Modifier.height(6.dp))
            }
        }
        "footer" -> if (state.spec.todayFooter.isNotBlank()) {
            item {
                Text(state.spec.todayFooter,
                    color = NasColors.Secondary, fontSize = 13.sp, lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 8.dp, bottom = 26.dp))
            }
        }
        }
        }
    }
}

// ---------------------------------------------------------------- Apps
@Composable
private fun AppsScreen(state: NasViewModel.UiState, vm: NasViewModel, onOpenApp: (String) -> Unit, onOpenSettings: () -> Unit) {
    val listState = rememberLazyListState()
    val installed = state.views.filter { it.installedVersionCode != null }
    val byCategory = state.views.groupBy { it.app.category }
    val orderedCategories = byCategory.entries.sortedBy { (category, _) ->
        val idx = state.spec.categoryOrder.indexOf(category)
        if (idx < 0) Int.MAX_VALUE else idx
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState) {
        item { LargeTitle(state.spec.appsSectionTitle, onAvatar = onOpenSettings) }
        if (state.views.isEmpty()) {
            item { EmptyCard("The catalogue is empty right now.") }
        }
        if (installed.isNotEmpty()) {
            item { SectionHeader(state.spec.appsMyAppsTitle) }
            item {
                IosGroup {
                    installed.forEachIndexed { i, view ->
                        if (i > 0) Hairline(88.dp)
                        AppRow(view, state.downloads.containsKey(view.app.packageName),
                            state.downloads[view.app.packageName], vm::onPill) { onOpenApp(it.app.packageName) }
                    }
                }
            }
        }
        for ((category, views) in orderedCategories) {
            item { GroupLabel(category) }
            item {
                IosGroup {
                    views.forEachIndexed { i, view ->
                        if (i > 0) Hairline(88.dp)
                        AppRow(view, state.downloads.containsKey(view.app.packageName),
                            state.downloads[view.app.packageName], vm::onPill) { onOpenApp(it.app.packageName) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }
}

// ---------------------------------------------------------------- App page
@Composable
private fun AppPageScreen(view: AppStateView, downloading: Boolean, progress: Float?, vm: NasViewModel, spec: StorefrontSpec, onBack: () -> Unit) {
    val app = view.app
    // The page presents the build from the owner's selected track; the
    // other track's build is one tap away in the Update track section.
    val latest = view.build ?: app.latest
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var shotViewer by rememberSaveable { mutableStateOf<Int?>(null) }
    if (showHistory) {
        VersionHistoryScreen(app = app, onBack = { showHistory = false })
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Text("‹  Apps", color = NasColors.Blue, fontSize = 17.sp,
                modifier = Modifier.clickable { onBack() }.padding(vertical = 10.dp))
            // iOS hero: centred icon, name, subtitle, developer, pill.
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
                NasPill(pillActionFor(view, downloading), progress) { vm.onPill(view) }
            }
            Spacer(Modifier.height(18.dp))
            Box(Modifier.fillMaxWidth().height(0.6.dp)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)))
            // Stats strip with vertical hairlines, App Store style.
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Stat(latest.versionName, "Version")
                StatDivider()
                Stat(formatSize(latest.sizeBytes), "Size")
                StatDivider()
                Stat(shortDate(latest.publishedAt), "Updated")
                StatDivider()
                Stat(latest.buildType.replaceFirstChar { it.uppercase() }, "Track")
            }
            Box(Modifier.fillMaxWidth().height(0.6.dp)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)))
        }
        if (!view.managedByNas && view.installedVersionCode != null && view.status == AppStatus.UPDATE_AVAILABLE) {
            item {
                Box(Modifier.fillMaxWidth().padding(top = 14.dp)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0xFFFFF4E5)).padding(14.dp)) {
                    Text("Installed outside NAS. Install this update via NAS once to enable automatic updates.",
                        color = Color(0xFF7A4A00), fontSize = 14.sp, lineHeight = 19.sp)
                }
            }
        }
        if (view.status == AppStatus.REVOKED) {
            item {
                Box(Modifier.fillMaxWidth().padding(top = 14.dp)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0xFFFDECEA)).padding(14.dp)) {
                    Text("This version was revoked by the publisher and will not be installed.",
                        color = Color(0xFF8B1A12), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (view.status == AppStatus.DOWNGRADE_BLOCKED) {
            item {
                Box(Modifier.fillMaxWidth().padding(top = 14.dp)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0xFFFFF4E5)).padding(14.dp)) {
                    Text("The ${view.selectedTrack} build in the store carries a lower version number than the build on this phone, and Android cannot install a lower number over a higher one. To switch to the ${view.selectedTrack} track, uninstall the app first, then install it here.",
                        color = Color(0xFF7A4A00), fontSize = 14.sp, lineHeight = 19.sp)
                }
            }
        }
        for (section in spec.appPageSections) {
        when (section) {
        "whatsNew" -> item {
            // App Store form (Amendment B): the What's New header itself
            // carries the chevron and opens the Version History page.
            val hasHistory = app.history.isNotEmpty()
            Row(
                Modifier.fillMaxWidth()
                    .then(if (hasHistory) Modifier.clickable { showHistory = true } else Modifier)
                    .padding(top = 20.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(spec.whatsNewTitle, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                if (hasHistory) {
                    Text(" ›", fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        color = NasColors.Secondary)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Version ${latest.versionName}", fontSize = 15.sp, color = NasColors.Secondary)
                Text(relativeTime(latest.publishedAt), color = NasColors.Secondary, fontSize = 15.sp)
            }
            Text(latest.changelog.ifBlank { "No notes for this version." },
                fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 5.dp))
        }
        "preview" -> if (app.screenshotUrls.isNotEmpty()) {
            item {
                SectionHeader(spec.previewTitle)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(app.screenshotUrls.size) { i ->
                        AsyncImage(
                            model = app.screenshotUrls[i],
                            contentDescription = "${app.displayName} screenshot ${i + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 138.dp, height = 245.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .border(0.6.dp,
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                                    RoundedCornerShape(16.dp))
                                .clickable { shotViewer = i },
                        )
                    }
                }
            }
        }
        "about" -> if (app.description.isNotBlank()) {
            item {
                SectionHeader(spec.aboutTitle)
                Text(app.description, fontSize = 15.sp, lineHeight = 21.sp)
            }
        }
        "information" -> item {
            SectionHeader("Information")
            IosGroup {
                InfoRow("Seller", app.developer)
                Hairline()
                InfoRow("Size", formatSize(latest.sizeBytes))
                Hairline()
                InfoRow("Category", app.category)
                Hairline()
                InfoRow("Compatibility", "Android ${when (latest.minSdk) { 26 -> "8.0" else -> "API ${latest.minSdk}" }} or later")
                Hairline()
                InfoRow("Signature", "Verified · Nova Inc", NasColors.Green)
                Hairline()
                InfoRow("Channel", app.channel.replaceFirstChar { it.uppercase() })
            }
        }
        "updateTrack" -> item {
            GroupLabel("Update track")
            IosGroup {
                Column(Modifier.padding(16.dp)) {
                    IosSegmented(
                        options = listOf("Release", "Debug"),
                        selectedIndex = if (view.selectedTrack == "debug") 1 else 0,
                        onSelect = { idx -> vm.setTrack(app.packageName, if (idx == 1) "debug" else "release") },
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
        }
        item { Spacer(Modifier.height(30.dp)) }
        val openShot = shotViewer
        if (openShot != null && app.screenshotUrls.isNotEmpty()) {
            item {
                ScreenshotViewer(urls = app.screenshotUrls, startIndex = openShot,
                    onClose = { shotViewer = null })
            }
        }
    }
}

/** Full screen screenshot viewer (Amendment B): black page, swipe between
 *  shots, counter at the bottom, close at the top. */
@Composable
private fun ScreenshotViewer(urls: List<String>, startIndex: Int, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val pagerState = rememberPagerState(
            initialPage = startIndex.coerceIn(0, urls.size - 1),
            pageCount = { urls.size },
        )
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                AsyncImage(
                    model = urls[page],
                    contentDescription = "Screenshot ${page + 1}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                Modifier.align(Alignment.TopEnd).padding(16.dp).size(34.dp)
                    .clip(CircleShape).background(Color.White.copy(alpha = 0.16f))
                    .clickable { onClose() },
                contentAlignment = Alignment.Center,
            ) {
                Text("✕", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            if (urls.size > 1) {
                Text("${pagerState.currentPage + 1} of ${urls.size}",
                    color = Color.White.copy(alpha = 0.75f), fontSize = 13.5.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp))
            }
        }
    }
}

/** Version History page (Amendment B), in the App Store form the owner
 *  sent: large title, circular back button, a plain list with hairlines,
 *  relative times, and long notes collapsed behind a blue "more". */
@Composable
private fun VersionHistoryScreen(app: com.novainc.nas.store.RegistryApp, onBack: () -> Unit) {
    val entries = listOf(
        Triple(app.latest.versionName, app.latest.publishedAt, app.latest.changelog),
    ) + app.history.map { Triple(it.versionName, it.publishedAt, it.changelog) }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.size(36.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(0.6.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), CircleShape)
                .clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Text("‹", fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 3.dp))
        }
        Text("Version History", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(entries.size) { i ->
                val (version, publishedAt, changelog) = entries[i]
                if (i > 0) {
                    Box(Modifier.fillMaxWidth().height(0.6.dp)
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)))
                }
                HistoryEntry(version, publishedAt, changelog)
            }
            item { Spacer(Modifier.height(30.dp)) }
        }
    }
}

@Composable
private fun HistoryEntry(versionName: String, publishedAt: String, changelog: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val collapsible = changelog.length > 170
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(versionName, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(relativeTime(publishedAt), color = NasColors.Secondary, fontSize = 15.sp)
        }
        if (changelog.isNotBlank()) {
            Box(Modifier.padding(top = 5.dp)) {
                Text(
                    changelog,
                    fontSize = 15.5.sp, lineHeight = 21.5.sp,
                    maxLines = if (expanded || !collapsible) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (collapsible && !expanded) {
                    Text("more", color = NasColors.Blue, fontSize = 15.5.sp,
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .background(MaterialTheme.colorScheme.background)
                            .clickable { expanded = true }
                            .padding(start = 10.dp))
                }
            }
        }
    }
}

/** App Store style relative time: Today, 1d ago, 3d ago, 1w ago, 2w ago,
 *  1mo ago, then the short date. */
private fun relativeTime(iso: String): String {
    val raw = iso.take(10)
    if (raw.length < 10) return ""
    return try {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(raw)!!
        val days = (Date().time - parsed.time) / 86_400_000L
        when {
            days <= 0L -> "Today"
            days == 1L -> "1d ago"
            days < 7L -> "${days}d ago"
            days < 30L -> "${days / 7}w ago"
            days < 365L -> "${days / 30}mo ago"
            else -> shortDate(iso)
        }
    } catch (e: Exception) { shortDate(iso) }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, fontSize = 17.sp,
            color = MaterialTheme.colorScheme.onSurface)
        Text(label.uppercase(), color = NasColors.Secondary, fontSize = 11.sp,
            fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StatDivider() {
    Box(Modifier.width(0.6.dp).height(30.dp)
        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)))
}

/** Label/value row inside an IosGroup (iOS Information style). */
@Composable
private fun InfoRow(label: String, value: String, valueColor: Color? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = NasColors.Secondary, fontSize = 15.sp)
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface)
    }
}

private fun shortDate(iso: String): String {
    val raw = iso.take(10)
    if (raw.length < 10) return "Unknown"
    return try {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(raw)!!
        SimpleDateFormat("MMM d", Locale.US).format(parsed)
    } catch (e: Exception) { raw }
}

// ---------------------------------------------------------------- Updates
@Composable
private fun UpdatesScreen(state: NasViewModel.UiState, vm: NasViewModel, onOpenApp: (String) -> Unit, onOpenSettings: () -> Unit) {
    val listState = rememberLazyListState()
    val pending = state.views.filter { it.updateAvailable }
    val recent = vm.loadLog().filter { it.type == "install" || it.type == "self-update" }.take(8)
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState) {
        item { LargeTitle("Updates", onAvatar = onOpenSettings) }
        if (state.checking) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = NasColors.Blue)
                    Spacer(Modifier.width(9.dp))
                    Text("Checking for updates…", color = NasColors.Secondary, fontSize = 14.sp)
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (pending.isEmpty()) {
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
                    if (state.settings.lastCheckedAt > 0) {
                        Text("Last checked ${SimpleDateFormat("HH:mm", Locale.US).format(Date(state.settings.lastCheckedAt))}",
                            color = NasColors.Secondary, fontSize = 12.5.sp,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        } else {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Pending Updates", fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f))
                    Text("Update All", color = NasColors.Blue, fontSize = 16.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { vm.updateAll() }.padding(6.dp))
                }
            }
            item {
                IosGroup {
                    pending.forEachIndexed { i, view ->
                        if (i > 0) Hairline(88.dp)
                        Column {
                            AppRow(view, state.downloads.containsKey(view.app.packageName),
                                state.downloads[view.app.packageName], vm::onPill) { onOpenApp(it.app.packageName) }
                            Text((view.build ?: view.app.latest).changelog.ifBlank { "Improvements and fixes." },
                                color = NasColors.Secondary, fontSize = 13.5.sp, lineHeight = 18.sp,
                                maxLines = 3,
                                modifier = Modifier.padding(start = 88.dp, end = 16.dp, bottom = 11.dp))
                        }
                    }
                }
            }
        }
        if (recent.isNotEmpty()) {
            item { SectionHeader("Updated Recently") }
            item {
                IosGroup {
                    recent.forEachIndexed { i, e ->
                        if (i > 0) Hairline(74.dp)
                        val view = e.packageName?.let { pkg -> state.views.firstOrNull { it.app.packageName == pkg } }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (view != null) AppIcon(view.app.packageName, view.app.displayName, 46)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(view?.app?.displayName ?: (e.packageName ?: "NAS"),
                                    fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
                                Text("${e.detail} · ${SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(e.at))}",
                                    color = NasColors.Secondary, fontSize = 12.5.sp, maxLines = 2)
                            }
                            if (view != null) NasPill(PillAction.OPEN, null) { vm.openApp(view.app.packageName) }
                        }
                    }
                }
            }
        }
        item {
            Text("Automatic updates are ${if (state.settings.autoUpdateGlobal) "on" else "off"}. NAS checks in the background and the moment a new build is published, silent updates apply only to apps NAS manages, and every one is logged.",
                color = NasColors.Secondary, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(top = 16.dp, bottom = 26.dp))
        }
    }
}

// ---------------------------------------------------------------- Search
@Composable
private fun SearchScreen(state: NasViewModel.UiState, vm: NasViewModel, onOpenApp: (String) -> Unit) {
    val query by vm.searchQuery.collectAsState()
    val listState = rememberLazyListState()
    val results = if (query.isBlank()) state.views else state.views.filter {
        it.app.displayName.contains(query, ignoreCase = true) ||
            it.app.packageName.contains(query, ignoreCase = true) ||
            it.app.category.contains(query, ignoreCase = true)
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState) {
        item {
            LargeTitle("Search")
            IosSearchField(query, { vm.searchQuery.value = it }, "Apps from Nova Inc")
        }
        item {
            GroupLabel(if (query.isBlank()) "Suggested" else "${results.size} result${if (results.size == 1) "" else "s"}")
        }
        if (results.isEmpty()) {
            item { EmptyCard("No apps match “$query”.") }
        } else {
            item {
                IosGroup {
                    results.forEachIndexed { i, view ->
                        if (i > 0) Hairline(88.dp)
                        AppRow(view, state.downloads.containsKey(view.app.packageName),
                            state.downloads[view.app.packageName], vm::onPill) { onOpenApp(it.app.packageName) }
                    }
                }
            }
        }
        item {
            Text("Search is instant and offline, it searches the catalogue already on your phone.",
                color = NasColors.Secondary, fontSize = 13.sp,
                modifier = Modifier.padding(top = 14.dp, bottom = 26.dp))
        }
    }
}

// ---------------------------------------------------------------- Settings + Log
@Composable
private fun SettingsScreen(vm: NasViewModel, onBack: () -> Unit, onShowLog: () -> Unit) {
    val state by vm.state.collectAsState()
    val settings = state.settings
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Text("‹  Back", color = NasColors.Blue, fontSize = 17.sp,
                modifier = Modifier.clickable { onBack() }.padding(vertical = 10.dp))
            Text("Settings", fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(14.dp))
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
        item { GroupLabel("Appearance") }
        item {
            IosGroup {
                Column(Modifier.padding(16.dp)) {
                    IosSegmented(
                        options = listOf("Light", "System", "Dark"),
                        selectedIndex = when (settings.theme) { "light" -> 0; "dark" -> 2; else -> 1 },
                        onSelect = { vm.setTheme(listOf("light", "system", "dark")[it]) },
                    )
                    Text("System follows your phone, light by day, dark by night, switching by itself.",
                        color = NasColors.Secondary, fontSize = 12.5.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
        item { GroupLabel("Updates") }
        item {
            IosGroup {
                SettingSwitch("Automatic Updates", "For all NAS-managed apps", settings.autoUpdateGlobal) { vm.setAutoUpdateGlobal(it) }
                Hairline()
                SettingSwitch("Wi-Fi Only Downloads", "Protect your data bundle", settings.wifiOnly) { vm.setWifiOnly(it) }
            }
        }
        if (state.views.isNotEmpty()) {
            item { GroupLabel("Per-app auto-update") }
            item {
                IosGroup {
                    state.views.forEachIndexed { i, view ->
                        if (i > 0) Hairline()
                        SettingSwitch(
                            view.app.displayName,
                            if (view.managedByNas) "Managed by NAS" else "Install via NAS once to manage",
                            vm.storeSettings().perAppAutoUpdate[view.app.packageName] ?: settings.autoUpdateGlobal,
                        ) { vm.setAutoUpdateFor(view.app.packageName, it) }
                    }
                }
            }
        }
        item { GroupLabel("Store") }
        item {
            IosGroup {
                InfoRow("Registry", "v${settings.lastRegistryVersion}")
                Hairline()
                InfoRow("Last checked", if (settings.lastCheckedAt == 0L) "Never" else SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(settings.lastCheckedAt)))
                Hairline()
                InfoRow("Decryption key", if (vm.hasAgeIdentity()) "Built in" else "Not configured",
                    if (vm.hasAgeIdentity()) NasColors.Green else NasColors.Red)
                Hairline()
                Text("Check for Updates", color = NasColors.Blue, fontSize = 16.sp,
                    modifier = Modifier.fillMaxWidth().clickable { vm.checkNow() }
                        .padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
        item { GroupLabel("About") }
        item {
            IosGroup {
                Row(
                    Modifier.fillMaxWidth().clickable { onShowLog() }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Update Log", fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("›", color = NasColors.Secondary, fontSize = 20.sp)
                }
                Hairline()
                vm.diagnostics().forEachIndexed { i, (k, v) ->
                    if (i > 0) Hairline()
                    InfoRow(k, v)
                }
            }
        }
        item {
            Text("NAS is a private store for Nova Inc apps. No account, no analytics, nothing about this phone leaves it. Encrypted builds decrypt on this device with the key baked into NAS at build time; it never leaves the phone.",
                color = NasColors.Secondary, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(top = 16.dp, bottom = 30.dp))
        }
    }
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            Text(subtitle, color = NasColors.Secondary, fontSize = 12.5.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = NasColors.Green,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedThumbColor = Color.White,
                checkedBorderColor = Color.Transparent,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
private fun LogScreen(vm: NasViewModel, onBack: () -> Unit) {
    val events = vm.loadLog()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Text("‹  Settings", color = NasColors.Blue, fontSize = 17.sp,
                modifier = Modifier.clickable { onBack() }.padding(vertical = 10.dp))
            Text("Update Log", fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(12.dp))
        }
        if (events.isEmpty()) {
            item { EmptyCard("Nothing yet. Checks, downloads, verifications and installs will be recorded here.") }
        } else {
            item {
                IosGroup {
                    events.forEachIndexed { i, e ->
                        if (i > 0) Hairline()
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 11.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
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
        item { Spacer(Modifier.height(28.dp)) }
    }
}
