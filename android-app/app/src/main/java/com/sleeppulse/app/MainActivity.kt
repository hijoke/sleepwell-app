package com.sleeppulse.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sleeppulse.app.ui.components.CoachChatOverlay
import com.sleeppulse.app.ui.screens.NightAndTagsScreen
import com.sleeppulse.app.ui.screens.SettingsScreen
import com.sleeppulse.app.ui.screens.TodayAdvisorScreen
import com.sleeppulse.app.ui.screens.TrendsScreen
import com.sleeppulse.app.ui.theme.AppTheme
import com.sleeppulse.app.ui.theme.SleepPulseTheme
import com.sleeppulse.app.ui.viewmodel.SleepPulseViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as SleepPulseApp).container

        setContent {
            val vm: SleepPulseViewModel = viewModel(
                factory = SleepPulseViewModel.Factory(
                    context = applicationContext,
                    repository = container.repository,
                    player = container.audioClipPlayer
                )
            )
            val settings by vm.settings.collectAsStateWithLifecycle()
            SleepPulseTheme(themeMode = settings.themeMode) {
                SleepPulseRootScreen(vm)
            }
        }
    }
}

private data class BottomTab(val label: String, val icon: ImageVector)

@Composable
private fun SleepPulseRootScreen(vm: SleepPulseViewModel) {
    val context = LocalContext.current
    val c = AppTheme.colors
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showChatOverlay by rememberSaveable { mutableStateOf(false) }

    val wakeDate by vm.activeWakeDate.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        vm.snackbarMessage.collect { raw ->
            val concise = raw.replace(Regex("\\s+"), " ").trim().let {
                if (it.length > 140) it.take(137) + "..." else it
            }
            snackbarHostState.showSnackbar(concise)
        }
    }
    LaunchedEffect(Unit) {
        vm.shareFileEvent.collect { exported ->
            context.startActivity(Intent.createChooser(vm.buildShareIntent(exported), "分享 佳眠 Sleepwell 文件"))
        }
    }

    val tabs = remember {
        listOf(
            BottomTab("今日教练", Icons.Rounded.AutoAwesome),
            BottomTab("夜间与标签", Icons.Rounded.Bedtime),
            BottomTab("趋势与周报", Icons.AutoMirrored.Rounded.ShowChart)
        )
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = c.background,
            snackbarHost = {
                SnackbarHost(snackbarHostState) { data ->
                    val bg = if (c.isDark) Color(0xFF282D3B) else Color(0xFF2B2A28)
                    val fg = Color(0xFFFAF8F4)
                    Snackbar(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        shape = RoundedCornerShape(16.dp),
                        containerColor = bg,
                        contentColor = fg,
                        action = {
                            TextButton(onClick = { data.dismiss() }) {
                                Text("知道了", color = Color(0xFF9CD4AF))
                            }
                        }
                    ) {
                        Text(
                            text = data.visuals.message,
                            color = fg,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            },
            bottomBar = {
                NavigationBar(containerColor = c.surface, contentColor = c.inkPrimary) {
                    tabs.forEachIndexed { idx, tab ->
                        NavigationBarItem(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = c.accentSageDark,
                                selectedTextColor = c.inkPrimary,
                                indicatorColor = c.surfaceSage,
                                unselectedIconColor = c.inkMuted,
                                unselectedTextColor = c.inkMuted
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            // Screen-scoped state collection prevents 12fps audio ticks from recomposing Today or Trends!
            Box(Modifier.padding(innerPadding).fillMaxSize()) {
                when (selectedTab) {
                    0 -> {
                        val availableDates by vm.availableWakeDates.collectAsStateWithLifecycle()
                        val health by vm.todayHealthRecord.collectAsStateWithLifecycle()
                        val analysis by vm.todayAnalysis.collectAsStateWithLifecycle()
                        val report by vm.todayReport.collectAsStateWithLifecycle()
                        val checkIn by vm.todayCheckIn.collectAsStateWithLifecycle()
                        val chats by vm.chatMessages.collectAsStateWithLifecycle()
                        TodayAdvisorScreen(
                            wakeDate = wakeDate,
                            availableWakeDates = availableDates,
                            healthRecord = health,
                            analysis = analysis,
                            report = report,
                            checkIn = checkIn,
                            chatMessages = chats,
                            settings = settings,
                            isSyncingGarmin = busy.isSyncingGarmin,
                            isGeneratingAdvisor = busy.isGeneratingAdvisor,
                            onPullRefreshSync = { vm.syncGarmin(3) },
                            onStepWakeDate = vm::stepWakeDate,
                            onSelectSubjectiveScore = vm::recordSubjectiveScore,
                            onGenerateAdvisorReport = vm::generateDailyAdvisorReport,
                            onAnswerConfirmation = vm::answerConfirmationQuestion,
                            onOpenChat = { showChatOverlay = true },
                            onOpenSettings = { showSettings = true },
                            onCycleTheme = vm::cycleThemeMode,
                            onExportClinicalOsa = vm::exportClinicalOsaSummary,
                            onGenerateDemoData = vm::generateDeveloper21DayDemoData
                        )
                    }
                    1 -> {
                        val health by vm.todayHealthRecord.collectAsStateWithLifecycle()
                        val analysis by vm.todayAnalysis.collectAsStateWithLifecycle()
                        val selectedClips by vm.selectedDateAudioClips.collectAsStateWithLifecycle()
                        val recentClips by vm.recentAudioClips.collectAsStateWithLifecycle()
                        val recentTags by vm.recentMicroTags.collectAsStateWithLifecycle()
                        NightAndTagsScreen(
                            activeWakeDate = wakeDate,
                            activeHealthRecord = health,
                            activeAnalysis = analysis,
                            monitorStateFlow = vm.audioMonitorState,
                            playbackStateFlow = vm.audioPlaybackState,
                            settings = settings,
                            selectedDateClips = selectedClips,
                            allRecentClips = recentClips,
                            tags = recentTags,
                            isAnalyzingAudio = busy.isAnalyzingAudio,
                            onSelectDelayMinutes = vm::updateAudioDelayMinutes,
                            onSelectSensitivity = vm::updateAudioSensitivity,
                            onStartMonitor = vm::startNightAudioMonitor,
                            onStopMonitor = vm::stopNightAudioMonitor,
                            onTogglePlayClip = vm::togglePlayClip,
                            onLabelClipSpeaker = vm::labelClipSpeaker,
                            onTogglePinClip = vm::togglePinClip,
                            onRunBatchAudioAi = vm::alignClipsAndRunAudioAi,
                            onAlignWithWatch = vm::alignClipsWithWatchOnly,
                            onSubmitNaturalLanguageTags = vm::submitNaturalLanguageTagLine,
                            onTapQuickPill = vm::tapQuickPillTag,
                            onDeleteTag = vm::deleteMicroTag
                        )
                    }
                    else -> {
                        val health by vm.todayHealthRecord.collectAsStateWithLifecycle()
                        val summaries by vm.recentHealthSummaries.collectAsStateWithLifecycle()
                        val analysis by vm.todayAnalysis.collectAsStateWithLifecycle()
                        val weeklyReport by vm.latestWeeklyReport.collectAsStateWithLifecycle()
                        val tagImpacts by vm.personalTagImpacts.collectAsStateWithLifecycle()
                        TrendsScreen(
                            activeHealthRecord = health,
                            recentSummaries = summaries,
                            latestAnalysis = analysis,
                            latestWeeklyReport = weeklyReport,
                            personalTagImpacts = tagImpacts,
                            calibration = settings.calibration,
                            isGeneratingWeekly = busy.isGeneratingWeekly,
                            isCalibratingLocal = busy.isCalibratingLocal,
                            onGenerateWeeklyReport = vm::generateWeeklyHealthReport,
                            onCalibrateLocalWithAi = vm::calibrateLocalEngineWithAi,
                            onResetCalibration = vm::resetLocalCalibration
                        )
                    }
                }
            }
        }

        // Full-screen Settings overlay (keeps bottom bar hidden cleanly)
        if (showSettings) {
            val rawLogs by vm.rawSyncLogs.collectAsStateWithLifecycle()
            SettingsScreen(
                settings = settings,
                busy = busy,
                rawSyncLogs = rawLogs,
                onLoadProviderDraft = vm::getProviderDraft,
                onSaveAiSettings = vm::saveAiProviderSettings,
                onTestAiConnectivity = vm::testAiConnectivity,
                onSaveGarminSettings = vm::saveGarminSettings,
                onSyncGarmin = vm::syncGarmin,
                onSetThemeMode = vm::setThemeMode,
                onSetYamnetEnabled = vm::setYamnetEnabled,
                onSetMaxMonitorHours = vm::setMaxMonitorHours,
                onSetAutoSync = vm::setAutoSyncEnabled,
                onSetAutoMorningBrief = vm::setAutoMorningBriefEnabled,
                onSetBedtimeReminder = vm::setBedtimeReminderEnabled,
                onSetCaffeineReminder = vm::setCaffeineReminderEnabled,
                onSetBedtimeLeadMinutes = vm::setBedtimeLeadMinutes,
                onTestMorningBrief = vm::triggerTestMorningBriefNotification,
                onTestBedtimeReminder = vm::triggerTestBedtimeReminder,
                onTestCaffeineReminder = vm::triggerTestCaffeineReminder,
                onExportJsonBackup = { vm.exportBackup(asZip = false) },
                onExportZipBackup = { vm.exportBackup(asZip = true) },
                onImportBackupUri = vm::importBackupUri,
                onExportClinicalOsa = vm::exportClinicalOsaSummary,
                onGenerateDemoData = vm::generateDeveloper21DayDemoData,
                onClearAllData = vm::clearAllLocalData,
                onClose = { showSettings = false }
            )
        }

        // True in-Activity full-screen Chat Overlay (fixes OEM IME gap & bottom clipping completely!)
        if (showChatOverlay) {
            val chats by vm.chatMessages.collectAsStateWithLifecycle()
            val draft by vm.streamingChatDraft.collectAsStateWithLifecycle()
            CoachChatOverlay(
                wakeDate = wakeDate,
                providerBadge = "${settings.aiProvider.shortZh} · ${settings.advisorModel}",
                messages = chats,
                streamingDraft = draft,
                isSending = busy.isSendingChat,
                onSendQuestion = vm::sendChatQuestion,
                onClose = { showChatOverlay = false }
            )
        }
    }
}
