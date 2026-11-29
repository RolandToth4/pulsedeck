package com.pulsedeck.hud.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pulsedeck.hud.ui.theme.TextActiveDim

/**
 * Minimalist monochrome Windows / Linux OS badge shown only in Active mode when connected.
 */
@Composable
fun OsBadgeIcon(
    os: String,
    tint: Color = TextActiveDim,
    modifier: Modifier = Modifier.size(16.dp)
) {
    val isWindows = os.equals("windows", ignoreCase = true)
    val isLinux = os.equals("linux", ignoreCase = true)
    if (!isWindows && !isLinux) return

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        if (isWindows) {
            val gap = w * 0.10f
            val tileW = (w - gap) / 2f
            val tileH = (h - gap) / 2f
            val r = CornerRadius(w * 0.08f, w * 0.08f)

            drawRoundRect(tint, topLeft = Offset(0f, 0f), size = Size(tileW, tileH), cornerRadius = r)
            drawRoundRect(tint, topLeft = Offset(tileW + gap, 0f), size = Size(tileW, tileH), cornerRadius = r)
            drawRoundRect(tint, topLeft = Offset(0f, tileH + gap), size = Size(tileW, tileH), cornerRadius = r)
            drawRoundRect(tint, topLeft = Offset(tileW + gap, tileH + gap), size = Size(tileW, tileH), cornerRadius = r)
        } else {
            drawCircle(
                color = tint,
                radius = w * 0.21f,
                center = Offset(w * 0.50f, h * 0.26f)
            )
            drawOval(
                color = tint,
                topLeft = Offset(w * 0.23f, h * 0.36f),
                size = Size(w * 0.54f, h * 0.52f)
            )
            drawOval(
                color = Color.Black,
                topLeft = Offset(w * 0.34f, h * 0.48f),
                size = Size(w * 0.32f, h * 0.34f)
            )
            drawOval(
                color = tint,
                topLeft = Offset(w * 0.22f, h * 0.82f),
                size = Size(w * 0.22f, h * 0.12f)
            )
            drawOval(
                color = tint,
                topLeft = Offset(w * 0.56f, h * 0.82f),
                size = Size(w * 0.22f, h * 0.12f)
            )
        }
    }
}
