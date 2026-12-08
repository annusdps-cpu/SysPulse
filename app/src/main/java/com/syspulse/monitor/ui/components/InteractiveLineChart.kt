package com.syspulse.monitor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

data class ChartPoint(val timestampMs: Long, val value: Float)

@Composable
fun InteractiveLineChart(
    points: List<ChartPoint>,
    minValue: Float = 0f,
    maxValue: Float = 100f,
    unit: String = "%",
    lineColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier.fillMaxWidth().height(96.dp)
) {
    var scrubIndex by remember { mutableStateOf<Int?>(null) }
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(points) {
                    detectTapGestures(onPress = { offset ->
                        if (points.isNotEmpty()) {
                            scrubIndex = ((offset.x / size.width) * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                            tryAwaitRelease()
                            scrubIndex = null
                        }
                    })
                }
                .pointerInput(points) {
                    detectHorizontalDragGestures(
                        onDragEnd = { scrubIndex = null },
                        onDragCancel = { scrubIndex = null }
                    ) { change, _ ->
                        change.consume()
                        if (points.isNotEmpty()) {
                            scrubIndex = ((change.position.x / size.width) * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                        }
                    }
                }
        ) {
            if (points.size < 2) return@Canvas
            val span = (maxValue - minValue).coerceAtLeast(1f)
            val stepX = size.width / (points.size - 1).coerceAtLeast(1)
            val strokePath = Path()
            val fillPath = Path()

            points.forEachIndexed { i, pt ->
                val x = i * stepX
                val norm = ((pt.value - minValue) / span).coerceIn(0f, 1f)
                val y = size.height - (norm * size.height)
                if (i == 0) {
                    strokePath.moveTo(x, y); fillPath.moveTo(x, size.height); fillPath.lineTo(x, y)
                } else {
                    strokePath.lineTo(x, y); fillPath.lineTo(x, y)
                }
                if (i == points.lastIndex) {
                    fillPath.lineTo(x, size.height); fillPath.close()
                }
            }

            drawPath(fillPath, brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.28f), Color.Transparent)))
            drawPath(strokePath, color = lineColor, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

            scrubIndex?.takeIf { it in points.indices }?.let { idx ->
                val x = idx * stepX
                val norm = ((points[idx].value - minValue) / span).coerceIn(0f, 1f)
                val y = size.height - (norm * size.height)
                drawLine(lineColor.copy(alpha = 0.6f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
                drawCircle(color = lineColor, radius = 5.dp.toPx(), center = Offset(x, y))
            }
        }

        scrubIndex?.takeIf { it in points.indices }?.let { idx ->
            val pt = points[idx]
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .background(MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${"%.1f".format(pt.value)}$unit @ ${timeFormatter.format(Date(pt.timestampMs))}",
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
