package com.noop.ouraviews.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.ui.Metrics
import com.noop.ui.NoopType
import com.noop.ui.Palette
import com.noop.ui.pannedWindow
import com.noop.ui.zoomedWindow

/*
 * OuraSeriesChart.kt — the ONE chart wrapper behind the Oura detail screens.
 *
 * The stock LineChart spaces points by index, BarChart clamps negatives to zero and TimelineChart joins
 * across gaps, so none can draw these series honestly. This wrapper positions by x, breaks the line at
 * every gap and reuses Charts.kt's zoomedWindow / pannedWindow for its window arithmetic.
 */

/**
 * @param readout label for a touched position; null makes the chart a static sparkline.
 * @param zoomable two fingers pinch to zoom and drag to pan; one finger always scrubs or scrolls the page.
 */
@Composable
fun OuraSeriesChart(
    model: SeriesChartModel,
    description: String,
    modifier: Modifier = Modifier,
    height: Dp = Metrics.compactChartHeight,
    color: Color = Palette.accent,
    zoomable: Boolean = false,
    readout: ((x: Long, y: Double?) -> String)? = null,
    valueLabel: ((Double) -> String)? = null,
    xLabel: ((Long) -> String)? = null,
) {
    val bounds = model.xStart..maxOf(model.xEnd, model.xStart + 1)
    var window by remember(model.xStart, model.xEnd) { mutableStateOf(bounds) }
    var touched by remember(model.xStart, model.xEnd) { mutableStateOf<Long?>(null) }
    val currentWindow by rememberUpdatedState(window)
    val span = (window.last - window.first).coerceAtLeast(1L)
    val visible = model.points.filter { it.x in window.first..window.last }
    val trendInWindow = model.trendLines.filter { it.endX >= window.first && it.startX <= window.last }
    val yRange = OuraSeries.yBounds(
        visible.mapNotNull { it.y } + trendInWindow.map { it.y },
        model.includeZero || model.style == SeriesStyle.BARS,
    )
    val bars = model.style == SeriesStyle.BARS

    fun xAt(px: Float, width: Float): Long =
        currentWindow.first + ((px / width.coerceAtLeast(1f)) * (currentWindow.last - currentWindow.first)).toLong()

    var gestures: Modifier = Modifier
    if (zoomable) {
        gestures = gestures.pointerInput(bounds) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } >= 2) {
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val anchor = (event.calculateCentroid().x / width).coerceIn(0f, 1f)
                        var next = zoomedWindow(currentWindow, event.calculateZoom(), anchor, bounds, MIN_ZOOM_SPAN)
                        val secPerPx = (next.last - next.first).toDouble() / width
                        next = pannedWindow(next, (-event.calculatePan().x * secPerPx).toLong(), bounds)
                        window = next
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }
    }
    if (readout != null) {
        gestures = gestures
            .pointerInput(bounds) { detectTapGestures { touched = xAt(it.x, size.width.toFloat()) } }
            .pointerInput(bounds) {
                detectHorizontalDragGestures(
                    onDragStart = { touched = xAt(it.x, size.width.toFloat()) },
                    onHorizontalDrag = { change, _ ->
                        touched = xAt(change.position.x, size.width.toFloat())
                        change.consume()
                    },
                )
            }
    }

    val selected = touched?.let { t ->
        if (bars) {
            model.points.firstOrNull { t >= it.x && t < it.x + 1 }
        } else {
            OuraSeries.nearest(model.points, t, model.maxStep)
        }
    }
    val grid = Palette.hairline
    val strong = Palette.hairlineStrong
    val shade = Palette.surfaceInset
    val flag = Palette.textSecondary
    val marker = Palette.textPrimary
    val textMeasurer = rememberTextMeasurer()
    val trendLabelStyle = NoopType.footnote.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    val trendPill = Palette.surfaceRaised.copy(alpha = 0.92f)
    val trendColors = mapOf(
        TrendKind.ACTIVITY to Palette.strain066,
        TrendKind.SLEEP to Palette.restColor,
        TrendKind.RESTING to Palette.textSecondary,
        TrendKind.AVERAGE to Palette.accent,
    )

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
        if (readout != null) {
            val at = touched
            Text(
                if (at == null) stringResource(R.string.oura_d_chart_hint) else readout(selected?.x ?: at, selected?.y),
                style = NoopType.footnote,
                color = if (at == null) Palette.textTertiary else Palette.textPrimary,
            )
        }
        if (valueLabel != null && yRange != null) {
            Text(valueLabel(yRange.second), style = NoopType.footnote, color = Palette.textTertiary)
        }
        // Split into runs once per series, not on every draw: pinch and drag redraw this canvas every frame.
        val runs = remember(model.points, model.maxStep) { OuraSeries.segments(model.points, model.maxStep) }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clipToBounds()
                .semantics { contentDescription = description }
                .then(gestures),
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            fun px(x: Long): Float = ((x - window.first).toFloat() / span) * w

            model.shaded.forEach { r ->
                val left = px(r.first).coerceIn(0f, w)
                val right = px(r.last).coerceIn(0f, w)
                if (right > left) drawRect(shade, Offset(left, 0f), Size(right - left, h))
            }
            if (yRange == null) {
                drawLine(grid, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 1f)
                return@Canvas
            }
            val (lo, hi) = yRange
            val pad = 4f
            fun py(v: Double): Float = pad + ((hi - v) / (hi - lo)).toFloat() * (h - 2 * pad)
            if (lo <= 0.0 && hi >= 0.0) drawLine(strong, Offset(0f, py(0.0)), Offset(w, py(0.0)), strokeWidth = 1.5f)

            if (bars) {
                val slot = w / span
                visible.forEach { p ->
                    val v = p.y ?: return@forEach
                    val top = minOf(py(v), py(0.0))
                    val barHeight = maxOf(kotlin.math.abs(py(v) - py(0.0)), 2f)
                    val limit = model.flagAbsAbove
                    val barColor = if (limit != null && kotlin.math.abs(v) > limit) flag else color
                    drawRect(barColor, Offset(px(p.x) + slot * 0.15f, top), Size(slot * 0.7f, barHeight))
                }
            } else {
                val stroke = Stroke(width = 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                runs.forEach { run ->
                    if (run.size == 1) {
                        drawCircle(color, radius = 2.5f, center = Offset(px(run[0].x), py(run[0].y!!)))
                    } else {
                        val path = Path().apply {
                            moveTo(px(run[0].x), py(run[0].y!!))
                            for (i in 1 until run.size) lineTo(px(run[i].x), py(run[i].y!!))
                        }
                        drawPath(path, color, style = stroke)
                    }
                }
            }
            // Apple-Health-style averages: a rounded horizontal bar over just its stretch (dashed and full-width
            // for the resting reference), capped with dots and tagged with a small value pill.
            trendInWindow.forEach { t ->
                val tint = trendColors.getValue(t.kind)
                val y = py(t.y)
                val x0 = px(t.startX).coerceIn(0f, w)
                val x1 = px(t.endX).coerceIn(0f, w)
                if (x1 - x0 < 2f) return@forEach
                if (t.dashed) {
                    drawLine(
                        tint.copy(alpha = 0.85f), Offset(x0, y), Offset(x1, y), strokeWidth = 2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)),
                    )
                } else {
                    drawLine(tint.copy(alpha = 0.9f), Offset(x0, y), Offset(x1, y), strokeWidth = 7f, cap = StrokeCap.Round)
                    drawCircle(shade, radius = 2.2f, center = Offset(x0, y))
                    drawCircle(shade, radius = 2.2f, center = Offset(x1, y))
                }
                val text = valueLabel?.invoke(t.y) ?: Math.round(t.y).toString()
                val layout = textMeasurer.measure(text, trendLabelStyle)
                val padX = 8f
                val padY = 3f
                val pillW = layout.size.width + 2 * padX
                val pillH = layout.size.height + 2 * padY
                val fits = (x1 - x0) >= pillW || t.dashed
                if (!fits) return@forEach
                val cx = if (t.dashed) x1 - pillW / 2f - 4f else (x0 + x1) / 2f
                val left = (cx - pillW / 2f).coerceIn(0f, w - pillW)
                val above = y - pillH - 6f
                val top = if (above >= 0f) above else y + 6f
                drawRoundRect(trendPill, Offset(left, top), Size(pillW, pillH), CornerRadius(pillH / 2f))
                drawText(layout, color = tint, topLeft = Offset(left + padX, top + padY))
            }
            val markerPoint = model.markerX?.let { m -> model.points.firstOrNull { it.x == m } }
            markerPoint?.y?.let { drawCircle(marker, radius = 7f, center = Offset(px(markerPoint.x), py(it))) }
            selected?.let {
                val x = px(it.x) + if (bars) (w / span) / 2f else 0f
                drawLine(strong, Offset(x, 0f), Offset(x, h), strokeWidth = 1.5f)
            }
        }
        val legendKinds = model.trendLines.map { it.kind }.filter { it != TrendKind.AVERAGE }.distinct()
        if (legendKinds.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Metrics.space12),
            ) {
                legendKinds.forEach { kind ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                        Box(Modifier.size(8.dp).background(trendColors.getValue(kind), CircleShape))
                        Text(
                            stringResource(
                                when (kind) {
                                    TrendKind.ACTIVITY -> R.string.oura_d_hr_tl_activity
                                    TrendKind.SLEEP -> R.string.oura_d_hr_tl_sleep
                                    TrendKind.RESTING -> R.string.oura_d_hr_tl_resting
                                    TrendKind.AVERAGE -> R.string.oura_d_hr_tl_average
                                },
                            ),
                            style = NoopType.footnote,
                            color = Palette.textSecondary,
                        )
                    }
                }
            }
        }
        if (valueLabel != null && yRange != null) {
            Text(valueLabel(yRange.first), style = NoopType.footnote, color = Palette.textTertiary)
        }
        if (xLabel != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val end = if (bars) window.last - 1 else window.last
                Text(xLabel(window.first), style = NoopType.footnote, color = Palette.textTertiary)
                Text(xLabel(end), style = NoopType.footnote, color = Palette.textTertiary)
            }
        }
        if (zoomable && window != bounds) {
            TextButton(onClick = { window = bounds }) { Text(stringResource(R.string.oura_d_reset_zoom)) }
        }
    }
}

private const val MIN_ZOOM_SPAN = 30L * 60L
