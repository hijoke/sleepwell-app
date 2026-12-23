package com.sleeppulse.app.ui.viewmodel

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sleeppulse.app.audio.AudioClipPlayer
import com.sleeppulse.app.audio.AudioPlaybackState
import com.sleeppulse.app.audio.NightAudioMonitorService
import com.sleeppulse.app.data.adapter.GarminRegion
import com.sleeppulse.app.data.backup.ExportedBackupFile
import com.sleeppulse.app.data.prefs.ThemeMode
import com.sleeppulse.app.data.remote.AiProvider
import com.sleeppulse.app.data.repository.SleepPulseRepository
import com.sleeppulse.app.domain.model.AdvisorChatMessage
import com.sleeppulse.app.domain.model.AdvisorDailyReport
import com.sleeppulse.app.domain.model.AudioMonitorState
import com.sleeppulse.app.domain.model.ConfirmationOption
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.DailyHealthSummary
import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.PersonalTagImpact
import com.sleeppulse.app.domain.model.RawApiDebugSnapshot
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SnoreSensitivity
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.StandardTagType
import com.sleeppulse.app.domain.model.SubjectiveCheckIn
import com.sleeppulse.app.domain.model.WeeklyHealthReport
import com.sleeppulse.app.worker.CoachReminderScheduler
import com.sleeppulse.app.worker.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

data class ProviderDraft(
    val provider: AiProvider,
    val baseUrl: String,
    val apiKey: String,
    val model: String
)

data class SettingsFormState(
    val garminRegion: GarminRegion = GarminRegion.CN,
    val garminApiKey: String = "",
    val aiProvider: AiProvider = AiProvider.GEMINI_WORKER,
    val aiBaseUrl: String = "",
    val aiApiKey: String = "",
    val advisorModel: String = AiProvider.GEMINI_WORKER.defaultModel,
    val audioModel: String = AiProvider.GEMINI_WORKER.defaultModel,
    val isAiConfigured: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.AUTO_NIGHT,
    val yamnetEnabled: Boolean = true,
    val maxMonitorHours: Int = 10,
    val audioDelayMinutes: Int = 15,
    val audioSensitivity: SnoreSensitivity = SnoreSensitivity.MEDIUM,
    val autoSyncEnabled: Boolean = true,
    val autoMorningBriefEnabled: Boolean = true,
    val bedtimeReminderEnabled: Boolean = true,
    val caffeineReminderEnabled: Boolean = true,
    val bedtimeLeadMinutes: Int = 30,
    val customQuickTags: List<String> = emptyList(),
    val calibration: com.sleeppulse.app.domain.model.PersonalCalibrationProfile = com.sleeppulse.app.domain.model.PersonalCalibrationProfile(),
    val lastSyncEpochMs: Long = 0L,
    val lastMonitorSummary: String = "",
    val backupAiProvidersCount: Int = 0,
    val demoModeEnabled: Boolean = false
)

data class BusyFlags(
    val isSyncingGarmin: Boolean = false,
    val isGeneratingAdvisor: Boolean = false,
    val isGeneratingWeekly: Boolean = false,
    val isCalibratingLocal: Boolean = false,
    val isAnalyzingAudio: Boolean = false,
    val isSendingChat: Boolean = false,
    val isTestingAi: Boolean = false,
    val isExportingBackup: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class SleepPulseViewModel(
    private val appContext: Context,
    private val repository: SleepPulseRepository,
    val audioClipPlayer: AudioClipPlayer
) : ViewModel() {

    private val _activeWakeDate = MutableStateFlow(LocalDate.now().toString())
    val activeWakeDate: StateFlow<String> = _activeWakeDate.asStateFlow()

    val availableWakeDates: StateFlow<List<String>> =
        repository.observeAvailableWakeDates().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _busy = MutableStateFlow(BusyFlags())
    val busy: StateFlow<BusyFlags> = _busy.asStateFlow()

    private val _settings = MutableStateFlow(loadSettingsFromPrefs())
    val settings: StateFlow<SettingsFormState> = _settings.asStateFlow()

    private val _streamingChatDraft = MutableStateFlow<String?>(null)
    val streamingChatDraft: StateFlow<String?> = _streamingChatDraft.asStateFlow()

    private val _snackbarMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessage: SharedFlow<String> = _snackbarMessage.asSharedFlow()

    private val _shareFileEvent = MutableSharedFlow<ExportedBackupFile>(extraBufferCapacity = 2)
    val shareFileEvent: SharedFlow<ExportedBackupFile> = _shareFileEvent.asSharedFlow()

    // Lightweight 30-day projections (skips 7 heavy JSON curve columns!)
    val recentHealthSummaries: StateFlow<List<DailyHealthSummary>> =
        repository.observeRecentHealthSummaries(30).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentAnalyses: StateFlow<List<DailyAnalysisResult>> =
        repository.observeRecentAnalyses(30).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val latestWeeklyReport: StateFlow<WeeklyHealthReport?> =
        repository.observeLatestWeeklyReport().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val todayHealthRecord: StateFlow<DailyHealthRecord?> =
        _activeWakeDate.flatMapLatest { repository.observeDailyHealthRecord(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val todayAnalysis: StateFlow<DailyAnalysisResult?> =
        _activeWakeDate.flatMapLatest { repository.observeAnalysis(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val todayReport: StateFlow<AdvisorDailyReport?> =
        _activeWakeDate.flatMapLatest { repository.observeAdvisorReport(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val todayCheckIn: StateFlow<SubjectiveCheckIn?> =
        _activeWakeDate.flatMapLatest { repository.observeSubjectiveCheckIn(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val chatMessages: StateFlow<List<AdvisorChatMessage>> =
        _activeWakeDate.flatMapLatest { repository.observeChatMessages(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedDateAudioClips: StateFlow<List<SnoreClip>> =
        _activeWakeDate.flatMapLatest { repository.observeClipsForDate(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentAudioClips: StateFlow<List<SnoreClip>> =
        repository.observeRecentClips(80).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentMicroTags: StateFlow<List<MicroTag>> =
        repository.observeRecentTags(100).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val personalTagImpacts: StateFlow<List<PersonalTagImpact>> =
        combine(recentHealthSummaries, recentMicroTags) { summaries, tags ->
            repository.computePersonalTagImpacts(summaries, tags)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val rawSyncLogs: StateFlow<List<RawApiDebugSnapshot>> =
        repository.observeRawSyncLogs(40).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val audioMonitorState: StateFlow<AudioMonitorState> = NightAudioMonitorService.monitorState
    val audioPlaybackState: StateFlow<AudioPlaybackState> = audioClipPlayer.state

    init {
        viewModelScope.launch { _activeWakeDate.value = repository.getLatestWakeDateOrToday() }
    }

    private fun loadSettingsFromPrefs(): SettingsFormState {
        val p = repository.prefs
        val provider = p.getAiProvider()
        return SettingsFormState(
            garminRegion = p.getGarminRegion(),
            garminApiKey = p.getGarminApiKey(),
            aiProvider = provider,
            aiBaseUrl = p.getProviderBaseUrl(provider),
            aiApiKey = p.getProviderApiKey(provider),
            advisorModel = p.getProviderModel(provider),
            audioModel = p.getAudioModel(),
            isAiConfigured = p.isAiConfigured(provider),
            themeMode = p.getThemeMode(),
            yamnetEnabled = p.isYamnetEnabled(),
            maxMonitorHours = p.getMaxMonitorHours(),
            audioDelayMinutes = p.getAudioDelayMinutes(),
            audioSensitivity = p.getAudioSensitivity(),
            autoSyncEnabled = p.isAutoSyncEnabled(),
            autoMorningBriefEnabled = p.isAutoMorningBriefEnabled(),
            bedtimeReminderEnabled = p.isBedtimeReminderEnabled(),
            caffeineReminderEnabled = p.isCaffeineReminderEnabled(),
            bedtimeLeadMinutes = p.getBedtimeLeadMinutes().let { if (it <= 22) 15 else 30 },
            customQuickTags = p.getCustomQuickTags(),
            calibration = p.getPersonalCalibration(),
            lastSyncEpochMs = p.getLastSyncEpochMs(),
            lastMonitorSummary = p.getLastMonitorSummary(),
            backupAiProvidersCount = p.getConfiguredBackupProviders(provider).size,
            demoModeEnabled = p.isDeveloperDemoModeEnabled()
        )
    }

    fun getProviderDraft(provider: AiProvider): ProviderDraft {
        val p = repository.prefs
        return ProviderDraft(
            provider = provider,
            baseUrl = p.getProviderBaseUrl(provider),
            apiKey = p.getProviderApiKey(provider),
            model = p.getProviderModel(provider)
        )
    }

    // ==================== Date Navigation ====================

    fun selectWakeDate(date: String) { if (date.isNotBlank()) _activeWakeDate.value = date }

    fun stepWakeDate(older: Boolean) {
        val dates = availableWakeDates.value
        if (dates.isEmpty()) return
        val idx = dates.indexOf(_activeWakeDate.value)
        val next = when {
            idx < 0 -> 0
            older -> (idx + 1).coerceAtMost(dates.lastIndex)
            else -> (idx - 1).coerceAtLeast(0)
        }
        _activeWakeDate.value = dates[next]
    }

    // ==================== Today & Coach Actions ====================

    fun recordSubjectiveScore(score: Int) = viewModelScope.launch {
        repository.recordSubjectiveCheckIn(_activeWakeDate.value, score)
        _snackbarMessage.tryEmit("已记录体感：${SubjectiveCheckIn.labelForScore(score)}")
    }

    fun generateDailyAdvisorReport() {
        if (_busy.value.isGeneratingAdvisor) return
        viewModelScope.launch {
            _busy.update { it.copy(isGeneratingAdvisor = true) }
            val date = _activeWakeDate.value
            val result = repository.generateMorningAdvisorReport(date)
            _busy.update { it.copy(isGeneratingAdvisor = false) }
            result.onSuccess { report ->
                val src = if (report.modelUsed == "local-deterministic-fallback") "本地白话引擎"
                else "${repository.prefs.getAiProvider().shortZh} · ${report.modelUsed}"
                _snackbarMessage.tryEmit("已更新 $date 诊断（$src）")
            }.onFailure { _snackbarMessage.tryEmit(it.message ?: "生成睡眠教练报告失败") }
        }
    }

    fun generateWeeklyHealthReport() {
        if (_busy.value.isGeneratingWeekly) return
        viewModelScope.launch {
            _busy.update { it.copy(isGeneratingWeekly = true) }
            val result = repository.generateWeeklyHealthReport()
            _busy.update { it.copy(isGeneratingWeekly = false) }
            result.onSuccess { _snackbarMessage.tryEmit("已生成本周睡眠训练复盘周报") }
                .onFailure { _snackbarMessage.tryEmit(it.message ?: "生成周报失败，请检查 AI 配置") }
        }
    }

    fun calibrateLocalEngineWithAi() {
        if (_busy.value.isCalibratingLocal) return
        viewModelScope.launch {
            _busy.update { it.copy(isCalibratingLocal = true) }
            val res = repository.calibrateLocalEngineWithAi()
            _busy.update { it.copy(isCalibratingLocal = false) }
            res.onSuccess { cal ->
                _settings.value = loadSettingsFromPrefs()
                _snackbarMessage.tryEmit("AI 已校准本地引擎并重算近 14 天指标（停茶提前 ${cal.caffeineLeadHours}h）")
            }.onFailure { _snackbarMessage.tryEmit(it.message ?: "AI 反哺校准失败") }
        }
    }

    fun resetLocalCalibration() = viewModelScope.launch {
        repository.resetPersonalCalibration()
        _settings.value = loadSettingsFromPrefs()
        _snackbarMessage.tryEmit("已恢复本地算法默认参数并重算指标")
    }

    fun exportClinicalOsaSummary() = viewModelScope.launch {
        repository.exportClinicalOsaSummary()
            .onSuccess { _shareFileEvent.tryEmit(it) }
            .onFailure { _snackbarMessage.tryEmit("导出就诊参考摘要失败：${it.message}") }
    }

    fun answerConfirmationQuestion(option: ConfirmationOption) = viewModelScope.launch {
        repository.answerConfirmationQuestion(_activeWakeDate.value, option)
        _snackbarMessage.tryEmit("已将「${option.label}」回写微标签库")
    }

    fun sendChatQuestion(question: String) {
        if (_busy.value.isSendingChat || question.isBlank()) return
        viewModelScope.launch {
            _busy.update { it.copy(isSendingChat = true) }
            _streamingChatDraft.value = ""
            val result = repository.sendAdvisorFollowUpStreaming(_activeWakeDate.value, question) { partial ->
                _streamingChatDraft.value = partial
            }
            _streamingChatDraft.value = null
            _busy.update { it.copy(isSendingChat = false) }
            result.onFailure { _snackbarMessage.tryEmit(it.message ?: "追问失败，请检查 AI 接口配置") }
        }
    }

    // ==================== Night Audio & Micro-Tag Actions ====================

    fun updateAudioDelayMinutes(minutes: Int) {
        repository.prefs.setAudioDelayMinutes(minutes)
        _settings.update { it.copy(audioDelayMinutes = minutes) }
    }

    fun updateAudioSensitivity(sensitivity: SnoreSensitivity) {
        repository.prefs.setAudioSensitivity(sensitivity)
        _settings.update { it.copy(audioSensitivity = sensitivity) }
    }

    fun setYamnetEnabled(enabled: Boolean) {
        repository.prefs.setYamnetEnabled(enabled)
        _settings.update { it.copy(yamnetEnabled = enabled) }
    }

    fun setMaxMonitorHours(hours: Int) {
        repository.prefs.setMaxMonitorHours(hours)
        _settings.update { it.copy(maxMonitorHours = hours) }
    }

    fun startNightAudioMonitor() {
        val cfg = _settings.value
        NightAudioMonitorService.start(appContext, cfg.audioDelayMinutes, cfg.audioSensitivity)
        _snackbarMessage.tryEmit(
            if (cfg.audioDelayMinutes > 0) "已启动夜间监测（${cfg.audioDelayMinutes} 分钟后开录 · YAMNet 降噪）"
            else "已立即启动低功耗夜间监测（YAMNet + 呼吸停顿筛查）"
        )
    }

    fun stopNightAudioMonitor() {
        NightAudioMonitorService.stop(appContext)
        _snackbarMessage.tryEmit("已停止夜间声学监测")
        viewModelScope.launch {
            kotlinx.coroutines.delay(500L)
            _settings.update { it.copy(lastMonitorSummary = repository.prefs.getLastMonitorSummary()) }
        }
    }

    fun togglePlayClip(clip: SnoreClip) = audioClipPlayer.togglePlay(clip.id, clip.filePath)

    fun labelClipSpeaker(clipId: String, speaker: SpeakerLabel?) = viewModelScope.launch {
        repository.labelAudioClip(clipId, speaker, wakeDate = _activeWakeDate.value)
        _snackbarMessage.tryEmit(
            when (speaker) {
                SpeakerLabel.SELF -> "已标为[是我]，本地声纹库已学习"
                SpeakerLabel.PARTNER -> "已标为[伴侣]，已排除本人统计"
                SpeakerLabel.ENVIRONMENT -> "已标为[环境噪音]并排除"
                else -> "已清除人工标注"
            }
        )
    }

    fun togglePinClip(clip: SnoreClip) = viewModelScope.launch {
        repository.togglePinClip(clip.id, !clip.isPinned)
        _snackbarMessage.tryEmit(if (!clip.isPinned) "已收藏（永久保留）" else "已取消收藏")
    }

    fun toggleReferenceClip(clip: SnoreClip) = viewModelScope.launch {
        repository.toggleReferenceClip(clip.id, !clip.isReferenceSample)
        _snackbarMessage.tryEmit(if (!clip.isReferenceSample) "已设为声纹参考样本" else "已取消声纹参考")
    }

    fun alignClipsAndRunAudioAi() {
        if (_busy.value.isAnalyzingAudio) return
        viewModelScope.launch {
            _busy.update { it.copy(isAnalyzingAudio = true) }
            val result = repository.runBatchAudioAiClassification(_activeWakeDate.value)
            _busy.update { it.copy(isAnalyzingAudio = false) }
            result.onSuccess { _snackbarMessage.tryEmit("已完成 $it 条高优先切片的云端声纹与呼吸复核") }
                .onFailure { _snackbarMessage.tryEmit(it.message ?: "音频云端复核失败") }
        }
    }

    fun alignClipsWithWatchOnly() = viewModelScope.launch {
        val date = _activeWakeDate.value
        repository.alignAudioWithWatch(date)
        repository.recomputeAnalysisForDate(date)
        _snackbarMessage.tryEmit("已按手表睡眠/惊醒时间轴完成音频交叉对齐")
    }

    fun submitNaturalLanguageTagLine(rawLine: String) {
        if (rawLine.isBlank()) return
        viewModelScope.launch {
            val added = repository.addNaturalLanguageTags(rawLine)
            if (added.isNotEmpty()) _snackbarMessage.tryEmit("已解析并记录 ${added.size} 条微标签")
        }
    }

    fun tapQuickPillTag(label: String, type: StandardTagType? = null) = viewModelScope.launch {
        repository.addQuickPillTag(label, type)
        _snackbarMessage.tryEmit("已记录：$label")
    }

    fun addCustomQuickPill(label: String) {
        val clean = label.trim()
        if (clean.isEmpty()) return
        val next = (_settings.value.customQuickTags + clean).distinct().take(12)
        repository.prefs.setCustomQuickTags(next)
        _settings.update { it.copy(customQuickTags = next) }
    }

    fun deleteMicroTag(tagId: String) = viewModelScope.launch { repository.deleteTag(tagId) }

    // ==================== Sync, Multi-Provider AI, Theme & Settings ====================

    fun syncGarmin(daysBack: Int) {
        if (_busy.value.isSyncingGarmin) return
        viewModelScope.launch {
            _busy.update { it.copy(isSyncingGarmin = true) }
            val result = repository.syncGarminRange(daysBack)
            _busy.update { it.copy(isSyncingGarmin = false) }
            result.onSuccess { out ->
                out.latestWakeDate?.let { _activeWakeDate.value = it }
                _settings.value = loadSettingsFromPrefs()
                val warn = out.warnings.firstOrNull()?.let { "（$it）" }.orEmpty()
                _snackbarMessage.tryEmit("同步成功：${out.syncedDays} 天记录、${out.syncedActivities} 条运动$warn")
            }.onFailure { _snackbarMessage.tryEmit(it.message ?: "佳明同步失败，可在设置里查看原始 JSON 日志") }
        }
    }

    fun saveGarminSettings(region: GarminRegion, garminApiKey: String) {
        runCatching {
            repository.prefs.setGarminRegion(region)
            repository.prefs.setGarminApiKey(garminApiKey)
            _settings.value = loadSettingsFromPrefs()
            _snackbarMessage.tryEmit("佳明凭证已通过 Android Keystore 硬件加密保存")
        }.onFailure { _snackbarMessage.tryEmit(it.message ?: "密钥加密保存失败") }
    }

    fun saveAiProviderSettings(
        provider: AiProvider,
        baseUrl: String,
        apiKey: String,
        advisorModel: String,
        audioModel: String
    ) {
        runCatching {
            val p = repository.prefs
            p.setAiProvider(provider)
            p.setProviderBaseUrl(provider, baseUrl)
            p.setProviderApiKey(provider, apiKey)
            p.setProviderModel(provider, advisorModel)
            if (provider.supportsMultimodalAudio) p.setAudioModel(audioModel)
            _settings.value = loadSettingsFromPrefs()
            _snackbarMessage.tryEmit("已切换并加密保存 ${provider.shortZh} 配置")
        }.onFailure { _snackbarMessage.tryEmit(it.message ?: "AI 密钥保存失败") }
    }

    fun setThemeMode(mode: ThemeMode) {
        repository.prefs.setThemeMode(mode)
        _settings.update { it.copy(themeMode = mode) }
    }

    fun cycleThemeMode() {
        val next = when (_settings.value.themeMode) {
            ThemeMode.AUTO_NIGHT -> ThemeMode.DARK
            ThemeMode.DARK -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.AUTO_NIGHT
        }
        setThemeMode(next)
        _snackbarMessage.tryEmit("主题已切换：${next.displayZh}")
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        repository.prefs.setAutoSyncEnabled(enabled)
        _settings.update { it.copy(autoSyncEnabled = enabled) }
        WorkScheduler.scheduleAll(appContext, enabled)
    }

    fun setAutoMorningBriefEnabled(enabled: Boolean) {
        repository.prefs.setAutoMorningBriefEnabled(enabled)
        _settings.update { it.copy(autoMorningBriefEnabled = enabled) }
    }

    fun setBedtimeReminderEnabled(enabled: Boolean) {
        repository.prefs.setBedtimeReminderEnabled(enabled)
        _settings.update { it.copy(bedtimeReminderEnabled = enabled) }
        CoachReminderScheduler.scheduleAll(appContext, repository.prefs)
    }

    fun setCaffeineReminderEnabled(enabled: Boolean) {
        repository.prefs.setCaffeineReminderEnabled(enabled)
        _settings.update { it.copy(caffeineReminderEnabled = enabled) }
        CoachReminderScheduler.scheduleAll(appContext, repository.prefs)
    }

    fun setBedtimeLeadMinutes(minutes: Int) {
        val clean = if (minutes <= 22) 15 else 30
        repository.prefs.setBedtimeLeadMinutes(clean)
        _settings.update { it.copy(bedtimeLeadMinutes = clean) }
        CoachReminderScheduler.scheduleAll(appContext, repository.prefs)
        val sched = CoachReminderScheduler.currentSchedule(repository.prefs)
        _snackbarMessage.tryEmit("已设为提前 ${clean} 分钟（${sched.windDownHm}）提醒放手机")
    }

    fun triggerTestMorningBriefNotification() = viewModelScope.launch {
        repository.sendTestMorningBriefNotification()
            .onSuccess { _snackbarMessage.tryEmit(it) }
            .onFailure { _snackbarMessage.tryEmit(it.message ?: "早报预览失败") }
    }

    fun triggerTestBedtimeReminder() = viewModelScope.launch {
        repository.sendTestCoachReminder(isBedtime = true)
            .onSuccess { _snackbarMessage.tryEmit(it) }
            .onFailure { _snackbarMessage.tryEmit(it.message ?: "睡前提醒预览失败") }
    }

    fun triggerTestCaffeineReminder() = viewModelScope.launch {
        repository.sendTestCoachReminder(isBedtime = false)
            .onSuccess { _snackbarMessage.tryEmit(it) }
            .onFailure { _snackbarMessage.tryEmit(it.message ?: "停茶提醒预览失败") }
    }

    fun testAiConnectivity() {
        if (_busy.value.isTestingAi) return
        viewModelScope.launch {
            _busy.update { it.copy(isTestingAi = true) }
            val res = repository.testAiConnectivity()
            _busy.update { it.copy(isTestingAi = false) }
            res.onSuccess { _snackbarMessage.tryEmit(it) }
                .onFailure { _snackbarMessage.tryEmit(it.message ?: "AI 连通测试失败") }
        }
    }

    fun exportBackup(asZip: Boolean) {
        if (_busy.value.isExportingBackup) return
        viewModelScope.launch {
            _busy.update { it.copy(isExportingBackup = true) }
            val res = repository.exportBackup(asZip)
            _busy.update { it.copy(isExportingBackup = false) }
            res.onSuccess { _shareFileEvent.tryEmit(it) }
                .onFailure { _snackbarMessage.tryEmit("导出失败：${it.message}") }
        }
    }

    fun importBackupUri(uri: Uri) = viewModelScope.launch {
        repository.importBackupUri(uri).onSuccess { s ->
            _activeWakeDate.value = repository.getLatestWakeDateOrToday()
            _settings.value = loadSettingsFromPrefs()
            _snackbarMessage.tryEmit("导入成功：${s.healthRecordsCount} 天记录、${s.microTagsCount} 条标签")
        }.onFailure { _snackbarMessage.tryEmit("导入失败：${it.message}") }
    }

    fun generateDeveloper21DayDemoData() = viewModelScope.launch {
        repository.populateDeveloperDemoData().onSuccess { latest ->
            _activeWakeDate.value = latest
            _settings.value = loadSettingsFromPrefs()
            _snackbarMessage.tryEmit("已生成 21 天演示数据（同步真实佳明时会自动清除）")
        }.onFailure { _snackbarMessage.tryEmit("生成演示数据失败：${it.message}") }
    }

    fun clearAllLocalData() = viewModelScope.launch {
        repository.clearAllLocalData()
        _activeWakeDate.value = LocalDate.now().toString()
        _settings.value = loadSettingsFromPrefs()
        _snackbarMessage.tryEmit("已清空本地健康数据、录音文件与复盘记录")
    }

    fun buildShareIntent(exported: ExportedBackupFile): Intent = Intent(Intent.ACTION_SEND).apply {
        type = exported.mimeType
        putExtra(Intent.EXTRA_STREAM, exported.shareUri)
        putExtra(Intent.EXTRA_SUBJECT, exported.fileName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    override fun onCleared() {
        audioClipPlayer.stop()
        super.onCleared()
    }

    class Factory(
        private val context: Context,
        private val repository: SleepPulseRepository,
        private val player: AudioClipPlayer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SleepPulseViewModel(context.applicationContext, repository, player) as T
    }
}
