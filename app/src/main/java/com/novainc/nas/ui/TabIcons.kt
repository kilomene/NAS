package com.novainc.nas.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Premium iOS-style tab icons (kit v1.1, spec §14.1) — hand-drawn vector
 *  glyphs: newspaper (Today), grid (Apps), download-circle (Updates),
 *  magnifier (Search). Outline at rest; solid-filled when selected.
 *  Emoji / unicode glyphs / basic shapes are a spec violation. */
enum class TabIconKind { TODAY, APPS, UPDATES, SEARCH }

@Composable
fun TabIcon(kind: TabIconKind, selected: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(25.dp)) {
        val w = size.width
        val s = w / 24f // design grid 24
        val stroke = Stroke(width = 1.8f * s, cap = StrokeCap.Round)
        when (kind) {
            TabIconKind.TODAY -> {
                if (selected) {
                    drawRoundRect(color, Offset(3 * s, 5 * s), Size(14.5f * s, 14 * s), CornerRadius(2.5f * s))
                    val cut = Stroke(width = 1.7f * s, cap = StrokeCap.Round)
                    val white = Color.White
                    drawLine(white, Offset(6.5f * s, 9.5f * s), Offset(13.5f * s, 9.5f * s), cut.width, StrokeCap.Round)
                    drawLine(white, Offset(6.5f * s, 13 * s), Offset(13.5f * s, 13 * s), cut.width, StrokeCap.Round)
                    drawLine(white, Offset(6.5f * s, 16.5f * s), Offset(11 * s, 16.5f * s), cut.width, StrokeCap.Round)
                } else {
                    drawRoundRect(color, Offset(3 * s, 5 * s), Size(14.5f * s, 14 * s), CornerRadius(2.5f * s), style = stroke)
                    drawLine(color, Offset(6.5f * s, 9.5f * s), Offset(13.5f * s, 9.5f * s), stroke.width, StrokeCap.Round)
                    drawLine(color, Offset(6.5f * s, 13 * s), Offset(13.5f * s, 13 * s), stroke.width, StrokeCap.Round)
                    drawLine(color, Offset(6.5f * s, 16.5f * s), Offset(11 * s, 16.5f * s), stroke.width, StrokeCap.Round)
                }
            }
            TabIconKind.APPS -> {
                val cells = listOf(4f to 4f, 13f to 4f, 4f to 13f, 13f to 13f)
                for ((x, y) in cells) {
                    if (selected) {
                        drawRoundRect(color, Offset(x * s, y * s), Size(7 * s, 7 * s), CornerRadius(2 * s))
                    } else {
                        drawRoundRect(color, Offset(x * s, y * s), Size(7 * s, 7 * s), CornerRadius(2 * s), style = stroke)
                    }
                }
            }
            TabIconKind.UPDATES -> {
                if (selected) {
                    drawCircle(color, radius = 8.5f * s, center = Offset(12 * s, 12 * s))
                    val cut = Stroke(width = 2f * s, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(12 * s, 7.5f * s), Offset(12 * s, 15 * s), cut.width, StrokeCap.Round)
                    drawLine(Color.White, Offset(8.8f * s, 12.2f * s), Offset(12 * s, 15.4f * s), cut.width, StrokeCap.Round)
                    drawLine(Color.White, Offset(15.2f * s, 12.2f * s), Offset(12 * s, 15.4f * s), cut.width, StrokeCap.Round)
                } else {
                    drawCircle(color, radius = 8.5f * s, center = Offset(12 * s, 12 * s), style = stroke)
                    drawLine(color, Offset(12 * s, 7.5f * s), Offset(12 * s, 15 * s), stroke.width, StrokeCap.Round)
                    drawLine(color, Offset(8.8f * s, 12.2f * s), Offset(12 * s, 15.4f * s), stroke.width, StrokeCap.Round)
                    drawLine(color, Offset(15.2f * s, 12.2f * s), Offset(12 * s, 15.4f * s), stroke.width, StrokeCap.Round)
                }
            }
            TabIconKind.SEARCH -> {
                val sw = if (selected) 2.7f * s else 1.9f * s
                drawCircle(color, radius = 6.3f * s, center = Offset(10.8f * s, 10.8f * s), style = Stroke(width = sw))
                drawLine(color, Offset(15.6f * s, 15.6f * s), Offset(20.5f * s, 20.5f * s), sw, StrokeCap.Round)
            }
        }
    }
}
