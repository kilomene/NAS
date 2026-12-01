package com.novainc.nas.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.novainc.nas.core.StatusEngine
import com.novainc.nas.featurehost.SpecTab
import com.novainc.nas.theme.NasColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The NAS shell frame (Amendment C). The shell owns the frame, the
 *  tab bar chrome, navigation state and the engine bindings. Every
 *  screen inside the frame is rendered from the signed spec by
 *  SpecRenderer; there are no compiled native screens. Routes are
 *  strings on a small back stack: "settings", "log", "app:<pkg>",
 *  "history:<pkg>". */
@Composable
fun NasApp(vm: NasViewModel, initialTab: String?) {
    val state by vm.state.collectAsState()
    val spec = state.spec
    var tabId by rememberSaveable { mutableStateOf(spec.tabs.firstOrNull()?.id ?: "today") }
    var routes by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var dismissedOutcome by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(initialTab) {
        if (initialTab != null && spec.tabs.any { it.id == initialTab }) tabId = initialTab
    }
    LaunchedEffect(Unit) { vm.scheduleBackground() }
    if (spec.tabs.none { it.id == tabId }) {
        tabId = spec.tabs.firstOrNull()?.id ?: "today"
    }

    val pending = StatusEngine.pendingUpdateCount(state.views)
    val nav = NavActions(
        onOpenAppPage = { pkg -> routes = routes + "app:$pkg" },
        onGoTab = { id ->
            if (spec.tabs.any { it.id == id }) tabId = id
            routes = emptyList()
        },
        onPush = { route -> routes = routes + route },
        onBack = { routes = routes.dropLast(1) },
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NasTabBar(
                tabs = spec.tabs,
                currentId = tabId,
                pendingUpdates = pending,
                onSelect = { picked ->
                    if (picked == tabId) {
                        vm.checkNow()
                    } else {
                        tabId = picked
                    }
                    routes = emptyList()
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val topRoute = routes.lastOrNull()
            when {
                state.loading && state.registry == null -> LoadingSkeleton()
                topRoute == "settings" -> SpecRouteScreen("settings", spec, state, vm, nav, null)
                topRoute == "log" -> SpecRouteScreen("log", spec, state, vm, nav, null)
                topRoute?.startsWith("app:") == true -> {
                    val pkg = topRoute.removePrefix("app:")
                    val view = state.views.firstOrNull { it.app.packageName == pkg }
                    if (view == null) {
                        routes = routes.dropLast(1)
                    } else {
                        SpecRouteScreen("appPage", spec, state, vm, nav, view)
                    }
                }
                topRoute?.startsWith("history:") == true -> {
                    val pkg = topRoute.removePrefix("history:")
                    val view = state.views.firstOrNull { it.app.packageName == pkg }
                    if (view == null) {
                        routes = routes.dropLast(1)
                    } else {
                        SpecRouteScreen("history", spec, state, vm, nav, view)
                    }
                }
                else -> {
                    val tab = spec.tabs.firstOrNull { it.id == tabId } ?: spec.tabs.firstOrNull()
                    if (tab != null) {
                        SpecTabScreen(tab.screen, spec, state, vm, nav)
                    }
                }
            }
            val outcome = state.lastOutcome
            val showOutcome = outcome != null && outcome != dismissedOutcome
            if ((state.error != null && state.registry != null) || showOutcome) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                state.error?.let { err ->
                    if (state.registry != null) {
                        Box(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFFFF4E5))
                                .padding(13.dp),
                        ) {
                            Text("$err, showing the catalogue from the last check.",
                                color = Color(0xFF7A4A00), fontSize = 13.5.sp)
                        }
                        if (showOutcome) Spacer(Modifier.height(10.dp))
                    }
                }
                // Every update flow ends with a verdict, and the owner sees
                // it: a confirmation still owed, a failure and why, or a
                // deferral. Until now these were written to state and
                // never drawn, so a stalled update looked like nothing
                // had happened at all.
                if (showOutcome) {
                    Box(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(0.6.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .clickable { dismissedOutcome = outcome }
                            .padding(13.dp),
                    ) {
                        Text(outcome, fontSize = 13.5.sp, lineHeight = 18.sp)
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun NasTabBar(tabs: List<SpecTab>, currentId: String, pendingUpdates: Int, onSelect: (String) -> Unit) {
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.fillMaxWidth().height(0.6.dp)
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)))
        Row(
            Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 16.dp),
        ) {
            for (t in tabs) {
                val selected = t.id == currentId
                val color = if (selected) NasColors.Blue else Color(0xFFA1A1A6)
                var pressed by remember { mutableStateOf(false) }
                val scale by animateFloatAsState(if (pressed) 0.88f else 1f, label = "tabPress")
                Column(
                    modifier = Modifier.weight(1f)
                        .scale(scale)
                        .clickable {
                            pressed = true
                            onSelect(t.id)
                            pressed = false
                        }
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        TabIcon(iconKindFor(t.icon), selected, color)
                        if (t.badge == "pendingUpdates" && pendingUpdates > 0) {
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

fun iconKindFor(icon: String): TabIconKind = when (icon) {
    "apps" -> TabIconKind.APPS
    "updates" -> TabIconKind.UPDATES
    "search" -> TabIconKind.SEARCH
    else -> TabIconKind.TODAY
}

/** iOS large-title header: eyebrow line, 34sp title, owner avatar. */
@Composable
fun LargeTitle(title: String, subtitle: String? = null, onAvatar: (() -> Unit)? = null) {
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
fun SectionHeader(text: String) {
    Text(text, fontSize = 22.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
}

/** Small grey label above a grouped card. */
@Composable
fun GroupLabel(text: String) {
    Text(text, color = NasColors.Secondary, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 18.dp, top = 18.dp, bottom = 6.dp))
}

@Composable
fun LoadingSkeleton() {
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
fun EmptyCard(text: String) {
    IosGroup {
        Text(text, color = NasColors.Secondary, fontSize = 14.5.sp,
            modifier = Modifier.padding(20.dp))
    }
}

@Composable
fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, fontSize = 17.sp,
            color = MaterialTheme.colorScheme.onSurface)
        Text(label.uppercase(), color = NasColors.Secondary, fontSize = 11.sp,
            fontWeight = FontWeight.Medium)
    }
}

@Composable
fun StatDivider() {
    Box(Modifier.width(0.6.dp).height(30.dp)
        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)))
}

/** Label/value row inside an IosGroup (iOS Information style). */
@Composable
fun InfoRow(label: String, value: String, valueColor: Color? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = NasColors.Secondary, fontSize = 15.sp)
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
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
fun HistoryEntry(versionName: String, publishedAt: String, changelog: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val collapsible = changelog.length > 170
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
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
fun relativeTime(iso: String): String {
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

fun shortDate(iso: String): String {
    val raw = iso.take(10)
    if (raw.length < 10) return "Unknown"
    return try {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(raw)!!
        SimpleDateFormat("MMM d", Locale.US).format(parsed)
    } catch (e: Exception) { raw }
}

/** Full screen screenshot viewer (Amendment B): black page, swipe between
 *  shots, counter at the bottom, close at the top. */
@Composable
fun ScreenshotViewer(urls: List<String>, startIndex: Int, onClose: () -> Unit) {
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
