package com.novainc.nas.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novainc.nas.core.AppStateView
import com.novainc.nas.core.AppStatus
import com.novainc.nas.core.StatusEngine
import com.novainc.nas.theme.NasColors
import kotlinx.coroutines.launch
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
        bottomBar = {
            NasTabBar(
                current = tab,
                pendingUpdates = pending,
                onSelect = { picked ->
                    if (picked == tab) {
                        // Re-tap: scroll-to-top is handled per screen via
                        // list states keyed below; a re-check always runs.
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
                            onBack = { selectedPackage = null },
                        )
                    }
                }
                else -> when (tab) {
                    NasTab.TODAY -> TodayScreen(state, vm,
                        onOpenApp = { selectedPackage = it },
                        onGoUpdates = { tab = NasTab.UPDATES })
                    NasTab.APPS -> AppsScreen(state, vm,
                        onOpenApp = { selectedPackage = it },
                        onOpenSettings = { showSettings = true })
                    NasTab.UPDATES -> UpdatesScreen(state, vm,
                        onOpenApp = { selectedPackage = it })
                    NasTab.SEARCH -> SearchScreen(state, vm,
                        onOpenApp = { selectedPackage = it })
                }
            }
            state.error?.let { err ->
                if (state.registry != null) {
                    // Offline-with-cache banner (kit state: offline).
                    Box(
                        Modifier.fillMaxWidth().padding(12.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFFFF4E5))
                            .padding(12.dp),
                    ) {
                        Text("$err — showing the catalogue from the last check.",
                            color = Color(0xFF7A4A00), fontSize = 13.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun NasTabBar(current: NasTab, pendingUpdates: Int, onSelect: (NasTab) -> Unit) {
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Row(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .padding(top = 8.dp, bottom = 18.dp),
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
                            Box(
                                Modifier.size(17.dp).offsetBadge()
                                    .background(NasColors.Red, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(pendingUpdates.toString(), color = Color.White,
                                    fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }
                    Text(t.label, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private fun Modifier.offsetBadge(): Modifier = this.padding(start = 14.dp)

/** iOS large-title header with the owner avatar (kit). */
@Composable
private fun LargeTitle(title: String, subtitle: String? = null, onAvatar: (() -> Unit)? = null) {
    Column(Modifier.padding(top = 10.dp)) {
        if (subtitle != null) {
            Text(subtitle.uppercase(), color = NasColors.Secondary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0xFF3A3A3C), Color(0xFF1C1C1E))))
                    .clickable(enabled = onAvatar != null) { onAvatar?.invoke() },
                contentAlignment = Alignment.Center,
            ) {
                Text("Z", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun LoadingSkeleton() {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Box(Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
        Spacer(Modifier.height(16.dp))
        repeat(3) {
            Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
            Spacer(Modifier.height(14.dp))
        }
        Text("Loading your store…", color = NasColors.Secondary)
    }
}

@Composable
private fun EmptyState(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = NasColors.Secondary, fontSize = 15.sp)
    }
}

// ---------------------------------------------------------------- Today
@Composable
private fun TodayScreen(state: NasViewModel.UiState, vm: NasViewModel, onOpenApp: (String) -> Unit, onGoUpdates: () -> Unit) {
    val listState = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState) {
        item {
            val date = SimpleDateFormat("EEEE, MMMM d", Locale.US).format(Date())
            LargeTitle("Today", subtitle = date)
        }
        if (state.views.isEmpty()) {
            item { EmptyState("No apps in the catalogue yet. When a build is published, it appears here.") }
        }
        items(state.spec.todayCards, key = { it.id }) { card ->
            val view = card.packageName?.let { pkg -> state.views.firstOrNull { it.app.packageName == pkg } }
            val (c1, c2) = card.gradient.getOrNull(0)?.let { hex ->
                runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.DarkGray) to
                    runCatching { Color(android.graphics.Color.parseColor(card.gradient.getOrNull(1) ?: hex)) }.getOrDefault(Color.Black)
            } ?: (Color.DarkGray to Color.Black)
            Column(
                Modifier.fillMaxWidth().padding(bottom = 16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable(enabled = view != null) { view?.let { onOpenApp(it.app.packageName) } },
            ) {
                Box(
                    Modifier.fillMaxWidth().height(150.dp)
                        .background(Brush.linearGradient(listOf(c1, c2)))
                        .padding(16.dp),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Column {
                        Text(card.eyebrow.uppercase(), color = Color.White.copy(alpha = 0.85f),
                            fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(card.title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
                if (view != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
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
        }
        item {
            Text("Every app here is built by Nova Inc and delivered from GitHub. If it is in NAS, it is signed by Nova and verified before it installs.",
                color = NasColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(bottom = 24.dp))
        }
    }
}

// ---------------------------------------------------------------- Apps
@Composable
private fun AppsScreen(state: NasViewModel.UiState, vm: NasViewModel, onOpenApp: (String) -> Unit, onOpenSettings: () -> Unit) {
    val listState = rememberLazyListState()
    val installed = state.views.filter { it.installedVersionCode != null }
    val byCategory = state.views.groupBy { it.app.category }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { LargeTitle("Apps") }
                Text("Settings", color = NasColors.Blue, fontSize = 16.sp,
                    modifier = Modifier.clickable { onOpenSettings() }.padding(8.dp))
            }
        }
        if (state.views.isEmpty()) {
            item { EmptyState("The catalogue is empty right now.") }
        }
        if (installed.isNotEmpty()) {
            item { SectionTitle("My Apps") }
            items(installed, key = { "my-" + it.app.packageName }) { view ->
                AppRow(view, state.downloads.containsKey(view.app.packageName),
                    state.downloads[view.app.packageName], vm::onPill) { onOpenApp(it.app.packageName) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            }
        }
        item { SectionTitle("All Apps") }
        for ((category, views) in byCategory) {
            item {
                Text(category, color = NasColors.Secondary, fontSize = 13.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            }
            items(views, key = { "all-" + it.app.packageName }) { view ->
                AppRow(view, state.downloads.containsKey(view.app.packageName),
                    state.downloads[view.app.packageName], vm::onPill) { onOpenApp(it.app.packageName) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
}

// ---------------------------------------------------------------- App page
@Composable
private fun AppPageScreen(view: AppStateView, downloading: Boolean, progress: Float?, vm: NasViewModel, onBack: () -> Unit) {
    val app = view.app
    val latest = app.latest
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Text("‹ Apps", color = NasColors.Blue, fontSize = 16.sp,
                modifier = Modifier.clickable { onBack() }.padding(vertical = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.packageName, app.displayName, 92)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(app.displayName, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
                    Text(app.description.ifBlank { app.category }, color = NasColors.Secondary, fontSize = 13.sp)
                    Text(app.developer, color = NasColors.Secondary, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Row {
                        NasPill(pillActionFor(view, downloading), progress) { vm.onPill(view) }
                    }
                }
            }
            // Stats strip (kit): Version · Size · Updated · Managed
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                Stat(latest.versionName, "Version")
                Stat(formatSize(latest.sizeBytes), "Size")
                Stat(latest.publishedAt.take(10).ifBlank { "—" }, "Updated")
                Stat(if (view.managedByNas) "Yes" else "No", "Managed")
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
        if (!view.managedByNas && view.installedVersionCode != null && view.status == AppStatus.UPDATE_AVAILABLE) {
            item {
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0xFFFFF4E5)).padding(13.dp)) {
                    Text("Installed outside NAS. Install this update via NAS once to enable automatic updates.",
                        color = Color(0xFF7A4A00), fontSize = 14.sp)
                }
            }
        }
        if (view.status == AppStatus.REVOKED) {
            item {
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0xFFFDECEA)).padding(13.dp)) {
                    Text("This version was revoked by the publisher and will not be installed.",
                        color = Color(0xFF8B1A12), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        item {
            SectionTitle("What's New")
            Text("Version ${latest.versionName} · ${latest.publishedAt.take(10)}", color = NasColors.Secondary, fontSize = 13.sp)
            Text(latest.changelog.ifBlank { "No notes for this version." }, fontSize = 14.5.sp, modifier = Modifier.padding(top = 4.dp))
        }
        if (app.screenshotUrls.isNotEmpty()) {
            item {
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(app.screenshotUrls.size) { i ->
                        val (c1, c2) = brandGradient(app.packageName)
                        Box(Modifier.size(width = 118.dp, height = 210.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Brush.linearGradient(listOf(c1, c2))))
                    }
                }
            }
        }
        item {
            SectionTitle("Information")
            InfoRow("Package", app.packageName)
            InfoRow("Signer", "Nova Inc · ${latest.signerCertSha256.take(8)}…")
            InfoRow("Build type", latest.buildType.replaceFirstChar { it.uppercase() })
            InfoRow("Channel", app.channel.replaceFirstChar { it.uppercase() })
            latest.sourceCommit?.let { InfoRow("Source commit", it.take(7)) }
            InfoRow("Requires", "Android ${when (latest.minSdk) { 26 -> "8.0" else -> "API ${latest.minSdk}" }}+")
            // Track selection (§7.5): release/debug never silently overwrite
            Spacer(Modifier.height(10.dp))
            Text("Update track", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("Release and debug builds never overwrite each other automatically. Switching track is your explicit choice.",
                color = NasColors.Secondary, fontSize = 13.sp)
            val selected = view.selectedTrack
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                listOf("release", "debug").forEachIndexed { idx, track ->
                    SegmentedButton(
                        selected = selected == track,
                        onClick = { scope.launch { vm.setTrack(app.packageName, track) } },
                        shape = SegmentedButtonDefaults.itemShape(idx, 2),
                        enabled = track == latest.buildType || view.installedBuildType == track,
                    ) { Text(track.replaceFirstChar { it.uppercase() }) }
                }
            }
            Text("This app currently publishes ${latest.buildType} builds.",
                color = NasColors.Secondary, fontSize = 12.5.sp, modifier = Modifier.padding(top = 4.dp))
        }
        if (app.history.isNotEmpty()) {
            item { SectionTitle("Version History") }
            items(app.history, key = { it.versionCode }) { h ->
                Column(Modifier.padding(vertical = 6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Version ${h.versionName}", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                        Text(h.publishedAt.take(10), color = NasColors.Secondary, fontSize = 13.sp)
                    }
                    if (h.changelog.isNotBlank()) Text(h.changelog, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(label.uppercase(), color = NasColors.Secondary, fontSize = 11.sp)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = NasColors.Secondary, fontSize = 14.sp)
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
}

// ---------------------------------------------------------------- Updates
@Composable
private fun UpdatesScreen(state: NasViewModel.UiState, vm: NasViewModel, onOpenApp: (String) -> Unit) {
    val listState = rememberLazyListState()
    val pending = state.views.filter { it.updateAvailable }
    val recent = vm.loadLog().filter { it.type == "install" || it.type == "self-update" }.take(8)
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), state = listState) {
        item { LargeTitle("Updates") }
        if (state.checking) {
            item { Text("Checking for updates…", color = NasColors.Secondary, fontSize = 14.sp) }
        }
        state.lastOutcome?.let {
            item { Text(it, color = NasColors.Secondary, fontSize = 13.5.sp, modifier = Modifier.padding(vertical = 4.dp)) }
        }
        if (pending.isEmpty()) {
            item {
                Text("You're up to date", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                Text("Every NAS app on this phone is at the latest verified version.",
                    color = NasColors.Secondary, fontSize = 14.sp)
            }
        } else {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Pending", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    if (pending.size >= 2) {
                        Text("Update All", color = NasColors.Blue, fontSize = 15.sp,
                            modifier = Modifier.clickable { vm.updateAll() }.padding(6.dp))
                    }
                }
            }
            items(pending, key = { it.app.packageName }) { view ->
                Column {
                    AppRow(view, state.downloads.containsKey(view.app.packageName),
                        state.downloads[view.app.packageName], vm::onPill) { onOpenApp(it.app.packageName) }
                    Text(view.app.latest.changelog.ifBlank { "Improvements and fixes." },
                        color = NasColors.Secondary, fontSize = 13.sp,
                        modifier = Modifier.padding(start = 68.dp, bottom = 8.dp))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            }
        }
        if (recent.isNotEmpty()) {
            item { SectionTitle("Updated Recently") }
            items(recent, key = { it.at }) { e ->
                val view = e.packageName?.let { pkg -> state.views.firstOrNull { it.app.packageName == pkg } }
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (view != null) AppIcon(view.app.packageName, view.app.displayName, 46)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(view?.app?.displayName ?: (e.packageName ?: "NAS"), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text("${e.detail} · ${SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(e.at))}",
                            color = NasColors.Secondary, fontSize = 12.5.sp)
                    }
                    if (view != null) NasPill(PillAction.OPEN, null) { vm.openApp(view.app.packageName) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            }
        }
        item {
            Text("Automatic updates are ${if (state.settings.autoUpdateGlobal) "on" else "off"}. NAS checks GitHub in the background — silent updates apply only to apps NAS manages, and every one is logged here.",
                color = NasColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp, bottom = 24.dp))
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
            OutlinedTextField(
                value = query,
                onValueChange = { vm.searchQuery.value = it },
                placeholder = { Text("Apps from Nova Inc") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(11.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text(if (query.isBlank()) "Discover" else "${results.size} result(s)",
                fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        }
        if (results.isEmpty()) {
            item { EmptyState("No apps match “$query”.") }
        }
        items(results, key = { it.app.packageName }) { view ->
            AppRow(view, state.downloads.containsKey(view.app.packageName),
                state.downloads[view.app.packageName], vm::onPill) { onOpenApp(it.app.packageName) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
        }
        item {
            Text("Search is instant and offline — it searches the catalogue already on your phone.",
                color = NasColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 24.dp))
        }
    }
}

// ---------------------------------------------------------------- Settings + Log
@Composable
private fun SettingsScreen(vm: NasViewModel, onBack: () -> Unit, onShowLog: () -> Unit) {
    val state by vm.state.collectAsState()
    val settings = state.settings
    var identityText by remember { mutableStateOf("") }
    var identityMsg by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Text("‹ Apps", color = NasColors.Blue, fontSize = 16.sp,
                modifier = Modifier.clickable { onBack() }.padding(vertical = 8.dp))
            Text("Settings", fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(8.dp))
            Text("Appearance", fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
            Text("System follows your phone — light by day, dark by night, switching by itself.",
                color = NasColors.Secondary, fontSize = 13.sp)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                listOf("light" to "Light", "system" to "System", "dark" to "Dark").forEachIndexed { idx, (mode, label) ->
                    SegmentedButton(
                        selected = settings.theme == mode,
                        onClick = { vm.setTheme(mode) },
                        shape = SegmentedButtonDefaults.itemShape(idx, 3),
                    ) { Text(label) }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
        item {
            SettingSwitch("Automatic Updates", "For all NAS-managed apps", settings.autoUpdateGlobal) { vm.setAutoUpdateGlobal(it) }
            SettingSwitch("Wi-Fi Only Downloads", "Protect your data bundle", settings.wifiOnly) { vm.setWifiOnly(it) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            SectionTitle("Per-app auto-update")
        }
        items(state.views, key = { "set-" + it.app.packageName }) { view ->
            SettingSwitch(
                view.app.displayName,
                if (view.managedByNas) "Managed by NAS" else "Not managed yet — install via NAS once",
                vm.storeSettings().perAppAutoUpdate[view.app.packageName] ?: settings.autoUpdateGlobal,
            ) { vm.setAutoUpdateFor(view.app.packageName, it) }
        }
        item {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            SectionTitle("Store")
            InfoRow("Registry", settings.registrySource.substringAfterLast('/').ifBlank { "nas.novamail.store" } + " · v${settings.lastRegistryVersion}")
            InfoRow("Last checked", if (settings.lastCheckedAt == 0L) "Never" else SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(settings.lastCheckedAt)))
            InfoRow("Decryption key", if (vm.hasAgeIdentity()) "Set up ✓" else "Not set up")
            Button(onClick = { vm.checkNow() }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Check Now") }
            Text("Encrypted builds (AGT) need your decryption key on this device. Paste it here once — it is stored encrypted in the Android Keystore and never leaves the phone.",
                color = NasColors.Secondary, fontSize = 13.sp)
            OutlinedTextField(
                value = identityText,
                onValueChange = { identityText = it },
                placeholder = { Text("AGE-SECRET-KEY-1…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                shape = RoundedCornerShape(11.dp),
            )
            Button(
                onClick = {
                    identityMsg = if (vm.importAgeIdentity(identityText)) {
                        identityText = ""
                        "Decryption key saved."
                    } else "That doesn't look like a valid age secret key."
                },
                modifier = Modifier.padding(vertical = 8.dp),
            ) { Text("Save Decryption Key") }
            identityMsg?.let { Text(it, fontSize = 13.5.sp, color = NasColors.Secondary) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            SectionTitle("Diagnostics")
        }
        items(vm.diagnostics(), key = { it.first }) { (k, v) -> InfoRow(k, v) }
        item {
            Spacer(Modifier.height(8.dp))
            Button(onClick = onShowLog, modifier = Modifier.padding(vertical = 8.dp)) { Text("View Update Log") }
            Text("NAS is a private store for Nova Inc apps. No account, no analytics — nothing about this phone leaves it.",
                color = NasColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(bottom = 28.dp))
        }
    }
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.5.sp)
            Text(subtitle, color = NasColors.Secondary, fontSize = 13.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = NasColors.Green),
        )
    }
}

@Composable
private fun LogScreen(vm: NasViewModel, onBack: () -> Unit) {
    val events = vm.loadLog()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Text("‹ Settings", color = NasColors.Blue, fontSize = 16.sp,
                modifier = Modifier.clickable { onBack() }.padding(vertical = 8.dp))
            Text("Update Log", fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(8.dp))
        }
        if (events.isEmpty()) {
            item { EmptyState("Nothing yet. Checks, downloads, verifications and installs will be recorded here.") }
        }
        items(events, key = { it.at }) { e ->
            Column(Modifier.padding(vertical = 7.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(e.type.uppercase(), fontWeight = FontWeight.Bold, fontSize = 12.sp,
                        color = if (e.type == "security") NasColors.Red else NasColors.Blue)
                    Text(SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date(e.at)),
                        color = NasColors.Secondary, fontSize = 12.sp)
                }
                Text(e.detail, fontSize = 13.5.sp)
                if (e.packageName != null) Text(e.packageName, color = NasColors.Secondary, fontSize = 12.sp)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
