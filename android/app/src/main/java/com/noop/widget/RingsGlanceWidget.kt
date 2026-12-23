package com.noop.widget

import android.content.Context
import kotlinx.coroutines.withTimeoutOrNull
import com.noop.NoopApplication
import androidx.glance.layout.fillMaxWidth
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.noop.R
import com.noop.ouraviews.home.shortRingNameRes
import com.noop.ouraviews.today.TodayRingKind
import com.noop.ouraviews.today.ringColor
import com.noop.ui.MainActivity
import com.noop.ui.Palette

/** Widths at or above this add the heart-rate and ring-battery column. */
private val WIDE = 250.dp
private val SIDE_COLUMN = 72.dp
/** Heights at or above this have room for a name under each ring. */
private val LABELLED = 84.dp
private const val STALE_MS = 15 * 60_000L
private const val SCORE_TIMEOUT_MS = 20_000L

/** The Oura Sleep, Readiness, Activity and Stress rings on one row; heart rate and ring battery when wide. */
class RingsGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Score here too when there is nothing recent, so a newly placed widget does not wait on WorkManager.
        val app = context.applicationContext as? NoopApplication
        val last = RingsWidgetStore.load(context)
        if (app != null && (last.problem != null || System.currentTimeMillis() - last.scoredAtMs > STALE_MS)) {
            withTimeoutOrNull(SCORE_TIMEOUT_MS) { RingsWidgetRefresh.scoreAndSave(app) }
        }
        val dark = WidgetTheme.isDark(context)
        provideContent {
            // Read inside the composition: values read outside it stay frozen while the Glance session lives.
            val version by RingsWidgetStore.version.collectAsState()
            val rings = remember(version) { RingsWidgetStore.load(context) }
            val live = runCatching { WidgetSnapshotStore.load(context) }.getOrDefault(WidgetSnapshot())
            RingsContent(rings, live, dark)
        }
    }
}

class RingsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RingsGlanceWidget()

    override fun onUpdate(
        context: Context,
        appWidgetManager: android.appwidget.AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        RingsWidgetRefresh.ensureScheduled(context)
        RingsWidgetRefresh.refreshIfStale(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        RingsWidgetRefresh.cancel(context)
    }
}

@Composable
private fun RingsContent(rings: RingsSnapshot, live: WidgetSnapshot, dark: Boolean) {
    val size = LocalSize.current
    val wide = size.width >= WIDE
    val labelled = size.height >= LABELLED
    val surface = ColorProvider(if (dark) Color(0xFF0A1322) else Color(0xFFF4F1EA))
    val primary = if (dark) Color(0xFFF4F6F8) else Color(0xFF1A2230)
    val secondary = ColorProvider(if (dark) Color(0xFF8A94A4) else Color(0xFF7C8696))

    val ringsWidth = size.width - 12.dp - if (wide) SIDE_COLUMN else 0.dp
    val ringHeight = size.height - 8.dp - if (labelled) 16.dp else 0.dp
    val diameter = min(ringsWidth / 4 - 4.dp, ringHeight).coerceAtLeast(24.dp)

    // All blank and a known reason: say it where the names would be, or in place of them.
    val problem = rings.problem?.takeIf { rings.sleep == null && rings.readiness == null && rings.activity == null && rings.stress == null }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(surface)
            .cornerRadius(16.dp)
            .clickable(actionStartActivity<MainActivity>())
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            listOf(
                TodayRingKind.SLEEP to rings.sleep,
                TodayRingKind.READINESS to rings.readiness,
                TodayRingKind.ACTIVITY to rings.activity,
            ).forEach { (kind, value) ->
                val name = LocalContext.current.getString(shortRingNameRes(kind))
                RingCell(name, ringColor(kind), value, diameter, labelled, primary, secondary, GlanceModifier.defaultWeight())
            }
            RingCell(
                LocalContext.current.getString(R.string.oura_stress_short), Palette.stressColor, rings.stress,
                diameter, labelled, primary, secondary, GlanceModifier.defaultWeight(),
            )
            if (wide) {
                // A recent live push wins; otherwise the newest stored sample, dimmed.
                val bpm = live.heartRate ?: rings.storedHr
                val stale = live.heartRate == null || live.heartRateStale
                Column(modifier = GlanceModifier.width(SIDE_COLUMN), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "\u2665 ${bpm ?: "-"}",
                        style = TextStyle(
                            color = if (stale) secondary else ColorProvider(primary),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Text(
                        text = "\uD83D\uDD0B " + ((live.batteryPct ?: rings.batteryPct)?.let { "$it%" } ?: "-"),
                        style = TextStyle(color = ColorProvider(primary), fontSize = 13.sp),
                    )
                }
            }
        }
        if (problem != null) Text(text = problem, maxLines = 1, style = TextStyle(color = secondary, fontSize = 10.sp))
    }
}

@Composable
private fun RingCell(
    name: String,
    color: Color,
    value: Int?,
    diameter: Dp,
    labelled: Boolean,
    textColor: Color,
    secondary: ColorProvider,
    modifier: GlanceModifier,
) {
    val context = LocalContext.current
    val px = (diameter.value * context.resources.displayMetrics.density).toInt().coerceIn(48, 256)
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Image(
            provider = ImageProvider(ringBitmap(px, value, color.toArgb(), textColor.toArgb())),
            contentDescription = "$name ${value ?: context.getString(R.string.widget_rings_no_score)}",
            modifier = GlanceModifier.size(diameter),
        )
        if (labelled) Text(text = name, maxLines = 1, style = TextStyle(color = secondary, fontSize = 11.sp))
    }
}

/** Glance has no canvas, so each ring is drawn to a bitmap: faint track, score arc, number in the middle. */
private fun ringBitmap(px: Int, value: Int?, color: Int, textColor: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val stroke = px * 0.11f
    val oval = RectF(stroke / 2, stroke / 2, px - stroke / 2, px - stroke / 2)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        this.color = color
        alpha = 60
    }
    canvas.drawOval(oval, paint)
    if (value != null) {
        paint.alpha = 255
        canvas.drawArc(oval, -90f, 360f * value.coerceIn(0, 100) / 100f, false, paint)
    }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = textColor
        textSize = px * 0.36f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    canvas.drawText(value?.toString() ?: "-", px / 2f, px / 2f - (text.ascent() + text.descent()) / 2f, text)
    return bitmap
}
