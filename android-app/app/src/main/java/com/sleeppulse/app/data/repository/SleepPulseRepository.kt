package com.sleeppulse.app.data.repository

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.glance.appwidget.updateAll
import androidx.room.withTransaction
import com.sleeppulse.app.audio.AudioCleanupManager
import com.sleeppulse.app.data.adapter.GarminPersonalApiAdapter
import com.sleeppulse.app.data.backup.BackupImportSummary
import com.sleeppulse.app.data.backup.BackupManager
import com.sleeppulse.app.data.backup.ExportedBackupFile
import com.sleeppulse.app.data.demo.DemoDataGenerator
import com.sleeppulse.app.data.local.SleepPulseDatabase
import com.sleeppulse.app.data.local.entity.ActivityEntity
import com.sleeppulse.app.data.local.entity.AdvisorChatEntity
import com.sleeppulse.app.data.local.entity.AdvisorReportEntity
import com.sleeppulse.app.data.local.entity.AudioClipEntity
import com.sleeppulse.app.data.local.entity.DailyAnalysisEntity
import com.sleeppulse.app.data.local.entity.DailyHealthEntity
import com.sleeppulse.app.data.local.entity.MicroTagEntity
import com.sleeppulse.app.data.local.entity.RawSyncLogEntity
import com.sleeppulse.app.data.local.entity.SubjectiveCheckInEntity
import com.sleeppulse.app.data.local.entity.WeeklyReportEntity
import com.sleeppulse.app.data.prefs.SecurePreferencesStore
import com.sleeppulse.app.data.remote.GeminiAdvisorService
import com.sleeppulse.app.data.remote.GeminiProxyClient
import com.sleeppulse.app.domain.model.AdvisorChatMessage
import com.sleeppulse.app.domain.model.AdvisorDailyReport
import com.sleeppulse.app.domain.model.ConfirmationOption
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.DailyHealthSummary
import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.PersonalTagImpact
import com.sleeppulse.app.domain.model.RawApiDebugSnapshot
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.StandardTagType
import com.sleeppulse.app.domain.model.SubjectiveCheckIn
import com.sleeppulse.app.domain.model.TagSource
import com.sleeppulse.app.domain.model.WeeklyHealthReport
import com.sleeppulse.app.engine.AudioTimelineAligner
import com.sleeppulse.app.engine.DeterministicAnalysisEngine
import com.sleeppulse.app.engine.MicroTagParser
import com.sleeppulse.app.widget.SleepPulseGlanceWidget
import com.sleeppulse.app.worker.CoachReminderScheduler
import com.sleeppulse.app.worker.MorningBriefNotifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.UUID

data class SyncOutcome(
    val syncedDays: Int,
    val syncedActivities: Int,
    val latestWakeDate: String?,
    val latestHasSleep: Boolean = false,
    val warnings: List<String> = emptyList()
)

class SleepPulseRepository(
    private val context: Context,
    private val database: SleepPulseDatabase,
    val prefs: SecurePreferencesStore,
    private val garminAdapter: GarminPersonalApiAdapter,
    private val geminiProxyClient: GeminiProxyClient,
    private val geminiAdvisorService: GeminiAdvisorService,
    private val analysisEngine: DeterministicAnalysisEngine,
    private val backupManager: BackupManager,
    private val audioCleanupManager: AudioCleanupManager
) {
    private val healthDao = database.healthDao()
    private val audioDao = database.audioClipDao()
    private val tagDao = database.microTagDao()
    private val analysisDao = database.analysisAndAdvisorDao()

    // ==================== Reactive Flows (all deserialization off Main Thread!) ====================

    fun observeAvailableWakeDates(): Flow<List<String>> = healthDao.observeAvailableWakeDates()

    /** Lightweight SQL projection skipping 7 large JSON time-series columns -> 5-10x faster trends! */
    fun observeRecentHealthSummaries(limit: Int = 30): Flow<List<DailyHealthSummary>> =
        healthDao.observeRecentSummaries(limit)

    fun observeDailyHealthRecord(wakeDate: String): Flow<DailyHealthRecord?> =
        healthDao.observeDailyRecord(wakeDate).map { it?.toDomain() }.flowOn(Dispatchers.Default)

    fun observeAnalysis(wakeDate: String): Flow<DailyAnalysisResult?> =
        analysisDao.observeAnalysis(wakeDate).map { it?.toDomain() }.flowOn(Dispatchers.Default)

    fun observeRecentAnalyses(limit: Int = 30): Flow<List<DailyAnalysisResult>> =
        analysisDao.observeRecentAnalyses(limit).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    fun observeAdvisorReport(wakeDate: String): Flow<AdvisorDailyReport?> =
        analysisDao.observeReport(wakeDate).map { it?.toDomain() }.flowOn(Dispatchers.Default)

    fun observeLatestWeeklyReport(): Flow<WeeklyHealthReport?> =
        analysisDao.observeLatestWeeklyReport().map { it?.toDomain() }.flowOn(Dispatchers.Default)

    fun observeChatMessages(wakeDate: String): Flow<List<AdvisorChatMessage>> =
        analysisDao.observeChatMessages(wakeDate).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    fun observeClipsForDate(wakeDate: String): Flow<List<SnoreClip>> =
        audioDao.observeClipsForDate(wakeDate).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    fun observeRecentClips(limit: Int = 80): Flow<List<SnoreClip>> =
        audioDao.observeRecentClips(limit).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    fun observeRecentTags(limit: Int = 100): Flow<List<MicroTag>> =
        tagDao.observeRecentTags(limit).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    fun observeSubjectiveCheckIn(wakeDate: String): Flow<SubjectiveCheckIn?> =
        tagDao.observeCheckIn(wakeDate).map { it?.toDomain() }.flowOn(Dispatchers.Default)

    fun observeRawSyncLogs(limit: Int = 40): Flow<List<RawApiDebugSnapshot>> =
        analysisDao.observeRecentRawLogs(limit).map { list -> list.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    suspend fun getLatestWakeDateOrToday(): String = withContext(Dispatchers.IO) {
        healthDao.getLatestWakeDate() ?: LocalDate.now().toString()
    }

    fun computePersonalTagImpacts(summaries: List<DailyHealthSummary>, tags: List<MicroTag>): List<PersonalTagImpact> =
        analysisEngine.computePersonalTagImpacts(summaries, tags)

    // ==================== 1. Incremental Garmin Sync & Automatic Demo Purge ====================

    suspend fun syncGarminRange(daysBack: Int = 3): Result<SyncOutcome> = withContext(Dispatchers.IO) {
        val endDate = LocalDate.now()
        val startDate = endDate.minusDays((daysBack - 1).coerceAtLeast(0).toLong())
        val cachedComplete = healthDao.getDatesWithDetailedCurves(startDate.toString(), endDate.toString()).toSet()
        // Load existing records for cached dates so incremental sync NEVER overwrites saved high-res curves with empty lists!
        val existingByDate = if (cachedComplete.isNotEmpty()) {
            healthDao.getDailyRecordsInRange(startDate.toString(), endDate.toString())
                .associate { it.wakeDate to it.toDomain() }
        } else emptyMap()

        garminAdapter.fetchRange(startDate, endDate, cachedComplete).map { res ->
            val mergedRecords = res.dailyRecords.map { fresh ->
                val old = existingByDate[fresh.wakeDate] ?: return@map fresh
                fresh.copy(
                    sleepStages = fresh.sleepStages.ifEmpty { old.sleepStages },
                    hrvSamples = fresh.hrvSamples.ifEmpty { old.hrvSamples },
                    heartRateSamples = fresh.heartRateSamples.ifEmpty { old.heartRateSamples },
                    stressSamples = fresh.stressSamples.ifEmpty { old.stressSamples },
                    bodyBatterySamples = fresh.bodyBatterySamples.ifEmpty { old.bodyBatterySamples },
                    spo2Samples = fresh.spo2Samples.ifEmpty { old.spo2Samples },
                    respirationSamples = fresh.respirationSamples.ifEmpty { old.respirationSamples },
                    awakeCount = fresh.awakeCount ?: old.awakeCount,
                    restlessMomentsCount = fresh.restlessMomentsCount ?: old.restlessMomentsCount,
                    avgSkinTempDeviationC = fresh.avgSkinTempDeviationC ?: old.avgSkinTempDeviationC,
                    napDurationMin = fresh.napDurationMin ?: old.napDurationMin,
                    bbSleepStart = fresh.bbSleepStart ?: old.bbSleepStart,
                    bbAfter3h = fresh.bbAfter3h ?: old.bbAfter3h,
                    bbWakeEnd = fresh.bbWakeEnd ?: old.bbWakeEnd
                )
            }

            database.withTransaction {
                // CRITICAL FIX: Auto-purge any synthetic demo records/activities/clips/tags/checkins so real Garmin
                // data is NEVER contaminated by fake "21:20 晚间节奏跑（演示）" or demo apnea clips!
                healthDao.deleteDemoRecords()
                healthDao.deleteDemoActivities()
                audioDao.deleteDemoClips()
                tagDao.deleteDemoTags()
                tagDao.deleteDemoCheckIns()

                if (res.rawDebugSnapshots.isNotEmpty()) {
                    analysisDao.insertRawLogs(res.rawDebugSnapshots.map { RawSyncLogEntity.fromDomain(it) })
                    analysisDao.trimRawLogs(keepCount = 60)
                }
                if (mergedRecords.isNotEmpty()) {
                    healthDao.upsertDailyRecords(mergedRecords.map { DailyHealthEntity.fromDomain(it) })
                }
                if (res.activities.isNotEmpty()) {
                    healthDao.upsertActivities(res.activities.map { ActivityEntity.fromDomain(it) })
                }
            }

            prefs.setDeveloperDemoModeEnabled(false)
            prefs.setLastSyncEpochMs(System.currentTimeMillis())

            val sortedDates = mergedRecords.map { it.wakeDate }.sorted()
            recomputeAnalysesBatch(sortedDates)
            refreshHomeWidgets()

            val latestRec = mergedRecords.maxByOrNull { it.wakeDate }
            SyncOutcome(
                syncedDays = mergedRecords.size,
                syncedActivities = res.activities.size,
                latestWakeDate = latestRec?.wakeDate,
                latestHasSleep = (latestRec?.sleepDurationMin ?: 0) >= 60,
                warnings = res.warnings
            )
        }
    }

    suspend fun alignAudioWithWatch(wakeDate: String) = withContext(Dispatchers.IO) {
        val record = healthDao.getDailyRecord(wakeDate)?.toDomain() ?: return@withContext
        val clips = audioDao.getClipsForDate(wakeDate).map { it.toDomain() }
        if (clips.isEmpty()) return@withContext
        val changed = AudioTimelineAligner.alignClips(clips, record).zip(clips)
            .filter { (after, before) -> after.watchContext != before.watchContext }
            .map { (after, _) -> AudioClipEntity.fromDomain(after) }
        if (changed.isNotEmpty()) audioDao.upsertClips(changed)
    }

    /** Computes whether user's recent caffeine tags objectively hurt next-day HRV or AI marked caffeine sensitivity. */
    private suspend fun isPersonalCaffeineSensitive(calibration: com.sleeppulse.app.domain.model.PersonalCalibrationProfile): Boolean {
        if (calibration.personalSensitivities.any { it.contains("咖啡") || it.contains("茶") }) return true
        val summaries = healthDao.getRecentSummaries(30)
        val tags = tagDao.getTagsSince(System.currentTimeMillis() - 30L * 24 * 3600_000L).map { it.toDomain() }
        val cafImpact = analysisEngine.computePersonalTagImpacts(summaries, tags)
            .firstOrNull { it.tagType == StandardTagType.CAFFEINE }
        return (cafImpact?.hrvDeltaMs ?: 0.0) <= -3.0
    }

    /** Date-scoped batch recomputation (3-5x faster: zero full-table scans!). */
    suspend fun recomputeAnalysesBatch(targetDates: List<String>) = withContext(Dispatchers.IO) {
        if (targetDates.isEmpty()) return@withContext
        val sorted = targetDates.distinct().sorted()
        val earliest = LocalDate.parse(sorted.first())
        val latest = LocalDate.parse(sorted.last())

        val allRecords = healthDao.getDailyRecordsInRange(earliest.minusDays(35).toString(), latest.toString()).map { it.toDomain() }
        val byDate = allRecords.associateBy { it.wakeDate }
        val activitiesByDate = healthDao.getActivitiesInRange(earliest.minusDays(1).toString(), latest.toString())
            .map { it.toDomain() }.groupBy { it.activityDate }
        val checkInsByDate = tagDao.getCheckInsInRange(earliest.toString(), latest.toString())
            .map { it.toDomain() }.associateBy { it.wakeDate }
        val clipsByDate = audioDao.getClipsInDateRange(earliest.toString(), latest.toString())
            .map { it.toDomain() }.groupBy { it.wakeDate }
        val calibration = prefs.getPersonalCalibration()
        val caffeineSensitive = isPersonalCaffeineSensitive(calibration)

        val updatedClips = mutableListOf<AudioClipEntity>()
        val analysisEntities = mutableListOf<DailyAnalysisEntity>()
        var latestComputed: DailyAnalysisResult? = null

        for (wakeDate in sorted) {
            val target = byDate[wakeDate] ?: continue
            val rawClips = clipsByDate[wakeDate].orEmpty()
            val aligned = if (rawClips.isEmpty()) emptyList() else {
                AudioTimelineAligner.alignClips(rawClips, target).also { out ->
                    out.zip(rawClips).forEach { (a, b) -> if (a.watchContext != b.watchContext) updatedClips.add(AudioClipEntity.fromDomain(a)) }
                }
            }
            val prevKey = LocalDate.parse(wakeDate).minusDays(1).toString()
            val result = analysisEngine.analyze(
                targetRecord = target,
                historyRecords = allRecords,
                alignedClipsTonight = aligned,
                subjectiveCheckIn = checkInsByDate[wakeDate],
                previousDayActivities = activitiesByDate[prevKey].orEmpty(),
                caffeineSensitivePersonal = caffeineSensitive,
                calibration = calibration
            )
            latestComputed = result
            analysisEntities.add(DailyAnalysisEntity.fromDomain(result))
        }

        database.withTransaction {
            if (updatedClips.isNotEmpty()) audioDao.upsertClips(updatedClips)
            if (analysisEntities.isNotEmpty()) analysisDao.upsertAnalyses(analysisEntities)
        }
        latestComputed?.let { syncCoachRemindersWithAnalysis(it, null) }
    }

    suspend fun recomputeAnalysisForDate(wakeDate: String): DailyAnalysisResult? = withContext(Dispatchers.IO) {
        val target = healthDao.getDailyRecord(wakeDate)?.toDomain() ?: return@withContext null
        val targetDate = LocalDate.parse(wakeDate)
        val history = healthDao.getDailyRecordsInRange(targetDate.minusDays(35).toString(), wakeDate).map { it.toDomain() }
        val prevStr = targetDate.minusDays(1).toString()
        val prevActivities = healthDao.getActivitiesInRange(prevStr, prevStr).map { it.toDomain() }
        val clips = audioDao.getClipsForDate(wakeDate).map { it.toDomain() }
        val aligned = AudioTimelineAligner.alignClips(clips, target)
        val checkIn = tagDao.getCheckIn(wakeDate)?.toDomain()
        val calibration = prefs.getPersonalCalibration()
        val caffeineSensitive = isPersonalCaffeineSensitive(calibration)

        val result = analysisEngine.analyze(target, history, aligned, checkIn, prevActivities, caffeineSensitive, calibration)
        analysisDao.upsertAnalysis(DailyAnalysisEntity.fromDomain(result))
        if (wakeDate == getLatestWakeDateOrToday()) {
            syncCoachRemindersWithAnalysis(result, analysisDao.getReport(wakeDate)?.toDomain())
        }
        refreshHomeWidgets()
        result
    }

    private fun syncCoachRemindersWithAnalysis(analysis: DailyAnalysisResult, report: AdvisorDailyReport?) {
        val cal = prefs.getPersonalCalibration()
        val tonightTip = report?.actionPrescriptions?.firstOrNull { it.category == "TONIGHT_SLEEP_ACTION" }
            ?.action?.takeIf { it.isNotBlank() } ?: DeterministicAnalysisEngine.buildTonightHowToSleepTip(analysis, cal)
        prefs.saveCoachScheduleSnapshot(analysis.recommendedBedtimeWindow, analysis.recommendedCaffeineCutoff, tonightTip)
        CoachReminderScheduler.scheduleAll(context, prefs)
    }

    // ==================== 2. Audio Labeling & Gemini Multimodal Classification ====================

    suspend fun labelAudioClip(
        clipId: String,
        speakerLabel: SpeakerLabel?,
        markAsReference: Boolean = speakerLabel == SpeakerLabel.SELF || speakerLabel == SpeakerLabel.PARTNER,
        wakeDate: String? = null
    ) = withContext(Dispatchers.IO) {
        audioDao.updateUserSpeakerLabel(clipId, speakerLabel?.name, markAsReference)
        recomputeAnalysisForDate(wakeDate ?: getLatestWakeDateOrToday())
    }

    suspend fun togglePinClip(clipId: String, pinned: Boolean) = withContext(Dispatchers.IO) {
        audioDao.updatePinned(clipId, pinned)
    }

    suspend fun toggleReferenceClip(clipId: String, isRef: Boolean) = withContext(Dispatchers.IO) {
        audioDao.updateReferenceSample(clipId, isRef)
    }

    suspend fun runBatchAudioAiClassification(wakeDate: String): Result<Int> = withContext(Dispatchers.IO) {
        alignAudioWithWatch(wakeDate)
        val clips = audioDao.getClipsForDate(wakeDate).map { it.toDomain() }
        val targets = clips.filter { it.aiSoundType == null }.ifEmpty { clips }
        val selfRefs = audioDao.getReferenceClipsForSpeaker(SpeakerLabel.SELF.name, 2).map { it.toDomain() }
        val partnerRefs = audioDao.getReferenceClipsForSpeaker(SpeakerLabel.PARTNER.name, 2).map { it.toDomain() }

        geminiAdvisorService.classifyNightClips(prefs.getAudioModel(), targets, selfRefs, partnerRefs).map { results ->
            database.withTransaction {
                results.forEach { item ->
                    audioDao.updateAiClassification(item.clipId, item.speaker.name, item.soundType.name, item.severity, item.confidence, item.notes)
                }
            }
            recomputeAnalysisForDate(wakeDate)
            results.size
        }
    }

    suspend fun cleanupExpiredAudioClips(): Int = withContext(Dispatchers.IO) {
        audioCleanupManager.cleanupExpiredClips(prefs.getAudioRetentionDays())
    }

    // ==================== 3. Micro-Tags & Subjective Check-In ====================

    suspend fun addNaturalLanguageTags(rawInput: String): List<MicroTag> = withContext(Dispatchers.IO) {
        val parsed = MicroTagParser.parseLine(rawInput)
        if (parsed.isNotEmpty()) tagDao.upsertTags(parsed.map { MicroTagEntity.fromDomain(it) })
        parsed
    }

    suspend fun addQuickPillTag(label: String, type: StandardTagType? = null): MicroTag = withContext(Dispatchers.IO) {
        MicroTagParser.createQuickPillTag(label, type).also { tagDao.upsertTag(MicroTagEntity.fromDomain(it)) }
    }

    suspend fun deleteTag(tagId: String) = withContext(Dispatchers.IO) { tagDao.deleteTag(tagId) }

    suspend fun recordSubjectiveCheckIn(wakeDate: String, score: Int, note: String? = null) = withContext(Dispatchers.IO) {
        tagDao.upsertCheckIn(SubjectiveCheckInEntity.fromDomain(SubjectiveCheckIn(wakeDate, score.coerceIn(1, 5), note)))
        recomputeAnalysisForDate(wakeDate)
    }

    // ==================== 4. Morning Advisor, Weekly Digest, Streaming Chat & Clinical Export ====================

    suspend fun generateMorningAdvisorReport(wakeDate: String): Result<AdvisorDailyReport> = withContext(Dispatchers.IO) {
        val record = healthDao.getDailyRecord(wakeDate)?.toDomain()
            ?: return@withContext Result.failure(IllegalStateException("暂无 $wakeDate 的健康数据，请先下拉同步佳明手表。"))
        val analysis = recomputeAnalysisForDate(wakeDate)
            ?: return@withContext Result.failure(IllegalStateException("本地引擎未能计算 $wakeDate 指标。"))

        val targetDate = LocalDate.parse(wakeDate)
        val recent7 = healthDao.getDailyRecordsInRange(targetDate.minusDays(6).toString(), wakeDate).map { it.toDomain() }
        val prevStr = targetDate.minusDays(1).toString()
        // Strictly yesterday's activities (never mix today's activities into yesterday's load!)
        val prevDayActivities = healthDao.getActivitiesInRange(prevStr, prevStr).map { it.toDomain() }
        val recent48hTags = tagDao.getTagsInDateRange(targetDate.minusDays(2).toString(), wakeDate).map { it.toDomain() }
        val checkIn = tagDao.getCheckIn(wakeDate)?.toDomain()

        if (!prefs.isAiConfigured()) {
            val fb = geminiAdvisorService.buildOfflineFallbackReport(record, analysis, recent48hTags)
            analysisDao.upsertReport(AdvisorReportEntity.fromDomain(fb))
            if (wakeDate == getLatestWakeDateOrToday()) syncCoachRemindersWithAnalysis(analysis, fb)
            refreshHomeWidgets()
            return@withContext Result.success(fb)
        }

        geminiAdvisorService.generateDailyReport(
            prefs.getAdvisorModel(), record, analysis, recent7, prevDayActivities, recent48hTags, checkIn
        ).onSuccess { report ->
            analysisDao.upsertReport(AdvisorReportEntity.fromDomain(report))
            if (wakeDate == getLatestWakeDateOrToday()) syncCoachRemindersWithAnalysis(analysis, report)
            refreshHomeWidgets()
        }
    }

    suspend fun generateWeeklyHealthReport(): Result<WeeklyHealthReport> = withContext(Dispatchers.IO) {
        val today = getLatestWakeDateOrToday()
        val summaries = healthDao.getRecentSummaries(30)
        if (summaries.size < 3) {
            return@withContext Result.failure(IllegalStateException("至少需要同步 3 天佳明睡眠记录才能生成每周训练复盘。"))
        }
        val analyses = analysisDao.getRecentAnalyses(30).map { it.toDomain() }
        val endLd = LocalDate.parse(today)
        val acts = healthDao.getActivitiesInRange(endLd.minusDays(7).toString(), today).map { it.toDomain() }
        val tags = tagDao.getTagsSince(System.currentTimeMillis() - 30L * 24 * 3600_000L).map { it.toDomain() }

        geminiAdvisorService.generateWeeklyReport(prefs.getAdvisorModel(), today, summaries, analyses, acts, tags)
            .onSuccess { analysisDao.upsertWeeklyReport(WeeklyReportEntity.fromDomain(it)) }
    }

    /**
     * AI-to-Local Closed-Loop Feedback Calibration:
     * Calls the active AI backend to audit 5-30 days of watch data, subjective check-ins, and tags,
     * saves bounded personal parameters locally, and immediately recalculates recent local analyses!
     */
    suspend fun calibrateLocalEngineWithAi(): Result<com.sleeppulse.app.domain.model.PersonalCalibrationProfile> = withContext(Dispatchers.IO) {
        if (!prefs.isAiConfigured()) {
            return@withContext Result.failure(IllegalStateException("请先在「设置」中配置任一 AI 引擎后再进行 AI 反哺校准。"))
        }
        val today = getLatestWakeDateOrToday()
        val summaries = healthDao.getRecentSummaries(30)
        if (summaries.size < 5) {
            return@withContext Result.failure(IllegalStateException("至少需要 5 天佳明记录，AI 才能总结你的个人规律并校准本地引擎。"))
        }
        val analyses = analysisDao.getRecentAnalyses(30).map { it.toDomain() }
        val endLd = LocalDate.parse(today)
        val startStr = endLd.minusDays(29).toString()
        val checkIns = tagDao.getCheckInsInRange(startStr, today).map { it.toDomain() }
        val acts = healthDao.getActivitiesInRange(endLd.minusDays(7).toString(), today).map { it.toDomain() }
        val tags = tagDao.getTagsSince(System.currentTimeMillis() - 30L * 24 * 3600_000L).map { it.toDomain() }

        geminiAdvisorService.calibrateLocalEngine(
            model = prefs.getAdvisorModel(),
            anchorDate = today,
            summaries = summaries,
            analyses = analyses,
            checkIns = checkIns,
            recent7dActivities = acts,
            tags = tags,
            currentCalibration = prefs.getPersonalCalibration()
        ).onSuccess { calibrated ->
            prefs.savePersonalCalibration(calibrated)
            val recentDates = summaries.take(14).map { it.wakeDate }.sorted()
            if (recentDates.isNotEmpty()) recomputeAnalysesBatch(recentDates)
            refreshHomeWidgets()
        }
    }

    suspend fun resetPersonalCalibration() = withContext(Dispatchers.IO) {
        prefs.resetPersonalCalibration()
        val recentDates = healthDao.getRecentSummaries(14).map { it.wakeDate }.sorted()
        if (recentDates.isNotEmpty()) recomputeAnalysesBatch(recentDates)
        refreshHomeWidgets()
    }

    suspend fun exportClinicalOsaSummary(): Result<ExportedBackupFile> = withContext(Dispatchers.IO) {
        runCatching {
            val analyses = analysisDao.getRecentAnalyses(14).map { it.toDomain() }
            val summaries = healthDao.getRecentSummaries(14)
            val md = geminiAdvisorService.buildClinicalOsaSummaryMarkdown(analyses, summaries)
            val dir = File(context.cacheDir, "backups").apply { mkdirs() }
            val fileName = "Sleepwell_OSA_Summary_${LocalDate.now()}.md"
            val file = File(dir, fileName).apply { writeText(md, Charsets.UTF_8) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            ExportedBackupFile(file, uri, "text/markdown", fileName)
        }
    }

    suspend fun ensureMorningReportAndNotify(wakeDate: String): AdvisorDailyReport? = withContext(Dispatchers.IO) {
        // Auto-classify last night's audio clips via cloud multimodal AI only when a Gemini backend is active
        if (prefs.isAiConfigured() && prefs.getAiProvider().supportsMultimodalAudio) {
            val pendingClips = audioDao.getClipsForDate(wakeDate).filter { it.aiSoundType == null }
            if (pendingClips.isNotEmpty()) runCatching { runBatchAudioAiClassification(wakeDate) }
        }

        val analysis = analysisDao.getAnalysis(wakeDate)?.toDomain() ?: recomputeAnalysisForDate(wakeDate) ?: return@withContext null
        val existing = analysisDao.getReport(wakeDate)?.toDomain()
        val report = if (existing != null && existing.modelUsed != "local-deterministic-fallback") existing else {
            generateMorningAdvisorReport(wakeDate).getOrElse {
                val rec = healthDao.getDailyRecord(wakeDate)?.toDomain() ?: return@withContext null
                val td = LocalDate.parse(wakeDate)
                val tags = tagDao.getTagsInDateRange(td.minusDays(2).toString(), wakeDate).map { it.toDomain() }
                geminiAdvisorService.buildOfflineFallbackReport(rec, analysis, tags).also {
                    analysisDao.upsertReport(AdvisorReportEntity.fromDomain(it))
                }
            }
        }
        syncCoachRemindersWithAnalysis(analysis, report)
        MorningBriefNotifier.show(context, analysis, report, isPreview = false)
        report
    }

    suspend fun sendTestMorningBriefNotification(): Result<String> = withContext(Dispatchers.IO) {
        if (!MorningBriefNotifier.hasPermission(context)) return@withContext Result.failure(IllegalStateException("尚未开启通知权限，请在系统设置中允许「佳眠」发送通知。"))
        val wakeDate = getLatestWakeDateOrToday()
        val analysis = analysisDao.getAnalysis(wakeDate)?.toDomain() ?: recomputeAnalysisForDate(wakeDate)
            ?: return@withContext Result.failure(IllegalStateException("本地还没有睡眠记录，请先同步佳明后再测试。"))
        val report = analysisDao.getReport(wakeDate)?.toDomain()
        if (MorningBriefNotifier.show(context, analysis, report, isPreview = true)) Result.success("已发送早报预览（$wakeDate），请下拉通知栏查看")
        else Result.failure(IllegalStateException("通知发送被系统拦截，请检查通知开关。"))
    }

    suspend fun sendTestCoachReminder(isBedtime: Boolean): Result<String> = withContext(Dispatchers.IO) {
        if (!MorningBriefNotifier.hasPermission(context)) return@withContext Result.failure(IllegalStateException("尚未开启通知权限。"))
        val action = if (isBedtime) CoachReminderScheduler.ACTION_BEDTIME_REMINDER else CoachReminderScheduler.ACTION_CAFFEINE_REMINDER
        if (CoachReminderScheduler.showCoachNotification(context, action, prefs, isPreview = true)) {
            Result.success("已发送${if (isBedtime) "「该睡觉了」" else "「停茶/停咖啡」"}提醒预览")
        } else Result.failure(IllegalStateException("通知被拦截，请检查渠道开关。"))
    }

    suspend fun answerConfirmationQuestion(wakeDate: String, option: ConfirmationOption) = withContext(Dispatchers.IO) {
        analysisDao.markConfirmationAnswered(wakeDate, option.label)
        val tagType = runCatching { StandardTagType.valueOf(option.mappedTagType) }.getOrDefault(StandardTagType.CUSTOM)
        val tagDate = runCatching { LocalDate.parse(wakeDate).minusDays(1) }.getOrDefault(LocalDate.now())
        tagDao.upsertTag(
            MicroTagEntity.fromDomain(
                MicroTag(UUID.randomUUID().toString(), tagDate.toString(), null, System.currentTimeMillis(), tagType, "AI确认 · ${option.label}", option.label, TagSource.AI_CONFIRMATION)
            )
        )
    }

    /** Persists user message, streams real-time tokens via [onPartialText], then persists full reply. */
    suspend fun sendAdvisorFollowUpStreaming(
        wakeDate: String,
        userQuestion: String,
        onPartialText: (String) -> Unit
    ): Result<AdvisorChatMessage> = withContext(Dispatchers.IO) {
        val clean = userQuestion.trim()
        if (clean.isEmpty()) return@withContext Result.failure(IllegalArgumentException("问题不能为空"))

        val userMsg = AdvisorChatMessage(UUID.randomUUID().toString(), wakeDate, "USER", clean)
        analysisDao.insertChatMessage(AdvisorChatEntity.fromDomain(userMsg))

        val history = analysisDao.getChatMessages(wakeDate).map { it.toDomain() }.filter { it.id != userMsg.id }
        val summaries = healthDao.getRecentSummaries(30)
        val analyses = analysisDao.getRecentAnalyses(30).map { it.toDomain() }
        val today = LocalDate.now()
        val recentActs = healthDao.getActivitiesInRange(today.minusDays(7).toString(), today.toString()).map { it.toDomain() }
        val tags = tagDao.getTagsSince(System.currentTimeMillis() - 30L * 24 * 3600_000L).map { it.toDomain() }
        val latestReport = analysisDao.getReport(wakeDate)?.toDomain()

        runCatching {
            val sb = StringBuilder()
            geminiAdvisorService.streamFollowUp(
                prefs.getAdvisorModel(), wakeDate, clean, history, summaries, analyses, recentActs, tags, latestReport
            ).collect { chunk ->
                sb.append(chunk)
                onPartialText(sb.toString())
            }
            val finalText = sb.toString().replace("\r\n", "\n").replace(Regex("\n{3,}"), "\n\n").trim()
            val reply = AdvisorChatMessage(UUID.randomUUID().toString(), wakeDate, "MODEL", finalText)
            analysisDao.insertChatMessage(AdvisorChatEntity.fromDomain(reply))
            reply
        }
    }

    suspend fun testAiConnectivity(): Result<String> = geminiProxyClient.checkHealth(prefs.getAdvisorModel())

    suspend fun testWorkerConnectivity(): Result<String> = testAiConnectivity()

    // ==================== 5. Backup, Demo Data & Atomic Wipe ====================

    suspend fun exportBackup(asZip: Boolean): Result<ExportedBackupFile> = backupManager.exportBackup(asZip)

    suspend fun importBackupUri(uri: Uri): Result<BackupImportSummary> {
        val result = backupManager.importFromUri(uri)
        if (result.isSuccess) {
            val dates = healthDao.getRecentSummaries(30).map { it.wakeDate }
            if (dates.isNotEmpty()) recomputeAnalysesBatch(dates)
            refreshHomeWidgets()
        }
        return result
    }

    suspend fun populateDeveloperDemoData(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val ds = DemoDataGenerator.generate21DayDataset()
            database.withTransaction {
                healthDao.upsertDailyRecords(ds.dailyRecords.map { DailyHealthEntity.fromDomain(it) })
                healthDao.upsertActivities(ds.activities.map { ActivityEntity.fromDomain(it) })
                audioDao.upsertClips(ds.clips.map { AudioClipEntity.fromDomain(it) })
                tagDao.upsertTags(ds.tags.map { MicroTagEntity.fromDomain(it) })
                tagDao.upsertCheckIns(ds.checkIns.map { SubjectiveCheckInEntity.fromDomain(it) })
            }
            val dates = ds.dailyRecords.map { it.wakeDate }.sorted()
            recomputeAnalysesBatch(dates)
            val latestDate = dates.last()
            analysisDao.getAnalysis(latestDate)?.toDomain()?.let { latestAn ->
                val fb = geminiAdvisorService.buildOfflineFallbackReport(ds.dailyRecords.last(), latestAn, ds.tags.takeLast(2))
                analysisDao.upsertReport(AdvisorReportEntity.fromDomain(fb))
            }
            prefs.setDeveloperDemoModeEnabled(true)
            refreshHomeWidgets()
            latestDate
        }
    }

    suspend fun clearAllLocalData() = withContext(Dispatchers.IO) {
        database.withTransaction {
            healthDao.clearAllDailyRecords()
            healthDao.clearAllActivities()
            audioDao.clearAllClips()
            tagDao.clearAllTags()
            tagDao.clearAllCheckIns()
            analysisDao.clearAllAnalyses()
            analysisDao.clearAllReports()
            analysisDao.clearAllWeeklyReports()
            analysisDao.clearAllChatMessages()
            analysisDao.clearAllRawLogs()
        }
        // Also remove orphaned .m4a files on disk so private storage stays clean
        runCatching { File(context.filesDir, "snore_clips").listFiles()?.forEach { it.delete() } }
        prefs.setDeveloperDemoModeEnabled(false)
        prefs.setLastNotifiedBriefDate("")
        refreshHomeWidgets()
    }

    suspend fun refreshHomeWidgets() {
        runCatching { SleepPulseGlanceWidget().updateAll(context) }
    }
}
