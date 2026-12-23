package com.sleeppulse.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sleeppulse.app.audio.AudioPlaybackState
import com.sleeppulse.app.domain.model.AudioMonitorState
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SnoreSensitivity
import com.sleeppulse.app.domain.model.SoundType
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.StandardTagType
import com.sleeppulse.app.domain.model.WatchContext
import com.sleeppulse.app.ui.components.LiveWaveformBar
import com.sleeppulse.app.ui.components.PastelCard
import com.sleeppulse.app.ui.components.SleepHypnogramOverlayChart
import com.sleeppulse.app.ui.theme.AppTheme
import com.sleeppulse.app.ui.viewmodel.SettingsFormState
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NightAndTagsScreen(
    activeWakeDate: String,
    activeHealthRecord: DailyHealthRecord?,
    activeAnalysis: DailyAnalysisResult?,
    monitorStateFlow: StateFlow<AudioMonitorState>,
    playbackStateFlow: StateFlow<AudioPlaybackState>,
    settings: SettingsFormState,
    selectedDateClips: List<SnoreClip>,
    allRecentClips: List<SnoreClip>,
    tags: List<MicroTag>,
    isAnalyzingAudio: Boolean,
    onSelectDelayMinutes: (Int) -> Unit,
    onSelectSensitivity: (SnoreSensitivity) -> Unit,
    onStartMonitor: () -> Unit,
    onStopMonitor: () -> Unit,
    onTogglePlayClip: (SnoreClip) -> Unit,
    onLabelClipSpeaker: (String, SpeakerLabel?) -> Unit,
    onTogglePinClip: (SnoreClip) -> Unit,
    onRunBatchAudioAi: () -> Unit,
    onAlignWithWatch: () -> Unit,
    onSubmitNaturalLanguageTags: (String) -> Unit,
    onTapQuickPill: (String, StandardTagType?) -> Unit,
    onDeleteTag: (String) -> Unit
) {
    val c = AppTheme.colors
    var showAllRecentClips by rememberSaveable { mutableStateOf(false) }
    val autoFallbackToRecent = !showAllRecentClips && selectedDateClips.isEmpty() && allRecentClips.isNotEmpty()
    val clipsToDisplay = if (showAllRecentClips || autoFallbackToRecent) allRecentClips else selectedDateClips
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Isolated Live Night Monitor Card (12fps waveform NEVER recomposes the rest of the list!)
        item(key = "monitor_card") {
            NightMonitorControlCard(
                monitorStateFlow = monitorStateFlow,
                settings = settings,
                onSelectDelayMinutes = onSelectDelayMinutes,
                onSelectSensitivity = onSelectSensitivity,
                onStartMonitor = onStartMonitor,
                onStopMonitor = onStopMonitor
            )
        }

        // 2. Last Night Hypnogram x HR x Snore Overlay Chart
        item(key = "hypnogram_overlay") {
            SleepHypnogramOverlayChart(
                record = activeHealthRecord,
                analysis = activeAnalysis,
                clips = selectedDateClips
            )
        }

        // 3. 1-Second Natural Language Micro-Tag Memo
        item(key = "micro_tags_card") {
            MicroTagMemoCard(
                tags = tags,
                customQuickTags = settings.customQuickTags,
                onSubmitLine = onSubmitNaturalLanguageTags,
                onTapQuickPill = onTapQuickPill,
                onDeleteTag = onDeleteTag
            )
        }

        // 4. Snore Clips Header & Batch AI Actions
        item(key = "clips_header") {
            PastelCard(containerColor = c.surface) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("夜间声音片段（${clipsToDisplay.size} 条）", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                        Text(
                            text = when {
                                showAllRecentClips -> "显示最近全部记录"
                                autoFallbackToRecent -> "已自动展示最新夜间录音（${allRecentClips.first().wakeDate}，同步佳明后对齐）"
                                else -> "显示 $activeWakeDate 当晚片段"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = c.inkMuted
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = c.surfaceElevated,
                        modifier = Modifier.clickable { showAllRecentClips = !showAllRecentClips }
                    ) {
                        Text(
                            text = if (showAllRecentClips) "仅看当晚" else "看全部",
                            style = MaterialTheme.typography.labelMedium,
                            color = c.accentSageDark,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onAlignWithWatch, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Sync, null, modifier = Modifier.size(16.dp), tint = c.inkPrimary)
                        Spacer(Modifier.width(4.dp))
                        Text("对齐手表", color = c.inkPrimary, maxLines = 1)
                    }
                    Button(
                        onClick = onRunBatchAudioAi,
                        enabled = !isAnalyzingAudio && clipsToDisplay.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accentSage),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1.25f)
                    ) {
                        if (isAnalyzingAudio) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.surfaceElevated)
                        } else {
                            Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (settings.aiProvider.supportsMultimodalAudio) "Gemini 复核原声" else "本地 YAMNet 已识别",
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        if (clipsToDisplay.isEmpty()) {
            item(key = "no_clips") {
                PastelCard(containerColor = c.surfaceElevated) {
                    Text(
                        text = "暂无声音切片。睡前点上方「开启夜间监测」，应用会在手机端离线过滤风扇与车声，只截取真正的打鼾与疑似呼吸停顿。",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkSecondary
                    )
                }
            }
        } else {
            items(clipsToDisplay, key = { it.id }) { clip ->
                SnoreClipItemCard(
                    clip = clip,
                    playbackStateFlow = playbackStateFlow,
                    timeLabel = timeFmt.format(Instant.ofEpochMilli(clip.startEpochMs)),
                    onTogglePlay = { onTogglePlayClip(clip) },
                    onLabelSpeaker = { sp -> onLabelClipSpeaker(clip.id, sp) },
                    onTogglePin = { onTogglePinClip(clip) }
                )
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun NightMonitorControlCard(
    monitorStateFlow: StateFlow<AudioMonitorState>,
    settings: SettingsFormState,
    onSelectDelayMinutes: (Int) -> Unit,
    onSelectSensitivity: (SnoreSensitivity) -> Unit,
    onStartMonitor: () -> Unit,
    onStopMonitor: () -> Unit
) {
    val c = AppTheme.colors
    val context = LocalContext.current
    val state by monitorStateFlow.collectAsStateWithLifecycle()
    val powerMgr = remember { context.getSystemService(PowerManager::class.java) }
    val ignoringBattery = remember(state.isRunning) {
        powerMgr?.isIgnoringBatteryOptimizations(context.packageName) ?: true
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) onStartMonitor()
    }

    fun requestAndStart() {
        val needed = buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isEmpty()) onStartMonitor() else permLauncher.launch(needed.toTypedArray())
    }

    PastelCard(containerColor = if (state.isRunning) c.surfaceSage else c.surface) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.GraphicEq, null, tint = c.accentSageDark)
                Column {
                    Text("低功耗夜间鼾声与停顿监测", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                    Text(
                        text = if (settings.yamnetEnabled) "YAMNet 神经网络 + 512-FFT 频谱 · 离线防误报" else "512-FFT 频谱声学引擎",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkSecondary
                    )
                }
            }
            if (state.isRunning) {
                Surface(shape = CircleShape, color = c.accentSage) {
                    Text("运行中", style = MaterialTheme.typography.labelMedium, color = c.surfaceElevated, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        LiveWaveformBar(
            levels = state.recentWaveformLevels,
            isActive = state.isRunning,
            isRecordingClip = state.isRecordingClip
        )

        Spacer(Modifier.height(6.dp))
        val micTag = state.micSourceLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        val statusLine = when {
            !state.errorMessage.isNullOrBlank() -> "监测提示：${state.errorMessage}"
            !state.isRunning -> "未开启监测 · 睡前点下方按钮即可（开启后麦克风立刻预热防锁屏静音）"
            state.isWaitingDelay -> "入睡缓冲倒计时 ${state.delayRemainingSec / 60}分${state.delayRemainingSec % 60}秒（麦克风已预热$micTag）"
            state.isRecordingClip -> "正在录制呼吸/鼾声片段…"
            state.lastDetectedLabel.isNotBlank() -> "监听中$micTag · 最近：${state.lastDetectedLabel}"
            else -> "低功耗监听中$micTag（底噪 ${state.noiseFloorDb.roundToInt()} dB）"
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(statusLine, style = MaterialTheme.typography.bodySmall, color = c.inkSecondary, modifier = Modifier.weight(1f))
            if (state.isRunning) {
                Text("已录 ${state.clipsCapturedTonight} 段 · ${state.currentRmsDb.roundToInt()} dB", style = MaterialTheme.typography.labelMedium, color = c.accentSageDark)
            }
        }
        if (!state.isRunning && settings.lastMonitorSummary.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.surfaceElevated,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = settings.lastMonitorSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkSecondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        // Clean 3-option row (0 / 15 / 30 min) — zero squishing!
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("延迟开录", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
            listOf(0, 15, 30).forEach { min ->
                val sel = settings.audioDelayMinutes == min
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (sel) c.accentSage else c.surfaceElevated,
                    modifier = Modifier.weight(1f).clickable(enabled = !state.isRunning) { onSelectDelayMinutes(min) }
                ) {
                    Box(Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                        Text(if (min == 0) "立即" else "${min}分", style = MaterialTheme.typography.labelMedium, color = if (sel) c.surfaceElevated else c.inkPrimary)
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("收音灵敏", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)
            listOf(SnoreSensitivity.LOW to "低 · 双人", SnoreSensitivity.MEDIUM to "中 · 均衡", SnoreSensitivity.HIGH to "高 · 单人").forEach { (s, shortLabel) ->
                val sel = settings.audioSensitivity == s
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (sel) c.accentSage else c.surfaceElevated,
                    modifier = Modifier.weight(1f).clickable(enabled = !state.isRunning) { onSelectSensitivity(s) }
                ) {
                    Box(Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                        Text(shortLabel, style = MaterialTheme.typography.labelMedium, color = if (sel) c.surfaceElevated else c.inkPrimary, maxLines = 1)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { if (state.isRunning) onStopMonitor() else requestAndStart() },
                colors = ButtonDefaults.buttonColors(containerColor = if (state.isRunning) c.accentRose else c.accentSage),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(if (state.isRunning) Icons.Rounded.Stop else Icons.Rounded.Mic, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (state.isRunning) "停止夜间监测" else "开启夜间监测")
            }
            if (!ignoringBattery) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                            )
                        }
                    },
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.BatteryChargingFull, null, modifier = Modifier.size(16.dp), tint = c.accentApricot)
                    Spacer(Modifier.width(4.dp))
                    Text("防杀后台", color = c.accentApricot, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MicroTagMemoCard(
    tags: List<MicroTag>,
    customQuickTags: List<String>,
    onSubmitLine: (String) -> Unit,
    onTapQuickPill: (String, StandardTagType?) -> Unit,
    onDeleteTag: (String) -> Unit
) {
    val c = AppTheme.colors
    var input by rememberSaveable { mutableStateOf("") }
    val presets = remember(customQuickTags) {
        listOf(
            "喝茶/咖啡" to StandardTagType.CAFFEINE,
            "饮酒" to StandardTagType.ALCOHOL,
            "晚饭吃撑" to StandardTagType.LATE_HEAVY_MEAL,
            "晚间运动" to StandardTagType.LATE_WORKOUT,
            "压力/熬夜" to StandardTagType.MENTAL_OVERLOAD,
            "鼻塞/咽干" to StandardTagType.NASAL_CONGESTION_DRY
        ) + customQuickTags.map { it to null }
    }

    PastelCard(containerColor = c.surfaceElevated) {
        Text("1 秒随手记标签（喂给 AI 做个人归因）", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("例：15:30 冰美式，21点火锅吃撑", style = MaterialTheme.typography.bodySmall, color = c.inkMuted) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
            Button(
                onClick = { onSubmitLine(input); input = "" },
                enabled = input.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = c.accentSage),
                shape = RoundedCornerShape(14.dp)
            ) { Text("记下") }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { (label, type) ->
                Surface(
                    shape = CircleShape,
                    color = c.surface,
                    modifier = Modifier.clickable { onTapQuickPill(label, type) }
                ) {
                    Text("+ $label", style = MaterialTheme.typography.labelMedium, color = c.inkPrimary, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
        }
        if (tags.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tags.take(12).forEach { tag ->
                    Surface(shape = RoundedCornerShape(12.dp), color = c.surfaceLavender) {
                        Row(Modifier.padding(start = 9.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${tag.date.takeLast(5)} ${tag.eventTime.orEmpty()} ${tag.displayLabel}".trim(), style = MaterialTheme.typography.labelMedium, color = c.inkPrimary)
                            Icon(Icons.Rounded.Close, "删除", tint = c.inkMuted, modifier = Modifier.size(16.dp).padding(start = 4.dp).clickable { onDeleteTag(tag.id) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SnoreClipItemCard(
    clip: SnoreClip,
    playbackStateFlow: StateFlow<AudioPlaybackState>,
    timeLabel: String,
    onTogglePlay: () -> Unit,
    onLabelSpeaker: (SpeakerLabel?) -> Unit,
    onTogglePin: () -> Unit
) {
    val c = AppTheme.colors
    val playback by playbackStateFlow.collectAsStateWithLifecycle()
    val isThisPlaying = playback.playingClipId == clip.id && playback.isPlaying
    val isApnea = clip.effectiveSoundType == SoundType.APNEA_PAUSE_GASP || (clip.apneaPauseSec ?: 0) >= 10

    PastelCard(containerColor = if (isApnea) c.surfaceRose else c.surfaceElevated) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(
                shape = CircleShape,
                color = if (isThisPlaying) c.accentApricot else c.surfaceSage,
                modifier = Modifier.size(40.dp).clickable { onTogglePlay() }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(if (isThisPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = if (isThisPlaying) c.surfaceElevated else c.accentSageDark)
                }
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("$timeLabel · ${clip.durationSec}s · ${clip.peakDb.roundToInt()}dB", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                    if (clip.apneaPauseSec != null && clip.apneaPauseSec >= 10) {
                        Text(
                            text = "停顿 ${clip.apneaPauseSec}s",
                            style = MaterialTheme.typography.labelMedium,
                            color = c.statusRed,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.statusRed.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
                val soundLabel = clip.effectiveSoundType?.displayZh ?: "待识别"
                val watchLabel = when (clip.watchContext) {
                    WatchContext.SLEEP_AROUSAL_TRANSITION -> "惊醒瞬间"
                    WatchContext.SLEEP_LATE_REM -> "后半夜 REM"
                    WatchContext.SLEEP_FIRST_2H -> "前半夜"
                    WatchContext.AWAKE_LIKELY_OTHER -> "手表清醒"
                    else -> clip.watchContext.displayZh
                }
                Text(
                    text = "$soundLabel · ${clip.effectiveSpeaker.displayZh} · $watchLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isApnea) c.statusRed else c.inkSecondary
                )
                clip.aiNotes?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = c.inkMuted, maxLines = 2)
                }
            }
            IconButton(onClick = onTogglePin) {
                Icon(if (clip.isPinned) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, "收藏", tint = if (clip.isPinned) c.accentAmber else c.inkMuted)
            }
        }

        if (isThisPlaying) {
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { playback.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                color = c.accentApricot,
                trackColor = c.divider
            )
        }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(SpeakerLabel.SELF to "是我", SpeakerLabel.PARTNER to "伴侣", SpeakerLabel.ENVIRONMENT to "环境噪音").forEach { (sp, label) ->
                val active = clip.userSpeakerLabel == sp
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) c.accentSage else c.surface,
                    modifier = Modifier.weight(1f).clickable { onLabelSpeaker(if (active) null else sp) }
                ) {
                    Box(Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) c.surfaceElevated else c.inkPrimary)
                    }
                }
            }
        }
    }
}
