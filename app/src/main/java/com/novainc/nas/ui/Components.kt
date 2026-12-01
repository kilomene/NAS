package com.novainc.nas.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.novainc.nas.core.AppStateView
import com.novainc.nas.core.AppStatus
import com.novainc.nas.theme.NasColors

/** The only action buttons in NAS (kit): GET · UPDATE · OPEN pills, and
 *  the circular progress ring while downloading. Never rectangles. */
enum class PillAction { GET, UPDATE, OPEN, DOWNLOADING, NONE }

@Composable
fun NasPill(action: PillAction, progress: Float?, onClick: () -> Unit) {
    when (action) {
        PillAction.DOWNLOADING -> {
            Box(
                modifier = Modifier.size(32.dp).clickable { onClick() },
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    progress = { progress ?: 0f },
                    modifier = Modifier.size(28.dp),
                    color = NasColors.Blue,
                    strokeWidth = 3.dp,
                )
                Box(Modifier.size(9.dp).background(NasColors.Blue, RoundedCornerShape(2.dp)))
            }
        }
        PillAction.NONE -> {}
        else -> {
            val label = when (action) {
                PillAction.GET -> "GET"
                PillAction.UPDATE -> "UPDATE"
                else -> "OPEN"
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { onClick() }
                    .padding(horizontal = 20.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = NasColors.Blue,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.2.sp,
                )
            }
        }
    }
}

fun pillActionFor(view: AppStateView, downloading: Boolean): PillAction = when {
    downloading -> PillAction.DOWNLOADING
    view.status == AppStatus.NOT_INSTALLED && view.build != null -> PillAction.GET
    view.status == AppStatus.UPDATE_AVAILABLE -> PillAction.UPDATE
    view.status == AppStatus.REVOKED -> PillAction.NONE
    view.status == AppStatus.DOWNGRADE_BLOCKED -> PillAction.NONE
    view.status == AppStatus.NOT_INSTALLED -> PillAction.NONE
    else -> PillAction.OPEN
}

/** App icon: the real installed icon when the app is on the device,
 *  otherwise the brand gradient tile with the app's initial (kit style). */
@Composable
fun AppIcon(packageName: String, displayName: String, sizeDp: Int = 46) {
    val context = LocalContext.current
    val bitmap: Bitmap? = remember(packageName) { loadAppIcon(context, packageName) }
    val shape = RoundedCornerShape((sizeDp * 0.235).dp)
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = displayName,
            modifier = Modifier.size(sizeDp.dp).clip(shape),
        )
    } else {
        val (c1, c2) = brandGradient(packageName)
        Box(
            modifier = Modifier.size(sizeDp.dp).clip(shape)
                .background(Brush.linearGradient(listOf(c1, c2))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                displayName.firstOrNull()?.uppercase() ?: "?",
                color = Color.White,
                fontWeight = FontWeight.ExtraBold,
                fontSize = (sizeDp * 0.42).sp,
            )
        }
    }
}

private fun loadAppIcon(context: Context, packageName: String): Bitmap? {
    return try {
        val drawable = context.packageManager.getApplicationIcon(packageName)
        drawable.toBitmap(192, 192)
    } catch (e: Exception) { null }
}

fun brandGradient(packageName: String): Pair<Color, Color> = when (packageName) {
    "com.novainc.agt" -> Color(0xFF2B2B30) to Color(0xFF000000)
    "com.nova.app" -> Color(0xFF7D2AE8) to Color(0xFFFF2D92)
    "com.novainc.nas" -> Color(0xFF0A84FF) to Color(0xFF0040DD)
    else -> {
        val h = (packageName.hashCode() and 0xFFFFFF)
        Color(0xFF333340 or h.toLong()) to Color(0xFF111118)
    }
}

/** iOS inset grouped card: the container every list in NAS lives in. */
@Composable
fun IosGroup(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface),
    ) { content() }
}

/** Hairline separator, inset like iOS (starts after the icon column). */
@Composable
fun Hairline(insetStart: Dp = 16.dp) {
    Box(
        Modifier.fillMaxWidth().padding(start = insetStart).height(0.6.dp)
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
    )
}

/** iOS app row: 60dp icon, name, one short subtitle, pill. Lives inside
 *  an IosGroup; rows carry their own horizontal padding. */
@Composable
fun AppRow(
    view: AppStateView,
    downloading: Boolean,
    progress: Float?,
    onPill: (AppStateView) -> Unit,
    onOpen: (AppStateView) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable { onOpen(view) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(view.app.packageName, view.app.displayName, 60)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                view.app.displayName,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
                maxLines = 1,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                statusLine(view),
                color = NasColors.Secondary,
                fontSize = 13.sp,
                maxLines = 2,
            )
        }
        Spacer(Modifier.width(10.dp))
        NasPill(pillActionFor(view, downloading), progress) { onPill(view) }
    }
}

/** Short, human row subtitles, the way the App Store writes them.
 *  Management state lives on the app page, not shouted in every row. */
fun statusLine(view: AppStateView): String {
    val latest = view.build ?: view.app.latest
    return when (view.status) {
        AppStatus.NOT_INSTALLED -> "${view.app.category} · ${formatSize(latest.sizeBytes)}"
        AppStatus.UPDATE_AVAILABLE -> "Version ${latest.versionName} · ${formatSize(latest.sizeBytes)}"
        AppStatus.UP_TO_DATE -> "${view.app.category} · Version ${latest.versionName}"
        AppStatus.AHEAD_OF_STORE -> "Newer build installed · ${view.installedVersionCode}"
        AppStatus.REVOKED -> "This version was revoked by the publisher"
        AppStatus.DOWNGRADE_BLOCKED -> "Switching tracks needs an uninstall first"
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}

/** iOS segmented control: grey track, raised white thumb. */
@Composable
fun IosSegmented(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    val dark = MaterialTheme.colorScheme.background == Color.Black
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (dark) Color(0xFF3A3A3C) else Color(0xFFEBEBEF))
            .padding(2.dp),
    ) {
        options.forEachIndexed { i, label ->
            val selected = i == selectedIndex
            Box(
                Modifier.weight(1f)
                    .then(
                        if (selected) Modifier
                            .shadow(3.dp, RoundedCornerShape(8.dp))
                            .background(
                                if (dark) Color(0xFF636366) else Color.White,
                                RoundedCornerShape(8.dp),
                            )
                        else Modifier,
                    )
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelect(i) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 13.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** iOS search field: grey rounded field, drawn magnifier, clear button. */
@Composable
fun IosSearchField(value: String, onChange: (String) -> Unit, placeholder: String) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val r = size.minDimension * 0.34f
            drawCircle(
                color = NasColors.Secondary,
                radius = r,
                center = Offset(size.width * 0.42f, size.height * 0.42f),
                style = Stroke(width = 1.8.dp.toPx()),
            )
            drawLine(
                color = NasColors.Secondary,
                start = Offset(size.width * 0.64f, size.height * 0.64f),
                end = Offset(size.width * 0.92f, size.height * 0.92f),
                strokeWidth = 1.8.dp.toPx(),
            )
        }
        Spacer(Modifier.width(7.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(placeholder, color = NasColors.Secondary, fontSize = 16.sp)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp,
                ),
                cursorBrush = SolidColor(NasColors.Blue),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier.size(18.dp).clip(CircleShape)
                    .background(Color(0xFFAEAEB2))
                    .clickable { onChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(9.dp)) {
                    drawLine(Color.White, Offset(0f, 0f), Offset(size.width, size.height), strokeWidth = 1.8.dp.toPx())
                    drawLine(Color.White, Offset(size.width, 0f), Offset(0f, size.height), strokeWidth = 1.8.dp.toPx())
                }
            }
        }
    }
}

/** Big green check in a circle, the "You're up to date" hero. */
@Composable
fun CheckCircle(sizeDp: Int = 66) {
    Canvas(Modifier.size(sizeDp.dp)) {
        drawCircle(color = NasColors.Green)
        val w = size.width
        val h = size.height
        drawLine(
            color = Color.White,
            start = Offset(w * 0.30f, h * 0.52f),
            end = Offset(w * 0.45f, h * 0.66f),
            strokeWidth = (sizeDp * 0.07f).dp.toPx(),
        )
        drawLine(
            color = Color.White,
            start = Offset(w * 0.45f, h * 0.66f),
            end = Offset(w * 0.72f, h * 0.36f),
            strokeWidth = (sizeDp * 0.07f).dp.toPx(),
        )
    }
}
