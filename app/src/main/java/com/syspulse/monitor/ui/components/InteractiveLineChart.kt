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
import kotlin.math.abs
import kotlin.math.roundToInt

data class ChartPoint(val timestampMs: Long, val value: Float)

/**
 * Line chart with grid, axes and a persistent scrub tooltip.
 * Scrubbing is keyed on Unit (with rememberUpdatedState for the points) so a
 * new telemetry sample every second never cancels an active drag/lock.
 */
@Composable
fun InteractiveLineChart(
    points: List<ChartPoint>,
    minValue: Float = 0f,
    maxValue: Float = 100f,
    unit: String = "%",
    lineColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier.fillMaxWidth().height(150.dp)
) {
    var scrubIndex by remember { mutableStateOf<Int?>(null) }
    val latestPoints by rememberUpdatedState(points)
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val axisFormatter = remember { SimpleDateFormat("HH:mm", Locale.US) }
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val span = (maxValue - minValue).coerceAtLeast(1f)
    val startTs = points.firstOrNull()?.timestampMs ?: 0L
    val endTs = points.lastOrNull()?.timestampMs ?: 0L
    val midTs = startTs + ((endTs - startTs) / 2L)

    Box(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                Column(
                    modifier = Modifier
                        .width(46.dp)
                        .fillMaxHeight()
                        .padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End
                ) {
                    Text(formatAxisValue(maxValue) + unit, fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = labelColor, maxLines = 1)
                    Text(formatAxisValue((minValue + maxValue) / 2f), fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = labelColor, maxLines = 1)
                    Text(formatAxisValue(minValue), fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = labelColor, maxLines = 1)
                }
                Spacer(Modifier.width(4.dp))
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { offset ->
                                val p = latestPoints
                                if (p.isEmpty()) {
                                    scrubIndex = null
                                } else {
                                    val idx = nearestIndex(p, offset.x, size.width.toFloat())
                                    scrubIndex = if (scrubIndex == idx) null else idx
                                }
                            })
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                val p = latestPoints
                                if (p.isNotEmpty()) {
                                    scrubIndex = nearestIndex(p, change.position.x, size.width.toFloat())
                                }
                            }
                        }
                ) {
                    val w = size.width
                    val h = size.height
                    val gridStroke = 1.dp.toPx()

                    for (i in 0..4) {
                        val y = h * i / 4f
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = gridStroke)
                    }
                    for (i in 0..3) {
                        val x = w * i / 3f
                        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = gridStroke)
                    }

                    fun xOf(ts: Long): Float = if (endTs <= startTs) {
                        w / 2f
                    } else {
                        (((ts - startTs).toFloat() / (endTs - startTs).toFloat()) * w).coerceIn(0f, w)
                    }

                    fun yOf(value: Float): Float = h - (((value - minValue) / span).coerceIn(0f, 1f) * h)

                    if (points.isEmpty()) return@Canvas
                    if (points.size == 1) {
                        drawCircle(lineColor, radius = 4.dp.toPx(), center = Offset(w / 2f, yOf(points[0].value)))
                        return@Canvas
                    }

                    val strokePath = Path()
                    val fillPath = Path()
                    points.forEachIndexed { i, pt ->
                        val x = xOf(pt.timestampMs)
                        val y = yOf(pt.value)
                        if (i == 0) {
                            strokePath.moveTo(x, y)
                            fillPath.moveTo(x, h)
                            fillPath.lineTo(x, y)
                        } else {
                            strokePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                        if (i == points.lastIndex) {
                            fillPath.lineTo(x, h)
                            fillPath.close()
                        }
                    }
                    drawPath(fillPath, brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.28f), Color.Transparent)))
                    drawPath(
                        strokePath,
                        color = lineColor,
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    scrubIndex?.takeIf { it in points.indices }?.let { idx ->
                        val x = xOf(points[idx].timestampMs)
                        val y = yOf(points[idx].value)
                        drawLine(lineColor.copy(alpha = 0.6f), Offset(x, 0f), Offset(x, h), strokeWidth = 1.5.dp.toPx())
                        drawCircle(color = lineColor, radius = 5.dp.toPx(), center = Offset(x, y))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 50.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(if (points.size > 0) axisFormatter.format(Date(startTs)) else "--:--", fontSize = 9.sp, color = labelColor, maxLines = 1)
                Text(if (points.size > 1) axisFormatter.format(Date(midTs)) else "--:--", fontSize = 9.sp, color = labelColor, maxLines = 1)
                Text(if (points.size > 0) axisFormatter.format(Date(endTs)) else "--:--", fontSize = 9.sp, color = labelColor, maxLines = 1)
            }
        }

        scrubIndex?.takeIf { it in points.indices }?.let { idx ->
            val pt = points[idx]
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 2.dp)
            ) {
                Text(
                    text = "${String.format(Locale.US, "%.1f", pt.value)}$unit @ ${timeFormatter.format(Date(pt.timestampMs))}",
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

private fun nearestIndex(points: List<ChartPoint>, x: Float, width: Float): Int {
    if (points.isEmpty()) return 0
    if (points.size == 1 || width <= 0f) return 0
    val start = points.first().timestampMs
    val end = points.last().timestampMs
    val target = if (end <= start) start else start + ((x / width).coerceIn(0f, 1f) * (end - start)).toLong()
    return points.indices.minByOrNull { abs(points[it].timestampMs - target) } ?: 0
}

private fun formatAxisValue(value: Float): String =
    String.format(Locale.US, if (abs(value) >= 10f) "%.0f" else "%.1f", value)
