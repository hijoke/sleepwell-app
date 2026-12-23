package com.sleeppulse.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.DailyHealthSummary
import com.sleeppulse.app.domain.model.MetricBaseline
import com.sleeppulse.app.domain.model.RecoveryStatus
import com.sleeppulse.app.domain.model.SleepStageType
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SoundType
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.ui.theme.AppTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun PastelCard(
    modifier: Modifier = Modifier,
    containerColor: Color = AppTheme.colors.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun recoveryCardColor(status: RecoveryStatus): Color {
    val c = AppTheme.colors
    return when (status) {
        RecoveryStatus.GREEN -> c.surfaceSage
        RecoveryStatus.YELLOW_MAINTAIN -> c.surfaceSand
        RecoveryStatus.YELLOW_RECOVER -> c.surfaceApricot
        RecoveryStatus.RED -> c.surfaceRose
    }
}

@Composable
fun recoveryDotColor(status: RecoveryStatus): Color {
    val c = AppTheme.colors
    return when (status) {
        RecoveryStatus.GREEN -> c.statusGreen
        RecoveryStatus.YELLOW_MAINTAIN -> c.statusYellowMaintain
        RecoveryStatus.YELLOW_RECOVER -> c.statusYellowRecover
        RecoveryStatus.RED -> c.statusRed
    }
}

@Composable
fun RecoveryStatusPill(status: RecoveryStatus) {
    val c = AppTheme.colors
    val dot = recoveryDotColor(status)
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(dot.copy(alpha = 0.16f))
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(
            text = "${status.displayZh} · ${status.actionTagZh}",
            style = MaterialTheme.typography.labelLarge,
            color = c.inkPrimary,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/** Oura/WHOOP-inspired animated 240° Readiness Score ring gauge (0–100). */
@Composable
fun ReadinessRingGauge(
    score: Int,
    status: RecoveryStatus,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val ringColor = recoveryDotColor(status)
    val animatedProgress by animateFloatAsState(
        targetValue = (score.coerceIn(0, 100) / 100f),
        animationSpec = tween(durationMillis = 650),
        label = "readiness_sweep"
    )

    Box(modifier = modifier.size(92.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(92.dp)) {
            val strokePx = 8.5.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            val topLeft = Offset(inset, inset)
            drawArc(
                color = ringColor.copy(alpha = 0.20f),
                startAngle = 150f,
                sweepAngle = 240f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            drawArc(
                color = ringColor,
                startAngle = 150f,
                sweepAngle = 240f * animatedProgress,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$score",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = c.inkPrimary
            )
            Text(
                text = "恢复指数",
                fontSize = 10.sp,
                color = c.inkMuted
            )
        }
    }
}

@Composable
fun LiveWaveformBar(
    levels: List<Float>,
    isActive: Boolean,
    isRecordingClip: Boolean,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val barColor = when {
        isRecordingClip -> c.accentApricot
        isActive -> c.accentSage
        else -> c.inkMuted.copy(alpha = 0.35f)
    }
    Canvas(modifier = modifier.fillMaxWidth().height(46.dp)) {
        val count = levels.size.coerceAtLeast(1)
        val gap = 4.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val centerY = size.height / 2f
        levels.forEachIndexed { idx, raw ->
            val barH = (size.height * raw.coerceIn(0.06f, 1f)).coerceAtLeast(4.dp.toPx())
            drawRoundRect(
                color = barColor,
                topLeft = Offset(idx * (barWidth + gap), centerY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

data class ChartDataPoint(val dateLabel: String, val value: Double)

/**
 * Touch-scrubbable 21-day metric line chart with translucent Q1–Q3 normal baseline corridor.
 * Dragging or tapping along the chart locks a hairline cursor and shows exact date + value!
 */
@Composable
fun BaselineTrendLineChart(
    title: String,
    unit: String,
    points: List<ChartDataPoint>,
    baseline: MetricBaseline?,
    lineColor: Color,
    bandColor: Color,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    var scrubbedIndex by remember(points) { mutableIntStateOf(-1) }
    val activePoint = if (scrubbedIndex in points.indices) points[scrubbedIndex] else points.lastOrNull()

    PastelCard(modifier = modifier, containerColor = c.surfaceElevated) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (scrubbedIndex in points.indices) {
                    Text(
                        text = activePoint?.dateLabel.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = c.inkSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(c.surface)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = activePoint?.let { String.format("%.1f %s", it.value, unit) } ?: "暂无",
                    style = MaterialTheme.typography.titleMedium,
                    color = lineColor
                )
            }
        }

        val bandLow = baseline?.q1
        val bandHigh = baseline?.q3
        if (baseline?.median != null && bandLow != null && bandHigh != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = String.format("个人正常范围：%.1f–%.1f %s（中位 %.1f）· 滑动曲线查每日", bandLow, bandHigh, unit, baseline.median),
                style = MaterialTheme.typography.bodySmall,
                color = c.inkMuted
            )
        }

        Spacer(Modifier.height(10.dp))

        if (points.size < 2) {
            Box(Modifier.fillMaxWidth().height(92.dp), contentAlignment = Alignment.Center) {
                Text("至少需要 2 天数据以绘制趋势线", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        } else {
            val (yMin, yRange) = remember(points, bandLow, bandHigh) {
                val all = buildList {
                    addAll(points.map { it.value })
                    if (bandLow != null) add(bandLow)
                    if (bandHigh != null) add(bandHigh)
                }
                val rawMin = all.minOrNull() ?: 0.0
                val rawMax = all.maxOrNull() ?: 100.0
                val span = (rawMax - rawMin).coerceAtLeast(2.0)
                (rawMin - span * 0.15) to ((rawMax + span * 0.15) - (rawMin - span * 0.15)).coerceAtLeast(1.0)
            }

            fun indexForX(x: Float, width: Float): Int {
                if (width <= 1f) return points.lastIndex
                val ratio = (x / width).coerceIn(0f, 1f)
                return (ratio * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .pointerInput(points) {
                        detectTapGestures { offset ->
                            val idx = indexForX(offset.x, size.width.toFloat())
                            scrubbedIndex = if (scrubbedIndex == idx) -1 else idx
                        }
                    }
                    .pointerInput(points) {
                        detectHorizontalDragGestures(
                            onDragEnd = {},
                            onHorizontalDrag = { change, _ ->
                                scrubbedIndex = indexForX(change.position.x, size.width.toFloat())
                            }
                        )
                    }
            ) {
                val w = size.width
                val h = size.height
                val padX = 8.dp.toPx()
                val usableW = (w - padX * 2).coerceAtLeast(1f)
                fun yFor(v: Double): Float = h - (((v - yMin) / yRange).toFloat().coerceIn(0f, 1f)) * h

                if (bandLow != null && bandHigh != null) {
                    val topY = yFor(bandHigh)
                    val bottomY = yFor(bandLow)
                    drawRoundRect(
                        color = bandColor.copy(alpha = 0.22f),
                        topLeft = Offset(0f, min(topY, bottomY)),
                        size = Size(w, max(6f, abs(bottomY - topY))),
                        cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                    )
                }
                baseline?.median?.let { med ->
                    val medY = yFor(med)
                    drawLine(bandColor.copy(alpha = 0.5f), Offset(0f, medY), Offset(w, medY), strokeWidth = 1.dp.toPx())
                }

                val stepX = usableW / (points.size - 1).coerceAtLeast(1)
                val path = Path()
                points.forEachIndexed { i, pt ->
                    val x = padX + i * stepX
                    val y = yFor(pt.value)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, lineColor, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

                if (scrubbedIndex in points.indices) {
                    val cx = padX + scrubbedIndex * stepX
                    drawLine(
                        color = lineColor.copy(alpha = 0.45f),
                        start = Offset(cx, 0f),
                        end = Offset(cx, h),
                        strokeWidth = 1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                    )
                }

                points.forEachIndexed { i, pt ->
                    val x = padX + i * stepX
                    val y = yFor(pt.value)
                    val highlight = i == scrubbedIndex || (scrubbedIndex < 0 && i == points.lastIndex)
                    drawCircle(c.surfaceElevated, if (highlight) 5.2.dp.toPx() else 3.0.dp.toPx(), Offset(x, y))
                    drawCircle(lineColor, if (highlight) 3.5.dp.toPx() else 2.0.dp.toPx(), Offset(x, y))
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(points.first().dateLabel, style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                Text(points[points.size / 2].dateLabel, style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                Text(points.last().dateLabel, style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        }
    }
}

/**
 * 14-day Sleep Stages Stacked Bar Chart consuming lightweight [DailyHealthSummary] projections.
 */
@Composable
fun SleepStagesStackedBarChart(
    summaries: List<DailyHealthSummary>,
    latestAnalysis: DailyAnalysisResult?,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val stageBars = remember(summaries) {
        summaries.sortedBy { it.wakeDate }
            .filter { (it.deepSleepMin ?: 0) + (it.lightSleepMin ?: 0) + (it.remSleepMin ?: 0) > 0 }
            .takeLast(14)
    }
    val colorDeep = c.accentSageDark
    val colorRem = c.accentLavender
    val colorLight = if (c.isDark) Color(0xFF476152) else Color(0xFFB5C7B8)
    val colorAwake = c.accentApricot

    PastelCard(modifier = modifier, containerColor = c.surfaceElevated) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("睡眠分期堆叠柱状图（近14天）", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
            latestAnalysis?.sleepEfficiencyPercent?.let { eff ->
                Text("效率 $eff%", style = MaterialTheme.typography.titleSmall, color = if (eff >= 85) c.accentSageDark else c.accentApricot)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            StageLegendDot("深睡", colorDeep)
            StageLegendDot("REM", colorRem)
            StageLegendDot("浅睡", colorLight)
            StageLegendDot("清醒", colorAwake)
        }
        Spacer(Modifier.height(10.dp))

        if (stageBars.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(92.dp), contentAlignment = Alignment.Center) {
                Text("同步佳明睡眠数据后自动绘制每日分期柱状图", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        } else {
            val maxMin = remember(stageBars) {
                stageBars.maxOf { (it.deepSleepMin ?: 0) + (it.remSleepMin ?: 0) + (it.lightSleepMin ?: 0) + (it.awakeSleepMin ?: 0) }
                    .coerceAtLeast(360)
            }
            Canvas(Modifier.fillMaxWidth().height(126.dp)) {
                val count = stageBars.size
                val gap = 6.dp.toPx()
                val barW = ((size.width - gap * (count - 1)) / count).coerceIn(6.dp.toPx(), 24.dp.toPx())
                val startX = (size.width - (barW * count + gap * (count - 1))) / 2f
                val h = size.height
                stageBars.forEachIndexed { idx, rec ->
                    val x = startX + idx * (barW + gap)
                    var y = h
                    fun seg(mins: Int, col: Color) {
                        if (mins <= 0) return
                        val top = (y - (mins.toFloat() / maxMin) * h).coerceAtLeast(0f)
                        drawRoundRect(col, Offset(x, top), Size(barW, (y - top).coerceAtLeast(1.5f)), CornerRadius(3.dp.toPx(), 3.dp.toPx()))
                        y = top - 1.dp.toPx()
                    }
                    seg(rec.deepSleepMin ?: 0, colorDeep)
                    seg(rec.remSleepMin ?: 0, colorRem)
                    seg(rec.lightSleepMin ?: 0, colorLight)
                    seg(rec.awakeSleepMin ?: 0, colorAwake)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stageBars.first().wakeDate.takeLast(5), style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                Text(stageBars[stageBars.size / 2].wakeDate.takeLast(5), style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                Text(stageBars.last().wakeDate.takeLast(5), style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
            latestAnalysis?.architectureNoteZh?.let { note ->
                Spacer(Modifier.height(6.dp))
                Text(note, style = MaterialTheme.typography.bodySmall, color = c.inkSecondary)
            }
        }
    }
}

@Composable
private fun StageLegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.inkSecondary)
    }
}

/**
 * V2 Signature Chart: Night Hypnogram (Awake/REM/Light/Deep) overlaid with Continuous Heart Rate
 * Curve and Snore/Apnea Audio Markers so users can visually connect snoring & heart rate spikes!
 */
@Composable
fun SleepHypnogramOverlayChart(
    record: DailyHealthRecord?,
    analysis: DailyAnalysisResult?,
    clips: List<SnoreClip>,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val startMs = record?.sleepStartEpochMs
    val endMs = record?.sleepEndEpochMs
    val hasTimeline = record != null && startMs != null && endMs != null && endMs > startMs &&
        (record.sleepStages.isNotEmpty() || record.heartRateSamples.size >= 2)
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()) }

    PastelCard(modifier = modifier, containerColor = c.surfaceElevated) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("整夜分期 × 心率曲线 × 鼾声叠加图", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
            analysis?.v2?.hrCurveShape?.let { shape ->
                Text(shape.displayZh, style = MaterialTheme.typography.labelMedium, color = c.accentSageDark, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            StageLegendDot("深睡", c.accentSageDark)
            StageLegendDot("REM", c.accentLavender)
            StageLegendDot("心率", c.accentApricot)
            StageLegendDot("鼾声/停顿", c.accentRose)
        }
        Spacer(Modifier.height(10.dp))

        if (!hasTimeline) {
            Box(Modifier.fillMaxWidth().height(92.dp), contentAlignment = Alignment.Center) {
                Text("同步昨夜佳明详细睡眠分期与心率后自动绘制整夜叠加图", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        } else {
            val totalSpan = (endMs!! - startMs!!).coerceAtLeast(1L).toDouble()
            val hrPts = remember(record) {
                record!!.heartRateSamples.filter { it.epochMs in startMs..endMs }.sortedBy { it.epochMs }
            }
            val colorLight = if (c.isDark) Color(0xFF476152) else Color(0xFFB5C7B8)

            Canvas(Modifier.fillMaxWidth().height(138.dp)) {
                val w = size.width
                val h = size.height
                val stageBandTop = 4.dp.toPx()
                val stageBandH = 44.dp.toPx()
                val hrTop = 56.dp.toPx()
                val hrH = 56.dp.toPx()
                val snoreY = h - 10.dp.toPx()

                fun xAt(epoch: Long): Float = (((epoch - startMs) / totalSpan).toFloat().coerceIn(0f, 1f)) * w

                // 1. Sleep stage hypnogram blocks
                record!!.sleepStages.forEach { seg ->
                    val x1 = xAt(seg.startEpochMs)
                    val x2 = xAt(seg.endEpochMs).coerceAtLeast(x1 + 2f)
                    val (rowIdx, col) = when (seg.stage) {
                        SleepStageType.AWAKE -> 0 to c.accentApricot
                        SleepStageType.REM -> 1 to c.accentLavender
                        SleepStageType.LIGHT -> 2 to colorLight
                        SleepStageType.DEEP -> 3 to c.accentSageDark
                        SleepStageType.UNMEASURABLE -> 2 to c.inkMuted.copy(alpha = 0.35f)
                    }
                    val rowH = stageBandH / 4f
                    drawRoundRect(
                        color = col,
                        topLeft = Offset(x1, stageBandTop + rowIdx * rowH),
                        size = Size((x2 - x1).coerceAtLeast(2f), rowH - 2f),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                    )
                }

                // 2. Overnight Heart Rate curve
                if (hrPts.size >= 2) {
                    val hrMin = (hrPts.minOf { it.value } - 3).toFloat()
                    val hrMax = (hrPts.maxOf { it.value } + 3).toFloat().coerceAtLeast(hrMin + 8f)
                    val hrPath = Path()
                    hrPts.forEachIndexed { i, pt ->
                        val x = xAt(pt.epochMs)
                        val y = hrTop + hrH - ((pt.value - hrMin) / (hrMax - hrMin)) * hrH
                        if (i == 0) hrPath.moveTo(x, y) else hrPath.lineTo(x, y)
                    }
                    drawPath(hrPath, c.accentApricot, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }

                // 3. Snore & Apnea timeline markers along bottom track
                drawLine(c.divider, Offset(0f, snoreY), Offset(w, snoreY), strokeWidth = 1.dp.toPx())
                clips.filter { it.startEpochMs in (startMs - 30 * 60_000L)..(endMs + 30 * 60_000L) }.forEach { clip ->
                    val x = xAt(clip.startEpochMs)
                    val isApnea = clip.effectiveSoundType == SoundType.APNEA_PAUSE_GASP || (clip.apneaPauseSec ?: 0) >= 10
                    val isSelf = clip.effectiveSpeaker == SpeakerLabel.SELF || clip.effectiveSpeaker == SpeakerLabel.UNCERTAIN
                    val col = when {
                        isApnea -> c.statusRed
                        isSelf -> c.accentApricot
                        else -> c.inkMuted.copy(alpha = 0.4f)
                    }
                    val radius = if (isApnea) 5.5.dp.toPx() else 3.6.dp.toPx()
                    drawCircle(col, radius, Offset(x, snoreY))
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("入睡 ${timeFmt.format(Instant.ofEpochMilli(startMs))}", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                val mid = (startMs + endMs) / 2
                Text(timeFmt.format(Instant.ofEpochMilli(mid)), style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                Text("醒来 ${timeFmt.format(Instant.ofEpochMilli(endMs))}", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        }
    }
}

/** First-3h Overnight Body Battery Charging Curve showing recovery slope vs +4.0 pts/h healthy reference. */
@Composable
fun First3hBodyBatteryChart(
    record: DailyHealthRecord?,
    analysis: DailyAnalysisResult?,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val curveData = remember(record, analysis) {
        if (record == null) null else {
            val startMs = record.sleepStartEpochMs
            val endMs = record.sleepEndEpochMs
            val pts = when {
                record.bodyBatterySamples.size >= 2 && startMs != null && endMs != null && endMs > startMs ->
                    record.bodyBatterySamples.filter { it.epochMs in (startMs - 30 * 60_000L)..(endMs + 30 * 60_000L) }
                        .sortedBy { it.epochMs }
                        .map { ((it.epochMs - startMs) / 3_600_000.0).coerceAtLeast(0.0) to it.value.toDouble() }
                record.bbSleepStart != null && record.bbAfter3h != null -> buildList {
                    add(0.0 to record.bbSleepStart.toDouble())
                    add(3.0 to record.bbAfter3h.toDouble())
                    record.bbWakeEnd?.let { add(((record.sleepDurationMin ?: 450) / 60.0).coerceAtLeast(4.0) to it.toDouble()) }
                }
                else -> emptyList()
            }
            pts.takeIf { it.size >= 2 }
        }
    }
    val slope = analysis?.first3hBbSlopePerHour
    val isHealthy = (slope ?: 0.0) >= 4.0

    PastelCard(modifier = modifier, containerColor = c.surfaceElevated) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("入睡前 3h 身体电量充能曲线", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
            Text(
                text = slope?.let { String.format("%.1f 点/h", it) } ?: "暂无",
                style = MaterialTheme.typography.titleMedium,
                color = if (isHealthy) c.accentSageDark else c.accentApricot
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = when {
                slope == null -> "同步佳明身体电量明细后自动绘出前 3h 黄金充能斜率"
                isHealthy -> "前 3 小时黄金回血达标（虚线为 +4.0 点/h 参考线）"
                else -> "前 3 小时充能偏慢，容易出现「手表分高但人没劲」的假高分"
            },
            style = MaterialTheme.typography.bodySmall,
            color = c.inkMuted
        )
        Spacer(Modifier.height(10.dp))

        if (curveData == null) {
            Box(Modifier.fillMaxWidth().height(84.dp), contentAlignment = Alignment.Center) {
                Text("暂无昨夜身体电量明细点", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        } else {
            val maxHour = remember(curveData) { curveData.maxOf { it.first }.coerceAtLeast(3.5) }
            val startVal = curveData.first().second
            val lineColor = if (isHealthy) c.accentSageDark else c.accentApricot

            Canvas(Modifier.fillMaxWidth().height(116.dp)) {
                val w = size.width
                val h = size.height
                val padX = 10.dp.toPx()
                val usableW = (w - padX * 2).coerceAtLeast(1f)
                fun xFor(hr: Double) = padX + ((hr / maxHour).toFloat().coerceIn(0f, 1f)) * usableW
                fun yFor(v: Double) = h - ((v / 100.0).toFloat().coerceIn(0f, 1f)) * h

                val x3h = xFor(3.0)
                drawRoundRect(c.accentSage.copy(alpha = 0.14f), Offset(padX, 0f), Size((x3h - padX).coerceAtLeast(4f), h), CornerRadius(8.dp.toPx(), 8.dp.toPx()))
                drawLine(c.accentSage.copy(alpha = 0.55f), Offset(x3h, 0f), Offset(x3h, h), 1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                drawLine(c.accentLavender.copy(alpha = 0.65f), Offset(xFor(0.0), yFor(startVal)), Offset(x3h, yFor((startVal + 12.0).coerceAtMost(100.0))), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))

                val path = Path()
                curveData.forEachIndexed { i, (hr, v) ->
                    val x = xFor(hr); val y = yFor(v)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, lineColor, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                curveData.forEach { (hr, v) ->
                    drawCircle(c.surfaceElevated, 4.dp.toPx(), Offset(xFor(hr), yFor(v)))
                    drawCircle(lineColor, 2.5.dp.toPx(), Offset(xFor(hr), yFor(v)))
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("入睡 ${record?.bbSleepStart ?: curveData.first().second.roundToInt()}", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                Text("+3h ${record?.bbAfter3h ?: "--"}（黄金窗）", style = MaterialTheme.typography.bodySmall, color = c.accentSageDark)
                Text("醒来 ${record?.bbWakeEnd ?: curveData.last().second.roundToInt()}", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        }
    }
}
