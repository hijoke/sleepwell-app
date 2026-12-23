package com.sleeppulse.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.sleeppulse.app.MainActivity
import com.sleeppulse.app.SleepPulseApp
import com.sleeppulse.app.domain.model.RecoveryStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class WidgetSnapshot(
    val status: RecoveryStatus,
    val headline: String,
    val caffeineCutoff: String,
    val bedtimeWindow: String,
    val wakeDate: String
)

/**
 * 2x2 Jetpack Glance Home Screen Widget displaying:
 * - Today's recovery status light color & command label
 * - One-line core diagnosis
 * - Recommended caffeine cutoff time
 * - Recommended tonight bedtime window
 * Tapping anywhere launches Today Advisor directly.
 */
class SleepPulseGlanceWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = loadSnapshot(context)
        provideContent {
            SleepPulseWidgetContent(snapshot)
        }
    }

    private suspend fun loadSnapshot(context: Context): WidgetSnapshot = withContext(Dispatchers.IO) {
        val app = context.applicationContext as? SleepPulseApp
        val dao = app?.container?.database?.analysisAndAdvisorDao()
        val analysis = dao?.getLatestAnalysis()?.toDomain()
        val report = analysis?.let { dao.getReport(it.wakeDate)?.toDomain() } ?: dao?.getLatestReport()?.toDomain()

        if (analysis == null) {
            WidgetSnapshot(
                status = RecoveryStatus.YELLOW_MAINTAIN,
                headline = "点击同步佳明，获取今晚睡眠教练计划",
                caffeineCutoff = "14:00 前",
                bedtimeWindow = "22:45 - 23:15",
                wakeDate = "佳眠教练"
            )
        } else {
            WidgetSnapshot(
                status = analysis.recoveryStatus,
                headline = report?.headline ?: analysis.recoverySummary.take(24),
                caffeineCutoff = analysis.recommendedCaffeineCutoff,
                bedtimeWindow = analysis.recommendedBedtimeWindow,
                wakeDate = "${analysis.v2.readinessScore}分 · ${analysis.wakeDate.takeLast(5)}"
            )
        }
    }
}

@Composable
private fun SleepPulseWidgetContent(data: WidgetSnapshot) {
    val (bgColor, dotColor, badgeBg, textPrimary, textSecondary) = when (data.status) {
        RecoveryStatus.GREEN -> WidgetPalette(
            bg = Color(0xFFEAF2EC),
            dot = Color(0xFF4C8C64),
            badgeBg = Color(0xFFD6E8DB),
            primary = Color(0xFF233028),
            secondary = Color(0xFF4F6055)
        )
        RecoveryStatus.YELLOW_MAINTAIN -> WidgetPalette(
            bg = Color(0xFFF6F1E6),
            dot = Color(0xFFC58C38),
            badgeBg = Color(0xFFECE0CA),
            primary = Color(0xFF332B1F),
            secondary = Color(0xFF665A47)
        )
        RecoveryStatus.YELLOW_RECOVER -> WidgetPalette(
            bg = Color(0xFFF7ECE3),
            dot = Color(0xFFD07442),
            badgeBg = Color(0xFFEFD9C7),
            primary = Color(0xFF35241B),
            secondary = Color(0xFF6B5244)
        )
        RecoveryStatus.RED -> WidgetPalette(
            bg = Color(0xFFF6E7E6),
            dot = Color(0xFFC45550),
            badgeBg = Color(0xFFECD1CF),
            primary = Color(0xFF361F1E),
            secondary = Color(0xFF6C4A48)
        )
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(ColorProvider(bgColor))
            .clickable(actionStartActivity<MainActivity>())
            .padding(14.dp)
    ) {
        // Top status pill + date
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier
                    .cornerRadius(12.dp)
                    .background(ColorProvider(badgeBg))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(8.dp)
                        .cornerRadius(4.dp)
                        .background(ColorProvider(dotColor))
                ) {}
                Spacer(GlanceModifier.width(6.dp))
                Text(
                    text = data.status.displayZh,
                    style = TextStyle(
                        color = ColorProvider(textPrimary),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            Spacer(GlanceModifier.defaultWeight())
            Text(
                text = data.wakeDate,
                style = TextStyle(
                    color = ColorProvider(textSecondary),
                    fontSize = 11.sp
                )
            )
        }

        Spacer(GlanceModifier.height(8.dp))

        // One-line headline
        Text(
            text = data.headline,
            maxLines = 2,
            style = TextStyle(
                color = ColorProvider(textPrimary),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        )

        Spacer(GlanceModifier.defaultWeight())

        // Bottom metrics: tea/coffee cutoff + tonight target bedtime
        Column(modifier = GlanceModifier.fillMaxWidth()) {
            Text(
                text = "停茶/咖 · ${data.caffeineCutoff}",
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(textSecondary),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            Spacer(GlanceModifier.height(2.dp))
            Text(
                text = "今晚睡 · ${data.bedtimeWindow}",
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(textSecondary),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            )
        }
    }
}

private data class WidgetPalette(
    val bg: Color,
    val dot: Color,
    val badgeBg: Color,
    val primary: Color,
    val secondary: Color
)

class SleepPulseWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SleepPulseGlanceWidget()
}
