package com.sleeppulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sleeppulse.app.domain.model.AdvisorChatMessage
import com.sleeppulse.app.domain.model.AdvisorDailyReport
import com.sleeppulse.app.domain.model.ConfirmationOption
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.OsaRiskLevel
import com.sleeppulse.app.domain.model.RecoveryStatus
import com.sleeppulse.app.domain.model.SubjectiveCheckIn
import com.sleeppulse.app.domain.model.SymptomRadarLevel
import com.sleeppulse.app.engine.DeterministicAnalysisEngine
import com.sleeppulse.app.ui.components.GlossaryTopic
import com.sleeppulse.app.ui.components.HealthGlossaryDialog
import com.sleeppulse.app.ui.components.PastelCard
import com.sleeppulse.app.ui.components.ReadinessRingGauge
import com.sleeppulse.app.ui.components.RecoveryStatusPill
import com.sleeppulse.app.ui.components.RichMarkdownText
import com.sleeppulse.app.ui.components.recoveryCardColor
import com.sleeppulse.app.ui.theme.AppTheme
import com.sleeppulse.app.ui.viewmodel.SettingsFormState
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TodayAdvisorScreen(
    wakeDate: String,
    availableWakeDates: List<String>,
    healthRecord: DailyHealthRecord?,
    analysis: DailyAnalysisResult?,
    report: AdvisorDailyReport?,
    checkIn: SubjectiveCheckIn?,
    chatMessages: List<AdvisorChatMessage>,
    settings: SettingsFormState,
    isSyncingGarmin: Boolean,
    isGeneratingAdvisor: Boolean,
    onPullRefreshSync: () -> Unit,
    onStepWakeDate: (older: Boolean) -> Unit,
    onSelectSubjectiveScore: (Int) -> Unit,
    onGenerateAdvisorReport: () -> Unit,
    onAnswerConfirmation: (ConfirmationOption) -> Unit,
    onOpenChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onCycleTheme: () -> Unit,
    onExportClinicalOsa: () -> Unit,
    onGenerateDemoData: () -> Unit
) {
    val c = AppTheme.colors
    var glossaryTopic by remember { mutableStateOf<GlossaryTopic?>(null) }
    var showGlossary by remember { mutableStateOf(false) }

    val currentIdx = availableWakeDates.indexOf(wakeDate)
    val canStepOlder = availableWakeDates.isNotEmpty() && (currentIdx < 0 || currentIdx < availableWakeDates.lastIndex)
    val canStepNewer = availableWakeDates.isNotEmpty() && currentIdx > 0

    PullToRefreshBox(
        isRefreshing = isSyncingGarmin,
        onRefresh = onPullRefreshSync,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Clean Top App Bar with Date Switcher + Theme + Glossary + Settings
            item(key = "top_bar") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("佳眠 Sleepwell", style = MaterialTheme.typography.titleLarge, color = c.inkPrimary)
                            Text("下拉同步佳明 · 读懂你的睡眠与恢复", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onCycleTheme) {
                                Icon(Icons.Rounded.Brightness6, contentDescription = "切换昼夜主题", tint = c.inkSecondary)
                            }
                            IconButton(onClick = { glossaryTopic = null; showGlossary = true }) {
                                Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = "指标大白话", tint = c.inkSecondary)
                            }
                            IconButton(onClick = onOpenSettings) {
                                Icon(Icons.Rounded.Settings, contentDescription = "设置", tint = c.inkPrimary)
                            }
                        }
                    }

                    // Date selector & Demo-mode badge
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(c.surface)
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            IconButton(onClick = { onStepWakeDate(true) }, enabled = canStepOlder, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "前一天", tint = if (canStepOlder) c.inkPrimary else c.inkMuted.copy(alpha = 0.4f))
                            }
                            Text(wakeDate, style = MaterialTheme.typography.labelLarge, color = c.inkPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp))
                            IconButton(onClick = { onStepWakeDate(false) }, enabled = canStepNewer, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "后一天", tint = if (canStepNewer) c.inkPrimary else c.inkMuted.copy(alpha = 0.4f))
                            }
                        }

                        if (settings.demoModeEnabled || healthRecord?.sourceId == "developer_demo") {
                            Surface(
                                shape = CircleShape,
                                color = c.surfaceApricot,
                                modifier = Modifier.clickable { onOpenSettings() }
                            ) {
                                Text(
                                    text = "演示数据 · 同步佳明自动清除",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = c.accentApricot,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        } else {
                            Surface(
                                shape = CircleShape,
                                color = c.surfaceSage,
                                modifier = Modifier.clickable { onOpenSettings() }
                            ) {
                                Text(
                                    text = "AI · ${settings.aiProvider.shortZh}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = c.accentSageDark,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2. First-Run Onboarding Card (shown when no data yet)
            if (healthRecord == null || analysis == null) {
                item(key = "onboarding") {
                    PastelCard(containerColor = c.surfaceSage) {
                        Text("3 步开启你的佳明 AI 睡眠教练", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "① 点右上角「设置」填佳明个人 API Key（支持大陆/国际版）\n② 选你喜欢的 AI 引擎（Gemini 代理/直连、DeepSeek、通义千问、MiniMax、OpenAI）\n③ 回到本页下拉刷新即可同步！",
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.inkSecondary
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onOpenSettings,
                                colors = ButtonDefaults.buttonColors(containerColor = c.accentSage),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("去配置佳明与 AI") }
                            OutlinedButton(
                                onClick = onGenerateDemoData,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("先看 21 天演示", color = c.inkPrimary) }
                        }
                    }
                }
                return@LazyColumn
            }

            val v2 = analysis.v2

            // 3. Hero Readiness Ring + Status + Radar + HR Curve + OSA Pills
            item(key = "hero_card") {
                PastelCard(containerColor = recoveryCardColor(analysis.recoveryStatus)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ReadinessRingGauge(score = v2.readinessScore, status = analysis.recoveryStatus)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            RecoveryStatusPill(analysis.recoveryStatus)
                            Text(
                                text = report?.headline ?: analysis.recoveryStatus.actionTagZh,
                                style = MaterialTheme.typography.titleMedium,
                                color = c.inkPrimary
                            )
                            Text(
                                text = "睡眠 ${formatDuration(healthRecord.sleepDurationMin)} · 效率 ${analysis.sleepEfficiencyPercent ?: "--"}% · 睡眠分 ${healthRecord.sleepScore ?: "--"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.inkSecondary
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // Smart V2 Health Signals Badges (Radar, HR Curve, False High, OSA)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (v2.symptomRadarLevel != SymptomRadarLevel.NONE) {
                            SignalChip(
                                text = "雷达：${v2.symptomRadarLevel.displayZh}",
                                bg = if (v2.symptomRadarLevel == SymptomRadarLevel.MAJOR) c.surfaceRose else c.surfaceApricot,
                                fg = if (v2.symptomRadarLevel == SymptomRadarLevel.MAJOR) c.statusRed else c.accentApricot
                            ) { glossaryTopic = GlossaryTopic.SYMPTOM_RADAR; showGlossary = true }
                        }
                        SignalChip(
                            text = "心率：${v2.hrCurveShape.displayZh}",
                            bg = c.surfaceElevated.copy(alpha = 0.85f),
                            fg = c.inkPrimary
                        ) { glossaryTopic = GlossaryTopic.HR_CURVE_AND_FALSE_HIGH; showGlossary = true }

                        if (analysis.falseHighScore) {
                            SignalChip("假高分预警", c.surfaceApricot, c.accentApricot) {
                                glossaryTopic = GlossaryTopic.HR_CURVE_AND_FALSE_HIGH; showGlossary = true
                            }
                        }
                        if (v2.snoreScore > 0 || v2.osaRiskLevel != OsaRiskLevel.LOW) {
                            val badgeText = if (v2.snoreScore > 0) {
                                "鼾声分 ${v2.snoreScore} · 呼吸${v2.osaRiskLevel.displayZh}"
                            } else {
                                "血氧/呼吸 · ${v2.osaRiskLevel.displayZh}"
                            }
                            SignalChip(
                                text = badgeText,
                                bg = if (v2.osaRiskLevel == OsaRiskLevel.HIGH) c.surfaceRose else c.surfaceElevated.copy(alpha = 0.85f),
                                fg = if (v2.osaRiskLevel == OsaRiskLevel.HIGH) c.statusRed else c.inkPrimary
                            ) { glossaryTopic = GlossaryTopic.SNORE_AND_OSA; showGlossary = true }
                        }
                    }

                    if (v2.symptomRadarLevel != SymptomRadarLevel.NONE && v2.symptomRadarReasons.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(c.surfaceElevated.copy(alpha = 0.75f))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.WarningAmber, null, tint = c.accentApricot, modifier = Modifier.size(18.dp))
                            Text(
                                text = "身体异常雷达：${v2.symptomRadarReasons.joinToString("；")}，建议今天降强度早点休息。",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.inkPrimary
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // Key 4-Metric Mini Grid
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniMetricBox("HRV 弹性", healthRecord.hrvOvernightAvgMs?.let { "${it.roundToInt()} ms" } ?: "--", v2.hrvTrendZh?.take(8) ?: "", Modifier.weight(1f))
                        MiniMetricBox("静息心率", healthRecord.restingHeartRateBpm?.let { "$it bpm" } ?: "--", v2.hrDipPercent?.let { "降幅 ${it.roundToInt()}%" } ?: "", Modifier.weight(1f))
                        MiniMetricBox("睡眠债", analysis.sleepDebt7dMin?.let { if (it > 0) "${String.format("%.1f", it / 60.0)}h" else "无欠账" } ?: "--", v2.sleepRegularityIndex?.let { "规律 $it" } ?: "", Modifier.weight(1f))
                    }
                }
            }

            // 4. Circadian Daily Schedule Strip (Caffeine / Dip / Bedtime / Strain)
            item(key = "circadian_strip") {
                PastelCard(containerColor = c.surfaceElevated) {
                    Text("今日节律时间表", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScheduleTile("停茶/咖啡", analysis.recommendedCaffeineCutoff, c.surfaceSand, Modifier.weight(1f))
                        ScheduleTile("午后低谷", v2.afternoonDipLabel ?: "14:00 - 15:00", c.surfaceLavender, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScheduleTile("今晚黄金入睡窗", analysis.recommendedBedtimeWindow, c.surfaceSage, Modifier.weight(1f))
                        ScheduleTile("今日运动负荷", compactStrainLabel(analysis.recoveryStatus), c.surface, Modifier.weight(1f))
                    }
                }
            }

            // 5. Core Attribution & 3 Action Prescriptions
            item(key = "coach_prescription") {
                PastelCard(containerColor = c.surface) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("今日归因与 3 步行动处方", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                            Text(
                                text = report?.let {
                                    if (it.modelUsed == "local-deterministic-fallback") "本地规则引擎（点右侧生成 AI 深度分析）"
                                    else "由 ${settings.aiProvider.shortZh}（${it.modelUsed}）生成"
                                } ?: "基于佳明基线实时计算",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.inkMuted
                            )
                        }
                        Button(
                            onClick = onGenerateAdvisorReport,
                            enabled = !isGeneratingAdvisor,
                            colors = ButtonDefaults.buttonColors(containerColor = c.accentSage),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            if (isGeneratingAdvisor) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.surfaceElevated)
                            } else {
                                Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (report == null) "生成 AI 诊断" else "重新诊断", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    RichMarkdownText(
                        markdown = report?.rootCauseAnalysis ?: analysis.recoverySummary,
                        textColor = c.inkPrimary
                    )

                    Spacer(Modifier.height(12.dp))
                    val prescriptions = report?.actionPrescriptions?.takeIf { it.isNotEmpty() }
                        ?: DeterministicAnalysisEngine.buildCoachPrescriptions(analysis, settings.calibration)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        prescriptions.forEach { rx ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = c.surfaceElevated,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(rx.title, style = MaterialTheme.typography.labelLarge, color = c.accentSageDark, fontWeight = FontWeight.SemiBold)
                                    Text(rx.action, style = MaterialTheme.typography.bodyMedium, color = c.inkPrimary, fontWeight = FontWeight.Medium)
                                    Text(rx.rationale, style = MaterialTheme.typography.bodySmall, color = c.inkSecondary)
                                }
                            }
                        }
                    }

                    // Medical safety notice + 1-tap clinical OSA export when needed
                    val safetyText = report?.medicalSafetyNotice ?: v2.osaRiskSummaryZh.takeIf { v2.osaRiskLevel != OsaRiskLevel.LOW }
                    if (!safetyText.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Surface(shape = RoundedCornerShape(14.dp), color = c.surfaceRose, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Rounded.MedicalServices, null, tint = c.statusRed, modifier = Modifier.size(18.dp))
                                    Text("呼吸健康筛查提示（非医疗诊断）", style = MaterialTheme.typography.labelLarge, color = c.statusRed, fontWeight = FontWeight.SemiBold)
                                }
                                Text(safetyText, style = MaterialTheme.typography.bodySmall, color = c.inkPrimary)
                                OutlinedButton(onClick = onExportClinicalOsa, shape = RoundedCornerShape(12.dp)) {
                                    Text("导出近 14 天睡眠科就诊参考摘要 (.md)", color = c.statusRed, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            // 6. Single Confirmation Question (only when unanswered)
            val confirmQ = report?.singleConfirmationQuestion
            if (confirmQ != null && report.answeredOptionLabel == null) {
                item(key = "confirm_q") {
                    PastelCard(containerColor = c.surfaceLavender) {
                        Text("帮你确认一个原因（点一下即记录）", style = MaterialTheme.typography.labelLarge, color = c.accentLavender)
                        Spacer(Modifier.height(4.dp))
                        Text(confirmQ.question, style = MaterialTheme.typography.bodyMedium, color = c.inkPrimary)
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            confirmQ.options.forEach { opt ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = c.surfaceElevated,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onAnswerConfirmation(opt) }
                                ) {
                                    Box(Modifier.padding(vertical = 10.dp, horizontal = 6.dp), contentAlignment = Alignment.Center) {
                                        Text(opt.label, style = MaterialTheme.typography.labelMedium, color = c.inkPrimary, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 7. 1-Second Subjective Check-in
            item(key = "subjective_checkin") {
                PastelCard(containerColor = c.surfaceElevated) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("今天醒来真实体感如何？", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                        checkIn?.let {
                            Text(SubjectiveCheckIn.labelForScore(it.score), style = MaterialTheme.typography.labelMedium, color = c.accentSageDark)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    val labels = listOf("疲惫", "偏困", "一般", "不错", "满血")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..5).forEach { score ->
                            val selected = checkIn?.score == score
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) c.accentSage else c.surface,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onSelectSubjectiveScore(score) }
                            ) {
                                Column(
                                    Modifier.padding(vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text("$score", style = MaterialTheme.typography.labelLarge, color = if (selected) c.surfaceElevated else c.inkPrimary, fontWeight = FontWeight.Bold)
                                    Text(labels[score - 1], style = MaterialTheme.typography.labelMedium, color = if (selected) c.surfaceElevated else c.inkSecondary)
                                }
                            }
                        }
                    }
                }
            }

            // 8. Coach Follow-Up Entry Card -> Opens IME-safe Full-Screen Overlay!
            item(key = "chat_entry") {
                PastelCard(
                    containerColor = c.surfaceSage,
                    modifier = Modifier.clickable { onOpenChat() }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                            Box(
                                Modifier.size(40.dp).clip(CircleShape).background(c.accentSage.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Chat, null, tint = c.accentSageDark)
                            }
                            Column {
                                Text("向睡眠教练追问", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                                Text(
                                    text = chatMessages.lastOrNull()?.content?.take(36)?.let { "最近：$it…" }
                                        ?: "已接入你的近 30 天睡眠基线与运动记录，点此全屏实时对话",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.inkSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.accentSageDark)
                    }
                }
            }

            // Yesterday Load Compact Footnote (explicitly distinguishes steps vs formal workouts!)
            analysis.daytimeLoad?.let { load ->
                item(key = "daytime_load") {
                    PastelCard(containerColor = c.surfaceElevated) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("昨日白天消耗（${load.sourceDate}）", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                            Text("${load.daytimeStrainScore} / 100", style = MaterialTheme.typography.titleSmall, color = c.accentSageDark, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(load.summaryZh, style = MaterialTheme.typography.bodySmall, color = c.inkSecondary)
                    }
                }
            }

            item { Spacer(Modifier.height(8.dp)) }
        }
    }

    if (showGlossary) {
        HealthGlossaryDialog(initialTopic = glossaryTopic, onDismiss = { showGlossary = false })
    }
}

@Composable
private fun SignalChip(text: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Surface(shape = CircleShape, color = bg, modifier = Modifier.clickable(onClick = onClick)) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
    }
}

@Composable
private fun MiniMetricBox(label: String, value: String, sub: String, modifier: Modifier = Modifier) {
    val c = AppTheme.colors
    Surface(shape = RoundedCornerShape(14.dp), color = c.surfaceElevated.copy(alpha = 0.8f), modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = c.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.titleSmall, color = c.inkPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = c.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ScheduleTile(title: String, value: String, bg: Color, modifier: Modifier = Modifier) {
    val c = AppTheme.colors
    Surface(shape = RoundedCornerShape(14.dp), color = bg, modifier = modifier) {
        Column(Modifier.padding(11.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = c.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.titleSmall, color = c.inkPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun compactStrainLabel(status: RecoveryStatus): String = when (status) {
    RecoveryStatus.GREEN -> "55–80 分 · 正常训练"
    RecoveryStatus.YELLOW_MAINTAIN -> "35–55 分 · 适中训练"
    RecoveryStatus.YELLOW_RECOVER -> "15–35 分 · 轻度恢复"
    RecoveryStatus.RED -> "<20 分 · 休整为主"
}

private fun formatDuration(min: Int?): String {
    if (min == null || min <= 0) return "--"
    return "${min / 60}h${min % 60}m"
}
