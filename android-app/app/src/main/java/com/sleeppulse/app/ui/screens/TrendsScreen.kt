package com.sleeppulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.DailyHealthSummary
import com.sleeppulse.app.domain.model.PersonalTagImpact
import com.sleeppulse.app.domain.model.WeeklyHealthReport
import com.sleeppulse.app.ui.components.BaselineTrendLineChart
import com.sleeppulse.app.ui.components.ChartDataPoint
import com.sleeppulse.app.ui.components.First3hBodyBatteryChart
import com.sleeppulse.app.ui.components.PastelCard
import com.sleeppulse.app.ui.components.RichMarkdownText
import com.sleeppulse.app.ui.components.SleepStagesStackedBarChart
import com.sleeppulse.app.ui.theme.AppTheme

@Composable
fun TrendsScreen(
    activeHealthRecord: DailyHealthRecord?,
    recentSummaries: List<DailyHealthSummary>,
    latestAnalysis: DailyAnalysisResult?,
    latestWeeklyReport: WeeklyHealthReport?,
    personalTagImpacts: List<PersonalTagImpact>,
    calibration: com.sleeppulse.app.domain.model.PersonalCalibrationProfile,
    isGeneratingWeekly: Boolean,
    isCalibratingLocal: Boolean,
    onGenerateWeeklyReport: () -> Unit,
    onCalibrateLocalWithAi: () -> Unit,
    onResetCalibration: () -> Unit
) {
    val c = AppTheme.colors
    val chronological = remember(recentSummaries) { recentSummaries.sortedBy { it.wakeDate }.takeLast(21) }

    val hrvPoints = remember(chronological) {
        chronological.mapNotNull { r -> r.hrvOvernightAvgMs?.let { ChartDataPoint(r.wakeDate.takeLast(5), it) } }
    }
    val rhrPoints = remember(chronological) {
        chronological.mapNotNull { r -> r.restingHeartRateBpm?.let { ChartDataPoint(r.wakeDate.takeLast(5), it.toDouble()) } }
    }
    val stressPoints = remember(chronological) {
        chronological.mapNotNull { r -> r.overnightAvgStress?.let { ChartDataPoint(r.wakeDate.takeLast(5), it) } }
    }
    val sleepHrPoints = remember(chronological) {
        chronological.mapNotNull { r -> r.sleepDurationMin?.let { ChartDataPoint(r.wakeDate.takeLast(5), it / 60.0) } }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "header") {
            Column {
                Text("长期趋势与每周复盘", style = MaterialTheme.typography.titleLarge, color = c.inkPrimary)
                Text("基于你个人 21–30 天正常基线 · 手指滑动曲线可查任意一天", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        }

        // 1. Weekly AI Sleep Training Review Digest
        item(key = "weekly_digest") {
            PastelCard(containerColor = c.surfaceSage) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("每周 AI 睡眠训练复盘", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                        Text(
                            text = latestWeeklyReport?.let { "截至 ${it.weekEndDate} · ${it.modelUsed}" } ?: "总结近 7–30 天恢复亮点、拖累原因与下周微目标",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.inkSecondary
                        )
                    }
                    Button(
                        onClick = onGenerateWeeklyReport,
                        enabled = !isGeneratingWeekly,
                        colors = ButtonDefaults.buttonColors(containerColor = c.accentSage),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        if (isGeneratingWeekly) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.surfaceElevated)
                        } else {
                            Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (latestWeeklyReport == null) "生成周报" else "刷新", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }

                if (latestWeeklyReport != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(latestWeeklyReport.title, style = MaterialTheme.typography.titleSmall, color = c.accentSageDark, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    RichMarkdownText(markdown = latestWeeklyReport.summaryMarkdown, textColor = c.inkPrimary)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.surfaceElevated.copy(alpha = 0.85f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Flag, null, tint = c.accentSageDark, modifier = Modifier.size(18.dp))
                        Text("下周目标：${latestWeeklyReport.nextWeekGoal}", style = MaterialTheme.typography.bodySmall, color = c.inkPrimary, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // 1b. AI-to-Local Closed-Loop Calibration Card (AI reflects on subjective + objective data to refine offline math!)
        item(key = "ai_local_calibration") {
            PastelCard(containerColor = c.surfaceLavender) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("AI 反哺校准 · 本地引擎自进化", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                        Text(
                            text = if (calibration.isCustomized) "已于 ${calibration.calibratedAtDate} 由 ${calibration.calibratedByModel ?: "AI"} 校准（近 ${calibration.sampleDaysUsed} 天数据）"
                            else "让 AI 对比你的客观数据与晨起体感，自动微调离线引擎阈值（全范围安全锁死）",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.inkSecondary
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val adjLabel = when {
                        calibration.sleepNeedAdjustMin > 0 -> "+${calibration.sleepNeedAdjustMin}分"
                        calibration.sleepNeedAdjustMin < 0 -> "${calibration.sleepNeedAdjustMin}分"
                        else -> "标准"
                    }
                    StatBadge("需睡修正", adjLabel, Modifier.weight(1f))
                    StatBadge("停茶提前", "${calibration.caffeineLeadHours}h", Modifier.weight(1f))
                    StatBadge("假高分线", "${calibration.bbSlopeFalseHighThreshold}/h", Modifier.weight(1f))
                    StatBadge("晚练截止", "${calibration.lateWorkoutCutoffHours}h", Modifier.weight(1f))
                }

                if (calibration.rationaleZh.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(calibration.rationaleZh, style = MaterialTheme.typography.bodySmall, color = c.inkPrimary)
                }
                if (calibration.personalSensitivities.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("已识别个人体质特征：${calibration.personalSensitivities.joinToString(" · ")}", style = MaterialTheme.typography.labelMedium, color = c.accentLavender)
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onCalibrateLocalWithAi,
                        enabled = !isCalibratingLocal,
                        colors = ButtonDefaults.buttonColors(containerColor = c.accentLavender),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1.3f)
                    ) {
                        if (isCalibratingLocal) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.surfaceElevated)
                        } else {
                            Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (calibration.isCustomized) "重新 AI 校准本地算法" else "用 AI 校准本地算法", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (calibration.isCustomized) {
                        androidx.compose.material3.OutlinedButton(
                            onClick = onResetCalibration,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(0.8f)
                        ) {
                            Text("恢复默认", color = c.inkPrimary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // 2. Circadian Regularity (SRI), Chronotype & Exponential Sleep Debt
        latestAnalysis?.let { an ->
            item(key = "sri_summary") {
                PastelCard(containerColor = c.surfaceElevated) {
                    Text("作息规律度与生物钟画像", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatBadge("规律度 SRI", an.v2.sleepRegularityIndex?.let { "$it / 100" } ?: "--", Modifier.weight(1f))
                        StatBadge("个人睡眠需求", String.format("%.1f h", an.personalSleepNeedMin / 60.0), Modifier.weight(1f))
                        StatBadge("社交时差", an.socialJetlagMin?.let { "${it} 分" } ?: "--", Modifier.weight(1f))
                    }
                    an.v2.chronotypeZh?.let { chrono ->
                        Spacer(Modifier.height(8.dp))
                        Text("生物钟时型：$chrono · 褪黑素黄金窗：${an.v2.melatoninWindowLabel ?: an.recommendedBedtimeWindow}", style = MaterialTheme.typography.bodySmall, color = c.inkSecondary)
                    }
                }
            }
        }

        // 3. Touch-Scrubbable 21-Day Baseline Charts
        item(key = "hrv_chart") {
            BaselineTrendLineChart("夜间 HRV 抗压弹性（近21天）", "ms", hrvPoints, latestAnalysis?.hrvBaseline, c.accentSageDark, c.accentSage)
        }
        item(key = "rhr_chart") {
            BaselineTrendLineChart("静息心率 RHR（近21天）", "bpm", rhrPoints, latestAnalysis?.rhrBaseline, c.accentApricot, c.accentApricot)
        }
        item(key = "sleep_chart") {
            BaselineTrendLineChart("夜间睡眠时长（近21天）", "h", sleepHrPoints, null, c.accentLavender, c.accentLavender)
        }
        item(key = "stress_chart") {
            BaselineTrendLineChart("夜间平均压力（近21天）", "分", stressPoints, latestAnalysis?.stressBaseline, c.accentAmber, c.accentAmber)
        }

        // 4. 14-Day Sleep Stages Stacked Bar Chart (lightweight summaries)
        item(key = "stages_bar") {
            SleepStagesStackedBarChart(summaries = recentSummaries, latestAnalysis = latestAnalysis)
        }

        // 5. First-3h Body Battery Charging Curve
        item(key = "bb_curve") {
            First3hBodyBatteryChart(record = activeHealthRecord, analysis = latestAnalysis)
        }

        // 6. Personal Tag Causal Impacts
        item(key = "tag_impacts") {
            PastelCard(containerColor = c.surfaceElevated) {
                Text("你的个人生活习惯影响榜", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                Spacer(Modifier.height(4.dp))
                Text("严格用当天白天的标签匹配次日清晨醒来数据（修正跨日错位）", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                Spacer(Modifier.height(10.dp))
                if (personalTagImpacts.isEmpty()) {
                    Text("在「夜间与标签」里坚持记录喝茶、宵夜、喝酒或运动，累积 2 次以上即自动量化它对你 HRV 和深睡的真实影响。", style = MaterialTheme.typography.bodySmall, color = c.inkSecondary)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        personalTagImpacts.forEach { imp ->
                            Surface(shape = RoundedCornerShape(14.dp), color = c.surface, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("${imp.tagType.defaultLabelZh}（${imp.sampleCount}次）", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                                        Text(imp.confidenceZh, style = MaterialTheme.typography.labelMedium, color = c.accentSageDark)
                                    }
                                    Text(imp.summaryZh, style = MaterialTheme.typography.bodySmall, color = c.inkSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun StatBadge(label: String, value: String, modifier: Modifier = Modifier) {
    val c = AppTheme.colors
    Surface(shape = RoundedCornerShape(12.dp), color = c.surface, modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = c.inkMuted)
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.titleSmall, color = c.inkPrimary, fontWeight = FontWeight.SemiBold)
        }
    }
}
