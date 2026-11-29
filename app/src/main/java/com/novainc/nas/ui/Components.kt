package com.novainc.nas.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
            val isOpen = action == PillAction.OPEN
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (isOpen) MaterialTheme.colorScheme.surfaceVariant else NasColors.PillGrey)
                    .clickable { onClick() }
                    .padding(horizontal = 18.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (isOpen) MaterialTheme.colorScheme.onSurface else NasColors.Blue,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }
}

fun pillActionFor(view: AppStateView, downloading: Boolean): PillAction = when {
    downloading -> PillAction.DOWNLOADING
    view.status == AppStatus.NOT_INSTALLED -> PillAction.GET
    view.status == AppStatus.UPDATE_AVAILABLE -> PillAction.UPDATE
    view.status == AppStatus.REVOKED -> PillAction.NONE
    else -> PillAction.OPEN
}

/** App icon: the real installed icon when the app is on the device,
 *  otherwise the brand gradient tile with the app's initial (kit style). */
@Composable
fun AppIcon(packageName: String, displayName: String, sizeDp: Int = 46) {
    val context = LocalContext.current
    val bitmap: Bitmap? = remember(packageName) { loadAppIcon(context, packageName) }
    val shape = RoundedCornerShape((sizeDp * 0.24).dp)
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
        drawable.toBitmap(144, 144)
    } catch (e: Exception) { null }
}

fun brandGradient(packageName: String): Pair<Color, Color> = when (packageName) {
    "com.novainc.agt" -> Color(0xFF232326) to Color(0xFF000000)
    "com.nova.app" -> Color(0xFF7D2AE8) to Color(0xFFFF2D92)
    "com.novainc.nas" -> Color(0xFF0A84FF) to Color(0xFF0040DD)
    else -> {
        val h = (packageName.hashCode() and 0xFFFFFF)
        Color(0xFF333340 or h.toLong()) to Color(0xFF111118)
    }
}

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
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(view.app.packageName, view.app.displayName, 56)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(view.app.displayName, fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
            Text(statusLine(view), color = NasColors.Secondary, fontSize = 13.sp)
        }
        NasPill(pillActionFor(view, downloading), progress) { onPill(view) }
    }
}

fun statusLine(view: AppStateView): String {
    val latest = view.app.latest
    return when (view.status) {
        AppStatus.NOT_INSTALLED -> "${view.app.category} · ${formatSize(latest.sizeBytes)} · Not installed"
        AppStatus.UPDATE_AVAILABLE -> "Update available · ${latest.versionName} · ${if (view.managedByNas) "Managed by NAS" else "Install via NAS once to enable auto-update"}"
        AppStatus.UP_TO_DATE -> "Up to date · ${latest.versionName} · ${if (view.managedByNas) "Managed by NAS" else "Not managed by NAS"}"
        AppStatus.AHEAD_OF_STORE -> "Installed build is newer than the store's · ${view.installedVersionCode}"
        AppStatus.REVOKED -> "This version was revoked by the publisher"
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}
