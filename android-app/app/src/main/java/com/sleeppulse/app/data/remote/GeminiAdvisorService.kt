package com.sleeppulse.app.data.remote

import com.sleeppulse.app.domain.model.ActionPrescription
import com.sleeppulse.app.domain.model.ActivityRecord
import com.sleeppulse.app.domain.model.AdvisorChatMessage
import com.sleeppulse.app.domain.model.AdvisorDailyReport
import com.sleeppulse.app.domain.model.AudioClassificationItem
import com.sleeppulse.app.domain.model.ConfirmationOption
import com.sleeppulse.app.domain.model.ConfirmationQuestion
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.DailyHealthSummary
import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.OsaRiskLevel
import com.sleeppulse.app.domain.model.PersonalCalibrationProfile
import com.sleeppulse.app.domain.model.RecoveryStatus
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SoundType
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.SubjectiveCheckIn
import com.sleeppulse.app.domain.model.SymptomRadarLevel
import com.sleeppulse.app.domain.model.WatchContext
import com.sleeppulse.app.domain.model.WeeklyHealthReport
import com.sleeppulse.app.engine.DeterministicAnalysisEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * V2.0 High-value AI reasoning & multimodal sleep coach layer powered by Gemini 3.5 / 3.6 / 3.8.
 *
 * Key upgrades:
 * - Priority clip triage (apnea-suspect -> arousal -> REM -> uncertain speaker) on Dispatchers.IO.
 * - Full V2 physiological evidence (Readiness 0-100, HR curve shape, Symptom Radar, ODI3, SRI, OSA risk).
 * - Strict date grounding (explicit today / yesterday dates + dated activities list so AI NEVER confuses dates).
 * - Fixes causal micro-tag correlation (tag on D maps to sleep waking on D+1, never D!).
 * - Real-time SSE streaming follow-up chat + AI Weekly Health Digest + Clinical Sleep-Clinic Summary export.
 */
class GeminiAdvisorService(
    private val proxyClient: GeminiProxyClient,
    private val zoneId: ZoneId = ZoneId.systemDefault()
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm").withZone(zoneId)

    // ==================== 1. Smart Priority Multimodal Audio Classification ====================

    suspend fun classifyNightClips(
        model: String,
        targetClips: List<SnoreClip>,
        selfReferenceClips: List<SnoreClip>,
        partnerReferenceClips: List<SnoreClip>,
        maxBatchSize: Int = 8
    ): Result<List<AudioClassificationItem>> = withContext(Dispatchers.IO) {
        if (!proxyClient.supportsMultimodalAudio()) {
            val name = proxyClient.activeProvider().shortZh
            return@withContext Result.failure(
                IllegalStateException("当前 AI 后端（$name）仅支持文本推理。本地 YAMNet 神经网络已离线完成鼾声初筛；如需云端再听原声复核，请在「设置」切回 Gemini 代理或 Gemini 直连。")
            )
        }

        val eligibleTargets = targetClips
            .filter { File(it.filePath).let { f -> f.exists() && f.length() > 0 } }
            .sortedByDescending { clipPriorityScore(it) }
            .take(maxBatchSize)

        if (eligibleTargets.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("没有可供多模态分析的本地音频切片文件。"))
        }

        val selfRefs = selfReferenceClips.filter { File(it.filePath).let { f -> f.exists() && f.length() > 0 } }.take(2)
        val partnerRefs = partnerReferenceClips.filter { File(it.filePath).let { f -> f.exists() && f.length() > 0 } }.take(2)

        val mediaParts = mutableListOf<GeminiInlineMedia>()
        val manifest = mutableListOf<String>()
        var idx = 1

        if (selfRefs.isNotEmpty()) {
            manifest.add("## 本人声纹参考（SELF）")
            selfRefs.forEach { ref ->
                mediaParts.add(GeminiInlineMedia("audio/mp4", File(ref.filePath).readBytes()))
                manifest.add("- 音频 #${idx++}：【本人 SELF】参考样本，峰值 ${ref.peakDb.roundToInt()} dBFS。")
            }
        }
        if (partnerRefs.isNotEmpty()) {
            manifest.add("## 伴侣声纹参考（PARTNER）")
            partnerRefs.forEach { ref ->
                mediaParts.add(GeminiInlineMedia("audio/mp4", File(ref.filePath).readBytes()))
                manifest.add("- 音频 #${idx++}：【伴侣 PARTNER】参考样本，峰值 ${ref.peakDb.roundToInt()} dBFS。")
            }
        }

        manifest.add("## 待分类夜间切片（已由本地 YAMNet/DSP 预筛，请精判说话人与呼吸风险）")
        eligibleTargets.forEach { c ->
            mediaParts.add(GeminiInlineMedia("audio/mp4", File(c.filePath).readBytes()))
            val localHint = buildString {
                c.localSoundType?.let { append("本地预判=${it.name}(${((c.localConfidence ?: 0f) * 100).roundToInt()}%)") }
                c.apneaPauseSec?.let { append(" | 检出疑似静默停顿=${it}秒") }
            }
            manifest.add(
                "- 音频 #${idx++} => clip_id=\"${c.id}\" | 时间=${timeFmt.format(Instant.ofEpochMilli(c.startEpochMs))} | " +
                    "时长=${c.durationSec}s | 峰值=${c.peakDb.roundToInt()}dBFS | 手表=${c.watchContext.name} | $localHint"
            )
        }

        val prompt = """
            请对照参考样本声纹（音色、基频、近场感）与手表上下文，逐条输出严格 JSON 分类。
            注意：
            - SLEEP_AROUSAL_TRANSITION 表示声音触发了从睡眠到清醒的惊醒，重点核查是否为呼吸停顿后急促吸气（APNEA_PAUSE_GASP）。
            - AWAKE_LIKELY_OTHER 表示用户在持续清醒状态，除非声纹高度匹配本人且呈呼吸声，否则优先标 PARTNER 或 ENVIRONMENT。

            ${manifest.joinToString("\n")}
        """.trimIndent()

        proxyClient.generateContent(
            model = model,
            systemPrompt = AUDIO_SYSTEM_PROMPT,
            turns = listOf(GeminiTurn("user", prompt, mediaParts)),
            responseMimeType = "application/json",
            responseSchema = AUDIO_SCHEMA,
            thinkingLevel = "minimal"
        ).mapCatching { parseAudioClassificationResponse(it, eligibleTargets.map { c -> c.id }.toSet()) }
    }

    private fun clipPriorityScore(c: SnoreClip): Double {
        var score = c.peakDb.toDouble() + 60.0
        if (c.apneaPauseSec != null && c.apneaPauseSec >= 10) score += 200.0
        if (c.localSoundType == SoundType.APNEA_PAUSE_GASP) score += 160.0
        if (c.watchContext == WatchContext.SLEEP_AROUSAL_TRANSITION) score += 120.0
        if (c.watchContext == WatchContext.SLEEP_LATE_REM) score += 50.0
        if (c.userSpeakerLabel == null && c.aiSpeakerLabel == null) score += 25.0
        return score
    }

    internal fun parseAudioClassificationResponse(rawText: String, expectedIds: Set<String>): List<AudioClassificationItem> {
        val cleaned = stripCodeFences(rawText)
        val parsed = runCatching { json.decodeFromString<AudioClassificationWrapper>(cleaned).results }
            .getOrElse { json.decodeFromString<List<AudioClassificationItem>>(cleaned) }
        return parsed.filter { it.clipId in expectedIds }
            .map { it.copy(severity = it.severity.coerceIn(1, 5), confidence = it.confidence.coerceIn(0f, 1f)) }
    }

    // ==================== 2. Morning Attribution Advisor & Prescriptions ====================

    suspend fun generateDailyReport(
        model: String,
        todayRecord: DailyHealthRecord,
        analysis: DailyAnalysisResult,
        recent7Days: List<DailyHealthRecord>,
        previousDayActivities: List<ActivityRecord>,
        recent48hTags: List<MicroTag>,
        subjectiveCheckIn: SubjectiveCheckIn?
    ): Result<AdvisorDailyReport> {
        val evidenceJson = buildCompactEvidenceBundle(
            todayRecord, analysis, recent7Days, previousDayActivities, recent48hTags, subjectiveCheckIn
        )
        val prompt = """
            以下是本地确定性分析引擎算出的今日全维度生理+音频+运动+微标签证据包（JSON）。
            请严格核对其中每条运动与标签的精确日期（仅当 previous_day_activities 非空时才可提及运动，空数组即昨天没有正式运动！），输出指定 JSON 结构：

            $evidenceJson
        """.trimIndent()

        return proxyClient.generateContent(
            model = model,
            systemPrompt = MORNING_SYSTEM_PROMPT,
            turns = listOf(GeminiTurn("user", prompt)),
            responseMimeType = "application/json",
            responseSchema = REPORT_SCHEMA,
            thinkingLevel = "low"
        ).mapCatching {
            val actualModel = proxyClient.lastResolvedModelLabel ?: model
            parseAdvisorReportResponse(it, todayRecord.wakeDate, actualModel, evidenceJson, analysis)
        }
    }

    internal fun parseAdvisorReportResponse(
        rawText: String,
        wakeDate: String,
        modelUsed: String,
        evidenceBundleJson: String,
        analysis: DailyAnalysisResult
    ): AdvisorDailyReport {
        val dto = json.decodeFromString<AdvisorReportWireDto>(stripCodeFences(rawText))
        val prescriptions = dto.actionPrescriptions.take(3)
            .ifEmpty { DeterministicAnalysisEngine.buildCoachPrescriptions(analysis) }
        val confirmation = dto.singleConfirmationQuestion?.takeIf { it.question.isNotBlank() && it.options.size >= 2 }
            ?.let { q ->
                ConfirmationQuestion(
                    q.question.trim(),
                    q.options.take(3).map { ConfirmationOption(it.label.trim(), it.mappedTagType.ifBlank { "CUSTOM" }) }
                )
            }
        val safetyNotice = dto.medicalSafetyNotice?.takeIf { it.isNotBlank() } ?: run {
            if (analysis.v2.osaRiskLevel == OsaRiskLevel.HIGH ||
                analysis.audioCoupling.apneaEventCount >= 2 ||
                analysis.audioCoupling.highRiskResonanceEvents.isNotEmpty()
            ) {
                "提示：监测到疑似睡眠呼吸暂停/停顿或重度打鼾伴心率反跳/血氧下降。本工具不做医疗诊断，若反复出现建议前往医院呼吸睡眠科进行多导睡眠监测（PSG）排查。"
            } else null
        }

        return AdvisorDailyReport(
            wakeDate = wakeDate,
            headline = dto.headline.trim().take(28).ifBlank { analysis.recoveryStatus.actionTagZh },
            rootCauseAnalysis = dto.rootCauseAnalysis.trim().ifBlank { analysis.recoverySummary },
            actionPrescriptions = prescriptions,
            singleConfirmationQuestion = confirmation,
            medicalSafetyNotice = safetyNotice,
            modelUsed = modelUsed,
            evidenceBundleJson = evidenceBundleJson,
            createdAtEpochMs = System.currentTimeMillis()
        )
    }

    fun buildOfflineFallbackReport(
        todayRecord: DailyHealthRecord,
        analysis: DailyAnalysisResult,
        recent48hTags: List<MicroTag>
    ): AdvisorDailyReport {
        val confirmQ = if (recent48hTags.isEmpty() && (analysis.falseHighScore || analysis.audioCoupling.first2hHeavyCount > 0)) {
            ConfirmationQuestion(
                "昨晚前半夜回血偏慢或鼾声偏重，是否晚餐吃晚/吃撑，或饮了酒？",
                listOf(
                    ConfirmationOption("吃晚/吃撑了", "LATE_HEAVY_MEAL"),
                    ConfirmationOption("喝了酒", "ALCOHOL"),
                    ConfirmationOption("都没有，纯累", "MENTAL_OVERLOAD")
                )
            )
        } else null

        val safetyNotice = if (analysis.v2.osaRiskLevel == OsaRiskLevel.HIGH ||
            analysis.audioCoupling.apneaEventCount >= 2 ||
            analysis.audioCoupling.highRiskResonanceEvents.isNotEmpty()
        ) {
            "提示：监测到重度打鼾/疑似呼吸停顿叠加心率反跳或血氧下降。若反复出现，建议就医排查睡眠呼吸暂停。"
        } else null

        val headline = when {
            analysis.v2.symptomRadarLevel == SymptomRadarLevel.MAJOR -> "身体雷达预警，今天务必休息警惕受凉"
            analysis.multiSignalWarning -> "连续两晚身体偏累，今天先放慢节奏"
            analysis.falseHighScore -> "昨晚前半夜没怎么回血，今天别硬扛"
            analysis.subjectiveObjectiveDivergence -> "手表分高但人觉得累，今天听身体的"
            analysis.daytimeLoad?.hasLateHighIntensityWorkout == true -> "昨晚运动太晚影响回血，今晚早点歇"
            analysis.audioCoupling.lateRemHeavyCount >= 2 -> "后半夜鼾声偏重，今晚调枕头改侧睡"
            analysis.recoveryStatus == RecoveryStatus.GREEN -> "恢复指数 ${analysis.v2.readinessScore} 分，今天精力充沛"
            else -> analysis.recoveryStatus.actionTagZh
        }

        return AdvisorDailyReport(
            wakeDate = todayRecord.wakeDate,
            headline = headline,
            rootCauseAnalysis = "${analysis.recoverySummary}（本地引擎白话参考；配好云端代理后点右上角生成深度 AI 诊断。）",
            actionPrescriptions = DeterministicAnalysisEngine.buildCoachPrescriptions(analysis),
            singleConfirmationQuestion = confirmQ,
            medicalSafetyNotice = safetyNotice,
            modelUsed = "local-deterministic-fallback",
            createdAtEpochMs = System.currentTimeMillis()
        )
    }

    // ==================== 3. Streaming Follow-Up Coach Chat (Date-Grounded) ====================

    fun streamFollowUp(
        model: String,
        wakeDate: String,
        question: String,
        historyMessages: List<AdvisorChatMessage>,
        last30DaysSummaries: List<DailyHealthSummary>,
        last30DaysAnalyses: List<DailyAnalysisResult>,
        recent7dActivities: List<ActivityRecord>,
        last30DaysTags: List<MicroTag>,
        latestReport: AdvisorDailyReport?
    ): Flow<String> {
        val ctx = build30DayStatisticalContext(
            wakeDate, last30DaysSummaries, last30DaysAnalyses, recent7dActivities, last30DaysTags, latestReport
        )
        val today = LocalDate.now(zoneId)
        val systemPrompt = """
            你是「佳眠 Sleepwell · 佳明睡眠教练」。请像靠谱懂睡眠的私人教练，用温暖直接的大白话回答。
            必须严格遵守：
            1. 严格以现实日期为准：今天是 $today，昨天是 ${today.minusDays(1)}，当前查看的醒来日期是 $wakeDate。绝对不要混淆「昨天」和「前天」，也绝不要编造下方运动列表里不存在的跑步或锻炼！
            2. 严禁堆砌晦涩术语（如交感神经、腺苷、四分位距）；如提到 HRV、睡眠债、SRI，顺口 5–10 字解释清楚。
            3. 用标准 Markdown（**加粗** 关键时间与动作，`- ` 分点），严禁在句子中间乱换行，控制在 180–320 字，先给结论再给今晚可执行动作。
            4. 不做医疗诊断；若反复出现呼吸停顿或高 OSA 风险，温和明确地建议去医院睡眠科做 PSG 排查。

            【近 30 天真实佳明手表、运动、打鼾与微标签数据摘要】
            $ctx
        """.trimIndent()

        val turns = buildList {
            historyMessages.takeLast(8).forEach { msg ->
                add(GeminiTurn(if (msg.role == "USER") "user" else "model", msg.content))
            }
            add(GeminiTurn("user", question.trim()))
        }
        return proxyClient.streamGenerateContent(model, systemPrompt, turns, thinkingLevel = "low")
    }

    // ==================== 4. Weekly AI Health Digest & CBT-I Goal ====================

    suspend fun generateWeeklyReport(
        model: String,
        weekEndDate: String,
        last30DaysSummaries: List<DailyHealthSummary>,
        last30DaysAnalyses: List<DailyAnalysisResult>,
        recent7dActivities: List<ActivityRecord>,
        last30DaysTags: List<MicroTag>
    ): Result<WeeklyHealthReport> {
        val ctx = build30DayStatisticalContext(
            weekEndDate, last30DaysSummaries, last30DaysAnalyses, recent7dActivities, last30DaysTags, null
        )
        val prompt = """
            请根据下方用户近 7–30 天真实佳明睡眠、心肺恢复、打鼾与习惯数据，生成一份【本周睡眠训练复盘周报】JSON：
            - title：18字内精炼标题（如“本周作息更稳，但后半夜打鼾拖慢恢复”）
            - summary_markdown：220–380 字标准 Markdown，分 3 段（①本周最大亮点；②拖累恢复的头号原因；③下周具体怎么练），全大白话、无句中乱换行。
            - next_week_goal：1 条最容易坚持且可量化的下周睡眠训练微目标（35 字以内）。

            $ctx
        """.trimIndent()

        return proxyClient.generateContent(
            model = model,
            systemPrompt = "你是「佳眠 Sleepwell · 佳明睡眠教练」，擅长基于 CBT-I 与客观穿戴数据给普通人制定极易落地的每周睡眠训练计划。只输出合法 JSON。",
            turns = listOf(GeminiTurn("user", prompt)),
            responseMimeType = "application/json",
            responseSchema = WEEKLY_SCHEMA,
            thinkingLevel = "medium"
        ).mapCatching { raw ->
            val dto = json.decodeFromString<WeeklyReportWireDto>(stripCodeFences(raw))
            WeeklyHealthReport(
                weekEndDate = weekEndDate,
                title = dto.title.trim().ifBlank { "本周睡眠训练复盘（截至 $weekEndDate）" },
                summaryMarkdown = dto.summaryMarkdown.trim(),
                nextWeekGoal = dto.nextWeekGoal.trim().ifBlank { "连续 5 天在推荐入睡窗内上床，起床波动控制在 45 分钟以内。" },
                modelUsed = proxyClient.lastResolvedModelLabel ?: model,
                createdAtEpochMs = System.currentTimeMillis()
            )
        }
    }

    /**
     * AI-to-Local Closed-Loop Feedback Calibration:
     * Audits 7-30 days of watch biometrics, local engine predictions, subjective 1-5 morning check-ins,
     * and micro-tag outcomes to output bounded, deterministic personal thresholds for the local engine.
     */
    suspend fun calibrateLocalEngine(
        model: String,
        anchorDate: String,
        summaries: List<DailyHealthSummary>,
        analyses: List<DailyAnalysisResult>,
        checkIns: List<SubjectiveCheckIn>,
        recent7dActivities: List<ActivityRecord>,
        tags: List<MicroTag>,
        currentCalibration: PersonalCalibrationProfile
    ): Result<PersonalCalibrationProfile> {
        val baseCtx = build30DayStatisticalContext(anchorDate, summaries, analyses, recent7dActivities, tags, null)
        val byDateAn = analyses.associateBy { it.wakeDate }
        val checkInLines = checkIns.sortedBy { it.wakeDate }.takeLast(14).map { ci ->
            val an = byDateAn[ci.wakeDate]
            "- ${ci.wakeDate}: 主观体感=${ci.score}/5(${SubjectiveCheckIn.labelForScore(ci.score)}), " +
                "本地预测恢复=${an?.v2?.readinessScore ?: "-"}分(${an?.recoveryStatus?.displayZh ?: "-"}), " +
                "假高分=${an?.falseHighScore ?: false}, 前3h充能=${an?.first3hBbSlopePerHour?.let { String.format("%.1f", it) } ?: "-"}点/h"
        }

        val prompt = """
            你是睡眠算法校准专家。请对比下方用户的客观佳明数据、本地引擎历史评分、用户主观晨起体感(1-5分)以及生活习惯标签，输出一份【本地引擎个人参数校准 JSON】来反哺离线算法，让手机没网时算得也更贴合这位用户的真实体质。

            【当前本地引擎参数】
            - sleep_need_adjust_min: ${currentCalibration.sleepNeedAdjustMin} (允许范围 -45 到 +45 分钟；若用户睡7h体感很好可微调负值，若睡7.5h仍常犯困可调正值)
            - caffeine_lead_hours: ${currentCalibration.caffeineLeadHours} (允许范围 6.5 到 12.0 小时；若下午喝茶/咖啡后次日HRV下降或入睡变慢，调大至 9.5–11.0)
            - bb_slope_false_high_threshold: ${currentCalibration.bbSlopeFalseHighThreshold} (允许范围 2.8 到 5.5 点/小时；若用户常觉得累但本地未触发假高分可略提高，反之略降低)
            - late_workout_cutoff_hours: ${currentCalibration.lateWorkoutCutoffHours} (允许范围 2.0 到 4.5 小时；晚练后若心率缓降则调大)
            - hrv_weight_multiplier: ${currentCalibration.hrvWeightMultiplier} (允许范围 0.7 到 1.4；HRV 与体感高度一致可调高，不敏感可调低)
            - sleep_duration_weight_multiplier: ${currentCalibration.sleepDurationWeightMultiplier} (允许范围 0.7 到 1.4)

            【近期主观体感 vs 本地评分对照（校准核心依据）】
            ${if (checkInLines.isEmpty()) "(暂无主观打分，请主要依据客观指标、心率曲线与微标签保守校准)" else checkInLines.joinToString("\n")}

            【近30天统计上下文】
            $baseCtx

            严格只输出一个合法 JSON 对象（不要任何多余文字），键名完全匹配：
            {
              "sleep_need_adjust_min": 0,
              "caffeine_lead_hours": 9.0,
              "bb_slope_false_high_threshold": 4.0,
              "late_workout_cutoff_hours": 3.0,
              "hrv_weight_multiplier": 1.0,
              "sleep_duration_weight_multiplier": 1.0,
              "personal_sensitivities": ["至多3条短标签，如咖啡因敏感、晚饭吃撑易假高分"],
              "learned_sleep_tip": "1句45字以内只针对这位用户的睡前专属提醒（无明显规律可填null）",
              "rationale_zh": "60-120字大白话解释：这次根据你的数据微调了哪几项本地参数、为什么这样调"
            }
        """.trimIndent()

        return proxyClient.generateContent(
            model = model,
            systemPrompt = "你是严谨保守的个性化睡眠算法校准器。只在数据确实支撑时做温和调整，切忌大幅跳变；只输出合法 JSON。",
            turns = listOf(GeminiTurn("user", prompt)),
            responseMimeType = "application/json",
            responseSchema = CALIBRATION_SCHEMA,
            thinkingLevel = "medium"
        ).mapCatching { raw ->
            val dto = json.decodeFromString<CalibrationWireDto>(stripCodeFences(raw))
            PersonalCalibrationProfile(
                sleepNeedAdjustMin = dto.sleepNeedAdjustMin,
                caffeineLeadHours = dto.caffeineLeadHours,
                bbSlopeFalseHighThreshold = dto.bbSlopeFalseHighThreshold,
                lateWorkoutCutoffHours = dto.lateWorkoutCutoffHours,
                hrvWeightMultiplier = dto.hrvWeightMultiplier,
                sleepDurationWeightMultiplier = dto.sleepDurationWeightMultiplier,
                personalSensitivities = dto.personalSensitivities,
                learnedSleepTip = dto.learnedSleepTip,
                rationaleZh = dto.rationaleZh.ifBlank { "已结合你近 ${summaries.size} 天数据完成本地算法温和校准。" },
                calibratedAtDate = anchorDate,
                calibratedByModel = proxyClient.lastResolvedModelLabel ?: model,
                sampleDaysUsed = summaries.size
            ).sanitized()
        }
    }

    // ==================== 5. Clinical Sleep-Clinic Export Summary ====================

    fun buildClinicalOsaSummaryMarkdown(
        analyses: List<DailyAnalysisResult>,
        summaries: List<DailyHealthSummary>
    ): String {
        val last14 = analyses.sortedBy { it.wakeDate }.takeLast(14)
        val sumMap = summaries.associateBy { it.wakeDate }
        val apneaTotal = last14.sumOf { it.audioCoupling.apneaEventCount }
        val resTotal = last14.sumOf { it.audioCoupling.highRiskResonanceEvents.size }
        val avgSnoreScore = last14.map { it.v2.snoreScore }.takeIf { it.isNotEmpty() }?.average()?.roundToInt() ?: 0
        val minSpo2 = last14.mapNotNull { sumMap[it.wakeDate]?.spo2MinPercent }.minOrNull()
        val maxOdi = last14.mapNotNull { it.v2.odi3PerHour }.maxOrNull()

        return buildString {
            appendLine("# 佳眠 Sleepwell · 睡眠呼吸科就诊参考摘要（近 ${last14.size} 天）")
            appendLine("> 声明：本摘要由消费级佳明手表与手机麦克风采集整理，**仅供临床初筛参考，不构成医疗诊断**。")
            appendLine()
            appendLine("## 核心筛查指标")
            appendLine("- 统计区间：${last14.firstOrNull()?.wakeDate ?: "-"} 至 ${last14.lastOrNull()?.wakeDate ?: "-"}")
            appendLine("- 疑似呼吸停顿/喘息总次数：**$apneaTotal 次**")
            appendLine("- 重鼾叠加心率反跳/血氧下滑共振：**$resTotal 次**")
            appendLine("- 平均打鼾指数（Snore Score）：**$avgSnoreScore / 100**")
            appendLine("- 夜间最低血氧 SpO2：**${minSpo2?.let { String.format("%.0f%%", it) } ?: "未开启"}** | 最高 ODI3：**${maxOdi?.let { String.format("%.1f 次/小时", it) } ?: "-"}**")
            appendLine()
            appendLine("## 逐日明细")
            last14.forEach { a ->
                val s = sumMap[a.wakeDate]
                appendLine(
                    "- ${a.wakeDate}：呼吸风险=${a.v2.osaRiskLevel.displayZh} | 打鼾分=${a.v2.snoreScore} | " +
                        "疑似暂停=${a.audioCoupling.apneaEventCount}次 | 共振=${a.audioCoupling.highRiskResonanceEvents.size}次 | " +
                        "最低血氧=${s?.spo2MinPercent?.roundToInt() ?: "-"}% | 醒来=${s?.awakeCount ?: "-"}次"
                )
            }
        }
    }

    // ==================== Context & Evidence Builders ====================

    fun build30DayStatisticalContext(
        anchorWakeDate: String,
        summaries: List<DailyHealthSummary>,
        analyses: List<DailyAnalysisResult>,
        recent7dActivities: List<ActivityRecord>,
        tags: List<MicroTag>,
        latestReport: AdvisorDailyReport?
    ): String {
        val sorted = summaries.sortedBy { it.wakeDate }.takeLast(30)
        val byDate = analyses.associateBy { it.wakeDate }
        val avgHrv = sorted.mapNotNull { it.hrvOvernightAvgMs }.takeIf { it.isNotEmpty() }?.average()
        val avgRhr = sorted.mapNotNull { it.restingHeartRateBpm?.toDouble() }.takeIf { it.isNotEmpty() }?.average()
        val avgDur = sorted.mapNotNull { it.sleepDurationMin?.toDouble() }.takeIf { it.isNotEmpty() }?.average()
        val avgSteps = sorted.mapNotNull { it.steps?.toDouble() }.takeIf { it.isNotEmpty() }?.average()

        // Fix V1 causal bug: tag logged on D (after 06:00) affects sleep waking on D+1 only!
        val tagSummaryLines = tags.groupBy { it.tagType }.entries.map { (type, list) ->
            val affectedDates = list.mapNotNull { t ->
                val d = runCatching { LocalDate.parse(t.date) }.getOrNull() ?: return@mapNotNull null
                val h = t.eventTime?.substringBefore(":")?.toIntOrNull()
                if (h != null && h < 6) d.toString() else d.plusDays(1).toString()
            }.toSet()
            val matched = sorted.filter { it.wakeDate in affectedDates }
            val matchedHrv = matched.mapNotNull { it.hrvOvernightAvgMs }.takeIf { it.isNotEmpty() }?.average()
            val matchedSnore = affectedDates.mapNotNull { byDate[it]?.audioCoupling?.totalSelfSnoreSec }.takeIf { it.isNotEmpty() }?.average()
            val notes = list.takeLast(3).joinToString("；") { "${it.date} ${it.rawText}" }
            "- ${type.defaultLabelZh}（${list.size}次，近期：$notes）：关联次日 HRV=${matchedHrv?.let { String.format("%.1f", it) } ?: "未知"}ms，打鼾=${matchedSnore?.roundToInt() ?: 0}s"
        }

        val recent7Lines = sorted.takeLast(7).map { r ->
            val a = byDate[r.wakeDate]
            "${r.wakeDate}: 睡${r.sleepDurationMin ?: "-"}m(效率${a?.sleepEfficiencyPercent ?: "-"}%), " +
                "恢复=${a?.v2?.readinessScore ?: "-"}分(${a?.recoveryStatus?.displayZh ?: "-"}), " +
                "HRV=${r.hrvOvernightAvgMs?.roundToInt() ?: "-"}, RHR=${r.restingHeartRateBpm ?: "-"}, " +
                "心率曲线=${a?.v2?.hrCurveShape?.displayZh ?: "-"}, 雷达=${a?.v2?.symptomRadarLevel?.displayZh ?: "-"}, " +
                "打鼾分=${a?.v2?.snoreScore ?: 0}(OSA=${a?.v2?.osaRiskLevel?.displayZh ?: "低"}), 步数=${r.steps ?: "-"}"
        }

        val actLines = recent7dActivities.sortedByDescending { it.startEpochMs }.take(10).map { act ->
            "- ${act.activityDate} ${timeFmt.format(Instant.ofEpochMilli(act.startEpochMs))}–${timeFmt.format(Instant.ofEpochMilli(act.endEpochMs))}：${act.name}（${act.sportType}，${act.durationMin}分钟，强度=${act.intensityLevel.name}）"
        }

        return buildString {
            appendLine("当前分析醒来日期: $anchorWakeDate | 累计记录: ${sorted.size} 天")
            appendLine("30天均值: 睡眠=${avgDur?.roundToInt() ?: "-"}m, HRV=${avgHrv?.let { String.format("%.1f", it) } ?: "-"}ms, RHR=${avgRhr?.let { String.format("%.1f", it) } ?: "-"}bpm, 日均步数=${avgSteps?.roundToInt() ?: "-"}")
            byDate[anchorWakeDate]?.v2?.let { v2 ->
                appendLine("今日扩展指标: 恢复指数=${v2.readinessScore}/100, SRI规律度=${v2.sleepRegularityIndex ?: "-"}, 时型=${v2.chronotypeZh ?: "-"}, 褪黑素窗=${v2.melatoninWindowLabel ?: "-"}, HRV趋势=${v2.hrvTrendZh ?: "-"}")
            }
            if (latestReport != null) appendLine("最近晨间结论(${latestReport.wakeDate}): ${latestReport.headline} | ${latestReport.rootCauseAnalysis}")
            appendLine("近7天逐日明细:")
            recent7Lines.forEach { appendLine("  $it") }
            appendLine("近7天佳明正式运动记录（若为空即无正式运动，严禁臆测跑步）:")
            if (actLines.isEmpty()) appendLine("  (无正式运动记录)") else actLines.forEach { appendLine("  $it") }
            if (tagSummaryLines.isNotEmpty()) {
                appendLine("近30天标签关联统计:")
                tagSummaryLines.forEach { appendLine("  $it") }
            }
        }
    }

    fun buildCompactEvidenceBundle(
        todayRecord: DailyHealthRecord,
        analysis: DailyAnalysisResult,
        recent7Days: List<DailyHealthRecord>,
        previousDayActivities: List<ActivityRecord>,
        recent48hTags: List<MicroTag>,
        subjectiveCheckIn: SubjectiveCheckIn?
    ): String {
        val wakeLd = LocalDate.parse(todayRecord.wakeDate)
        val obj = buildJsonObject {
            put("wake_date", todayRecord.wakeDate)
            put("yesterday_date", wakeLd.minusDays(1).toString())
            put("readiness_score_0_100", analysis.v2.readinessScore)
            put("recovery_command_light", analysis.recoveryStatus.name)
            put("local_summary", analysis.recoverySummary)
            put("today_metrics", buildJsonObject {
                put("sleep_duration_min", todayRecord.sleepDurationMin)
                put("deep_min", todayRecord.deepSleepMin)
                put("light_min", todayRecord.lightSleepMin)
                put("rem_min", todayRecord.remSleepMin)
                put("awake_min", todayRecord.awakeSleepMin)
                put("awake_count", todayRecord.awakeCount)
                put("restless_moments", todayRecord.restlessMomentsCount)
                put("nap_min", todayRecord.napDurationMin)
                put("sleep_latency_min", todayRecord.sleepLatencyMin)
                put("sleep_score", todayRecord.sleepScore)
                put("hrv_ms", todayRecord.hrvOvernightAvgMs)
                put("hrv_first_half_ms", analysis.v2.hrvFirstHalfMs)
                put("hrv_second_half_ms", analysis.v2.hrvSecondHalfMs)
                put("hrv_7d_vs_30d_trend", analysis.v2.hrvTrendZh)
                put("rhr_bpm", todayRecord.restingHeartRateBpm)
                put("hr_curve_shape", analysis.v2.hrCurveShape.displayZh)
                put("hr_dip_pct", analysis.v2.hrDipPercent)
                put("overnight_avg_stress", todayRecord.overnightAvgStress)
                put("first3h_avg_stress", todayRecord.first3hAvgStress)
                put("first3h_bb_slope_per_hr", analysis.first3hBbSlopePerHour)
                put("skin_temp_dev_c", todayRecord.avgSkinTempDeviationC)
                put("spo2_avg_pct", todayRecord.spo2AvgPercent)
                put("spo2_min_pct", todayRecord.spo2MinPercent)
                put("odi3_per_hr", analysis.v2.odi3PerHour)
                put("respiration_avg_brpm", todayRecord.respirationAvgBrpm)
            })
            put("v2_health_insights", buildJsonObject {
                put("symptom_radar_level", analysis.v2.symptomRadarLevel.name)
                put("symptom_radar_reasons", buildJsonArray { analysis.v2.symptomRadarReasons.forEach { add(JsonPrimitive(it)) } })
                put("sleep_regularity_index_0_100", analysis.v2.sleepRegularityIndex)
                put("chronotype", analysis.v2.chronotypeZh)
                put("melatonin_window", analysis.v2.melatoninWindowLabel)
                put("afternoon_dip_window", analysis.v2.afternoonDipLabel)
                put("prescriptive_strain_target", analysis.v2.prescriptiveStrainTargetZh)
                put("snore_score_0_100", analysis.v2.snoreScore)
                put("snore_index_per_hr", analysis.v2.snoreIndexPerHour)
                put("osa_risk_level", analysis.v2.osaRiskLevel.name)
                put("osa_risk_summary", analysis.v2.osaRiskSummaryZh)
            })
            analysis.daytimeLoad?.let { l ->
                put("previous_day_load", buildJsonObject {
                    put("date", l.sourceDate)
                    put("steps", l.steps)
                    put("floors", l.floorsAscended)
                    put("bb_drained", l.bodyBatteryDrained)
                    put("daily_stress", l.dailyAvgStress)
                    put("workout_count", l.workoutCount)
                    put("workout_duration_min", l.workoutDurationMin)
                    put("has_late_high_workout", l.hasLateHighIntensityWorkout)
                    put("strain_score_0_100", l.daytimeStrainScore)
                    put("acwr_ratio", l.acwrRatio)
                    put("summary", l.summaryZh)
                })
            }
            put("flags", buildJsonObject {
                put("false_high_score", analysis.falseHighScore)
                put("false_high_reason", analysis.falseHighScoreReason)
                put("subjective_score_1to5", subjectiveCheckIn?.score)
                put("subjective_objective_divergence", analysis.subjectiveObjectiveDivergence)
                put("personal_sleep_need_min", analysis.personalSleepNeedMin)
                put("sleep_debt_min", analysis.sleepDebt7dMin)
                put("social_jetlag_min", analysis.socialJetlagMin)
                put("multi_signal_2day_warning", analysis.multiSignalWarning)
                put("suggested_caffeine_cutoff", analysis.recommendedCaffeineCutoff)
                put("suggested_bedtime_window", analysis.recommendedBedtimeWindow)
            })
            put("night_audio_coupling", buildJsonObject {
                put("first_2h_self_snore_sec", analysis.audioCoupling.first2hSelfSnoreSec)
                put("late_rem_self_snore_sec", analysis.audioCoupling.lateRemSelfSnoreSec)
                put("apnea_pause_gasp_count", analysis.audioCoupling.apneaEventCount)
                put("snore_arousal_count", analysis.audioCoupling.snoreArousalCount)
                put("high_risk_resonance_details", buildJsonArray {
                    analysis.audioCoupling.highRiskResonanceEvents.forEach { add(JsonPrimitive(it.summaryZh)) }
                })
            })
            put("previous_day_activities", buildJsonArray {
                previousDayActivities.forEach { act ->
                    add(buildJsonObject {
                        put("activity_date", act.activityDate)
                        put("sport", act.sportType)
                        put("name", act.name)
                        put("start_time", timeFmt.format(Instant.ofEpochMilli(act.startEpochMs)))
                        put("end_time", timeFmt.format(Instant.ofEpochMilli(act.endEpochMs)))
                        put("duration_min", act.durationMin)
                        put("intensity", act.intensityLevel.name)
                    })
                }
            })
            put("recent_48h_micro_tags", buildJsonArray {
                recent48hTags.forEach { t ->
                    add(buildJsonObject {
                        put("date", t.date); put("time", t.eventTime); put("type", t.tagType.name); put("label", t.displayLabel)
                    })
                }
            })
            put("recent_7d_trend", buildJsonArray {
                recent7Days.sortedBy { it.wakeDate }.takeLast(7).forEach { r ->
                    add(buildJsonObject {
                        put("date", r.wakeDate); put("sleep_min", r.sleepDurationMin)
                        put("hrv", r.hrvOvernightAvgMs); put("rhr", r.restingHeartRateBpm)
                    })
                }
            })
        }
        return json.encodeToString(obj)
    }

    private fun stripCodeFences(raw: String): String {
        val noThink = GeminiProxyClient.stripThinkBlocks(raw).trim()
        val unfenced = if (!noThink.startsWith("```")) noThink else {
            noThink.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        }
        val firstObj = unfenced.indexOf('{')
        val lastObj = unfenced.lastIndexOf('}')
        if (firstObj >= 0 && lastObj > firstObj && !unfenced.startsWith("[")) {
            return unfenced.substring(firstObj, lastObj + 1)
        }
        return unfenced
    }

    @Serializable
    private data class AudioClassificationWrapper(val results: List<AudioClassificationItem> = emptyList())

    @Serializable
    private data class AdvisorReportWireDto(
        val headline: String = "",
        @SerialName("root_cause_analysis") val rootCauseAnalysis: String = "",
        @SerialName("action_prescriptions") val actionPrescriptions: List<ActionPrescription> = emptyList(),
        @SerialName("single_confirmation_question") val singleConfirmationQuestion: ConfirmationQuestion? = null,
        @SerialName("medical_safety_notice") val medicalSafetyNotice: String? = null
    )

    @Serializable
    private data class WeeklyReportWireDto(
        val title: String = "",
        @SerialName("summary_markdown") val summaryMarkdown: String = "",
        @SerialName("next_week_goal") val nextWeekGoal: String = ""
    )

    @Serializable
    private data class CalibrationWireDto(
        @SerialName("sleep_need_adjust_min") val sleepNeedAdjustMin: Int = 0,
        @SerialName("caffeine_lead_hours") val caffeineLeadHours: Double = 9.0,
        @SerialName("bb_slope_false_high_threshold") val bbSlopeFalseHighThreshold: Double = 4.0,
        @SerialName("late_workout_cutoff_hours") val lateWorkoutCutoffHours: Double = 3.0,
        @SerialName("hrv_weight_multiplier") val hrvWeightMultiplier: Double = 1.0,
        @SerialName("sleep_duration_weight_multiplier") val sleepDurationWeightMultiplier: Double = 1.0,
        @SerialName("personal_sensitivities") val personalSensitivities: List<String> = emptyList(),
        @SerialName("learned_sleep_tip") val learnedSleepTip: String? = null,
        @SerialName("rationale_zh") val rationaleZh: String = ""
    )

    companion object {
        private val AUDIO_SYSTEM_PROMPT = """
            你是专业的夜间睡眠声学分类与说话人声纹分离分析器。严格只输出符合 Schema 的 JSON。
            - speaker: SELF | PARTNER | ENVIRONMENT | UNCERTAIN
            - sound_type: LIGHT_SNORE | HEAVY_IRREGULAR_SNORE | APNEA_PAUSE_GASP | COUGH | BRUXISM | TALKING | NOISE
            - 若检测到明显呼吸静默停顿（>=8秒）后突然爆发大口喘息/吸气声，务必标为 APNEA_PAUSE_GASP 且 severity=5。
        """.trimIndent()

        private val MORNING_SYSTEM_PROMPT = """
            你是「佳眠 Sleepwell · 佳明睡眠教练」。全程用温暖直接的大白话（禁止交感神经、腺苷等晦涩词），帮用户搞清 4 件事：昨晚为什么睡得好/不好、今天几点别喝茶和咖啡、今天该怎么运动与吃喝、今晚几点睡以及怎么睡更香。
            严格规则：
            1. 绝对基于事实数据：只有当 previous_day_activities 非空时才能提昨天做过正式运动；若为空只能说步数/日常活动，严禁编造跑步！
            2. 重点串联新健康信号：若 symptom_radar_level != NONE，优先提醒警惕受凉/疲劳；若 hr_curve_shape 是缓降型或假高分，排查晚饭/饮酒/晚练；若 osa_risk_level == HIGH 或反复呼吸停顿，必须在 medical_safety_notice 建议去睡眠科做 PSG 检查。
            3. 只输出严格合法 JSON 对象（严禁任何额外说明或句中乱插换行），键名必须完全匹配：
               {
                 "headline": "25字以内大白话核心结论",
                 "root_cause_analysis": "80-150字流畅连贯的大白话归因",
                 "action_prescriptions": [
                   {"category": "CAFFEINE_CUTOFF", "title": "今日停茶/咖啡", "action": "具体时间点与做法", "rationale": "一句大白话理由"},
                   {"category": "WORKOUT_CAP", "title": "今日运动建议", "action": "具体强度与截止时间", "rationale": "一句大白话理由"},
                   {"category": "TONIGHT_SLEEP_ACTION", "title": "今晚怎么睡更好", "action": "具体入睡窗与睡前动作", "rationale": "一句大白话理由"}
                 ],
                 "single_confirmation_question": null 或 {"question": "1句追问", "options": [{"label": "选项", "mapped_tag_type": "LATE_HEAVY_MEAL"}]},
                 "medical_safety_notice": null 或 "风险提示"
               }
        """.trimIndent()

        private fun strProp() = buildJsonObject { put("type", "STRING") }
        private fun enumProp(values: List<String>) = buildJsonObject {
            put("type", "STRING")
            put("enum", buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
        }
        private fun req(vararg names: String) = buildJsonArray { names.forEach { add(JsonPrimitive(it)) } }

        private val AUDIO_SCHEMA: JsonObject = buildJsonObject {
            put("type", "OBJECT")
            put("properties", buildJsonObject {
                put("results", buildJsonObject {
                    put("type", "ARRAY")
                    put("items", buildJsonObject {
                        put("type", "OBJECT")
                        put("properties", buildJsonObject {
                            put("clip_id", strProp())
                            put("speaker", enumProp(SpeakerLabel.entries.map { it.name }))
                            put("sound_type", enumProp(SoundType.entries.map { it.name }))
                            put("severity", buildJsonObject { put("type", "INTEGER") })
                            put("confidence", buildJsonObject { put("type", "NUMBER") })
                            put("notes", strProp())
                        })
                        put("required", req("clip_id", "speaker", "sound_type", "severity", "confidence"))
                    })
                })
            })
            put("required", req("results"))
        }

        private val REPORT_SCHEMA: JsonObject = buildJsonObject {
            put("type", "OBJECT")
            put("properties", buildJsonObject {
                put("headline", strProp())
                put("root_cause_analysis", strProp())
                put("action_prescriptions", buildJsonObject {
                    put("type", "ARRAY")
                    put("items", buildJsonObject {
                        put("type", "OBJECT")
                        put("properties", buildJsonObject {
                            put("category", enumProp(listOf("CAFFEINE_CUTOFF", "WORKOUT_CAP", "TONIGHT_SLEEP_ACTION")))
                            put("title", strProp()); put("action", strProp()); put("rationale", strProp())
                        })
                        put("required", req("category", "title", "action", "rationale"))
                    })
                })
                put("single_confirmation_question", buildJsonObject {
                    put("type", "OBJECT"); put("nullable", true)
                    put("properties", buildJsonObject {
                        put("question", strProp())
                        put("options", buildJsonObject {
                            put("type", "ARRAY")
                            put("items", buildJsonObject {
                                put("type", "OBJECT")
                                put("properties", buildJsonObject { put("label", strProp()); put("mapped_tag_type", strProp()) })
                                put("required", req("label", "mapped_tag_type"))
                            })
                        })
                    })
                    put("required", req("question", "options"))
                })
                put("medical_safety_notice", buildJsonObject { put("type", "STRING"); put("nullable", true) })
            })
            put("required", req("headline", "root_cause_analysis", "action_prescriptions"))
        }

        private val WEEKLY_SCHEMA: JsonObject = buildJsonObject {
            put("type", "OBJECT")
            put("properties", buildJsonObject {
                put("title", strProp())
                put("summary_markdown", strProp())
                put("next_week_goal", strProp())
            })
            put("required", req("title", "summary_markdown", "next_week_goal"))
        }

        private val CALIBRATION_SCHEMA: JsonObject = buildJsonObject {
            put("type", "OBJECT")
            put("properties", buildJsonObject {
                put("sleep_need_adjust_min", buildJsonObject { put("type", "INTEGER") })
                put("caffeine_lead_hours", buildJsonObject { put("type", "NUMBER") })
                put("bb_slope_false_high_threshold", buildJsonObject { put("type", "NUMBER") })
                put("late_workout_cutoff_hours", buildJsonObject { put("type", "NUMBER") })
                put("hrv_weight_multiplier", buildJsonObject { put("type", "NUMBER") })
                put("sleep_duration_weight_multiplier", buildJsonObject { put("type", "NUMBER") })
                put("personal_sensitivities", buildJsonObject {
                    put("type", "ARRAY")
                    put("items", strProp())
                })
                put("learned_sleep_tip", buildJsonObject { put("type", "STRING"); put("nullable", true) })
                put("rationale_zh", strProp())
            })
            put(
                "required",
                req(
                    "sleep_need_adjust_min", "caffeine_lead_hours", "bb_slope_false_high_threshold",
                    "late_workout_cutoff_hours", "hrv_weight_multiplier", "sleep_duration_weight_multiplier",
                    "rationale_zh"
                )
            )
        }
    }
}
